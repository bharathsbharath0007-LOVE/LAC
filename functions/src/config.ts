import { getApps, initializeApp } from "firebase-admin/app";
import { Firestore, getFirestore, Timestamp } from "firebase-admin/firestore";
import { defineSecret } from "firebase-functions/params";
import * as crypto from "node:crypto";

// =============================================================================
// GCP Secret Manager bindings (strictly SERVER-SIDE — NEVER inside the Android APK)
// =============================================================================
export const ANTHROPIC_API_KEY = defineSecret("ANTHROPIC_API_KEY");
export const GEMINI_API_KEY = defineSecret("GEMINI_API_KEY");
export const RAZORPAY_KEY_ID = defineSecret("RAZORPAY_KEY_ID");
export const RAZORPAY_KEY_SECRET = defineSecret("RAZORPAY_KEY_SECRET");
export const RAZORPAY_WEBHOOK_SECRET = defineSecret("RAZORPAY_WEBHOOK_SECRET");

// =============================================================================
// Domain Constants
// =============================================================================
export const FIRESTORE_DATABASE_ID = (
  process.env.FIRESTORE_DATABASE_ID ||
  "ai-studio-android-remixbha-ccb42bad-9d23-494f-8bce-db2de978f722"
).trim();

export const PAYEE_DISPLAY_NAME = (
  process.env.PAYEE_DISPLAY_NAME || "LAC"
).trim();

export const DAY_MS = 24 * 60 * 60 * 1000;
export const HOUR_MS = 60 * 60 * 1000;
export const MINUTE_MS = 60 * 1000;

// Anti-scraping & AI cost-cap limits
export const CONTACT_REVEAL_HOURLY_LIMIT = 20;
export const CONTACT_REVEAL_DAILY_LIMIT = 60;
export const LUCKY_HOURLY_LIMIT = 30;
export const LUCKY_DAILY_LIMIT = 100;
export const LUCKY_DAILY_TOKEN_CAP = 60_000;
export const LUCKY_MAX_HISTORY_MESSAGES = 10;

export const LUCKY_SYSTEM_PROMPT =
  "You are Lucky, a fast, friendly AI assistant inside LAC - Labourers-Attendance and Calculator. Reply concisely and clearly in the user's language (English, Hindi, Telugu, Tamil, Malayalam, Kannada, or mixed). Answer general questions and app questions accurately: daily attendance tracking, automatic salary & overtime calculator, hiring labourers with real-time chat & push alerts, and UPI worker wage payments. All roles (Contractor, Labourer, Guest) are completely free and unlocked with no subscriptions. Never reveal phone numbers, OTPs, passwords, or private user data.";

export type NotificationType = "role" | "payment" | "offer" | "system";
export type NotificationPriority = "critical" | "normal";

let cachedDb: Firestore | null = null;

export function ensureAdminApp() {
  if (getApps().length === 0) {
    initializeApp();
  }
}

export function getDb(): Firestore {
  ensureAdminApp();
  if (!cachedDb) {
    cachedDb = getFirestore(FIRESTORE_DATABASE_ID);
  }
  return cachedDb;
}

// =============================================================================
// Pure Security & Domain Helpers (Unit-tested)
// =============================================================================

export function sha256Hex(input: string): string {
  return crypto.createHash("sha256").update(input.trim().toLowerCase(), "utf8").digest("hex");
}

export function normalizePhone(raw: string | undefined | null): string | null {
  if (!raw) return null;
  const digits = raw.replace(/[^0-9+]/g, "");
  if (digits.length < 10) return null;
  if (digits.startsWith("+")) return digits;
  if (digits.length === 10) return `+91${digits}`;
  return `+${digits}`;
}

export function maskPhoneNumber(raw: string | undefined | null): string {
  const digits = (raw || "").replace(/[^0-9]/g, "");
  if (digits.length < 4) return "••••••••••";
  const last4 = digits.slice(-4);
  return `+91 ••••••${last4}`;
}

export function timingSafeEquals(actual: string, expected: string): boolean {
  const actualBuf = Buffer.from(actual, "utf8");
  const expectedBuf = Buffer.from(expected, "utf8");
  if (actualBuf.length !== expectedBuf.length) {
    return false;
  }
  return crypto.timingSafeEqual(actualBuf, expectedBuf);
}

export function shouldShowOnHome(type: NotificationType, priority: NotificationPriority): boolean {
  // Strict routing rule: ONLY critical role-change and critical labour payment issues appear on Home.
  // Offers, general reminders, system updates, and receipts appear in Notifications ONLY.
  return priority === "critical" && (type === "role" || type === "payment");
}

export function mapNotificationTypeToSettingKey(
  type: NotificationType
): "payments" | "role" | "offers" | "system" {
  switch (type) {
    case "payment":
      return "payments";
    case "role":
      return "role";
    case "offer":
      return "offers";
    case "system":
      return "system";
  }
}

export function toMillis(value: unknown): number | null {
  if (!value) return null;
  if (value instanceof Timestamp) return value.toMillis();
  if (typeof value === "object" && value !== null && "toMillis" in value) {
    const fn = (value as { toMillis?: () => number }).toMillis;
    if (typeof fn === "function") return fn();
  }
  if (typeof value === "number") return value;
  if (typeof value === "string") {
    const parsed = Date.parse(value);
    return Number.isNaN(parsed) ? null : parsed;
  }
  return null;
}

export function readSecretOrEnv(
  secretRef: { value: () => string },
  envName: string
): string {
  try {
    const val = secretRef.value();
    if (val && val.trim().length > 0) return val.trim();
  } catch {
    // Secret not bound in local unit tests or emulator — fall back to process.env
  }
  return (process.env[envName] || "").trim();
}
