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
exports.api = exports.claimManagedLabourProfile = exports.reconcilePendingOrders = exports.verifyRazorpayPayment = exports.createRazorpayOrder = void 0;
const crypto = __importStar(require("node:crypto"));
const auth_1 = require("firebase-admin/auth");
const firestore_1 = require("firebase-admin/firestore");
const logger = __importStar(require("firebase-functions/logger"));
const https_1 = require("firebase-functions/v2/https");
const config_1 = require("../config");
const accessPolicy_1 = require("../contractor/accessPolicy");
const razorpayPolicy_1 = require("./razorpayPolicy");
const revenueCatClient_1 = require("./revenueCatClient");
function safeSecret(secret) {
    try {
        return (secret.value() || "").trim();
    }
    catch {
        return "";
    }
}
function razorpayAuthHeader(keyId, keySecret) {
    return "Basic " + Buffer.from(`${keyId}:${keySecret}`, "utf8").toString("base64");
}
/**
 * Shared server-side helper to grant or extend `contractor_pro` in BOTH RevenueCat AND Firestore
 * without ever shortening an existing longer expiry.
 */
async function applyContractorEntitlementUnlock(params) {
    const db = (0, config_1.getDb)();
    const userRef = db.collection("users").doc(params.uid);
    const userSnap = await userRef.get();
    const userData = userSnap.data() ?? {};
    const currentEval = (0, accessPolicy_1.evaluateContractorAccess)(userData, params.nowMs);
    const nextExpiryMs = params.status === "trial"
        ? Math.max(currentEval.expiresAtMs ?? 0, (0, accessPolicy_1.computeTrialExpiryMs)(params.nowMs))
        : (0, accessPolicy_1.computeRenewalExpiryMs)(currentEval.expiresAtMs, params.nowMs, params.durationDays);
    const rcResult = await (0, revenueCatClient_1.grantRevenueCatPromotional)({
        uid: params.uid,
        apiKey: params.revenueCatApiKey,
        endTimeMs: nextExpiryMs,
        duration: params.status === "trial" ? "three_day" : undefined,
    });
    const finalExpiryMs = rcResult.expiresAtMs && rcResult.expiresAtMs > nextExpiryMs
        ? rcResult.expiresAtMs
        : nextExpiryMs;
    await userRef.set({
        contractor_expires_at: firestore_1.Timestamp.fromMillis(finalExpiryMs),
        plan_source: params.source,
        subscription_started_at: firestore_1.Timestamp.fromMillis(params.nowMs),
        subscription: {
            ...(0, razorpayPolicy_1.buildSubscriptionField)({
                status: params.status,
                source: params.source,
                expiresAtMs: finalExpiryMs,
                startedAtMs: params.nowMs,
                planId: params.planId,
                billingMode: params.billingMode,
            }),
            expiresAt: firestore_1.Timestamp.fromMillis(finalExpiryMs),
            startedAt: firestore_1.Timestamp.fromMillis(params.nowMs),
            updatedAt: firestore_1.FieldValue.serverTimestamp(),
        },
        updatedAt: firestore_1.FieldValue.serverTimestamp(),
    }, { merge: true });
    return {
        startedAtMs: params.nowMs,
        expiresAtMs: finalExpiryMs,
        revenueCatSynced: rcResult.synced,
    };
}
/**
 * Shared Razorpay Order / Subscription creation logic used by both callable & `/api/razorpay/order`.
 */
