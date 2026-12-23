// Supabase Edge Function: Mobile OTP Send & Verify + Unified Account Linking
// Deploy with: supabase functions deploy auth-otp --no-verify-jwt
// Required Edge Function Secrets:
//   SUPABASE_URL
//   SUPABASE_SERVICE_ROLE_KEY
// Optional SMS Provider Secrets (never hardcoded):
//   TWILIO_ACCOUNT_SID, TWILIO_AUTH_TOKEN, TWILIO_FROM_NUMBER
//   OR SMS_WEBHOOK_URL, SMS_WEBHOOK_API_KEY
//   ANDROID_SMS_APP_HASH (11-char Play SMS Retriever hash for zero-permission auto-read)

import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

const OTP_TTL_MS = 5 * 60 * 1000;        // 5 minutes
const RESEND_COOLDOWN_MS = 30 * 1000;    // 30 seconds
const HOURLY_WINDOW_MS = 60 * 60 * 1000; // 1 hour
const MAX_SENDS_PER_HOUR = 5;
const MAX_VERIFY_ATTEMPTS = 5;

function json(data: Record<string, unknown>, status = 200): Response {
  return new Response(JSON.stringify(data), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}

async function sha256Hex(input: string): Promise<string> {
  const bytes = new TextEncoder().encode(input);
  const digest = await crypto.subtle.digest("SHA-256", bytes);
  return Array.from(new Uint8Array(digest))
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}

function timingSafeEqual(a: string, b: string): boolean {
  if (a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) {
    diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  }
  return diff === 0;
}

function generateSixDigitOtp(): string {
  const arr = new Uint32Array(1);
  crypto.getRandomValues(arr);
  return String(100000 + (arr[0] % 900000));
}

function generateSalt(): string {
  const arr = new Uint8Array(16);
  crypto.getRandomValues(arr);
  return Array.from(arr).map((b) => b.toString(16).padStart(2, "0")).join("");
}

function normalizeE164(rawCountry: string, rawPhone: string): string | null {
  const ccDigits = rawCountry.replace(/[^\d]/g, "");
  const phoneDigits = rawPhone.replace(/[^\d]/g, "");
  if (ccDigits.length < 1 || ccDigits.length > 4) return null;
  if (phoneDigits.length < 7 || phoneDigits.length > 12) return null;
  return `+${ccDigits}${phoneDigits}`;
}

async function dispatchSms(phoneE164: string, otp: string): Promise<boolean> {
  const appHash = (Deno.env.get("ANDROID_SMS_APP_HASH") ?? "").trim();
  const smsBody = appHash
    ? `<#> Your Mitr login code is ${otp}. Valid for 5 minutes.\n${appHash}`
    : `Your Mitr login code is ${otp}. Valid for 5 minutes. Do not share this code.`;

  // Option A: Twilio SMS
  const twilioSid = Deno.env.get("TWILIO_ACCOUNT_SID") ?? "";
  const twilioToken = Deno.env.get("TWILIO_AUTH_TOKEN") ?? "";
  const twilioFrom = Deno.env.get("TWILIO_FROM_NUMBER") ?? "";
  if (twilioSid && twilioToken && twilioFrom) {
    const form = new URLSearchParams({
      To: phoneE164,
      From: twilioFrom,
      Body: smsBody,
    });
    const res = await fetch(
      `https://api.twilio.com/2010-04-01/Accounts/${encodeURIComponent(twilioSid)}/Messages.json`,
      {
        method: "POST",
        headers: {
          Authorization: "Basic " + btoa(`${twilioSid}:${twilioToken}`),
          "Content-Type": "application/x-www-form-urlencoded",
        },
        body: form.toString(),
      }
    );
    return res.ok;
  }

  // Option B: Custom SMS Gateway Webhook (MSG91 / Fast2SMS / AWS SNS proxy)
  const smsUrl = Deno.env.get("SMS_WEBHOOK_URL") ?? "";
  const smsKey = Deno.env.get("SMS_WEBHOOK_API_KEY") ?? "";
  if (smsUrl) {
    const res = await fetch(smsUrl, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        ...(smsKey ? { Authorization: `Bearer ${smsKey}` } : {}),
      },
      body: JSON.stringify({ to: phoneE164, message: smsBody, otp }),
    });
    return res.ok;
  }

  return false;
}

