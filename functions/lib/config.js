"use strict";
var __createBinding = (this && this.__createBinding) || (Object.create ? (function(o, m, k, k2) {
    if (k2 === undefined) k2 = k;
    var desc = Object.getOwnPropertyDescriptor(m, k);
    if (!desc || ("get" in desc ? !m.__esModule : desc.writable || desc.configurable)) {
      desc = { enumerable: true, get: function() { return m[k]; } };
    }
    Object.defineProperty(o, k2, desc);
}) : (function(o, m, k, k2) {
    if (k2 === undefined) k2 = k;
    o[k2] = m[k];
}));
var __setModuleDefault = (this && this.__setModuleDefault) || (Object.create ? (function(o, v) {
    Object.defineProperty(o, "default", { enumerable: true, value: v });
}) : function(o, v) {
    o["default"] = v;
});
var __importStar = (this && this.__importStar) || (function () {
    var ownKeys = function(o) {
        ownKeys = Object.getOwnPropertyNames || function (o) {
            var ar = [];
            for (var k in o) if (Object.prototype.hasOwnProperty.call(o, k)) ar[ar.length] = k;
            return ar;
        };
        return ownKeys(o);
    };
    return function (mod) {
        if (mod && mod.__esModule) return mod;
        var result = {};
        if (mod != null) for (var k = ownKeys(mod), i = 0; i < k.length; i++) if (k[i] !== "default") __createBinding(result, mod, k[i]);
        __setModuleDefault(result, mod);
        return result;
    };
})();
Object.defineProperty(exports, "__esModule", { value: true });
exports.LUCKY_SYSTEM_PROMPT = exports.LUCKY_MAX_HISTORY_MESSAGES = exports.LUCKY_DAILY_TOKEN_CAP = exports.LUCKY_DAILY_LIMIT = exports.LUCKY_HOURLY_LIMIT = exports.CONTACT_REVEAL_DAILY_LIMIT = exports.CONTACT_REVEAL_HOURLY_LIMIT = exports.MINUTE_MS = exports.HOUR_MS = exports.DAY_MS = exports.PAYEE_DISPLAY_NAME = exports.FIRESTORE_DATABASE_ID = exports.RAZORPAY_WEBHOOK_SECRET = exports.RAZORPAY_KEY_SECRET = exports.RAZORPAY_KEY_ID = exports.GEMINI_API_KEY = exports.ANTHROPIC_API_KEY = void 0;
exports.ensureAdminApp = ensureAdminApp;
exports.getDb = getDb;
exports.sha256Hex = sha256Hex;
exports.normalizePhone = normalizePhone;
exports.maskPhoneNumber = maskPhoneNumber;
exports.timingSafeEquals = timingSafeEquals;
exports.shouldShowOnHome = shouldShowOnHome;
exports.mapNotificationTypeToSettingKey = mapNotificationTypeToSettingKey;
exports.toMillis = toMillis;
exports.readSecretOrEnv = readSecretOrEnv;
const app_1 = require("firebase-admin/app");
const firestore_1 = require("firebase-admin/firestore");
const params_1 = require("firebase-functions/params");
const crypto = __importStar(require("node:crypto"));
// =============================================================================
// GCP Secret Manager bindings (strictly SERVER-SIDE — NEVER inside the Android APK)
// =============================================================================
exports.ANTHROPIC_API_KEY = (0, params_1.defineSecret)("ANTHROPIC_API_KEY");
exports.GEMINI_API_KEY = (0, params_1.defineSecret)("GEMINI_API_KEY");
exports.RAZORPAY_KEY_ID = (0, params_1.defineSecret)("RAZORPAY_KEY_ID");
exports.RAZORPAY_KEY_SECRET = (0, params_1.defineSecret)("RAZORPAY_KEY_SECRET");
exports.RAZORPAY_WEBHOOK_SECRET = (0, params_1.defineSecret)("RAZORPAY_WEBHOOK_SECRET");
// =============================================================================
// Domain Constants
// =============================================================================
exports.FIRESTORE_DATABASE_ID = (process.env.FIRESTORE_DATABASE_ID ||
    "ai-studio-android-remixbha-ccb42bad-9d23-494f-8bce-db2de978f722").trim();
