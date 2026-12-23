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
exports.timingSafeEqualsSafe = void 0;
exports.getServerPlanCatalog = getServerPlanCatalog;
exports.resolvePlanForRole = resolvePlanForRole;
exports.resolvePlanByPlayProductId = resolvePlanByPlayProductId;
exports.evaluateRoleEntitlement = evaluateRoleEntitlement;
exports.hasActiveRoleAccess = hasActiveRoleAccess;
exports.computeExtendedExpiryMs = computeExtendedExpiryMs;
exports.computeTrialEndMs = computeTrialEndMs;
exports.verifyRazorpayWebhookSignature = verifyRazorpayWebhookSignature;
exports.verifyRazorpayPaymentSignature = verifyRazorpayPaymentSignature;
exports.toCanonicalBillingSource = toCanonicalBillingSource;
exports.computeMergedAccessExpiry = computeMergedAccessExpiry;
exports.validatePaymentAgainstOrder = validatePaymentAgainstOrder;
exports.shouldApplyPaymentStatusTransition = shouldApplyPaymentStatusTransition;
exports.isQrCodeExpired = isQrCodeExpired;
exports.verifyRevenueCatAuthHeader = verifyRevenueCatAuthHeader;
exports.normalizeRedeemCode = normalizeRedeemCode;
exports.hashRedeemCode = hashRedeemCode;
exports.getExpectedRedeemCodeHash = getExpectedRedeemCodeHash;
exports.verifyRedeemCodeHash = verifyRedeemCodeHash;
exports.getRedeemCampaignDefaults = getRedeemCampaignDefaults;
exports.evaluateRedeemRateLimit = evaluateRedeemRateLimit;
exports.recordFailedRedeemAttempt = recordFailedRedeemAttempt;
exports.isAdminUser = isAdminUser;
exports.mapRevenueCatEventToStatus = mapRevenueCatEventToStatus;
exports.buildInvoiceNumber = buildInvoiceNumber;
exports.computeGstBreakdown = computeGstBreakdown;
exports.normalizeUtrNumber = normalizeUtrNumber;
exports.isValidUtrNumber = isValidUtrNumber;
const crypto = __importStar(require("node:crypto"));
const config_1 = require("../config");
exports.timingSafeEqualsSafe = config_1.timingSafeEquals;
function getServerPlanCatalog(env = process.env) {
    const parsePaise = (key, fallback) => {
        const parsed = Number.parseInt(String(env[key] || ""), 10);
        return Number.isFinite(parsed) && parsed >= 100 ? parsed : fallback;
    };
    const payeeDisplayName = (env.PAYEE_DISPLAY_NAME || config_1.PAYEE_DISPLAY_NAME || "LAC company").trim();
    const contractorMonthlyPaise = parsePaise("CONTRACTOR_MONTHLY_PAISE", 9900);
    const contractorYearlyPaise = parsePaise("CONTRACTOR_YEARLY_PAISE", 99900);
    const labourMonthlyPaise = parsePaise("LABOUR_MONTHLY_PAISE", 4900);
    const labourYearlyPaise = parsePaise("LABOUR_YEARLY_PAISE", 49900);
    return {
        contractor_monthly: {
            planId: "contractor_monthly",
            role: "CONTRACTOR",
            billingCycle: "MONTHLY",
            amountPaise: contractorMonthlyPaise,
            amountInr: Math.round(contractorMonthlyPaise / 100),
            durationDays: 30,
            playProductId: "contractor_monthly",
            currency: "INR",
            payeeDisplayName,
        },
        contractor_yearly: {
            planId: "contractor_yearly",
            role: "CONTRACTOR",
            billingCycle: "YEARLY",
            amountPaise: contractorYearlyPaise,
            amountInr: Math.round(contractorYearlyPaise / 100),
            durationDays: 365,
            playProductId: "contractor_yearly",
            currency: "INR",
            payeeDisplayName,
        },
        labour_monthly: {
            planId: "labour_monthly",
            role: "LABOUR",
            billingCycle: "MONTHLY",
            amountPaise: labourMonthlyPaise,
            amountInr: Math.round(labourMonthlyPaise / 100),
            durationDays: 30,
            playProductId: "labour_monthly",
            currency: "INR",
            payeeDisplayName,
        },
        labour_yearly: {
            planId: "labour_yearly",
            role: "LABOUR",
            billingCycle: "YEARLY",
            amountPaise: labourYearlyPaise,
            amountInr: Math.round(labourYearlyPaise / 100),
            durationDays: 365,
            playProductId: "labour_yearly",
            currency: "INR",
            payeeDisplayName,
        },
    };
}
/**
 * Resolves a plan strictly from server config and enforces role isolation:
 * Contractor can ONLY buy Contractor plans; Labour can ONLY buy Labour plans.
 */
