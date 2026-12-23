"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
exports.evaluateContractorAccess = evaluateContractorAccess;
exports.assertActiveContractorAccess = assertActiveContractorAccess;
exports.computeRenewalExpiryMs = computeRenewalExpiryMs;
exports.evaluateRedeemRateLimit = evaluateRedeemRateLimit;
const https_1 = require("firebase-functions/v2/https");
const config_1 = require("../config");
function normalizePlanSource(raw) {
    const upper = String(raw || "NONE").trim().toUpperCase();
    if (upper === "PHONEPE" || upper === "PHONEPE_UPI")
        return "PHONEPE";
    if (upper === "REDEEM_CODE")
        return "REDEEM_CODE";
    return "NONE";
}
function resolvePlanDisplay(planIdRaw, source) {
    const clean = String(planIdRaw || "").trim().toLowerCase();
    if (clean === "yearly") {
        return { planId: "yearly", planTitle: config_1.SUBSCRIPTION_PLANS.yearly.title };
    }
    if (clean === "monthly") {
        return { planId: "monthly", planTitle: config_1.SUBSCRIPTION_PLANS.monthly.title };
    }
    if (clean === "redeem_code" || source === "REDEEM_CODE") {
        return { planId: "redeem_code", planTitle: "Redeem Pass (1 Month)" };
    }
    return { planId: "", planTitle: "" };
}
/**
 * Pure server-time Contractor access evaluator (unit-tested).
 * NEVER trusts device/client timestamps — always compares against server `nowMs`.
 *
 * Contractor role is LOCKED by default and unlocks ONLY when an active paid PhonePe
 * subscription or valid redeem code has `nowMs < expiresAt`.
 */
function evaluateContractorAccess(userData, nowMs = Date.now()) {
    const subObj = userData.subscription && typeof userData.subscription === "object"
        ? userData.subscription
        : null;
    const subStatus = String(subObj?.status || "").trim().toLowerCase();
    const subExpiresAtMs = subObj ? (0, config_1.toMillis)(subObj.expiresAt ?? subObj.expiresAtMs) : null;
    const contractorExpiresAtMs = (0, config_1.toMillis)(userData.contractor_expires_at);
    const planSource = normalizePlanSource(subObj?.source ?? userData.plan_source);
    const candidates = [
        subStatus === "expired" || subStatus === "cancelled" ? null : subExpiresAtMs,
        contractorExpiresAtMs,
    ].filter((v) => typeof v === "number" && Number.isFinite(v) && v > 0);
    const expiresAtMs = candidates.length > 0 ? Math.max(...candidates) : null;
    const rawRemainingMs = subStatus === "expired" && (contractorExpiresAtMs == null || contractorExpiresAtMs <= nowMs)
        ? 0
        : expiresAtMs !== null
            ? Math.max(0, expiresAtMs - nowMs)
            : 0;
    // Strictly lock if source is NONE or timestamp has passed.
    const isActive = rawRemainingMs > 0 && planSource !== "NONE";
    const remainingMs = isActive ? rawRemainingMs : 0;
    const daysLeft = isActive ? Math.ceil(remainingMs / config_1.DAY_MS) : 0;
    const reminder3DaysActive = isActive && remainingMs <= config_1.EXPIRY_REMINDER_DAYS * config_1.DAY_MS;
    const { planId, planTitle } = resolvePlanDisplay(subObj?.planId, planSource);
    return {
        isActive,
        planId: isActive ? planId : "",
        planTitle: isActive ? planTitle : "",
        expiresAtMs,
        remainingMs,
        daysLeft,
        reminder3DaysActive,
        planSource: isActive ? planSource : "NONE",
        serverNowMs: nowMs,
    };
}
/**
 * Server-side guard for every Contractor API (including worker phone reveal).
 * Rejects non-Contractors and locked/expired Contractors using server time.
 */
function assertActiveContractorAccess(userData, nowMs = Date.now()) {
    const role = String(userData.role || "").trim().toUpperCase();
    if (role !== "CONTRACTOR") {
        throw new https_1.HttpsError("permission-denied", "Switch to the Contractor role to use Contractor tools.");
    }
    const evaluation = evaluateContractorAccess(userData, nowMs);
    if (!evaluation.isActive) {
        throw new https_1.HttpsError("permission-denied", "Your Contractor subscription is locked or expired. Subscribe with PhonePe or apply a redeem code to unlock.");
    }
    return evaluation;
}
/**
 * Computes new expiry when unlocking, renewing, or upgrading (e.g., Monthly -> Yearly):
 * Extends from `max(currentExpiryMs, nowMs)` so remaining active days are NEVER lost.
 */
function computeRenewalExpiryMs(currentExpiryMs, nowMs = Date.now(), durationDays = config_1.SUBSCRIPTION_PLANS.monthly.durationDays) {
    const safeDays = Math.max(1, Math.floor(durationDays));
    const baseMs = typeof currentExpiryMs === "number" &&
        Number.isFinite(currentExpiryMs) &&
        currentExpiryMs > nowMs
        ? currentExpiryMs
        : nowMs;
    return baseMs + safeDays * config_1.DAY_MS;
}
/**
 * Enforces 5 redeem attempts per hour per user to block brute-force guessing.
 */
function evaluateRedeemRateLimit(params) {
    const nowMs = params.nowMs ?? Date.now();
    const limit = params.hourlyLimit ?? config_1.REDEEM_CODE_HOURLY_LIMIT;
    const inWindow = typeof params.windowStartMs === "number" &&
        nowMs - params.windowStartMs < config_1.HOUR_MS;
    const windowStartMs = inWindow ? params.windowStartMs : nowMs;
    const currentAttempts = inWindow ? Math.max(0, params.attempts ?? 0) : 0;
    if (currentAttempts >= limit) {
        const retryAfterSeconds = Math.max(1, Math.ceil((windowStartMs + config_1.HOUR_MS - nowMs) / 1000));
        return {
            allowed: false,
            attemptsInWindow: currentAttempts,
            windowStartMs,
            remainingAttempts: 0,
            retryAfterSeconds,
        };
    }
    const nextAttempts = currentAttempts + 1;
    return {
        allowed: true,
        attemptsInWindow: nextAttempts,
        windowStartMs,
        remainingAttempts: Math.max(0, limit - nextAttempts),
        retryAfterSeconds: 0,
    };
}
//# sourceMappingURL=accessPolicy.js.map