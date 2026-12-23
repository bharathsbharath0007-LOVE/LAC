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
exports.SUBSCRIPTION_PLANS = void 0;
exports.resolveSubscriptionPlan = resolveSubscriptionPlan;
exports.normalizeBillingMode = normalizeBillingMode;
exports.buildIdempotentReceipt = buildIdempotentReceipt;
exports.verifyRazorpayPaymentSignature = verifyRazorpayPaymentSignature;
exports.verifyRazorpaySubscriptionSignature = verifyRazorpaySubscriptionSignature;
exports.verifyRazorpayWebhookSignature = verifyRazorpayWebhookSignature;
exports.evaluateRazorpayWebhookEvent = evaluateRazorpayWebhookEvent;
exports.hashDeviceForTrialClaim = hashDeviceForTrialClaim;
exports.computeTrialReminderBucket = computeTrialReminderBucket;
exports.buildSubscriptionField = buildSubscriptionField;
const crypto = __importStar(require("node:crypto"));
const config_1 = require("../config");
exports.SUBSCRIPTION_PLANS = {
    monthly: {
        planId: "monthly",
        title: "Contractor Monthly",
        durationDays: 30,
        baseAmountInr: 49,
        gstAmountInr: Math.round(49 * config_1.GST_RATE), // ₹9 (18% GST)
        totalAmountInr: 49 + Math.round(49 * config_1.GST_RATE), // ₹58
        totalAmountPaise: (49 + Math.round(49 * config_1.GST_RATE)) * 100, // 5800 paise
        gstRatePercent: 18,
        playProductId: "tavorya_contractor_monthly",
    },
    yearly: {
        planId: "yearly",
        title: "Contractor Yearly",
        durationDays: 365,
        baseAmountInr: 499,
        gstAmountInr: Math.round(499 * config_1.GST_RATE), // ₹90 (18% GST)
        totalAmountInr: 499 + Math.round(499 * config_1.GST_RATE), // ₹589
        totalAmountPaise: (499 + Math.round(499 * config_1.GST_RATE)) * 100, // 58900 paise
        gstRatePercent: 18,
        playProductId: "tavorya_contractor_yearly",
    },
};
function resolveSubscriptionPlan(rawPlanId) {
    const key = String(rawPlanId || "monthly").trim().toLowerCase();
    if (key === "yearly" || key === "annual") {
        return exports.SUBSCRIPTION_PLANS.yearly;
    }
    return exports.SUBSCRIPTION_PLANS.monthly;
}
function normalizeBillingMode(raw) {
    return String(raw || "").trim().toLowerCase() === "auto_renew"
        ? "auto_renew"
        : "pay_once";
}
/**
 * Generates an idempotent Razorpay receipt ID (<= 40 chars) for a user+plan+mode+clientKey.
 */
function buildIdempotentReceipt(params) {
    const uidPart = params.uid.replace(/[^a-zA-Z0-9]/g, "").slice(0, 10) || "usr";
    const planPart = params.planId === "yearly" ? "yr" : "mo";
    const modePart = params.billingMode === "auto_renew" ? "ar" : "po";
    const keyHash = params.idempotencyKey
        ? (0, config_1.sha256Hex)(`${params.uid}:${params.planId}:${params.billingMode}:${params.idempotencyKey}`).slice(0, 14)
        : crypto.randomBytes(7).toString("hex");
    return `tav_${planPart}_${modePart}_${uidPart}_${keyHash}`.slice(0, 40);
}
/**
 * Verifies Razorpay Checkout one-time payment signature:
 * HMAC-SHA256(razorpay_order_id + "|" + razorpay_payment_id, key_secret) in lowercase hex.
 */
function verifyRazorpayPaymentSignature(params) {
    const { orderId, paymentId, signature, secret } = params;
    if (!orderId || !paymentId || !signature || !secret)
        return false;
    const expected = crypto
        .createHmac("sha256", secret)
        .update(`${orderId.trim()}|${paymentId.trim()}`, "utf8")
        .digest("hex");
    return (0, config_1.timingSafeEquals)(signature.trim().toLowerCase(), expected);
}
/**
 * Verifies Razorpay Subscription (UPI AutoPay / e-mandate) signature:
 * HMAC-SHA256(razorpay_payment_id + "|" + razorpay_subscription_id, key_secret) in lowercase hex.
 */
function verifyRazorpaySubscriptionSignature(params) {
    const { subscriptionId, paymentId, signature, secret } = params;
    if (!subscriptionId || !paymentId || !signature || !secret)
        return false;
    const expected = crypto
        .createHmac("sha256", secret)
        .update(`${paymentId.trim()}|${subscriptionId.trim()}`, "utf8")
        .digest("hex");
    return (0, config_1.timingSafeEquals)(signature.trim().toLowerCase(), expected);
}
/**
 * Verifies Razorpay webhook HMAC-SHA256 signature (`x-razorpay-signature`) over the exact raw request body.
 */
function verifyRazorpayWebhookSignature(params) {
    const { rawBody, signature, secret } = params;
    if (!rawBody || !signature || !secret)
        return false;
    const expected = crypto
        .createHmac("sha256", secret)
        .update(rawBody, "utf8")
        .digest("hex");
    return (0, config_1.timingSafeEquals)(signature.trim().toLowerCase(), expected);
}
/**
 * Pure Razorpay webhook event classifier (unit-tested).
 * Handles: payment.captured, payment.failed, refund.processed / payment.refunded,
 * subscription.charged, subscription.halted, subscription.cancelled.
 */
