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
exports.resolvePhonePePlan = resolvePhonePePlan;
exports.resolvePhonePeEndpoints = resolvePhonePeEndpoints;
exports.buildPhonePeMerchantOrderId = buildPhonePeMerchantOrderId;
exports.buildPhonePePayRequestBody = buildPhonePePayRequestBody;
exports.verifyPhonePeWebhookAuth = verifyPhonePeWebhookAuth;
exports.parsePhonePeWebhookPayload = parsePhonePeWebhookPayload;
exports.evaluatePhonePeOrderStatusResponse = evaluatePhonePeOrderStatusResponse;
exports.normalizeRedeemCodeInput = normalizeRedeemCodeInput;
exports.evaluateRedeemCodeDocument = evaluateRedeemCodeDocument;
exports.shouldSend3DayExpiryReminder = shouldSend3DayExpiryReminder;
exports.buildSubscriptionMap = buildSubscriptionMap;
const crypto = __importStar(require("node:crypto"));
const config_1 = require("../config");
/**
 * Resolves a validated subscription plan (`monthly` = ₹49 / 30 days, `yearly` = ₹499 / 365 days).
 */
function resolvePhonePePlan(rawPlanId) {
    const clean = String(rawPlanId || "").trim().toLowerCase();
    if (clean === "yearly")
        return config_1.SUBSCRIPTION_PLANS.yearly;
    return config_1.SUBSCRIPTION_PLANS.monthly;
}
/**
 * Official PhonePe PG v2 Standard Checkout endpoints (Sandbox vs Production).
 */
function resolvePhonePeEndpoints(rawEnv) {
    const env = String(rawEnv || process.env.PHONEPE_ENV || "SANDBOX")
        .trim()
        .toUpperCase() === "PRODUCTION"
        ? "PRODUCTION"
        : "SANDBOX";
    if (env === "PRODUCTION") {
        return {
            environment: "PRODUCTION",
            oauthTokenUrl: "https://api.phonepe.com/apis/identity-manager/v1/oauth/token",
            createPayOrderUrl: "https://api.phonepe.com/apis/pg/checkout/v2/pay",
            orderStatusUrl: (merchantOrderId) => `https://api.phonepe.com/apis/pg/checkout/v2/order/${encodeURIComponent(merchantOrderId)}/status?details=false`,
        };
    }
    return {
        environment: "SANDBOX",
        oauthTokenUrl: "https://api-preprod.phonepe.com/apis/pg-sandbox/v1/oauth/token",
        createPayOrderUrl: "https://api-preprod.phonepe.com/apis/pg-sandbox/checkout/v2/pay",
        orderStatusUrl: (merchantOrderId) => `https://api-preprod.phonepe.com/apis/pg-sandbox/checkout/v2/order/${encodeURIComponent(merchantOrderId)}/status?details=false`,
    };
}
/**
 * Generates a PhonePe-compliant unique `merchantOrderId` (alphanumeric + `_`, <= 63 chars).
 */
function buildPhonePeMerchantOrderId(uid, nowMs = Date.now()) {
    const cleanUid = uid.replace(/[^a-zA-Z0-9]/g, "").slice(0, 10) || "user";
    const rand = crypto.randomBytes(4).toString("hex");
    return `TAV_PP_${cleanUid}_${nowMs}_${rand}`.slice(0, 63);
}
/**
 * Builds the official PhonePe PG v2 `/checkout/v2/pay` request body.
 * Enforces UPI INTENT + COLLECT ONLY via `paymentModeConfig` V2 so QR, Card,
 * NetBanking, and Wallet are completely disabled at the PhonePe gateway level.
 */
function buildPhonePePayRequestBody(params) {
    return {
        merchantOrderId: params.merchantOrderId,
        amount: params.plan.amountPaise,
        expireAfter: config_1.PHONEPE_ORDER_EXPIRY_SECONDS,
        disablePaymentRetry: false,
        metaInfo: {
            udf1: params.uid,
            udf2: params.plan.planId,
            udf3: `${params.plan.durationDays}d`,
        },
        paymentFlow: {
            type: "PG_CHECKOUT",
            message: `TAVORYA ${params.plan.title} (₹${params.plan.amountInr})`,
            merchantUrls: {
                redirectUrl: params.redirectUrl,
            },
            paymentModeConfig: {
                version: "V2",
                enabledPaymentModes: [
                    {
                        type: "UPI",
                        flows: ["INTENT", "COLLECT"],
                    },
                ],
            },
        },
    };
}
/**
 * Verifies PhonePe PG v2 Webhook `Authorization` header per official PhonePe docs:
 *   Authorization == SHA256(username + ":" + password)  (hex, constant-time compare).
 */