exports.PAYEE_DISPLAY_NAME = (process.env.PAYEE_DISPLAY_NAME || "LAC").trim();
exports.DAY_MS = 24 * 60 * 60 * 1000;
exports.HOUR_MS = 60 * 60 * 1000;
exports.MINUTE_MS = 60 * 1000;
// Anti-scraping & AI cost-cap limits
exports.CONTACT_REVEAL_HOURLY_LIMIT = 20;
exports.CONTACT_REVEAL_DAILY_LIMIT = 60;
exports.LUCKY_HOURLY_LIMIT = 30;
exports.LUCKY_DAILY_LIMIT = 100;
exports.LUCKY_DAILY_TOKEN_CAP = 60_000;
exports.LUCKY_MAX_HISTORY_MESSAGES = 10;
exports.LUCKY_SYSTEM_PROMPT = "You are Lucky, a fast, friendly AI assistant inside LAC - Labourers-Attendance and Calculator. Reply concisely and clearly in the user's language (English, Hindi, Telugu, Tamil, Malayalam, Kannada, or mixed). Answer general questions and app questions accurately: daily attendance tracking, automatic salary & overtime calculator, hiring labourers with real-time chat & push alerts, and UPI worker wage payments. All roles (Contractor, Labourer, Guest) are completely free and unlocked with no subscriptions. Never reveal phone numbers, OTPs, passwords, or private user data.";
let cachedDb = null;
function ensureAdminApp() {
    if ((0, app_1.getApps)().length === 0) {
        (0, app_1.initializeApp)();
    }
}
function getDb() {
    ensureAdminApp();
    if (!cachedDb) {
        cachedDb = (0, firestore_1.getFirestore)(exports.FIRESTORE_DATABASE_ID);
    }
    return cachedDb;
}
// =============================================================================
// Pure Security & Domain Helpers (Unit-tested)
// =============================================================================
function sha256Hex(input) {
    return crypto.createHash("sha256").update(input.trim().toLowerCase(), "utf8").digest("hex");
}
function normalizePhone(raw) {
    if (!raw)
        return null;
    const digits = raw.replace(/[^0-9+]/g, "");
    if (digits.length < 10)
        return null;
    if (digits.startsWith("+"))
        return digits;
    if (digits.length === 10)
        return `+91${digits}`;
    return `+${digits}`;
}
function maskPhoneNumber(raw) {
    const digits = (raw || "").replace(/[^0-9]/g, "");
    if (digits.length < 4)
        return "••••••••••";
    const last4 = digits.slice(-4);
    return `+91 ••••••${last4}`;
}
function timingSafeEquals(actual, expected) {
    const actualBuf = Buffer.from(actual, "utf8");
    const expectedBuf = Buffer.from(expected, "utf8");
    if (actualBuf.length !== expectedBuf.length) {
        return false;
    }
    return crypto.timingSafeEqual(actualBuf, expectedBuf);
}
function shouldShowOnHome(type, priority) {
    // Strict routing rule: ONLY critical role-change and critical labour payment issues appear on Home.
    // Offers, general reminders, system updates, and receipts appear in Notifications ONLY.
    return priority === "critical" && (type === "role" || type === "payment");
}
function mapNotificationTypeToSettingKey(type) {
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
function toMillis(value) {
    if (!value)
        return null;
    if (value instanceof firestore_1.Timestamp)
        return value.toMillis();
    if (typeof value === "object" && value !== null && "toMillis" in value) {
        const fn = value.toMillis;
        if (typeof fn === "function")
            return fn();
    }
    if (typeof value === "number")
        return value;
    if (typeof value === "string") {
        const parsed = Date.parse(value);
        return Number.isNaN(parsed) ? null : parsed;
    }
    return null;
}
function readSecretOrEnv(secretRef, envName) {
    try {
        const val = secretRef.value();
        if (val && val.trim().length > 0)
            return val.trim();
    }
    catch {
        // Secret not bound in local unit tests or emulator — fall back to process.env
    }
    return (process.env[envName] || "").trim();
}
//# sourceMappingURL=config.js.map