async function createRazorpayCheckoutOrderCore(params) {
    const db = (0, config_1.getDb)();
    const nowMs = Date.now();
    const plan = (0, razorpayPolicy_1.resolveSubscriptionPlan)(params.planId);
    const billingMode = (0, razorpayPolicy_1.normalizeBillingMode)(params.billingMode);
    const receipt = (0, razorpayPolicy_1.buildIdempotentReceipt)({
        uid: params.uid,
        planId: plan.planId,
        billingMode,
        idempotencyKey: params.idempotencyKey,
    });
    // Check if an order for the same idempotency receipt already exists and is still pending
    if (params.idempotencyKey) {
        const existing = await db
            .collection("orders")
            .where("uid", "==", params.uid)
            .where("receipt", "==", receipt)
            .limit(1)
            .get();
        if (!existing.empty) {
            const doc = existing.docs[0];
            const data = doc.data();
            if (data.status === "PENDING" || data.status === "CREATED") {
                return {
                    orderId: doc.id,
                    razorpayOrderId: data.razorpayOrderId || "",
                    razorpaySubscriptionId: data.razorpaySubscriptionId || "",
                    razorpayKeyId: safeSecret(config_1.RAZORPAY_KEY_ID),
                    amountPaise: data.amountPaise,
                    baseAmountInr: data.baseAmountInr,
                    gstAmountInr: data.gstAmountInr,
                    totalAmountInr: data.totalAmountInr,
                    currency: "INR",
                    planId: data.planId,
                    planTitle: data.planTitle,
                    billingMode: data.billingMode,
                    receipt,
                    gatewayConfigured: Boolean(data.gatewayConfigured),
                    serverNowMs: nowMs,
                };
            }
        }
    }
    const keyId = safeSecret(config_1.RAZORPAY_KEY_ID);
    const keySecret = safeSecret(config_1.RAZORPAY_KEY_SECRET);
    let razorpayOrderId = "";
    let razorpaySubscriptionId = "";
    let gatewayConfigured = false;
    let gatewayNotice = "Complete payment using Google Play in-app UPI or configure Razorpay keys in server secrets for Razorpay Checkout.";
    if (keyId && keySecret) {
        try {
            const res = await fetch(`${config_1.RAZORPAY_API_BASE}/orders`, {
                method: "POST",
                headers: {
                    Authorization: razorpayAuthHeader(keyId, keySecret),
                    "Content-Type": "application/json",
                },
                body: JSON.stringify({
                    amount: plan.totalAmountPaise,
                    currency: "INR",
                    receipt,
                    notes: {
                        uid: params.uid,
                        plan: plan.planId,
                        billingMode,
                        entitlement: config_1.REVENUECAT_ENTITLEMENT_ID,
                    },
                }),
            });
            if (res.ok) {
                const json = (await res.json());
                razorpayOrderId = String(json.id || "").trim();
                gatewayConfigured = Boolean(razorpayOrderId);
                gatewayNotice =
                    "Razorpay secure checkout ready. Your Contractor Pro plan unlocks automatically once payment is confirmed.";
            }
            else {
                logger.warn("Razorpay /orders returned non-2xx", { status: res.status, uid: params.uid });
            }
        }
        catch (err) {
            logger.error("Razorpay order creation failed", {
                uid: params.uid,
                message: err instanceof Error ? err.message : String(err),
            });
        }
    }
    const docId = razorpayOrderId || `ord_${nowMs}_${crypto.randomBytes(4).toString("hex")}`;
    await db.collection("orders").doc(docId).set({
        orderId: docId,
        razorpayOrderId: razorpayOrderId || null,
        razorpaySubscriptionId: razorpaySubscriptionId || null,
        uid: params.uid,
        email: params.email || "",
        planId: plan.planId,
        planTitle: plan.title,
        durationDays: plan.durationDays,
        billingMode,
        baseAmountInr: plan.baseAmountInr,
        gstAmountInr: plan.gstAmountInr,
        gstRatePercent: plan.gstRatePercent,
        totalAmountInr: plan.totalAmountInr,
        amountPaise: plan.totalAmountPaise,
        currency: "INR",
        receipt,
        status: "PENDING",
        provider: gatewayConfigured ? "RAZORPAY" : "GOOGLE_PLAY_RECOMMENDED",
        gatewayConfigured,
        createdAt: firestore_1.Timestamp.fromMillis(nowMs),
        updatedAt: firestore_1.FieldValue.serverTimestamp(),
    });
    return {
        orderId: docId,
        razorpayOrderId,
        razorpaySubscriptionId,
        razorpayKeyId: gatewayConfigured ? keyId : "",
        amountPaise: plan.totalAmountPaise,
        baseAmountInr: plan.baseAmountInr,
        gstAmountInr: plan.gstAmountInr,
        totalAmountInr: plan.totalAmountInr,
        gstRatePercent: plan.gstRatePercent,
        currency: "INR",
        planId: plan.planId,
        planTitle: plan.title,
        durationDays: plan.durationDays,
        billingMode,
        receipt,
        gatewayConfigured,
        gatewayNotice,
        serverNowMs: nowMs,
    };
}
/**
 * Verifies a Razorpay Checkout payment signature on the server, marks `orders/{orderId}` PAID
 * idempotently, and unlocks/extends `contractor_pro` in RevenueCat + Firestore.
 */
async function verifyRazorpayPaymentCore(params) {
    const keySecret = safeSecret(config_1.RAZORPAY_KEY_SECRET);
    if (!keySecret) {
        throw new https_1.HttpsError("failed-precondition", "Payment verification is temporarily unavailable. Please try again shortly.");
    }
    const sigValid = params.subscriptionId
        ? (0, razorpayPolicy_1.verifyRazorpaySubscriptionSignature)({
            subscriptionId: params.subscriptionId,
            paymentId: params.paymentId,
            signature: params.signature,
            secret: keySecret,
        })
        : (0, razorpayPolicy_1.verifyRazorpayPaymentSignature)({
            orderId: params.orderId,
            paymentId: params.paymentId,
            signature: params.signature,
            secret: keySecret,
        });
    if (!sigValid) {
        throw new https_1.HttpsError("permission-denied", "Payment verification failed. No amount was unlocked.");
    }
    const db = (0, config_1.getDb)();
    const nowMs = Date.now();
    const orderRef = db.collection("orders").doc(params.orderId);
    const orderSnap = await orderRef.get();
    if (!orderSnap.exists) {
        throw new https_1.HttpsError("failed-precondition", "We could not match this order. Please tap Retry or contact support.");
    }
    const orderData = orderSnap.data() ?? {};
    if (String(orderData.uid || "") !== params.uid) {
        throw new https_1.HttpsError("permission-denied", "Order does not belong to this account.");
    }
    if (orderData.status === "PAID") {
        return {
            verified: true,
            idempotentReplay: true,
            orderId: params.orderId,
            paymentId: params.paymentId,
            planTitle: String(orderData.planTitle || "Contractor Pro"),
            baseAmountInr: Number(orderData.baseAmountInr || 49),
            gstAmountInr: Number(orderData.gstAmountInr || 9),
            totalAmountInr: Number(orderData.totalAmountInr || 58),
            contractorExpiresAtMs: (0, config_1.toMillis)(orderData.unlockedUntil) || nowMs,
            serverNowMs: nowMs,
        };
    }
    const plan = (0, razorpayPolicy_1.resolveSubscriptionPlan)(orderData.planId);
    const billingMode = (0, razorpayPolicy_1.normalizeBillingMode)(orderData.billingMode);
    const unlock = await applyContractorEntitlementUnlock({
        uid: params.uid,
        durationDays: Number(orderData.durationDays) || plan.durationDays,
        source: billingMode === "auto_renew" ? "RAZORPAY_AUTOPAY" : "RAZORPAY_UPI",
        status: "active",
        planId: plan.planId,
        billingMode,
        nowMs,
        revenueCatApiKey: safeSecret(config_1.REVENUECAT_SECRET_API_KEY),
    });
    await orderRef.set({
        status: "PAID",
        razorpayPaymentId: params.paymentId,
        unlockedUntil: firestore_1.Timestamp.fromMillis(unlock.expiresAtMs),
        verifiedAt: firestore_1.Timestamp.fromMillis(nowMs),
        revenueCatSynced: unlock.revenueCatSynced,
        updatedAt: firestore_1.FieldValue.serverTimestamp(),
    }, { merge: true });
    return {
        verified: true,
        orderId: params.orderId,
        paymentId: params.paymentId,
        planTitle: plan.title,
        baseAmountInr: plan.baseAmountInr,
        gstAmountInr: plan.gstAmountInr,
        totalAmountInr: plan.totalAmountInr,
        contractorExpiresAtMs: unlock.expiresAtMs,
        serverNowMs: nowMs,
    };
}
/**
 * Reconciles pending orders for a user (or globally for cron) against Razorpay Payments API
 * so users who closed the app mid-payment get unlocked automatically on next open.
 */