Deno.serve(async (req: Request) => {
  if (req.method !== "POST") return json({ ok: false, message: "Method not allowed" }, 405);

  const supabaseUrl = Deno.env.get("SUPABASE_URL") ?? "";
  const serviceRoleKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
  if (!supabaseUrl || !serviceRoleKey) {
    return json({ ok: false, message: "Service temporarily unavailable." }, 503);
  }

  let body: {
    action?: string;
    countryCode?: string;
    phone?: string;
    otp?: string;
    deviceId?: string;
  };
  try {
    body = await req.json();
  } catch {
    return json({ ok: false, message: "Invalid request." }, 400);
  }

  const action = (body.action ?? "").toLowerCase();
  const phoneE164 = normalizeE164(body.countryCode ?? "+91", body.phone ?? "");
  if (!phoneE164) {
    return json({ ok: false, code: "INVALID_PHONE", message: "Please enter a valid mobile number." }, 400);
  }

  const supabase = createClient(supabaseUrl, serviceRoleKey);
  const nowMs = Date.now();
  const nowIso = new Date(nowMs).toISOString();

  // ---------------------------------------------------------------------------
  // ACTION: SEND OTP
  // ---------------------------------------------------------------------------
  if (action === "send") {
    // 1. Check 30-second resend cooldown
    const { data: existingOtp } = await supabase
      .from("otp_verifications")
      .select("last_sent_at")
      .eq("phone_e164", phoneE164)
      .maybeSingle();

    if (existingOtp?.last_sent_at) {
      const elapsed = nowMs - new Date(existingOtp.last_sent_at).getTime();
      if (elapsed < RESEND_COOLDOWN_MS) {
        const waitSec = Math.ceil((RESEND_COOLDOWN_MS - elapsed) / 1000);
        return json(
          {
            ok: false,
            code: "RESEND_COOLDOWN",
            retryAfterSec: waitSec,
            message: `Please wait ${waitSec} seconds before requesting a new code.`,
          },
          429
        );
      }
    }

    // 2. Check hourly rate limit
    const rateKey = `otp:${phoneE164}`;
    const { data: rl } = await supabase
      .from("otp_rate_limits")
      .select("send_count, window_started_at, blocked_until")
      .eq("rate_key", rateKey)
      .maybeSingle();

    if (rl?.blocked_until && new Date(rl.blocked_until).getTime() > nowMs) {
      return json(
        {
          ok: false,
          code: "RATE_LIMITED",
          message: "Too many OTP requests. Please try again later.",
        },
        429
      );
    }

    const withinWindow =
      rl?.window_started_at && nowMs - new Date(rl.window_started_at).getTime() < HOURLY_WINDOW_MS;
    const nextCount = withinWindow ? (rl?.send_count ?? 0) + 1 : 1;
    if (nextCount > MAX_SENDS_PER_HOUR) {
      const blockedUntilIso = new Date(nowMs + HOURLY_WINDOW_MS).toISOString();
      await supabase.from("otp_rate_limits").upsert({
        rate_key: rateKey,
        send_count: nextCount,
        window_started_at: rl?.window_started_at ?? nowIso,
        blocked_until: blockedUntilIso,
      });
      return json(
        {
          ok: false,
          code: "RATE_LIMITED",
          message: "Too many OTP requests. Please wait an hour and try again.",
        },
        429
      );
    }

    // 3. Generate, salt-hash, persist & send 6-digit OTP
    const otp = generateSixDigitOtp();
    const salt = generateSalt();
    const otpHash = await sha256Hex(`${salt}:${otp}`);
    const expiresIso = new Date(nowMs + OTP_TTL_MS).toISOString();

    const sent = await dispatchSms(phoneE164, otp);
    if (!sent) {
      return json(
        {
          ok: false,
          code: "SMS_PROVIDER_UNCONFIGURED",
          message: "Unable to send verification code right now. Please try again shortly.",
        },
        503
      );
    }

    await supabase.from("otp_verifications").upsert({
      phone_e164: phoneE164,
      otp_hash: otpHash,
      otp_salt: salt,
      attempts: 0,
      max_attempts: MAX_VERIFY_ATTEMPTS,
      expires_at: expiresIso,
      last_sent_at: nowIso,
    });

    await supabase.from("otp_rate_limits").upsert({
      rate_key: rateKey,
      send_count: nextCount,
      window_started_at: withinWindow ? rl!.window_started_at : nowIso,
      blocked_until: null,
    });

    return json({
      ok: true,
      resendCooldownSec: 30,
      expiresInSec: 300,
    });
  }

  // ---------------------------------------------------------------------------
  // ACTION: VERIFY OTP & RESOLVE/LINK UNIFIED USER ACCOUNT
  // ---------------------------------------------------------------------------
  if (action === "verify") {
    const cleanOtp = (body.otp ?? "").replace(/[^\d]/g, "");
    if (cleanOtp.length !== 6) {
      return json({ ok: false, code: "INVALID_OTP", message: "Please enter the 6-digit verification code." }, 400);
    }

    const { data: row } = await supabase
      .from("otp_verifications")
      .select("*")
      .eq("phone_e164", phoneE164)
      .maybeSingle();

    if (!row) {
      return json({ ok: false, code: "OTP_NOT_FOUND", message: "Verification code not found. Please request a new code." }, 400);
    }

    if (new Date(row.expires_at).getTime() <= nowMs) {
      await supabase.from("otp_verifications").delete().eq("phone_e164", phoneE164);
      return json({ ok: false, code: "OTP_EXPIRED", message: "This verification code has expired. Please request a new one." }, 400);
    }

    if (row.attempts >= (row.max_attempts ?? MAX_VERIFY_ATTEMPTS)) {
      await supabase.from("otp_verifications").delete().eq("phone_e164", phoneE164);
      return json({ ok: false, code: "TOO_MANY_ATTEMPTS", message: "Too many incorrect attempts. Please request a new code." }, 429);
    }

    const candidateHash = await sha256Hex(`${row.otp_salt}:${cleanOtp}`);
    if (!timingSafeEqual(candidateHash, row.otp_hash)) {
      const nextAttempts = (row.attempts ?? 0) + 1;
      await supabase
        .from("otp_verifications")
        .update({ attempts: nextAttempts })
        .eq("phone_e164", phoneE164);
      const remaining = Math.max(0, (row.max_attempts ?? MAX_VERIFY_ATTEMPTS) - nextAttempts);
      return json(
        {
          ok: false,
          code: "WRONG_OTP",
          attemptsRemaining: remaining,
          message:
            remaining > 0
              ? `Incorrect code. ${remaining} attempt${remaining === 1 ? "" : "s"} remaining.`
              : "Too many incorrect attempts. Please request a new code.",
        },
        400
      );
    }

    // OTP verified -> consume OTP immediately
    await supabase.from("otp_verifications").delete().eq("phone_e164", phoneE164);

    // Resolve unified account:
    // 1) Check if caller is already signed in (e.g., linking phone to an existing Google account)
    let linkedUserId: string | null = null;
    const authHeader = req.headers.get("Authorization") ?? "";
    if (authHeader.startsWith("Bearer ")) {
      const token = authHeader.slice(7).trim();
      const { data: callerAuth } = await supabase.auth.getUser(token);
      if (callerAuth?.user?.id) {
        linkedUserId = callerAuth.user.id;
      }
    }

    // 2) Check existing PHONE identity mapping
    const { data: phoneIdentity } = await supabase
      .from("user_identities")
      .select("user_id")
      .eq("identity_type", "PHONE")
      .eq("identity_key", phoneE164)
      .maybeSingle();

    if (phoneIdentity?.user_id) {
      if (linkedUserId && linkedUserId !== phoneIdentity.user_id) {
        return json(
          {
            ok: false,
            code: "PHONE_ALREADY_LINKED",
            message: "This mobile number is already linked to another account.",
          },
          409
        );
      }
      linkedUserId = phoneIdentity.user_id;
    }

    let isNewUser = false;
    const syntheticEmail = `phone_${phoneE164.replace(/[^\d]/g, "")}@phone.mitr.local`;
    let targetEmail = syntheticEmail;

    if (!linkedUserId) {
      // Create one unified Supabase Auth user for this mobile number
      const randomPassword = generateSalt() + generateSalt();
      const { data: created, error: createErr } = await supabase.auth.admin.createUser({
        email: syntheticEmail,
        password: randomPassword,
        email_confirm: true,
        phone: phoneE164,
        phone_confirm: true,
        user_metadata: { phone_e164: phoneE164 },
      });

      if (createErr || !created?.user) {
        return json({ ok: false, message: "Unable to complete sign-in. Please try again." }, 500);
      }
      linkedUserId = created.user.id;
      isNewUser = true;
    } else {
      const { data: existingAuthUser } = await supabase.auth.admin.getUserById(linkedUserId);
      targetEmail = existingAuthUser?.user?.email ?? syntheticEmail;
    }

    // Persist unified PHONE -> user_id link
    await supabase.from("user_identities").upsert({
      identity_type: "PHONE",
      identity_key: phoneE164,
      user_id: linkedUserId,
    });

    const deviceHash = body.deviceId?.trim()
      ? await sha256Hex(`device:${body.deviceId.trim()}`)
      : null;

    // Ensure public.users profile row exists and stores normalized phone + device hash
    const { data: existingProfile } = await supabase
      .from("users")
      .select("id, profile_completed")
      .eq("id", linkedUserId)
      .maybeSingle();

    if (!existingProfile) {
      isNewUser = true;
      await supabase.from("users").insert({
        id: linkedUserId,
        user_id: linkedUserId,
        email: targetEmail.endsWith("@phone.mitr.local") ? "" : targetEmail,
        mobile_number: phoneE164,
        mobile_otp_verified: true,
        device_id_hash: deviceHash,
        contractor_state: "NEW",
        profile_completed: false,
      });
    } else {
      await supabase
        .from("users")
        .update({
          mobile_number: phoneE164,
          mobile_otp_verified: true,
          ...(deviceHash ? { device_id_hash: deviceHash } : {}),
          last_sign_in_at: nowIso,
          updated_at: nowIso,
        })
        .eq("id", linkedUserId);
      isNewUser = !existingProfile.profile_completed;
    }

    // Issue a real Supabase Auth magic-link OTP token and verify it to mint standard JWTs
    const { data: linkData, error: linkErr } = await supabase.auth.admin.generateLink({
      type: "magiclink",
      email: targetEmail,
    });
    const hashedToken = linkData?.properties?.hashed_token;
    if (linkErr || !hashedToken) {
      return json({ ok: false, message: "Could not start your session. Please try again." }, 500);
    }

    const { data: sessionData, error: verifyErr } = await supabase.auth.verifyOtp({
      type: "magiclink",
      token_hash: hashedToken,
    });
    if (verifyErr || !sessionData?.session) {
      return json({ ok: false, message: "Could not start your session. Please try again." }, 500);
    }

    return json({
      ok: true,
      isNewUser,
      userId: linkedUserId,
      accessToken: sessionData.session.access_token,
      refreshToken: sessionData.session.refresh_token,
      expiresIn: sessionData.session.expires_in,
      phoneE164,
    });
  }

  return json({ ok: false, message: "Unsupported action." }, 400);
});