function verifyPhonePeWebhookAuth(params) {
    const header = String(params.authorizationHeader || "").trim().toLowerCase();
    const user = String(params.username || "").trim();
    const pass = String(params.password || "").trim();
    if (!header || !user || !pass)
        return false;
    const expectedHex = crypto
        .createHash("sha256")
        .update(`${user}:${pass}`, "utf8")
        .digest("hex")
        .toLowerCase();
    const normalizedHeader = header.startsWith("sha256 ") ? header.slice(7).trim() : header;
    return (0, config_1.timingSafeEquals)(normalizedHeader, expectedHex);
}
/**
 * Parses a PhonePe PG v2 webhook payload (`checkout.order.completed` / `checkout.order.failed`).
 * Deduplicates strictly by `merchantOrderId + state`.
 */
function parsePhonePeWebhookPayload(body) {
    if (!body || typeof body !== "object") {
        return {
            valid: false,
            eventType: "",
            merchantOrderId: "",
            phonepeOrderId: "",
            state: "UNKNOWN",
            amountPaise: 0,
            dedupeKey: "",
            reason: "invalid_payload",
        };
    }
    const root = body;
    const eventType = String(root.event || root.type || "").trim();
    const payload = (root.payload && typeof root.payload === "object" ? root.payload : root);
    const merchantOrderId = String(payload.merchantOrderId || payload.originalMerchantOrderId || "").trim();
    const phonepeOrderId = String(payload.orderId || "").trim();
    const rawState = String(payload.state || "").trim().toUpperCase();
    const amountPaise = Number(payload.amount ?? 0) || 0;
    let state = "UNKNOWN";
    if (rawState === "COMPLETED")
        state = "COMPLETED";
    else if (rawState === "FAILED")
        state = "FAILED";
    else if (rawState === "PENDING")
        state = "PENDING";
    if (!merchantOrderId) {
        return {
            valid: false,
            eventType,
            merchantOrderId: "",
            phonepeOrderId,
            state,
            amountPaise,
            dedupeKey: "",
            reason: "missing_merchant_order_id",
        };
    }
    return {
        valid: true,
        eventType,
        merchantOrderId,
        phonepeOrderId,
        state,
        amountPaise,
        dedupeKey: `phonepe_${merchantOrderId}_${state}`,
    };
}
/**
 * Validates that a PhonePe Order Status API response proves exact plan-amount payment completion.
 */
function evaluatePhonePeOrderStatusResponse(statusBody, expectedAmountPaise) {
    if (!statusBody || typeof statusBody !== "object") {
        return {
            state: "PENDING",
            isPaid: false,
            amountPaise: 0,
            phonepeOrderId: "",
            transactionId: "",
            paymentMode: "",
            reason: "invalid_status_body",
        };
    }
    const obj = statusBody;
    const rawState = String(obj.state || "").trim().toUpperCase();
    const amountPaise = Number(obj.amount ?? 0) || 0;
    const phonepeOrderId = String(obj.orderId || "").trim();
    const details = Array.isArray(obj.paymentDetails) ? obj.paymentDetails : [];
    const firstDetail = details.length > 0 && details[0] && typeof details[0] === "object"
        ? details[0]
        : {};
    const transactionId = String(firstDetail.transactionId || "").trim();
    const paymentMode = String(firstDetail.paymentMode || "UPI").trim();
    const errorCode = String(obj.errorCode || firstDetail.errorCode || "").trim().toUpperCase();
    if (rawState === "COMPLETED") {
        if (amountPaise > 0 && amountPaise !== expectedAmountPaise) {
            return {
                state: "FAILED",
                isPaid: false,
                amountPaise,
                phonepeOrderId,
                transactionId,
                paymentMode,
                reason: `amount_mismatch_${amountPaise}_vs_${expectedAmountPaise}`,
            };
        }
        return {
            state: "COMPLETED",
            isPaid: true,
            amountPaise: amountPaise || expectedAmountPaise,
            phonepeOrderId,
            transactionId,
            paymentMode,
        };
    }
    if (rawState === "FAILED") {
        const isCancelled = errorCode.includes("CANCEL") ||
            errorCode === "USER_CANCELLED" ||
            errorCode === "PAYMENT_CANCELLED";
        return {
            state: isCancelled ? "CANCELLED" : "FAILED",
            isPaid: false,
            amountPaise,
            phonepeOrderId,
            transactionId,
            paymentMode,
            reason: errorCode || "payment_failed",
        };
    }
    return {
        state: "PENDING",
        isPaid: false,
        amountPaise,
        phonepeOrderId,
        transactionId,
        paymentMode,
    };
}
/**
 * Normalizes a user-entered redeem code: trims, removes all extra spaces, uppercases.
 */