async function reconcilePendingOrdersCore(targetUid) {
    const keyId = safeSecret(config_1.RAZORPAY_KEY_ID);
    const keySecret = safeSecret(config_1.RAZORPAY_KEY_SECRET);
    if (!keyId || !keySecret) {
        return { checked: 0, unlocked: 0, failed: 0 };
    }
    const db = (0, config_1.getDb)();
    const baseQuery = targetUid
        ? db.collection("orders").where("uid", "==", targetUid).where("status", "==", "PENDING").limit(10)
        : db.collection("orders").where("status", "==", "PENDING").limit(40);
    const snap = await baseQuery.get();
    let checked = 0;
    let unlocked = 0;
    let failed = 0;
    const nowMs = Date.now();
    const rcKey = safeSecret(config_1.REVENUECAT_SECRET_API_KEY);
    for (const doc of snap.docs) {
        const data = doc.data();
        const rzpOrderId = String(data.razorpayOrderId || "").trim();
        const uid = String(data.uid || "").trim();
        if (!rzpOrderId || !uid)
            continue;
        checked++;
        try {
            const res = await fetch(`${config_1.RAZORPAY_API_BASE}/orders/${encodeURIComponent(rzpOrderId)}/payments`, { headers: { Authorization: razorpayAuthHeader(keyId, keySecret) } });
            if (!res.ok)
                continue;
            const body = (await res.json());
            const items = Array.isArray(body.items) ? body.items : [];
            const captured = items.find((p) => p.status === "captured");
            if (captured) {
                const plan = (0, razorpayPolicy_1.resolveSubscriptionPlan)(data.planId);
                const billingMode = (0, razorpayPolicy_1.normalizeBillingMode)(data.billingMode);
                const unlock = await applyContractorEntitlementUnlock({
                    uid,
                    durationDays: Number(data.durationDays) || plan.durationDays,
                    source: billingMode === "auto_renew" ? "RAZORPAY_AUTOPAY" : "RAZORPAY_UPI",
                    status: "active",
                    planId: plan.planId,
                    billingMode,
                    nowMs,
                    revenueCatApiKey: rcKey,
                });
                await doc.ref.set({
                    status: "PAID",
                    razorpayPaymentId: captured.id || null,
                    unlockedUntil: firestore_1.Timestamp.fromMillis(unlock.expiresAtMs),
                    reconciledAt: firestore_1.Timestamp.fromMillis(nowMs),
                    updatedAt: firestore_1.FieldValue.serverTimestamp(),
                }, { merge: true });
                unlocked++;
            }
            else if (items.length > 0 && items.every((p) => p.status === "failed")) {
                await doc.ref.set({
                    status: "FAILED",
                    reconciledAt: firestore_1.Timestamp.fromMillis(nowMs),
                    updatedAt: firestore_1.FieldValue.serverTimestamp(),
                }, { merge: true });
                failed++;
            }
        }
        catch (err) {
            logger.warn("Order reconciliation error", {
                orderId: doc.id,
                message: err instanceof Error ? err.message : String(err),
            });
        }
    }
    return { checked, unlocked, failed };
}
/**
 * Lets a labourer who registers with the same phone number claim a contractor-created `laborProfiles` doc.
 */
