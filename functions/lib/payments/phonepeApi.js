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
exports.sendSubscriptionExpiryReminders = exports.redeemCode = exports.phonepeWebhook = exports.verifyOrder = exports.phonepeReturn = exports.createOrder = exports.getContractorAccessStatus = void 0;
const firestore_1 = require("firebase-admin/firestore");
const messaging_1 = require("firebase-admin/messaging");
const logger = __importStar(require("firebase-functions/logger"));
const https_1 = require("firebase-functions/v2/https");
const scheduler_1 = require("firebase-functions/v2/scheduler");
const config_1 = require("../config");
const accessPolicy_1 = require("../contractor/accessPolicy");
const phonepePolicy_1 = require("./phonepePolicy");
const FUNCTION_REGION = "asia-south1";
const PROJECT_ID = process.env.GCLOUD_PROJECT || process.env.GCP_PROJECT || "tavorya";
const DEFAULT_RETURN_URL = `https://${FUNCTION_REGION}-${PROJECT_ID}.cloudfunctions.net/phonepeReturn`;
// In-memory PhonePe OAuth token cache per Cloud Function container
let cachedPhonePeToken = null;
function readSecretSafe(secret) {
    try {
        return (secret.value() || "").trim();
    }
    catch {
        return "";
    }
}
/**
 * Fetches (and caches) a PhonePe PG v2 OAuth 2.0 `O-Bearer` access token.
 */
async function fetchPhonePeOAuthToken(params) {
    const nowMs = Date.now();
    if (cachedPhonePeToken &&
        cachedPhonePeToken.env === params.env &&
        cachedPhonePeToken.expiresAtMs - 60_000 > nowMs) {
        return cachedPhonePeToken.accessToken;
    }
    const body = new URLSearchParams({
        client_id: params.clientId,
        client_secret: params.clientSecret,
        client_version: params.clientVersion || "1",
        grant_type: "client_credentials",
    });
    const res = await fetch(params.oauthTokenUrl, {
        method: "POST",
        headers: {
            "Content-Type": "application/x-www-form-urlencoded",
            Accept: "application/json",
        },
        body: body.toString(),
    });
    if (!res.ok) {
        const errText = await res.text().catch(() => "");
        logger.error("PhonePe OAuth token request failed", { status: res.status, errText });
        throw new https_1.HttpsError("unavailable", "PhonePe is temporarily unavailable. Please try again.");
    }
    const data = (await res.json());
    const accessToken = String(data.access_token || "").trim();
    if (!accessToken) {
        throw new https_1.HttpsError("unavailable", "PhonePe authorization failed. Please try again.");
    }
    const expiresAtMs = typeof data.expires_at === "number" && data.expires_at > 1_000_000_000
        ? data.expires_at * 1000
        : nowMs + 45 * 60 * 1000;
    cachedPhonePeToken = { accessToken, expiresAtMs, env: params.env };
    return accessToken;
}
/**
 * Queries PhonePe PG v2 Order Status API (`GET /checkout/v2/order/{merchantOrderId}/status`).
 */
async function fetchPhonePeOrderStatusFromApi(params) {
    const endpoints = (0, phonepePolicy_1.resolvePhonePeEndpoints)();
    const accessToken = await fetchPhonePeOAuthToken({
        clientId: params.clientId,
        clientSecret: params.clientSecret,
        clientVersion: params.clientVersion,
        oauthTokenUrl: endpoints.oauthTokenUrl,
        env: endpoints.environment,
    });
    const res = await fetch(endpoints.orderStatusUrl(params.merchantOrderId), {
        method: "GET",
        headers: {
            "Content-Type": "application/json",
            Accept: "application/json",
            Authorization: `O-Bearer ${accessToken}`,
        },
    });
    if (!res.ok) {
        const errText = await res.text().catch(() => "");
        logger.warn("PhonePe order status check returned non-2xx", {
            merchantOrderId: params.merchantOrderId,
            status: res.status,
            errText,
        });
        return {
            state: "PENDING",
            isPaid: false,
            amountPaise: 0,
            phonepeOrderId: "",
            transactionId: "",
            paymentMode: "",
            reason: `http_${res.status}`,
        };
    }
    const json = await res.json().catch(() => ({}));
    return (0, phonepePolicy_1.evaluatePhonePeOrderStatusResponse)(json, params.expectedAmountPaise);
}
/**
 * Idempotent atomic Firestore transaction that marks a PhonePe order `PAID` and
 * activates/extends `users/{uid}` Contractor subscription exactly ONCE.
 * Prevents duplicate activation even when webhook and `verifyOrder` arrive simultaneously.
 */