function resolvePlanForRole(userRole, planId, env = process.env) {
    const normalizedRole = userRole.trim().toUpperCase();
    if (normalizedRole !== "CONTRACTOR" && normalizedRole !== "LABOUR") {
        return { ok: false, errorCode: "INVALID_ROLE" };
    }
    const catalog = getServerPlanCatalog(env);
    const key = planId.trim().toLowerCase();
    const plan = catalog[key];
    if (!plan) {
        return { ok: false, errorCode: "INVALID_PLAN" };
    }
    if (plan.role !== normalizedRole) {
        return { ok: false, errorCode: "ROLE_MISMATCH" };
    }
    return { ok: true, plan };
}
function resolvePlanByPlayProductId(productId, env = process.env) {
    const raw = productId.trim().toLowerCase();
    // Support Play base-plan notation like "contractor_monthly:monthly-base" or direct IDs
    const baseId = raw.split(":")[0];
    const catalog = getServerPlanCatalog(env);
    if (baseId in catalog) {
        return catalog[baseId];
    }
    return null;
}
/**
 * Evaluates a user's entitlement for a specific role strictly against SERVER `nowMs`.
 * Client device clocks are never consulted or trusted.
 */
function evaluateRoleEntitlement(userData, role, nowMs = Date.now()) {
    const subsMap = userData?.subscriptions ?? {};
    const roleSub = subsMap[role] ?? {};
    const rawStatus = String(roleSub.status || "NONE").trim().toUpperCase();
    const startAtMs = (0, config_1.toMillis)(roleSub.startAt) ?? 0;
    const endAtMs = (0, config_1.toMillis)(roleSub.endAt) ??
        (0, config_1.toMillis)(role === "CONTRACTOR" ? userData?.contractorAccessUntil : userData?.labourAccessUntil) ??
        0;
    const gracePeriodUntilMs = (0, config_1.toMillis)(roleSub.gracePeriodUntil) ?? 0;
    const planId = String(roleSub.planId || "");
    const source = String(roleSub.source || "NONE").trim().toUpperCase() || "NONE";
    const autoRenewing = roleSub.autoRenewing === true;
    const willCancelAtEnd = roleSub.willCancelAtEnd === true || rawStatus === "CANCELLED_ACTIVE";
    const effectiveExpiryMs = rawStatus === "GRACE_PERIOD" || rawStatus === "BILLING_RETRY"
        ? Math.max(endAtMs, gracePeriodUntilMs)
        : endAtMs;
    if (rawStatus === "REFUNDED") {
        return {
            role,
            status: "REFUNDED",
            hasAccess: false,
            isTrial: false,
            planId,
            source,
            startAtMs,
            endAtMs: Math.min(endAtMs, nowMs),
            daysLeft: 0,
            autoRenewing: false,
            willCancelAtEnd: true,
            gracePeriodUntilMs: 0,
        };
    }
    if (effectiveExpiryMs <= 0) {
        return {
            role,
            status: "NONE",
            hasAccess: false,
            isTrial: false,
            planId,
            source,
            startAtMs: 0,
            endAtMs: 0,
            daysLeft: 0,
            autoRenewing: false,
            willCancelAtEnd: false,
            gracePeriodUntilMs: 0,
        };
    }
    if (effectiveExpiryMs <= nowMs) {
        return {
            role,
            status: "EXPIRED",
            hasAccess: false,
            isTrial: false,
            planId,
            source,
            startAtMs,
            endAtMs: effectiveExpiryMs,
            daysLeft: 0,
            autoRenewing: false,
            willCancelAtEnd: false,
            gracePeriodUntilMs: 0,
        };
    }
    const remainingMs = Math.max(0, effectiveExpiryMs - nowMs);
    const daysLeft = Math.max(1, Math.ceil(remainingMs / config_1.DAY_MS));
    const normalizedActiveStatus = rawStatus === "TRIAL" ||
        rawStatus === "ACTIVE" ||
        rawStatus === "GRACE_PERIOD" ||
        rawStatus === "BILLING_RETRY" ||
        rawStatus === "CANCELLED_ACTIVE"
        ? rawStatus
        : "ACTIVE";
    return {
        role,
        status: normalizedActiveStatus,
        hasAccess: true,
        isTrial: normalizedActiveStatus === "TRIAL",
        planId,
        source,
        startAtMs,
        endAtMs: effectiveExpiryMs,
        daysLeft,
        autoRenewing: normalizedActiveStatus === "ACTIVE" && autoRenewing,
        willCancelAtEnd,
        gracePeriodUntilMs,
    };
}
function hasActiveRoleAccess(userData, role, nowMs = Date.now()) {
    return evaluateRoleEntitlement(userData, role, nowMs).hasAccess;
}
function computeExtendedExpiryMs(currentEndAtMs, durationDays, nowMs = Date.now()) {
    const safeDays = Math.max(1, Math.floor(durationDays));
    const base = Math.max(nowMs, typeof currentEndAtMs === "number" && currentEndAtMs > nowMs ? currentEndAtMs : nowMs);
    return base + safeDays * config_1.DAY_MS;
}
function computeTrialEndMs(nowMs = Date.now(), days = config_1.DEFAULT_FREE_TRIAL_DAYS) {
    return nowMs + Math.max(1, days) * config_1.DAY_MS;
}
/**
 * Verifies Razorpay webhook HMAC-SHA256 signature using constant-time comparison.
 */