function normalizeRedeemCodeInput(rawCode) {
    return String(rawCode || "").replace(/\s+/g, "").trim().toUpperCase();
}
/**
 * Pure validator for `redeemCodes/{CODE}` Firestore documents inside ONE atomic transaction.
 * Enforces:
 * - First 100 users only (`usedCount < maxUses`)
 * - Auto-expires (`shouldAutoExpire = true`) when the 100th user claims it
 * - Single use per user (`alreadyClaimedByUser`)
 * - 1 month (30 days) unlock duration
 */
function evaluateRedeemCodeDocument(params) {
    if (!params.exists || !params.data) {
        return {
            allowed: false,
            errorCode: "invalid-argument",
            message: config_1.REDEEM_MSG_INVALID,
        };
    }
    const data = params.data;
    const usedCount = Math.max(0, Math.floor(Number(data.usedCount ?? 0) || 0));
    const maxUses = Math.max(1, Math.floor(Number(data.maxUses ?? config_1.REDEEM_OFFER_MAX_USERS) || config_1.REDEEM_OFFER_MAX_USERS));
    if (params.alreadyClaimedByUser) {
        return {
            allowed: false,
            errorCode: "already-exists",
            message: config_1.REDEEM_MSG_ALREADY_USED,
        };
    }
    if (usedCount >= maxUses) {
        return {
            allowed: false,
            errorCode: "resource-exhausted",
            message: config_1.REDEEM_MSG_LIMIT_REACHED,
            maxUses,
        };
    }
    const expiresAtMs = (0, config_1.toMillis)(data.expiresAt);
    if (data.active !== true || (expiresAtMs !== null && params.nowMs >= expiresAtMs)) {
        return {
            allowed: false,
            errorCode: "failed-precondition",
            message: config_1.REDEEM_MSG_EXPIRED,
        };
    }
    const durationDays = Math.max(1, Math.floor(Number(data.durationDays ?? config_1.REDEEM_PLAN_DAYS) || config_1.REDEEM_PLAN_DAYS));
    const nextUsedCount = usedCount + 1;
    return {
        allowed: true,
        message: config_1.REDEEM_MSG_SUCCESS,
        durationDays,
        nextUsedCount,
        maxUses,
        shouldAutoExpire: nextUsedCount >= maxUses,
    };
}
/**
 * Pure helper (unit-tested): determines whether to send the 3-day pre-expiry reminder.
 * Sends at most ONCE per subscription expiry timestamp when `0 < remainingMs <= 3 days`.
 */
function shouldSend3DayExpiryReminder(params) {
    const { expiresAtMs, nowMs, lastReminderForExpiryMs } = params;
    if (typeof expiresAtMs !== "number" || !Number.isFinite(expiresAtMs))
        return false;
    const remainingMs = expiresAtMs - nowMs;
    if (remainingMs <= 0 || remainingMs > config_1.EXPIRY_REMINDER_DAYS * config_1.DAY_MS) {
        return false;
    }
    if (typeof lastReminderForExpiryMs === "number" &&
        Math.abs(lastReminderForExpiryMs - expiresAtMs) < 1000) {
        return false;
    }
    return true;
}
/**
 * Builds the canonical `users/{uid}.subscription` Firestore map stored server-side.
 */
function buildSubscriptionMap(params) {
    return {
        status: params.status,
        source: params.source,
        planId: params.planId,
        planTitle: params.planTitle,
        startedAtMs: params.startedAtMs,
        expiresAtMs: params.expiresAtMs,
    };
}
//# sourceMappingURL=phonepePolicy.js.map