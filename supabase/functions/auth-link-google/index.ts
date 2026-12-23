// Supabase Edge Function: Unified Google Sign-In & Account Linking
// Deploy with: supabase functions deploy auth-link-google --no-verify-jwt
// Ensures Google Sign-In and Mobile OTP always resolve to ONE user account so the same person
// never gets two profiles or a second 3-day Contractor free trial.

import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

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

function generateSalt(): string {
  const arr = new Uint8Array(16);
  crypto.getRandomValues(arr);
  return Array.from(arr).map((b) => b.toString(16).padStart(2, "0")).join("");
}

interface GoogleTokenClaims {
  sub: string;
  email: string;
  email_verified?: string | boolean;
  name?: string;
  picture?: string;
  aud?: string;
}

async function verifyGoogleIdToken(idToken: string): Promise<GoogleTokenClaims | null> {
  const res = await fetch(
    `https://oauth2.googleapis.com/tokeninfo?id_token=${encodeURIComponent(idToken)}`
  );
  if (!res.ok) return null;
  const claims = (await res.json()) as GoogleTokenClaims;
  const verified = claims.email_verified === true || claims.email_verified === "true";
  if (!claims.sub || !claims.email || !verified) return null;

  const expectedAud = (Deno.env.get("GOOGLE_WEB_CLIENT_ID") ?? "").trim();
  if (expectedAud && claims.aud !== expectedAud) return null;

  return claims;
}

Deno.serve(async (req: Request) => {
  if (req.method !== "POST") return json({ ok: false, message: "Method not allowed" }, 405);

  const supabaseUrl = Deno.env.get("SUPABASE_URL") ?? "";
  const serviceRoleKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
  if (!supabaseUrl || !serviceRoleKey) {
    return json({ ok: false, message: "Service temporarily unavailable." }, 503);
  }

  let body: { idToken?: string; phoneE164?: string; deviceId?: string };
  try {
    body = await req.json();
  } catch {
    return json({ ok: false, message: "Invalid request." }, 400);
  }

  const idToken = (body.idToken ?? "").trim();
  if (!idToken) return json({ ok: false, message: "Missing sign-in credentials." }, 400);

  const claims = await verifyGoogleIdToken(idToken);
  if (!claims) {
    return json({ ok: false, code: "INVALID_GOOGLE_TOKEN", message: "Google Sign-In could not be verified. Please try again." }, 401);
  }

  const supabase = createClient(supabaseUrl, serviceRoleKey);
  const nowIso = new Date().toISOString();
  const normalizedEmail = claims.email.trim().toLowerCase();
  const googleKey = `sub:${claims.sub}`;

  // 1. Check if caller already has an active phone session -> link Google to that SAME user_id
  let targetUserId: string | null = null;
  const authHeader = req.headers.get("Authorization") ?? "";
  if (authHeader.startsWith("Bearer ")) {
    const token = authHeader.slice(7).trim();
    const { data: callerAuth } = await supabase.auth.getUser(token);
    if (callerAuth?.user?.id) {
      targetUserId = callerAuth.user.id;
    }
  }

  // 2. Check existing GOOGLE identity mapping
  const { data: googleIdentity } = await supabase
    .from("user_identities")
    .select("user_id")
    .eq("identity_type", "GOOGLE")
    .eq("identity_key", googleKey)
    .maybeSingle();

  if (googleIdentity?.user_id) {
    if (targetUserId && targetUserId !== googleIdentity.user_id) {
      return json(
        {
          ok: false,
          code: "GOOGLE_ALREADY_LINKED",
          message: "This Google account is already linked to another Mitr account.",
        },
        409
      );
    }
    targetUserId = googleIdentity.user_id;
  }

  // 3. Check if an existing user already uses this verified email (prevents duplicate profile)
  if (!targetUserId) {
    const { data: existingByEmail } = await supabase
      .from("users")
      .select("id")
      .ilike("email", normalizedEmail)
      .maybeSingle();
    if (existingByEmail?.id) {
      targetUserId = existingByEmail.id;
    }
  }

  // 4. Check if phoneE164 was supplied and already has a PHONE identity
  const cleanPhone = (body.phoneE164 ?? "").trim();
  if (!targetUserId && cleanPhone.startsWith("+")) {
    const { data: phoneIdentity } = await supabase
      .from("user_identities")
      .select("user_id")
      .eq("identity_type", "PHONE")
      .eq("identity_key", cleanPhone)
      .maybeSingle();
    if (phoneIdentity?.user_id) {
      targetUserId = phoneIdentity.user_id;
    }
  }

  let isNewUser = false;
  let sessionEmail = normalizedEmail;

  if (!targetUserId) {
    const { data: created, error: createErr } = await supabase.auth.admin.createUser({
      email: normalizedEmail,
      password: generateSalt() + generateSalt(),
      email_confirm: true,
      user_metadata: {
        full_name: claims.name ?? "",
        avatar_url: claims.picture ?? "",
        google_sub: claims.sub,
      },
    });
    if (createErr || !created?.user) {
      return json({ ok: false, message: "Unable to sign in with Google right now. Please try again." }, 500);
    }
    targetUserId = created.user.id;
    isNewUser = true;
  } else {
    const { data: existingAuth } = await supabase.auth.admin.getUserById(targetUserId);
    sessionEmail = existingAuth?.user?.email ?? normalizedEmail;
    // Upgrade synthetic phone-only email to the verified Google email when linking
    if (sessionEmail.endsWith("@phone.mitr.local")) {
      await supabase.auth.admin.updateUserById(targetUserId, {
        email: normalizedEmail,
        email_confirm: true,
      });
      sessionEmail = normalizedEmail;
    }
  }

  // Save GOOGLE -> user_id link
  await supabase.from("user_identities").upsert({
    identity_type: "GOOGLE",
    identity_key: googleKey,
    user_id: targetUserId,
  });

  const deviceHash = body.deviceId?.trim()
    ? await sha256Hex(`device:${body.deviceId.trim()}`)
    : null;

  const { data: existingProfile } = await supabase
    .from("users")
    .select("id, profile_completed, display_name")
    .eq("id", targetUserId)
    .maybeSingle();

  if (!existingProfile) {
    isNewUser = true;
    await supabase.from("users").insert({
      id: targetUserId,
      user_id: targetUserId,
      email: normalizedEmail,
      display_name: claims.name ?? "",
      google_photo_url: claims.picture ?? "",
      google_sub: claims.sub,
      device_id_hash: deviceHash,
      contractor_state: "NEW",
      profile_completed: false,
    });
  } else {
    await supabase
      .from("users")
      .update({
        email: normalizedEmail,
        google_sub: claims.sub,
        google_photo_url: claims.picture ?? "",
        ...(existingProfile.display_name ? {} : { display_name: claims.name ?? "" }),
        ...(deviceHash ? { device_id_hash: deviceHash } : {}),
        last_sign_in_at: nowIso,
        updated_at: nowIso,
      })
      .eq("id", targetUserId);
    isNewUser = !existingProfile.profile_completed;
  }

  // Mint standard Supabase Auth session for the unified account
  const { data: linkData, error: linkErr } = await supabase.auth.admin.generateLink({
    type: "magiclink",
    email: sessionEmail,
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
    userId: targetUserId,
    email: normalizedEmail,
    displayName: claims.name ?? "",
    avatarUrl: claims.picture ?? "",
    accessToken: sessionData.session.access_token,
    refreshToken: sessionData.session.refresh_token,
    expiresIn: sessionData.session.expires_in,
  });
});