function verifyRazorpayWebhookSignature(rawBody, signatureHeader, webhookSecret) {
    const sig = (signatureHeader || "").trim();
    const secret = (webhookSecret || "").trim();
    if (!sig || !secret)
        return false;
    const expected = crypto.createHmac("sha256", secret).update(rawBody).digest("hex");
    return (0, config_1.timingSafeEquals)(sig.toLowerCase(), expected.toLowerCase());
}
/**
 * Verifies Razorpay Checkout payment callback signature:
 * HMAC-SHA256(orderId + "|" + paymentId, RAZORPAY_KEY_SECRET) using constant-time equality.
 */
function verifyRazorpayPaymentSignature(orderId, paymentId, signature, keySecret) {
    const oid = (orderId || "").trim();
    const pid = (paymentId || "").trim();
    const sig = (signature || "").trim();
    const secret = (keySecret || "").trim();
    if (!oid || !pid || !sig || !secret)
        return false;
    const payload = `${oid}|${pid}`;
    const expected = crypto.createHmac("sha256", secret).update(payload, "utf8").digest("hex");
    return (0, config_1.timingSafeEquals)(sig.toLowerCase(), expected.toLowerCase());
}
function toCanonicalBillingSource(raw) {
    switch ((raw || "").trim().toUpperCase()) {
        case "GOOGLE_PLAY":
        case "PLAY":
        case "PLAY_BILLING":
            return "play";
        case "RAZORPAY":
        case "RAZORPAY_UPI_QR":
            return "razorpay";
        case "REDEEM_CODE":
        case "REDEEM":
            return "redeem";
        case "FREE_TRIAL":
        case "TRIAL":
            return "trial";
        case "MANUAL_UTR":
            return "manual_utr";
        default:
            return "none";
    }
}
/**
 * Resolves effective access across multiple billing sources (play | razorpay | redeem | trial).
 * Rule: if several sources exist, effective access = the latest expiry.
 */
function computeMergedAccessExpiry(sourcesExpiryMs, nowMs = Date.now()) {
    let bestSource = "none";
    let latestExpiryMs = 0;
    const priorityOrder = ["play", "razorpay", "redeem", "manual_utr", "trial"];
    for (const src of priorityOrder) {
        const exp = Number(sourcesExpiryMs[src] || 0);
        if (Number.isFinite(exp) && exp > latestExpiryMs) {
            latestExpiryMs = exp;
            bestSource = src;
        }
    }
    return {
        bestSource,
        latestExpiryMs,
        hasAccess: latestExpiryMs > nowMs,
    };
}
/**
 * Validates Razorpay payment/webhook payload strictly against the server-stored order record.
 * Rejects tampered amounts, wrong currencies, or mismatched plans.
 */