async function claimManagedLabourProfileCore(uid, rawPhone) {
    const normalized = (0, config_1.normalizePhone)(rawPhone);
    if (!normalized) {
        throw new https_1.HttpsError("invalid-argument", "Enter a valid 10-digit mobile number.");
    }
    const phoneHash = (0, config_1.sha256Hex)(`labor_profile_phone_v1:${normalized}`);
    const db = (0, config_1.getDb)();
    const phoneIndexRef = db.collection("laborProfilePhones").doc(phoneHash);
    const phoneIndexSnap = await phoneIndexRef.get();
    if (!phoneIndexSnap.exists) {
        return { claimed: false };
    }
    const profileId = String(phoneIndexSnap.data()?.profileId || "").trim();
    if (!profileId) {
        return { claimed: false };
    }
    const profileRef = db.collection("laborProfiles").doc(profileId);
    let workerName = "";
    await db.runTransaction(async (tx) => {
        const profileSnap = await tx.get(profileRef);
        if (!profileSnap.exists)
            return;
        const pData = profileSnap.data() ?? {};
        const existingClaimer = String(pData.claimedByUid || "").trim();
        if (existingClaimer && existingClaimer !== uid) {
            throw new https_1.HttpsError("already-exists", "This worker profile has already been claimed.");
        }
        workerName = String(pData.name || "");
        tx.update(profileRef, {
            claimedByUid: uid,
            isManaged: false,
            badge: "Claimed by worker",
            claimedAt: firestore_1.FieldValue.serverTimestamp(),
            updatedAt: firestore_1.FieldValue.serverTimestamp(),
        });
        tx.update(phoneIndexRef, {
            claimedByUid: uid,
            updatedAt: firestore_1.FieldValue.serverTimestamp(),
        });
    });
    return { claimed: true, profileId, workerName };
}
// =============================================================================
// Callable Cloud Functions (used by Android app with automatic Firebase Auth + App Check)
// =============================================================================
exports.createRazorpayOrder = (0, https_1.onCall)({
    enforceAppCheck: true,
    region: "asia-south1",
    secrets: [config_1.RAZORPAY_KEY_ID, config_1.RAZORPAY_KEY_SECRET],
}, async (request) => {
    if (!request.auth) {
        throw new https_1.HttpsError("unauthenticated", "Please sign in first.");
    }
    (0, config_1.ensureAdminApp)();
    return createRazorpayCheckoutOrderCore({
        uid: request.auth.uid,
        email: String(request.auth.token.email || ""),
        planId: request.data?.planId,
        billingMode: request.data?.billingMode,
        idempotencyKey: typeof request.data?.idempotencyKey === "string"
            ? request.data.idempotencyKey.trim()
            : undefined,
    });
});
exports.verifyRazorpayPayment = (0, https_1.onCall)({
    enforceAppCheck: true,
    region: "asia-south1",
    secrets: [config_1.RAZORPAY_KEY_SECRET, config_1.REVENUECAT_SECRET_API_KEY],
}, async (request) => {
    if (!request.auth) {
        throw new https_1.HttpsError("unauthenticated", "Please sign in first.");
    }
    (0, config_1.ensureAdminApp)();
    const orderId = String(request.data?.orderId || "").trim();
    const paymentId = String(request.data?.paymentId || "").trim();
    const subscriptionId = String(request.data?.subscriptionId || "").trim();
    const signature = String(request.data?.signature || "").trim();
    if (!orderId || !paymentId || !signature) {
        throw new https_1.HttpsError("invalid-argument", "Missing payment verification details.");
    }
    return verifyRazorpayPaymentCore({
        uid: request.auth.uid,
        orderId,
        paymentId,
        subscriptionId: subscriptionId || undefined,
        signature,
    });
});
exports.reconcilePendingOrders = (0, https_1.onCall)({
    enforceAppCheck: true,
    region: "asia-south1",
    secrets: [config_1.RAZORPAY_KEY_ID, config_1.RAZORPAY_KEY_SECRET, config_1.REVENUECAT_SECRET_API_KEY],
}, async (request) => {
    if (!request.auth) {
        throw new https_1.HttpsError("unauthenticated", "Please sign in first.");
    }
    (0, config_1.ensureAdminApp)();
    return reconcilePendingOrdersCore(request.auth.uid);
});
exports.claimManagedLabourProfile = (0, https_1.onCall)({
    enforceAppCheck: true,
    region: "asia-south1",
}, async (request) => {
    if (!request.auth) {
        throw new https_1.HttpsError("unauthenticated", "Please sign in first.");
    }
    (0, config_1.ensureAdminApp)();
    const db = (0, config_1.getDb)();
    const userSnap = await db.collection("users").doc(request.auth.uid).get();
    const rawPhone = String(request.data?.phone || "") ||
        String(request.auth.token.phone_number || "") ||
        String(userSnap.data()?.mobileNumber || userSnap.data()?.phone || "");
    return claimManagedLabourProfileCore(request.auth.uid, rawPhone);
});
// =============================================================================
// Unified `/api/*` HTTP Cloud Function (Webhooks, Cron Jobs, & Authenticated REST Endpoints)
// All `/api/*` routes are registered BEFORE any fallback so no route ever returns raw HTML 404.
// =============================================================================
async function verifyBearerFirebaseToken(authHeader) {
    const raw = (authHeader || "").trim();
    if (!raw.toLowerCase().startsWith("bearer "))
        return null;
    const idToken = raw.slice(7).trim();
    if (!idToken)
        return null;
    try {
        (0, config_1.ensureAdminApp)();
        const decoded = await (0, auth_1.getAuth)().verifyIdToken(idToken);
        return {
            uid: decoded.uid,
            email: String(decoded.email || ""),
            phoneNumber: String(decoded.phone_number || ""),
        };
    }
    catch {
        return null;
    }
}
exports.api = (0, https_1.onRequest)({
    region: "asia-south1",
    cors: true,
    secrets: [
        config_1.RAZORPAY_KEY_ID,
        config_1.RAZORPAY_KEY_SECRET,
        config_1.RAZORPAY_WEBHOOK_SECRET,
        config_1.REVENUECAT_SECRET_API_KEY,
        config_1.REVENUECAT_WEBHOOK_SECRET,
        config_1.CRON_SECRET,
    ],
}, async (req, res) => {
    (0, config_1.ensureAdminApp)();
    const db = (0, config_1.getDb)();
    const path = (req.path || "/").replace(/\/+$/, "") || "/";
    const method = (req.method || "GET").toUpperCase();
    try {
        // 0. Health & public plan catalog
        if (method === "GET" && (path === "/api/health" || path === "/health")) {
            res.status(200).json({ ok: true, plans: Object.values(razorpayPolicy_1.SUBSCRIPTION_PLANS), serverNowMs: Date.now() });
            return;
        }
        // 1. POST /api/razorpay/webhook (HMAC-SHA256 verified, idempotent via processedEvents)
        if (method === "POST" && (path === "/api/razorpay/webhook" || path === "/razorpay/webhook")) {
            const secret = safeSecret(config_1.RAZORPAY_WEBHOOK_SECRET);
            const rawBody = req.rawBody ? req.rawBody.toString("utf8") : JSON.stringify(req.body || {});
            const sig = String(req.headers["x-razorpay-signature"] || "");
            if (!(0, razorpayPolicy_1.verifyRazorpayWebhookSignature)({ rawBody, signature: sig, secret })) {
                res.status(401).json({ error: "Invalid webhook signature" });
                return;
            }
            const evalEvt = (0, razorpayPolicy_1.evaluateRazorpayWebhookEvent)(req.body, String(req.headers["x-razorpay-event-id"] || ""));
            if (!evalEvt.valid || evalEvt.action === "IGNORE") {
                res.status(200).json({ ok: true, ignored: true, eventType: evalEvt.eventType });
                return;
            }
            const eventRef = db.collection("processedEvents").doc(`rzp_${(0, config_1.sha256Hex)(evalEvt.eventId)}`);
            const existingEvt = await eventRef.get();
            if (existingEvt.exists) {
                res.status(200).json({ ok: true, idempotentReplay: true });
                return;
            }
            const nowMs = Date.now();
            let uid = evalEvt.uid;
            let plan = (0, razorpayPolicy_1.resolveSubscriptionPlan)(evalEvt.planId);
            let billingMode = evalEvt.billingMode;
            const orderRef = evalEvt.orderId ? db.collection("orders").doc(evalEvt.orderId) : null;
            if (orderRef) {
                const orderSnap = await orderRef.get();
                if (orderSnap.exists) {
                    const od = orderSnap.data() ?? {};
                    uid = uid || String(od.uid || "");
                    plan = (0, razorpayPolicy_1.resolveSubscriptionPlan)(od.planId || evalEvt.planId);
                    billingMode = (0, razorpayPolicy_1.normalizeBillingMode)(od.billingMode || evalEvt.billingMode);
                }
            }
            if (evalEvt.action === "UNLOCK" && uid) {
                const unlock = await applyContractorEntitlementUnlock({
                    uid,
                    durationDays: plan.durationDays,
                    source: evalEvt.planSource,
                    status: "active",
                    planId: plan.planId,
                    billingMode,
                    nowMs,
                    revenueCatApiKey: safeSecret(config_1.REVENUECAT_SECRET_API_KEY),
                });
                if (orderRef) {
                    await orderRef.set({
                        status: "PAID",
                        razorpayPaymentId: evalEvt.paymentId || null,
                        unlockedUntil: firestore_1.Timestamp.fromMillis(unlock.expiresAtMs),
                        webhookEventId: evalEvt.eventId,
                        updatedAt: firestore_1.FieldValue.serverTimestamp(),
                    }, { merge: true });
                }
            }
            else if (evalEvt.action === "REVOKE" && uid) {
                await (0, revenueCatClient_1.revokeRevenueCatPromotional)({
                    uid,
                    apiKey: safeSecret(config_1.REVENUECAT_SECRET_API_KEY),
                });
                await db.collection("users").doc(uid).set({
                    contractor_expires_at: firestore_1.Timestamp.fromMillis(nowMs),
                    subscription: {
                        ...(0, razorpayPolicy_1.buildSubscriptionField)({
                            status: "expired",
                            source: evalEvt.planSource,
                            expiresAtMs: nowMs,
                            planId: plan.planId,
                            billingMode,
                        }),
                        expiresAt: firestore_1.Timestamp.fromMillis(nowMs),
                        revokedReason: "refund",
                        updatedAt: firestore_1.FieldValue.serverTimestamp(),
                    },
                    updatedAt: firestore_1.FieldValue.serverTimestamp(),
                }, { merge: true });
                if (orderRef) {
                    await orderRef.set({ status: "REFUNDED", updatedAt: firestore_1.FieldValue.serverTimestamp() }, { merge: true });
                }
            }
            else if ((evalEvt.action === "MARK_FAILED" ||
                evalEvt.action === "MARK_HALTED" ||
                evalEvt.action === "MARK_CANCELLED") &&
                orderRef) {
                const statusMap = {
                    MARK_FAILED: "FAILED",
                    MARK_HALTED: "HALTED",
                    MARK_CANCELLED: "CANCELLED",
                };
                await orderRef.set({ status: statusMap[evalEvt.action], updatedAt: firestore_1.FieldValue.serverTimestamp() }, { merge: true });
            }
            await eventRef.set({
                provider: "RAZORPAY",
                eventId: evalEvt.eventId,
                eventType: evalEvt.eventType,
                uid: uid || null,
                orderId: evalEvt.orderId || null,
                processedAt: firestore_1.Timestamp.fromMillis(nowMs),
            });
            res.status(200).json({ ok: true, action: evalEvt.action });
            return;
        }
        // 2. POST /api/revenuecat/webhook (syncs contractor_pro to users/{uid}.subscription)
        if (method === "POST" && (path === "/api/revenuecat/webhook" || path === "/revenuecat/webhook")) {
            const secret = safeSecret(config_1.REVENUECAT_WEBHOOK_SECRET);
            if (!(0, revenueCatClient_1.verifyRevenueCatWebhookAuth)(String(req.headers.authorization || ""), secret)) {
                res.status(401).json({ error: "Invalid RevenueCat authorization" });
                return;
            }
            const nowMs = Date.now();
            const decision = (0, revenueCatClient_1.parseRevenueCatWebhookEvent)(req.body, nowMs);
            if (!decision.valid || decision.ignored || !decision.uid || !decision.status) {
                res.status(200).json({ ok: true, ignored: true, reason: decision.reason });
                return;
            }
            const eventRef = db.collection("processedEvents").doc(`rc_${(0, config_1.sha256Hex)(decision.eventId || "")}`);
            if ((await eventRef.get()).exists) {
                res.status(200).json({ ok: true, idempotentReplay: true });
                return;
            }
            const expiresAtMs = decision.expiresAtMs ?? nowMs;
            await db.collection("users").doc(decision.uid).set({
                contractor_expires_at: firestore_1.Timestamp.fromMillis(expiresAtMs),
                plan_source: decision.source || "REVENUECAT_PLAY",
                subscription: {
                    ...(0, razorpayPolicy_1.buildSubscriptionField)({
                        status: decision.status,
                        source: decision.source || "REVENUECAT_PLAY",
                        expiresAtMs,
                        planId: decision.productId || "contractor_pro",
                    }),
                    expiresAt: firestore_1.Timestamp.fromMillis(expiresAtMs),
                    updatedAt: firestore_1.FieldValue.serverTimestamp(),
                },
                updatedAt: firestore_1.FieldValue.serverTimestamp(),
            }, { merge: true });
            await eventRef.set({
                provider: "REVENUECAT",
                eventId: decision.eventId,
                eventType: decision.eventType,
                uid: decision.uid,
                status: decision.status,
                processedAt: firestore_1.Timestamp.fromMillis(nowMs),
            });
            res.status(200).json({ ok: true, status: decision.status });
            return;
        }
        // 3. POST /api/cron/reconcile (Cloud Scheduler protected by x-cron-secret)
        if (method === "POST" && (path === "/api/cron/reconcile" || path === "/cron/reconcile")) {
            const expected = safeSecret(config_1.CRON_SECRET);
            const supplied = String(req.headers["x-cron-secret"] || "").trim();
            if (!expected || !supplied || !(0, config_1.timingSafeEquals)(supplied, expected)) {
                res.status(401).json({ error: "Unauthorized cron request" });
                return;
            }
            const stats = await reconcilePendingOrdersCore();
            res.status(200).json({ ok: true, ...stats });
            return;
        }
        // 4. POST /api/cron/trial-reminders (1-day & 3-hour pre-expiry reminders)
        if (method === "POST" && (path === "/api/cron/trial-reminders" || path === "/cron/trial-reminders")) {
            const expected = safeSecret(config_1.CRON_SECRET);
            const supplied = String(req.headers["x-cron-secret"] || "").trim();
            if (!expected || !supplied || !(0, config_1.timingSafeEquals)(supplied, expected)) {
                res.status(401).json({ error: "Unauthorized cron request" });
                return;
            }
            const nowMs = Date.now();
            const horizon = firestore_1.Timestamp.fromMillis(nowMs + 24 * 60 * 60 * 1000);
            const snap = await db
                .collection("users")
                .where("plan_source", "==", "TRIAL")
                .where("contractor_expires_at", ">", firestore_1.Timestamp.fromMillis(nowMs))
                .where("contractor_expires_at", "<=", horizon)
                .limit(100)
                .get();
            let sent = 0;
            for (const doc of snap.docs) {
                const data = doc.data();
                const expMs = (0, config_1.toMillis)(data.contractor_expires_at);
                const bucket = (0, razorpayPolicy_1.computeTrialReminderBucket)(expMs, nowMs);
                if (!bucket)
                    continue;
                const notifId = `trial_reminder_${bucket}`;
                const notifRef = doc.ref.collection("notifications").doc(notifId);
                if ((await notifRef.get()).exists)
                    continue;
                await notifRef.set({
                    type: "system",
                    priority: "normal",
                    title: bucket === "3h" ? "3 hours left in your free trial" : "1 day left in your free trial",
                    body: bucket === "3h"
                        ? "Your 3-day Contractor trial ends in under 3 hours. Upgrade now to keep access uninterrupted."
                        : "Your 3-day Contractor trial ends tomorrow. Choose Monthly or Yearly to keep all Contractor tools active.",
                    actionLabel: "View Plans",
                    actionRoute: "paywall",
                    showOnHome: false,
                    isRead: false,
                    resolved: false,
                    createdAt: firestore_1.FieldValue.serverTimestamp(),
                    updatedAt: firestore_1.FieldValue.serverTimestamp(),
                });
                sent++;
            }
            res.status(200).json({ ok: true, checked: snap.size, sent });
            return;
        }
        // 5. Authenticated `/api/*` routes (require Firebase ID token in Authorization: Bearer <token>)
        const caller = await verifyBearerFirebaseToken(String(req.headers.authorization || ""));
        if (!caller) {
            res.status(401).json({ error: "Please sign in and try again." });
            return;
        }
        if (method === "POST" && (path === "/api/trial/start" || path === "/trial/start")) {
            const nowMs = Date.now();
            const userRef = db.collection("users").doc(caller.uid);
            const userSnap = await userRef.get();
            const userData = userSnap.data() ?? {};
            const rawPhone = caller.phoneNumber ||
                String(userData.phone || userData.mobileNumber || "") ||
                String(req.body?.phone || "");
            const normalizedPhone = (0, config_1.normalizePhone)(rawPhone);
            const phoneHash = (0, accessPolicy_1.hashPhoneForTrialClaim)(normalizedPhone);
            const deviceHash = (0, razorpayPolicy_1.hashDeviceForTrialClaim)(String(req.body?.deviceId || ""));
            if (!normalizedPhone || !phoneHash) {
                res.status(400).json({ error: "Please add a valid 10-digit mobile number to start your free trial." });
                return;
            }
            const phoneTrialRef = db.collection("trials").doc(`p_${phoneHash}`);
            const legacyTrialRef = db.collection("trial_claims").doc(phoneHash);
            const deviceTrialRef = deviceHash ? db.collection("trials").doc(`d_${deviceHash}`) : null;
            const trialEndsMs = (0, accessPolicy_1.computeTrialExpiryMs)(nowMs);
            await db.runTransaction(async (tx) => {
                const reads = [tx.get(userRef), tx.get(phoneTrialRef), tx.get(legacyTrialRef)];
                if (deviceTrialRef)
                    reads.push(tx.get(deviceTrialRef));
                const snaps = await Promise.all(reads);
                const freshData = snaps[0].data() ?? {};
                if (freshData.trial_used === true || freshData.trial_started_at != null) {
                    throw new https_1.HttpsError("already-exists", "Your free 3-day trial has already been used on this account.");
                }
                if (snaps[1].exists || snaps[2].exists) {
                    throw new https_1.HttpsError("already-exists", "A free 3-day trial has already been claimed for this phone number.");
                }
                if (deviceTrialRef && snaps[3]?.exists) {
                    throw new https_1.HttpsError("already-exists", "A free 3-day trial has already been claimed on this device.");
                }
                tx.set(phoneTrialRef, { uid: caller.uid, type: "phone", claimedAt: firestore_1.Timestamp.fromMillis(nowMs) });
                tx.set(legacyTrialRef, { phoneHash, uid: caller.uid, claimedAt: firestore_1.Timestamp.fromMillis(nowMs) });
                if (deviceTrialRef) {
                    tx.set(deviceTrialRef, { uid: caller.uid, type: "device", claimedAt: firestore_1.Timestamp.fromMillis(nowMs) });
                }
                tx.set(userRef, {
                    phone: normalizedPhone,
                    mobileNumber: normalizedPhone,
                    trial_started_at: firestore_1.Timestamp.fromMillis(nowMs),
                    trial_used: true,
                    updatedAt: firestore_1.FieldValue.serverTimestamp(),
                }, { merge: true });
            });
            const unlock = await applyContractorEntitlementUnlock({
                uid: caller.uid,
                durationDays: 3,
                source: "TRIAL",
                status: "trial",
                planId: "trial_3d",
                billingMode: "pay_once",
                nowMs,
                revenueCatApiKey: safeSecret(config_1.REVENUECAT_SECRET_API_KEY),
            });
            res.status(200).json({
                started: true,
                trialStartedAtMs: nowMs,
                contractorExpiresAtMs: unlock.expiresAtMs || trialEndsMs,
                planSource: "TRIAL",
                serverNowMs: nowMs,
            });
            return;
        }
        if (method === "POST" && (path === "/api/redeem" || path === "/redeem")) {
            const rawCode = String(req.body?.code || "");
            const codeHash = (0, accessPolicy_1.hashRedeemCode)(rawCode);
            if (!codeHash) {
                res.status(400).json({ error: config_1.REDEEM_MSG_INVALID });
                return;
            }
            const nowMs = Date.now();
            const rateRef = db.collection("redeem_rate_limits").doc(caller.uid);
            const rateDecision = await db.runTransaction(async (tx) => {
                const snap = await tx.get(rateRef);
                const d = snap.data() ?? {};
                const dec = (0, accessPolicy_1.evaluateRedeemRateLimit)({
                    attempts: typeof d.attempts === "number" ? d.attempts : 0,
                    windowStartMs: (0, config_1.toMillis)(d.windowStartAt),
                    nowMs,
                });
                if (dec.allowed) {
                    tx.set(rateRef, { uid: caller.uid, attempts: dec.attemptsInWindow, windowStartAt: firestore_1.Timestamp.fromMillis(dec.windowStartMs) }, { merge: true });
                }
                return dec;
            });
            if (!rateDecision.allowed) {
                res.status(429).json({ error: "Too many attempts. Please wait a few minutes and try again." });
                return;
            }
            const codeRef = db.collection("redeem_codes").doc(codeHash);
            const userClaimRef = codeRef.collection("claims").doc(caller.uid);
            const userRef = db.collection("users").doc(caller.uid);
            let durationDays = config_1.CONTRACTOR_PLAN_DAYS;
            let nextUsedCount = 0;
            let resolvedMaxUses = config_1.REDEEM_OFFER_MAX_USERS;
            await db.runTransaction(async (tx) => {
                const [codeSnap, userSnap, claimSnap] = await Promise.all([
                    tx.get(codeRef),
                    tx.get(userRef),
                    tx.get(userClaimRef),
                ]);
                const uData = userSnap.data() ?? {};
                const pHash = (0, accessPolicy_1.hashPhoneForRedeemClaim)(caller.phoneNumber || String(uData.mobileNumber || uData.phone || ""));
                const pClaimRef = pHash ? codeRef.collection("phone_claims").doc(pHash) : null;
                const pClaimSnap = pClaimRef ? await tx.get(pClaimRef) : null;
                const cData = codeSnap.data() ?? {};
                const maxUses = typeof cData.maxUses === "number"
                    ? cData.maxUses
                    : cData.maxUses === null
                        ? null
                        : config_1.REDEEM_OFFER_MAX_USERS;
                const dec = (0, accessPolicy_1.evaluateRedeemTransactionDecision)({
                    codeExists: codeSnap.exists,
                    active: cData.active === true,
                    expiresAtMs: (0, config_1.toMillis)(cData.expiresAt),
                    usedCount: typeof cData.usedCount === "number" ? cData.usedCount : 0,
                    maxUses,
                    alreadyClaimedByUser: claimSnap.exists,
                    alreadyClaimedByPhone: Boolean(pClaimSnap?.exists),
                    nowMs,
                });
                if (!dec.allowed) {
                    throw new https_1.HttpsError("failed-precondition", dec.message);
                }
                durationDays =
                    typeof cData.durationDays === "number" && cData.durationDays > 0
                        ? cData.durationDays
                        : config_1.CONTRACTOR_PLAN_DAYS;
                nextUsedCount = dec.nextUsedCount ?? 1;
                resolvedMaxUses = dec.maxUses ?? maxUses;
                tx.update(codeRef, { usedCount: nextUsedCount, lastUsedAt: firestore_1.Timestamp.fromMillis(nowMs) });
                tx.set(userClaimRef, { uid: caller.uid, phoneHash: pHash || null, redeemedAt: firestore_1.Timestamp.fromMillis(nowMs) });
                if (pClaimRef && pHash) {
                    tx.set(pClaimRef, { uid: caller.uid, phoneHash: pHash, redeemedAt: firestore_1.Timestamp.fromMillis(nowMs) });
                }
            });
            const unlock = await applyContractorEntitlementUnlock({
                uid: caller.uid,
                durationDays,
                source: "REDEEM_CODE",
                status: "active",
                planId: "redeem_code",
                billingMode: "pay_once",
                nowMs,
                revenueCatApiKey: safeSecret(config_1.REVENUECAT_SECRET_API_KEY),
            });
            res.status(200).json({
                unlocked: true,
                message: config_1.REDEEM_MSG_SUCCESS,
                daysAdded: durationDays,
                validTillMs: unlock.expiresAtMs,
                subscriptionStartMs: unlock.startedAtMs,
                contractorExpiresAtMs: unlock.expiresAtMs,
                redeemedCount: nextUsedCount,
                maxUses: resolvedMaxUses,
                serverNowMs: nowMs,
            });
            return;
        }
        if (method === "POST" && (path === "/api/razorpay/order" || path === "/razorpay/order")) {
            const order = await createRazorpayCheckoutOrderCore({
                uid: caller.uid,
                email: caller.email,
                planId: req.body?.planId,
                billingMode: req.body?.billingMode,
                idempotencyKey: typeof req.body?.idempotencyKey === "string" ? req.body.idempotencyKey : undefined,
            });
            res.status(200).json(order);
            return;
        }
        if (method === "POST" && (path === "/api/razorpay/verify" || path === "/razorpay/verify")) {
            const result = await verifyRazorpayPaymentCore({
                uid: caller.uid,
                orderId: String(req.body?.orderId || ""),
                paymentId: String(req.body?.paymentId || ""),
                subscriptionId: String(req.body?.subscriptionId || "") || undefined,
                signature: String(req.body?.signature || ""),
            });
            res.status(200).json(result);
            return;
        }
        if (method === "POST" && (path === "/api/labor-profiles/claim" || path === "/labor-profiles/claim")) {
            const claimed = await claimManagedLabourProfileCore(caller.uid, String(req.body?.phone || caller.phoneNumber || ""));
            res.status(200).json(claimed);
            return;
        }
        // Friendly JSON fallback (NEVER raw HTML "Not Found")
        res.status(404).json({
            error: "This action is temporarily unavailable. Please update the app or tap Retry.",
            code: "ENDPOINT_UNAVAILABLE",
        });
    }
    catch (err) {
        if (err instanceof https_1.HttpsError) {
            const status = err.code === "unauthenticated"
                ? 401
                : err.code === "permission-denied"
                    ? 403
                    : err.code === "already-exists"
                        ? 409
                        : err.code === "resource-exhausted"
                            ? 429
                            : 400;
            res.status(status).json({ error: err.message });
            return;
        }
        logger.error("API handler error", {
            path,
            message: err instanceof Error ? err.message : String(err),
        });
        res.status(500).json({ error: "Something went wrong. Please tap Retry in a moment." });
    }
});
//# sourceMappingURL=paymentsApi.js.map