async function settlePaidPhonePeOrderAtomic(params) {
    const db = (0, config_1.getDb)();
    const orderRef = db.collection("orders").doc(params.merchantOrderId);
    const userRef = db.collection("users").doc(params.uid);
    return db.runTransaction(async (tx) => {
        const [orderSnap, userSnap] = await Promise.all([tx.get(orderRef), tx.get(userRef)]);
        const orderData = orderSnap.data() ?? {};
        const userData = userSnap.data() ?? {};
        const plan = (0, phonepePolicy_1.resolvePhonePePlan)(orderData.planId);
        // Strictly idempotent: if already PAID & activated, return stored expiry without extending again!
        const existingExpiry = (0, config_1.toMillis)(orderData.unlockedUntil);
        if (orderData.status === "PAID" && existingExpiry) {
            return {
                expiresAtMs: existingExpiry,
                planId: plan.planId,
                planTitle: plan.title,
                amountInr: plan.amountInr,
                alreadyActivated: true,
            };
        }
        const currentEval = (0, accessPolicy_1.evaluateContractorAccess)(userData, params.nowMs);
        const nextExpiryMs = (0, accessPolicy_1.computeRenewalExpiryMs)(currentEval.expiresAtMs, params.nowMs, plan.durationDays);
        tx.set(orderRef, {
            status: "PAID",
            phonepeOrderId: params.phonepeOrderId || orderData.phonepeOrderId || "",
            phonepeTransactionId: params.transactionId || orderData.phonepeTransactionId || "",
            paymentMode: params.paymentMode || "UPI",
            amountPaise: params.amountPaise || plan.amountPaise,
            paidAt: firestore_1.Timestamp.fromMillis(params.nowMs),
            unlockedUntil: firestore_1.Timestamp.fromMillis(nextExpiryMs),
            updatedAt: firestore_1.FieldValue.serverTimestamp(),
        }, { merge: true });
        tx.set(userRef, {
            contractor_expires_at: firestore_1.Timestamp.fromMillis(nextExpiryMs),
            plan_source: "PHONEPE",
            subscription_started_at: firestore_1.Timestamp.fromMillis(params.nowMs),
            subscription: {
                ...(0, phonepePolicy_1.buildSubscriptionMap)({
                    status: "active",
                    source: "PHONEPE",
                    planId: plan.planId,
                    planTitle: plan.title,
                    startedAtMs: params.nowMs,
                    expiresAtMs: nextExpiryMs,
                }),
                expiresAt: firestore_1.Timestamp.fromMillis(nextExpiryMs),
                startedAt: firestore_1.Timestamp.fromMillis(params.nowMs),
                reminder3dSentForExpiryMs: null,
                updatedAt: firestore_1.FieldValue.serverTimestamp(),
            },
            updatedAt: firestore_1.FieldValue.serverTimestamp(),
        }, { merge: true });
        return {
            expiresAtMs: nextExpiryMs,
            planId: plan.planId,
            planTitle: plan.title,
            amountInr: plan.amountInr,
            alreadyActivated: false,
        };
    });
}
// =============================================================================
// 1. Callable: getContractorAccessStatus (Server-time truth for app UI)
// =============================================================================
exports.getContractorAccessStatus = (0, https_1.onCall)({
    region: FUNCTION_REGION,
}, async (request) => {
    if (!request.auth?.uid) {
        throw new https_1.HttpsError("unauthenticated", "Please sign in first.");
    }
    const uid = request.auth.uid;
    const db = (0, config_1.getDb)();
    const nowMs = Date.now();
    const userSnap = await db.collection("users").doc(uid).get();
    const userData = userSnap.data() ?? {};
    const status = (0, accessPolicy_1.evaluateContractorAccess)(userData, nowMs);
    return {
        isActive: status.isActive,
        planId: status.planId,
        planTitle: status.planTitle,
        planSource: status.planSource,
        expiresAtMs: status.expiresAtMs,
        daysLeft: status.daysLeft,
        remainingMs: status.remainingMs,
        reminder3DaysActive: status.reminder3DaysActive,
        serverNowMs: status.serverNowMs,
    };
});
// =============================================================================
// 2. Callable: createOrder (PhonePe PG v2 UPI-only, Monthly ₹49 / Yearly ₹499)
//    Merchant ID & all keys stay 100% server-side — NEVER returned to client.
// =============================================================================
exports.createOrder = (0, https_1.onCall)({
    region: FUNCTION_REGION,
    secrets: [
        config_1.PHONEPE_MERCHANT_ID,
        config_1.PHONEPE_CLIENT_ID,
        config_1.PHONEPE_CLIENT_SECRET,
        config_1.PHONEPE_CLIENT_VERSION,
    ],
}, async (request) => {
    if (!request.auth?.uid) {
        throw new https_1.HttpsError("unauthenticated", "Please sign in to subscribe.");
    }
    const uid = request.auth.uid;
    const data = (request.data ?? {});
    const plan = (0, phonepePolicy_1.resolvePhonePePlan)(data.planId);
    const nowMs = Date.now();
    const merchantOrderId = (0, phonepePolicy_1.buildPhonePeMerchantOrderId)(uid, nowMs);
    const expireAtMs = nowMs + config_1.PHONEPE_ORDER_EXPIRY_SECONDS * 1000;
    const merchantId = readSecretSafe(config_1.PHONEPE_MERCHANT_ID);
    const clientId = readSecretSafe(config_1.PHONEPE_CLIENT_ID);
    const clientSecret = readSecretSafe(config_1.PHONEPE_CLIENT_SECRET);
    const clientVersion = readSecretSafe(config_1.PHONEPE_CLIENT_VERSION) || "1";
    const endpoints = (0, phonepePolicy_1.resolvePhonePeEndpoints)();
    const returnBase = (process.env.PHONEPE_RETURN_BASE_URL || DEFAULT_RETURN_URL).replace(/\/+$/, "");
    const redirectUrlTarget = `${returnBase}?merchantOrderId=${encodeURIComponent(merchantOrderId)}`;
    let phonepeOrderId = "";
    let redirectUrl = "";
    let gatewayConfigured = false;
    let gatewayNotice = "";
    if (clientId && clientSecret) {
        gatewayConfigured = true;
        const accessToken = await fetchPhonePeOAuthToken({
            clientId,
            clientSecret,
            clientVersion,
            oauthTokenUrl: endpoints.oauthTokenUrl,
            env: endpoints.environment,
        });
        const payBody = (0, phonepePolicy_1.buildPhonePePayRequestBody)({
            merchantOrderId,
            plan,
            redirectUrl: redirectUrlTarget,
            uid,
        });
        const payRes = await fetch(endpoints.createPayOrderUrl, {
            method: "POST",
            headers: {
                "Content-Type": "application/json",
                Accept: "application/json",
                Authorization: `O-Bearer ${accessToken}`,
            },
            body: JSON.stringify(payBody),
        });
        if (!payRes.ok) {
            const errText = await payRes.text().catch(() => "");
            logger.error("PhonePe createPayOrder failed", {
                status: payRes.status,
                errText,
                hasMerchantId: Boolean(merchantId),
            });
            throw new https_1.HttpsError("unavailable", "Could not start PhonePe checkout right now. Please try again.");
        }
        const payJson = (await payRes.json());
        phonepeOrderId = String(payJson.orderId || "");
        redirectUrl = String(payJson.redirectUrl || "");
        if (!redirectUrl) {
            throw new https_1.HttpsError("unavailable", "PhonePe did not return a checkout link. Please try again.");
        }
    }
    else {
        gatewayNotice =
            "PhonePe Payment Gateway credentials are not configured on the server yet. Set PHONEPE_MERCHANT_ID, PHONEPE_CLIENT_ID, and PHONEPE_CLIENT_SECRET in Firebase Secret Manager.";
    }
    const db = (0, config_1.getDb)();
    await db
        .collection("orders")
        .doc(merchantOrderId)
        .set({
        orderId: merchantOrderId,
        merchantOrderId,
        phonepeOrderId,
        uid,
        provider: "PHONEPE",
        planId: plan.planId,
        planTitle: plan.title,
        durationDays: plan.durationDays,
        amountPaise: plan.amountPaise,
        amountInr: plan.amountInr,
        totalAmountInr: plan.amountInr,
        currency: "INR",
        status: "PENDING",
        environment: endpoints.environment,
        expireAt: firestore_1.Timestamp.fromMillis(expireAtMs),
        createdAt: firestore_1.FieldValue.serverTimestamp(),
        updatedAt: firestore_1.FieldValue.serverTimestamp(),
    });
    logger.info("PhonePe subscription order created", {
        merchantOrderId,
        uid,
        planId: plan.planId,
        amountPaise: plan.amountPaise,
        gatewayConfigured,
        environment: endpoints.environment,
    });
    // Strictly omit PhonePe merchantId, clientId, and secrets from the client payload.
    return {
        merchantOrderId,
        redirectUrl,
        planId: plan.planId,
        planTitle: plan.title,
        durationDays: plan.durationDays,
        amountInr: plan.amountInr,
        expireAtMs,
        gatewayConfigured,
        gatewayNotice,
        serverNowMs: nowMs,
    };
});
// =============================================================================
// 3. HTTP Return Bridge: phonepeReturn -> redirects browser back to Android app
//    NEVER activates subscription — only bounces back so app calls verifyOrder.
// =============================================================================
exports.phonepeReturn = (0, https_1.onRequest)({ region: FUNCTION_REGION }, (req, res) => {
    const rawOrderId = String(req.query.merchantOrderId || "").replace(/[^a-zA-Z0-9_-]/g, "").slice(0, 64);
    const deepLink = rawOrderId
        ? `tavorya://payment-return?merchantOrderId=${encodeURIComponent(rawOrderId)}`
        : "tavorya://payment-return";
    res.setHeader("Content-Type", "text/html; charset=utf-8");
    res.setHeader("Cache-Control", "no-store");
    res.status(200).send(`<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Returning to TAVORYA…</title>
  <meta http-equiv="refresh" content="0;url=${deepLink}" />
  <style>
    body { font-family: system-ui, sans-serif; display: flex; min-height: 100vh; align-items: center; justify-content: center; margin: 0; background: #101418; color: #F5F7FA; }
    .card { text-align: center; padding: 28px; max-width: 340px; }
    a { display: inline-block; margin-top: 16px; padding: 14px 24px; border-radius: 12px; background: #5F259F; color: #fff; text-decoration: none; font-weight: 600; }
  </style>
</head>
<body>
  <div class="card">
    <h2>Returning to TAVORYA…</h2>
    <p>Confirming your PhonePe payment securely.</p>
    <a href="${deepLink}">Open TAVORYA</a>
  </div>
  <script>window.location.replace(${JSON.stringify(deepLink)});</script>
</body>
</html>`);
});
// =============================================================================
// 4. Callable: verifyOrder (Verifies via PhonePe Order Status API + Pending Sweep)
// =============================================================================
exports.verifyOrder = (0, https_1.onCall)({
    region: FUNCTION_REGION,
    secrets: [config_1.PHONEPE_CLIENT_ID, config_1.PHONEPE_CLIENT_SECRET, config_1.PHONEPE_CLIENT_VERSION],
}, async (request) => {
    if (!request.auth?.uid) {
        throw new https_1.HttpsError("unauthenticated", "Please sign in first.");
    }
    const uid = request.auth.uid;
    const data = (request.data ?? {});
    const db = (0, config_1.getDb)();
    const nowMs = Date.now();
    const clientId = readSecretSafe(config_1.PHONEPE_CLIENT_ID);
    const clientSecret = readSecretSafe(config_1.PHONEPE_CLIENT_SECRET);
    const clientVersion = readSecretSafe(config_1.PHONEPE_CLIENT_VERSION) || "1";
    const orderIdsToCheck = [];
    const singleOrderId = String(data.merchantOrderId || "").trim();
    if (singleOrderId) {
        orderIdsToCheck.push(singleOrderId);
    }
    else if (data.reconcilePending) {
        const pendingSnap = await db
            .collection("orders")
            .where("uid", "==", uid)
            .where("provider", "==", "PHONEPE")
            .where("status", "==", "PENDING")
            .limit(10)
            .get();
        for (const doc of pendingSnap.docs) {
            orderIdsToCheck.push(doc.id);
        }
    }
    else {
        throw new https_1.HttpsError("invalid-argument", "Order reference is missing.");
    }
    let latestState = "PENDING";
    let unlockedCount = 0;
    let latestExpiresAtMs = null;
    let latestPlanId = "";
    let latestPlanTitle = "";
    let latestAmountInr = 0;
    let latestOrderId = singleOrderId;
    for (const merchantOrderId of orderIdsToCheck) {
        const orderRef = db.collection("orders").doc(merchantOrderId);
        const orderSnap = await orderRef.get();
        if (!orderSnap.exists) {
            if (singleOrderId) {
                throw new https_1.HttpsError("invalid-argument", "Could not find that payment order.");
            }
            continue;
        }
        const od = orderSnap.data() ?? {};
        if (od.uid !== uid) {
            throw new https_1.HttpsError("permission-denied", "This order belongs to another account.");
        }
        const plan = (0, phonepePolicy_1.resolvePhonePePlan)(od.planId);
        const expectedAmountPaise = Number(od.amountPaise ?? plan.amountPaise) || plan.amountPaise;
        // Already settled by webhook or previous verifyOrder -> return idempotently!
        if (od.status === "PAID") {
            latestState = "COMPLETED";
            latestExpiresAtMs = (0, config_1.toMillis)(od.unlockedUntil);
            latestPlanId = plan.planId;
            latestPlanTitle = plan.title;
            latestAmountInr = plan.amountInr;
            latestOrderId = merchantOrderId;
            unlockedCount++;
            continue;
        }
        if (!clientId || !clientSecret) {
            latestState = "PENDING";
            continue;
        }
        // ALWAYS check authoritative PhonePe Order Status API (never trust app callback)
        const statusCheck = await fetchPhonePeOrderStatusFromApi({
            merchantOrderId,
            expectedAmountPaise,
            clientId,
            clientSecret,
            clientVersion,
        });
        if (statusCheck.isPaid) {
            const settled = await settlePaidPhonePeOrderAtomic({
                merchantOrderId,
                uid,
                phonepeOrderId: statusCheck.phonepeOrderId,
                transactionId: statusCheck.transactionId,
                paymentMode: statusCheck.paymentMode,
                amountPaise: statusCheck.amountPaise,
                nowMs,
            });
            latestState = "COMPLETED";
            latestExpiresAtMs = settled.expiresAtMs;
            latestPlanId = settled.planId;
            latestPlanTitle = settled.planTitle;
            latestAmountInr = settled.amountInr;
            latestOrderId = merchantOrderId;
            unlockedCount++;
        }
        else if (statusCheck.state === "CANCELLED") {
            await orderRef.set({
                status: "CANCELLED",
                failureReason: statusCheck.reason || "user_cancelled",
                updatedAt: firestore_1.FieldValue.serverTimestamp(),
            }, { merge: true });
            if (singleOrderId)
                latestState = "CANCELLED";
        }
        else if (statusCheck.state === "FAILED") {
            await orderRef.set({
                status: "FAILED",
                failureReason: statusCheck.reason || "payment_failed",
                updatedAt: firestore_1.FieldValue.serverTimestamp(),
            }, { merge: true });
            if (singleOrderId)
                latestState = "FAILED";
        }
        else {
            const expMs = (0, config_1.toMillis)(od.expireAt);
            if (expMs && nowMs > expMs + 30_000) {
                await orderRef.set({ status: "EXPIRED", updatedAt: firestore_1.FieldValue.serverTimestamp() }, { merge: true });
                if (singleOrderId)
                    latestState = "CANCELLED";
            }
            else if (singleOrderId) {
                latestState = "PENDING";
            }
        }
    }
    return {
        merchantOrderId: latestOrderId,
        state: latestState,
        isPaid: latestState === "COMPLETED",
        planId: latestPlanId,
        planTitle: latestPlanTitle,
        amountInr: latestAmountInr,
        expiresAtMs: latestExpiresAtMs,
        unlockedCount,
        checkedCount: orderIdsToCheck.length,
        serverNowMs: nowMs,
    };
});
// =============================================================================
// 5. HTTP Webhook: phonepeWebhook (SHA-256 Auth + Dedupe + Order Status API Re-Check)
// =============================================================================
exports.phonepeWebhook = (0, https_1.onRequest)({
    region: FUNCTION_REGION,
    secrets: [
        config_1.PHONEPE_CLIENT_ID,
        config_1.PHONEPE_CLIENT_SECRET,
        config_1.PHONEPE_CLIENT_VERSION,
        config_1.PHONEPE_WEBHOOK_USERNAME,
        config_1.PHONEPE_WEBHOOK_PASSWORD,
    ],
}, async (req, res) => {
    if (req.method !== "POST") {
        res.status(405).json({ ok: false, error: "Method not allowed" });
        return;
    }
    const authHeader = String(req.headers["authorization"] || "");
    const expectedUser = readSecretSafe(config_1.PHONEPE_WEBHOOK_USERNAME);
    const expectedPass = readSecretSafe(config_1.PHONEPE_WEBHOOK_PASSWORD);
    if (!(0, phonepePolicy_1.verifyPhonePeWebhookAuth)({
        authorizationHeader: authHeader,
        username: expectedUser,
        password: expectedPass,
    })) {
        logger.warn("phonepeWebhook rejected: invalid Authorization SHA-256 header");
        res.status(401).json({ ok: false, error: "Unauthorized webhook" });
        return;
    }
    const parsed = (0, phonepePolicy_1.parsePhonePeWebhookPayload)(req.body);
    if (!parsed.valid) {
        res.status(400).json({ ok: false, error: parsed.reason || "Invalid payload" });
        return;
    }
    const db = (0, config_1.getDb)();
    const nowMs = Date.now();
    const eventRef = db.collection("processedEvents").doc(parsed.dedupeKey);
    const isDuplicate = await db.runTransaction(async (tx) => {
        const snap = await tx.get(eventRef);
        if (snap.exists)
            return true;
        tx.set(eventRef, {
            provider: "PHONEPE",
            merchantOrderId: parsed.merchantOrderId,
            phonepeOrderId: parsed.phonepeOrderId,
            state: parsed.state,
            eventType: parsed.eventType,
            processedAt: firestore_1.FieldValue.serverTimestamp(),
        });
        return false;
    });
    if (isDuplicate) {
        logger.info("phonepeWebhook duplicate ignored", { dedupeKey: parsed.dedupeKey });
        res.status(200).json({ ok: true, duplicate: true });
        return;
    }
    const orderRef = db.collection("orders").doc(parsed.merchantOrderId);
    const orderSnap = await orderRef.get();
    if (!orderSnap.exists) {
        res.status(200).json({ ok: true, ignored: "unknown_order" });
        return;
    }
    const orderData = orderSnap.data() ?? {};
    const uid = String(orderData.uid || "").trim();
    if (!uid) {
        res.status(200).json({ ok: true, ignored: "missing_uid" });
        return;
    }
    const clientId = readSecretSafe(config_1.PHONEPE_CLIENT_ID);
    const clientSecret = readSecretSafe(config_1.PHONEPE_CLIENT_SECRET);
    const clientVersion = readSecretSafe(config_1.PHONEPE_CLIENT_VERSION) || "1";
    if (!clientId || !clientSecret) {
        logger.error("phonepeWebhook cannot re-check Order Status API: missing PhonePe secrets");
        res.status(500).json({ ok: false, error: "Gateway not configured" });
        return;
    }
    const plan = (0, phonepePolicy_1.resolvePhonePePlan)(orderData.planId);
    const expectedAmountPaise = Number(orderData.amountPaise ?? plan.amountPaise) || plan.amountPaise;
    // ALWAYS re-verify directly against PhonePe Order Status API before unlocking
    const apiStatus = await fetchPhonePeOrderStatusFromApi({
        merchantOrderId: parsed.merchantOrderId,
        expectedAmountPaise,
        clientId,
        clientSecret,
        clientVersion,
    });
    if (apiStatus.isPaid) {
        const settled = await settlePaidPhonePeOrderAtomic({
            merchantOrderId: parsed.merchantOrderId,
            uid,
            phonepeOrderId: apiStatus.phonepeOrderId || parsed.phonepeOrderId,
            transactionId: apiStatus.transactionId,
            paymentMode: apiStatus.paymentMode,
            amountPaise: apiStatus.amountPaise,
            nowMs,
        });
        res.status(200).json({
            ok: true,
            status: "PAID",
            planId: settled.planId,
            expiresAtMs: settled.expiresAtMs,
            alreadyActivated: settled.alreadyActivated,
        });
        return;
    }
    if (apiStatus.state === "FAILED" || apiStatus.state === "CANCELLED") {
        await orderRef.set({
            status: apiStatus.state,
            failureReason: apiStatus.reason || "webhook_failed",
            updatedAt: firestore_1.FieldValue.serverTimestamp(),
        }, { merge: true });
        res.status(200).json({ ok: true, status: apiStatus.state });
        return;
    }
    res.status(200).json({ ok: true, status: "PENDING" });
});
// =============================================================================
// 6. Callable: redeemCode (Atomic 100-user cap, 1-month unlock, auto-expires at 100)
// =============================================================================
exports.redeemCode = (0, https_1.onCall)({
    region: FUNCTION_REGION,
}, async (request) => {
    if (!request.auth?.uid) {
        throw new https_1.HttpsError("unauthenticated", "Please sign in first.");
    }
    const uid = request.auth.uid;
    const rawInput = String(request.data?.code ?? "");
    const normalizedCode = (0, phonepePolicy_1.normalizeRedeemCodeInput)(rawInput);
    if (normalizedCode.length < 4 || normalizedCode.length > 40) {
        throw new https_1.HttpsError("invalid-argument", "This code is not valid.");
    }
    const db = (0, config_1.getDb)();
    const nowMs = Date.now();
    const rateRef = db.collection("redeem_rate_limits").doc(uid);
    // Rate-limit redemption attempts per user (5 attempts / hour)
    await db.runTransaction(async (tx) => {
        const rateSnap = await tx.get(rateRef);
        const rateData = rateSnap.data() ?? {};
        const decision = (0, accessPolicy_1.evaluateRedeemRateLimit)({
            attempts: Number(rateData.attempts ?? 0) || 0,
            windowStartMs: (0, config_1.toMillis)(rateData.windowStartAt) ?? 0,
            nowMs,
            hourlyLimit: config_1.REDEEM_CODE_HOURLY_LIMIT,
        });
        if (!decision.allowed) {
            throw new https_1.HttpsError("resource-exhausted", `Too many code attempts. Please try again in ${Math.ceil(decision.retryAfterSeconds / 60)} minutes.`);
        }
        tx.set(rateRef, {
            attempts: decision.attemptsInWindow,
            windowStartAt: firestore_1.Timestamp.fromMillis(decision.windowStartMs),
            updatedAt: firestore_1.FieldValue.serverTimestamp(),
        }, { merge: true });
    });
    // ONE atomic Firestore transaction validates code, enforces 1-per-user + maxUses=100,
    // auto-expires the code on the 100th use, writes claim + ₹0 order receipt, and unlocks user.
    const codeRef = db.collection("redeemCodes").doc(normalizedCode);
    const claimRef = codeRef.collection("claims").doc(uid);
    const userRef = db.collection("users").doc(uid);
    const receiptOrderId = `TAV_REDEEM_${uid.replace(/[^a-zA-Z0-9]/g, "").slice(0, 10)}_${nowMs}`;
    const txOutcome = await db.runTransaction(async (tx) => {
        const [codeSnap, claimSnap, userSnap] = await Promise.all([
            tx.get(codeRef),
            tx.get(claimRef),
            tx.get(userRef),
        ]);
        const evalDecision = (0, phonepePolicy_1.evaluateRedeemCodeDocument)({
            exists: codeSnap.exists,
            data: codeSnap.data(),
            alreadyClaimedByUser: claimSnap.exists,
            nowMs,
        });
        if (!evalDecision.allowed) {
            throw new https_1.HttpsError(evalDecision.errorCode || "invalid-argument", evalDecision.message);
        }
        const durationDays = evalDecision.durationDays || config_1.REDEEM_PLAN_DAYS;
        const userData = userSnap.data() ?? {};
        const currentEval = (0, accessPolicy_1.evaluateContractorAccess)(userData, nowMs);
        const nextExpiryMs = (0, accessPolicy_1.computeRenewalExpiryMs)(currentEval.expiresAtMs, nowMs, durationDays);
        const codeUpdate = {
            usedCount: evalDecision.nextUsedCount,
            lastRedeemedAt: firestore_1.FieldValue.serverTimestamp(),
            updatedAt: firestore_1.FieldValue.serverTimestamp(),
        };
        if (evalDecision.shouldAutoExpire) {
            codeUpdate.active = false;
            codeUpdate.expiredReason = "MAX_USES_REACHED";
        }
        tx.update(codeRef, codeUpdate);
        tx.set(claimRef, {
            uid,
            code: normalizedCode,
            durationDays,
            redeemedAt: firestore_1.FieldValue.serverTimestamp(),
        });
        tx.set(db.collection("orders").doc(receiptOrderId), {
            orderId: receiptOrderId,
            merchantOrderId: receiptOrderId,
            uid,
            provider: "REDEEM_CODE",
            planId: "redeem_code",
            planTitle: "Redeem Pass (1 Month)",
            durationDays,
            amountPaise: 0,
            amountInr: 0,
            totalAmountInr: 0,
            currency: "INR",
            status: "PAID",
            paidAt: firestore_1.Timestamp.fromMillis(nowMs),
            unlockedUntil: firestore_1.Timestamp.fromMillis(nextExpiryMs),
            createdAt: firestore_1.FieldValue.serverTimestamp(),
            updatedAt: firestore_1.FieldValue.serverTimestamp(),
        });
        tx.set(userRef, {
            contractor_expires_at: firestore_1.Timestamp.fromMillis(nextExpiryMs),
            plan_source: "REDEEM_CODE",
            subscription_started_at: firestore_1.Timestamp.fromMillis(nowMs),
            subscription: {
                ...(0, phonepePolicy_1.buildSubscriptionMap)({
                    status: "active",
                    source: "REDEEM_CODE",
                    planId: "redeem_code",
                    planTitle: "Redeem Pass (1 Month)",
                    startedAtMs: nowMs,
                    expiresAtMs: nextExpiryMs,
                }),
                expiresAt: firestore_1.Timestamp.fromMillis(nextExpiryMs),
                startedAt: firestore_1.Timestamp.fromMillis(nowMs),
                reminder3dSentForExpiryMs: null,
                updatedAt: firestore_1.FieldValue.serverTimestamp(),
            },
            updatedAt: firestore_1.FieldValue.serverTimestamp(),
        }, { merge: true });
        const remainingUses = Math.max(0, (evalDecision.maxUses ?? 100) - (evalDecision.nextUsedCount ?? 0));
        return {
            durationDays,
            nextExpiryMs,
            remainingUses,
            message: evalDecision.message,
        };
    });
    logger.info("Redeem code unlocked Contractor subscription", {
        uid,
        durationDays: txOutcome.durationDays,
        remainingUses: txOutcome.remainingUses,
        expiresAtMs: txOutcome.nextExpiryMs,
    });
    return {
        success: true,
        message: txOutcome.message,
        subscriptionStartMs: nowMs,
        subscriptionEndMs: txOutcome.nextExpiryMs,
        expiresAtMs: txOutcome.nextExpiryMs,
        durationDays: txOutcome.durationDays,
        remainingUses: txOutcome.remainingUses,
        serverNowMs: nowMs,
    };
});
// =============================================================================
// 7. Scheduled Reminder: sendSubscriptionExpiryReminders (3 days before expiry)
// =============================================================================
exports.sendSubscriptionExpiryReminders = (0, scheduler_1.onSchedule)({
    schedule: "every 6 hours",
    region: FUNCTION_REGION,
    timeZone: "Asia/Kolkata",
}, async () => {
    const db = (0, config_1.getDb)();
    const nowMs = Date.now();
    const windowEndMs = nowMs + config_1.EXPIRY_REMINDER_DAYS * config_1.DAY_MS;
    const expiringSnap = await db
        .collection("users")
        .where("contractor_expires_at", ">", firestore_1.Timestamp.fromMillis(nowMs))
        .where("contractor_expires_at", "<=", firestore_1.Timestamp.fromMillis(windowEndMs))
        .limit(200)
        .get();
    let sentCount = 0;
    for (const userDoc of expiringSnap.docs) {
        const data = userDoc.data() ?? {};
        const expiresAtMs = (0, config_1.toMillis)(data.contractor_expires_at);
        const subObj = data.subscription && typeof data.subscription === "object"
            ? data.subscription
            : {};
        const lastSentMs = (0, config_1.toMillis)(subObj.reminder3dSentForExpiryMs);
        if (!(0, phonepePolicy_1.shouldSend3DayExpiryReminder)({
            expiresAtMs,
            nowMs,
            lastReminderForExpiryMs: lastSentMs,
        }) ||
            expiresAtMs === null) {
            continue;
        }
        const daysLeft = Math.max(1, Math.ceil((expiresAtMs - nowMs) / config_1.DAY_MS));
        const title = daysLeft === 1
            ? "Contractor plan expires tomorrow"
            : `Contractor plan expires in ${daysLeft} days`;
        const body = "Renew your Monthly or Yearly plan with PhonePe now so your Contractor tools stay unlocked without interruption.";
        await Promise.all([
            userDoc.ref.collection("notifications").add({
                type: "system",
                priority: "normal",
                title,
                body,
                actionLabel: "Renew now",
                actionRoute: "subscription",
                showOnHome: false,
                isRead: false,
                resolved: false,
                createdAt: firestore_1.FieldValue.serverTimestamp(),
                updatedAt: firestore_1.FieldValue.serverTimestamp(),
            }),
            userDoc.ref.set({
                subscription: {
                    reminder3dSentForExpiryMs: expiresAtMs,
                    updatedAt: firestore_1.FieldValue.serverTimestamp(),
                },
            }, { merge: true }),
        ]);
        const tokens = Array.isArray(data.fcmTokens)
            ? data.fcmTokens.filter((t) => typeof t === "string" && t.length > 0)
            : [];
        if (tokens.length > 0) {
            await (0, messaging_1.getMessaging)()
                .sendEachForMulticast({
                tokens,
                notification: { title, body },
                data: { route: "subscription", type: "expiry_reminder" },
            })
                .catch((err) => {
                logger.warn("Expiry reminder FCM failed", {
                    uid: userDoc.id,
                    message: err instanceof Error ? err.message : String(err),
                });
            });
        }
        sentCount++;
    }
    logger.info("sendSubscriptionExpiryReminders completed", {
        scanned: expiringSnap.size,
        sentCount,
    });
});
//# sourceMappingURL=phonepeApi.js.map