function validatePaymentAgainstOrder(storedOrder, payload) {
    const expectedAmount = Number(storedOrder.amountPaise || 0);
    const actualAmount = Number(payload.amountPaise || 0);
    if (expectedAmount <= 0 || actualAmount <= 0 || actualAmount !== expectedAmount) {
        return { ok: false, reason: "AMOUNT_MISMATCH" };
    }
    const expectedCurrency = String(storedOrder.currency || "INR").trim().toUpperCase();
    const actualCurrency = String(payload.currency || "INR").trim().toUpperCase();
    if (actualCurrency !== expectedCurrency || actualCurrency !== "INR") {
        return { ok: false, reason: "CURRENCY_MISMATCH" };
    }
    const expectedPlan = String(storedOrder.planId || storedOrder.plan || "").trim().toLowerCase();
    const actualPlan = String(payload.planId || payload.plan || "").trim().toLowerCase();
    if (expectedPlan && actualPlan && actualPlan !== expectedPlan) {
        return { ok: false, reason: "PLAN_MISMATCH" };
    }
    return { ok: true };
}
/**
 * Guards against out-of-order Razorpay webhook events.
 * Once an order is PAID/CAPTURED, late FAILED/CREATED/EXPIRED events cannot downgrade it.
 * REFUNDED can always override PAID/CAPTURED.
 */
function shouldApplyPaymentStatusTransition(currentStatus, nextStatus) {
    const curr = (currentStatus || "").trim().toUpperCase();
    const next = (nextStatus || "").trim().toUpperCase();
    if (!next)
        return false;
    if (curr === next)
        return false;
    if (curr === "REFUNDED")
        return false;
    if (curr === "PAID" || curr === "CAPTURED") {
        return next === "REFUNDED";
    }
    return true;
}
function isQrCodeExpired(expiresAtMs, nowMs = Date.now()) {
    if (!expiresAtMs || !Number.isFinite(expiresAtMs) || expiresAtMs <= 0)
        return true;
    return nowMs >= expiresAtMs;
}
/**
 * Verifies RevenueCat webhook Authorization header using constant-time comparison.
 */
function verifyRevenueCatAuthHeader(authHeader, expectedToken) {
    const expected = (expectedToken || "").trim();
    if (!expected || !authHeader)
        return false;
    const raw = authHeader.trim();
    const token = raw.toLowerCase().startsWith("bearer ") ? raw.slice(7).trim() : raw;
    return (0, config_1.timingSafeEquals)(token, expected);
}
/**
 * Normalizes a redeem code (case-insensitive, ignores all spaces).
 */
function normalizeRedeemCode(raw) {
    if (!raw)
        return "";
    return raw.replace(/\s+/g, "").trim().toUpperCase();
}
/**
 * Computes SHA-256 hex digest of a normalized redeem code.
 * Plaintext redeem code is never stored inside the Android app.
 */