function evaluateRazorpayWebhookEvent(payload, headerEventId) {
    if (!payload || typeof payload !== "object") {
        return {
            valid: false,
            action: "IGNORE",
            eventId: "",
            eventType: "",
            orderId: "",
            subscriptionId: "",
            paymentId: "",
            amountPaise: 0,
            currency: "INR",
            uid: "",
            planId: "monthly",
            billingMode: "pay_once",
            planSource: "RAZORPAY_UPI",
            reason: "invalid_payload",
        };
    }
    const root = payload;
    const eventType = String(root.event || "").trim().toLowerCase();
    const payloadObj = (root.payload && typeof root.payload === "object" ? root.payload : {});
    const paymentWrap = (payloadObj.payment && typeof payloadObj.payment === "object"
        ? payloadObj.payment.entity
        : null);
    const subWrap = (payloadObj.subscription && typeof payloadObj.subscription === "object"
        ? payloadObj.subscription.entity
        : null);
    const refundWrap = (payloadObj.refund && typeof payloadObj.refund === "object"
        ? payloadObj.refund.entity
        : null);
    const payment = paymentWrap || {};
    const subscription = subWrap || {};
    const refund = refundWrap || {};
    const notes = ((payment.notes && typeof payment.notes === "object" ? payment.notes : null) ||
        (subscription.notes && typeof subscription.notes === "object" ? subscription.notes : null) ||
        (refund.notes && typeof refund.notes === "object" ? refund.notes : null) ||
        {});
    const orderId = String(payment.order_id || notes.orderId || "").trim();
    const subscriptionId = String(subscription.id || payment.subscription_id || notes.subscriptionId || "").trim();
    const paymentId = String(payment.id || refund.payment_id || "").trim();
    const amountPaise = Number(payment.amount ?? refund.amount ?? 0) || 0;
    const currency = String(payment.currency || refund.currency || "INR")
        .trim()
        .toUpperCase();
    const uid = String(notes.uid || notes.firebase_uid || "").trim();
    const plan = resolveSubscriptionPlan(notes.plan || notes.planId);
    const billingMode = normalizeBillingMode(notes.billingMode || (subscriptionId ? "auto_renew" : "pay_once"));
    const method = String(payment.method || "").trim().toLowerCase();
    const planSource = billingMode === "auto_renew"
        ? "RAZORPAY_AUTOPAY"
        : method === "upi"
            ? "RAZORPAY_UPI"
            : "RAZORPAY_CARD";
    const fallbackEventId = [
        eventType,
        paymentId || subscriptionId || orderId || "evt",
        String(root.created_at || ""),
    ]
        .filter(Boolean)
        .join("_");
    const eventId = String(headerEventId || root.id || fallbackEventId).trim();
    let action = "IGNORE";
    if (eventType === "payment.captured" || eventType === "subscription.charged") {
        action = "UNLOCK";
    }
    else if (eventType === "payment.failed") {
        action = "MARK_FAILED";
    }
    else if (eventType === "refund.processed" || eventType === "payment.refunded") {
        action = "REVOKE";
    }
    else if (eventType === "subscription.halted") {
        action = "MARK_HALTED";
    }
    else if (eventType === "subscription.cancelled") {
        action = "MARK_CANCELLED";
    }
    return {
        valid: Boolean(eventType),
        action,
        eventId,
        eventType,
        orderId,
        subscriptionId,
        paymentId,
        amountPaise,
        currency,
        uid,
        planId: plan.planId,
        billingMode,
        planSource,
    };
}
/**
 * Deterministic SHA-256 hash of a client device identifier so trial deduplication
 * checks BOTH phone number hash AND device hash in server-only `trials/{keyHash}`.
 */
function hashDeviceForTrialClaim(deviceId) {
    const cleaned = String(deviceId || "").trim();
    if (cleaned.length < 6)
        return null;
    return (0, config_1.sha256Hex)(`tavorya_trial_device_v1:${cleaned}`);
}
/**
 * Determines which trial-expiry reminder window applies (1 day before or 3 hours before).
 */
function computeTrialReminderBucket(expiresAtMs, nowMs = Date.now()) {
    if (typeof expiresAtMs !== "number" || !Number.isFinite(expiresAtMs))
        return null;
    const remainingMs = expiresAtMs - nowMs;
    if (remainingMs <= 0)
        return null;
    if (remainingMs <= 3 * config_1.HOUR_MS)
        return "3h";
    if (remainingMs <= config_1.DAY_MS)
        return "24h";
    return null;
}
/**
 * Builds the canonical `users/{uid}.subscription` object synced to Firestore so the Android app
 * updates immediately via its real-time `users/{uid}` snapshot listener.
 */
function buildSubscriptionField(params) {
    return {
        entitlement: "contractor_pro",
        status: params.status,
        source: params.source,
        planId: params.planId || (params.status === "trial" ? "trial_3d" : "monthly"),
        billingMode: params.billingMode || "pay_once",
        startedAtMs: params.startedAtMs ?? null,
        expiresAtMs: params.expiresAtMs,
    };
}
//# sourceMappingURL=razorpayPolicy.js.map