function hashRedeemCode(raw) {
    const normalized = normalizeRedeemCode(raw);
    return crypto.createHash("sha256").update(normalized, "utf8").digest("hex");
}
function getExpectedRedeemCodeHash(env = process.env) {
    const configured = (env.REDEEM_CODE_HASH || "").trim().toLowerCase();
    if (configured.length === 64) {
        return configured;
    }
    return config_1.DEFAULT_REDEEM_CODE_SHA256;
}
function verifyRedeemCodeHash(rawCode, env = process.env) {
    const normalized = normalizeRedeemCode(rawCode);
    if (!normalized || normalized.length < 4 || normalized.length > 40) {
        return false;
    }
    const actualHash = hashRedeemCode(normalized);
    const expectedHash = getExpectedRedeemCodeHash(env);
    return (0, config_1.timingSafeEquals)(actualHash, expectedHash);
}
function getRedeemCampaignDefaults(env = process.env) {
    const maxUses = Math.max(1, Number.parseInt(String(env.REDEEM_MAX_USES || config_1.DEFAULT_REDEEM_MAX_USES), 10) || config_1.DEFAULT_REDEEM_MAX_USES);
    const rewardDays = Math.max(1, Number.parseInt(String(env.REDEEM_REWARD_DAYS || config_1.DEFAULT_REDEEM_REWARD_DAYS), 10) || config_1.DEFAULT_REDEEM_REWARD_DAYS);
    return { maxUses, rewardDays };
}
function evaluateRedeemRateLimit(params) {
    const nowMs = params.nowMs ?? Date.now();
    const maxAttempts = params.maxFailedAttempts ?? config_1.REDEEM_MAX_FAILED_ATTEMPTS;
    const lockoutMs = params.lockoutMs ?? config_1.REDEEM_LOCKOUT_MS;
    const lockedUntil = params.lockedUntilMs ?? 0;
    if (lockedUntil > nowMs) {
        return {
            allowed: false,
            lockedUntilMs: lockedUntil,
            retryAfterSeconds: Math.max(1, Math.ceil((lockedUntil - nowMs) / 1000)),
            failedAttempts: params.failedAttempts ?? maxAttempts,
        };
    }
    const windowStart = params.windowStartMs ?? 0;
    const withinWindow = windowStart > 0 && nowMs - windowStart < lockoutMs;
    const failedAttempts = withinWindow ? Math.max(0, params.failedAttempts ?? 0) : 0;
    return {
        allowed: true,
        lockedUntilMs: 0,
        retryAfterSeconds: 0,
        failedAttempts,
    };
}
function recordFailedRedeemAttempt(params) {
    const nowMs = params.nowMs ?? Date.now();
    const maxAttempts = params.maxFailedAttempts ?? config_1.REDEEM_MAX_FAILED_ATTEMPTS;
    const lockoutMs = params.lockoutMs ?? config_1.REDEEM_LOCKOUT_MS;
    const prevWindowStart = params.windowStartMs ?? 0;
    const withinWindow = prevWindowStart > 0 && nowMs - prevWindowStart < lockoutMs;
    const nextFailedAttempts = (withinWindow ? Math.max(0, params.failedAttempts ?? 0) : 0) + 1;
    const nextWindowStartMs = withinWindow ? prevWindowStart : nowMs;
    const nextLockedUntilMs = nextFailedAttempts >= maxAttempts ? nowMs + lockoutMs : 0;
    return {
        nextFailedAttempts,
        nextWindowStartMs,
        nextLockedUntilMs,
    };
}
function isAdminUser(email, customClaims, env = process.env) {
    if (customClaims?.admin === true)
        return true;
    const cleanEmail = (email || "").trim().toLowerCase();
    if (!cleanEmail)
        return false;
    const envList = (env.ADMIN_EMAILS || "")
        .split(",")
        .map((e) => e.trim().toLowerCase())
        .filter(Boolean);
    const allowlist = envList.length > 0 ? envList : config_1.DEFAULT_ADMIN_EMAILS;
    return allowlist.includes(cleanEmail);
}
function mapRevenueCatEventToStatus(eventType) {
    switch (eventType.trim().toUpperCase()) {
        case "INITIAL_PURCHASE":
        case "RENEWAL":
        case "PRODUCT_CHANGE":
            return { status: "ACTIVE", isCharge: true, isRevoke: false };
        case "UNCANCELLATION":
            return { status: "ACTIVE", isCharge: false, isRevoke: false };
        case "CANCELLATION":
            return { status: "CANCELLED_ACTIVE", isCharge: false, isRevoke: false };
        case "BILLING_ISSUE":
            return { status: "GRACE_PERIOD", isCharge: false, isRevoke: false };
        case "EXPIRATION":
            return { status: "EXPIRED", isCharge: false, isRevoke: false };
        case "REFUND":
        case "REVOCATION":
            return { status: "REFUNDED", isCharge: false, isRevoke: true };
        default:
            return { status: "ACTIVE", isCharge: false, isRevoke: false };
    }
}
function buildInvoiceNumber(nowMs, uniqueSeed) {
    const date = new Date(nowMs);
    const year = date.getUTCFullYear();
    const month = String(date.getUTCMonth() + 1).padStart(2, "0");
    const suffix = (0, config_1.sha256Hex)(`${nowMs}:${uniqueSeed}`).slice(0, 6).toUpperCase();
    return `LAC-${year}${month}-${suffix}`;
}
function computeGstBreakdown(totalPaise, gstinPresent) {
    const safeTotal = Math.max(0, Math.round(totalPaise));
    if (!gstinPresent || safeTotal === 0) {
        return {
            totalPaise: safeTotal,
            taxablePaise: safeTotal,
            gstPaise: 0,
            gstRatePercent: 0,
        };
    }
    const gstRatePercent = 18;
    const taxablePaise = Math.round((safeTotal * 100) / (100 + gstRatePercent));
    const gstPaise = safeTotal - taxablePaise;
    return {
        totalPaise: safeTotal,
        taxablePaise,
        gstPaise,
        gstRatePercent,
    };
}
function normalizeUtrNumber(raw) {
    if (!raw)
        return "";
    return raw.replace(/[^a-zA-Z0-9]/g, "").trim().toUpperCase();
}
function isValidUtrNumber(raw) {
    const normalized = normalizeUtrNumber(raw);
    return normalized.length >= 8 && normalized.length <= 28;
}
//# sourceMappingURL=subscriptionPolicy.js.map