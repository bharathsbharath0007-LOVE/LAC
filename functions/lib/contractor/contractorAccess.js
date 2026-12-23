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
exports.playBillingRtdnWebhook = exports.verifyPlaySubscription = exports.contractorPaymentWebhook = exports.createContractorUpiOrder = exports.getRedeemCodeStats = exports.redeemContractorCode = exports.startContractorTrial = exports.getContractorAccessStatus = void 0;
const crypto = __importStar(require("node:crypto"));
const firestore_1 = require("firebase-admin/firestore");
const logger = __importStar(require("firebase-functions/logger"));
const https_1 = require("firebase-functions/v2/https");
const config_1 = require("../config");
const razorpayPolicy_1 = require("../payments/razorpayPolicy");
const revenueCatClient_1 = require("../payments/revenueCatClient");
const accessPolicy_1 = require("./accessPolicy");
function safeSecretValue(secret) {
    try {
        return (secret.value() || "").trim();
    }
    catch {
        return "";
    }
}
/**
 * Generates a short-lived Google OAuth2 access token from a Google Play Console
 * Service Account JSON key (stored in Firebase Secret Manager) using Node built-in RSA-SHA256.
 */
async function getPlayDeveloperAccessToken(serviceAccountJson) {
    const parsed = JSON.parse(serviceAccountJson);
    if (!parsed.client_email || !parsed.private_key) {
        throw new Error("Invalid Google Play service account credentials.");
    }
    const nowSec = Math.floor(Date.now() / 1000);
    const header = Buffer.from(JSON.stringify({ alg: "RS256", typ: "JWT" })).toString("base64url");
    const claim = Buffer.from(JSON.stringify({
        iss: parsed.client_email,
        scope: "https://www.googleapis.com/auth/androidpublisher",
        aud: parsed.token_uri || "https://oauth2.googleapis.com/token",
        iat: nowSec,
        exp: nowSec + 3600,
    })).toString("base64url");
    const unsigned = `${header}.${claim}`;
    const signature = crypto
        .createSign("RSA-SHA256")
        .update(unsigned)
        .sign(parsed.private_key, "base64url");
    const assertion = `${unsigned}.${signature}`;
    const tokenRes = await fetch(parsed.token_uri || "https://oauth2.googleapis.com/token", {
        method: "POST",
        headers: { "Content-Type": "application/x-www-form-urlencoded" },
        body: new URLSearchParams({
            grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
            assertion,
        }),
    });
    if (!tokenRes.ok) {
        throw new Error(`Play OAuth token exchange failed (${tokenRes.status}).`);
    }
    const tokenJson = (await tokenRes.json());
    if (!tokenJson.access_token) {
        throw new Error("Play OAuth response missing access_token.");
    }
    return tokenJson.access_token;
}
async function fetchPlaySubscriptionV2(accessToken, purchaseToken) {
    const url = `https://androidpublisher.googleapis.com/androidpublisher/v3/applications/${encodeURIComponent(config_1.PLAY_PACKAGE_NAME)}/purchases/subscriptionsv2/tokens/${encodeURIComponent(purchaseToken)}`;
    const res = await fetch(url, {
        headers: { Authorization: `Bearer ${accessToken}` },
    });
    if (!res.ok) {
        throw new Error(`Play Developer API verification failed (${res.status}).`);
    }
    return (await res.json());
}
async function acknowledgePlaySubscription(accessToken, productId, purchaseToken) {
    const url = `https://androidpublisher.googleapis.com/androidpublisher/v3/applications/${encodeURIComponent(config_1.PLAY_PACKAGE_NAME)}/purchases/subscriptions/${encodeURIComponent(productId)}/tokens/${encodeURIComponent(purchaseToken)}:acknowledge`;
    const res = await fetch(url, {
        method: "POST",
        headers: {
            Authorization: `Bearer ${accessToken}`,
            "Content-Type": "application/json",
        },
        body: JSON.stringify({}),
    });
    if (!res.ok && res.status !== 204) {
        logger.warn("Play subscription acknowledge non-2xx", { status: res.status });
    }
}
/**
 * 1. Returns authoritative server time + Contractor access status.
 * Android UI uses `serverNowMs` to compute accurate countdowns without trusting device time.
 */
exports.getContractorAccessStatus = (0, https_1.onCall)({
    enforceAppCheck: true,
    region: "asia-south1",
}, async (request) => {
    if (!request.auth) {
        throw new https_1.HttpsError("unauthenticated", "Please sign in first.");
    }
    (0, config_1.ensureAdminApp)();
    const db = (0, config_1.getDb)();
    const nowMs = Date.now();
    const userSnap = await db.collection("users").doc(request.auth.uid).get();
    const userData = userSnap.data() ?? {};
    return (0, accessPolicy_1.evaluateContractorAccess)(userData, nowMs);
});
/**
 * 2. Starts a ONE-TIME 3-day (72-hour) free Contractor trial using SERVER time.
 * Enforces one trial per verified phone number forever via `trial_claims/{sha256(phone)}`,
 * blocking second trials even after account deletion, reinstall, or re-signup.
 */
exports.startContractorTrial = (0, https_1.onCall)({
    enforceAppCheck: true,
    region: "asia-south1",
    secrets: [config_1.REVENUECAT_SECRET_API_KEY],
}, async (request) => {
    if (!request.auth) {
        throw new https_1.HttpsError("unauthenticated", "Please sign in first.");
    }
    (0, config_1.ensureAdminApp)();
    const db = (0, config_1.getDb)();
    const uid = request.auth.uid;
    const nowMs = Date.now();
    const userRef = db.collection("users").doc(uid);
    const userSnap = await userRef.get();
    const userData = userSnap.data() ?? {};
    const authPhone = typeof request.auth.token.phone_number === "string"
        ? request.auth.token.phone_number
        : "";
    const reqPhone = typeof request.data?.phone === "string" ? request.data.phone : "";
    const storedPhone = String(userData.phone || userData.mobileNumber || "");
    const rawPhone = authPhone || storedPhone || reqPhone;
    const normalizedPhone = (0, config_1.normalizePhone)(rawPhone);
    const phoneHash = (0, accessPolicy_1.hashPhoneForTrialClaim)(normalizedPhone);
    const deviceHash = (0, razorpayPolicy_1.hashDeviceForTrialClaim)(typeof request.data?.deviceId === "string" ? request.data.deviceId : "");
    if (!normalizedPhone || !phoneHash) {
        throw new https_1.HttpsError("failed-precondition", "Add a valid 10-digit mobile number to start your one-time 3-day free Contractor trial.");
    }
    const claimRef = db.collection("trial_claims").doc(phoneHash);
    const phoneTrialRef = db.collection("trials").doc(`p_${phoneHash}`);
    const deviceTrialRef = deviceHash ? db.collection("trials").doc(`d_${deviceHash}`) : null;
    const trialEndsMs = (0, accessPolicy_1.computeTrialExpiryMs)(nowMs);
    let finalExpiryMs = trialEndsMs;
    await db.runTransaction(async (tx) => {
        const reads = [tx.get(userRef), tx.get(claimRef), tx.get(phoneTrialRef)];
        if (deviceTrialRef)
            reads.push(tx.get(deviceTrialRef));
        const snaps = await Promise.all(reads);
        const freshData = snaps[0].data() ?? {};
        if (freshData.trial_used === true || freshData.trial_started_at != null) {
            throw new https_1.HttpsError("already-exists", "Your free 3-day Contractor trial has already been used on this account.");
        }
        if (snaps[1].exists || snaps[2].exists) {
            throw new https_1.HttpsError("already-exists", "A free 3-day trial has already been claimed for this mobile number.");
        }
        if (deviceTrialRef && snaps[3]?.exists) {
            throw new https_1.HttpsError("already-exists", "A free 3-day trial has already been claimed on this device.");
        }
        const currentEval = (0, accessPolicy_1.evaluateContractorAccess)(freshData, nowMs);
        finalExpiryMs = Math.max(currentEval.expiresAtMs ?? 0, trialEndsMs);
        tx.set(claimRef, {
            phoneHash,
            uid,
            claimedAt: firestore_1.Timestamp.fromMillis(nowMs),
            trialEndsAt: firestore_1.Timestamp.fromMillis(trialEndsMs),
            createdAt: firestore_1.FieldValue.serverTimestamp(),
        });
        tx.set(phoneTrialRef, {
            type: "phone",
            uid,
            claimedAt: firestore_1.Timestamp.fromMillis(nowMs),
            trialEndsAt: firestore_1.Timestamp.fromMillis(trialEndsMs),
        });
        if (deviceTrialRef) {
            tx.set(deviceTrialRef, {
                type: "device",
                uid,
                claimedAt: firestore_1.Timestamp.fromMillis(nowMs),
                trialEndsAt: firestore_1.Timestamp.fromMillis(trialEndsMs),
            });
        }
        const planSource = currentEval.isPaidActive ? currentEval.planSource : "TRIAL";
        tx.set(userRef, {
            phone: normalizedPhone,
            mobileNumber: normalizedPhone,
            trial_started_at: firestore_1.Timestamp.fromMillis(nowMs),
            trial_used: true,
            contractor_expires_at: firestore_1.Timestamp.fromMillis(finalExpiryMs),
            plan_source: planSource,
            subscription: {
                ...(0, razorpayPolicy_1.buildSubscriptionField)({
                    status: currentEval.isPaidActive ? "active" : "trial",
                    source: planSource,
                    expiresAtMs: finalExpiryMs,
                    startedAtMs: nowMs,
                    planId: "trial_3d",
                    billingMode: "pay_once",
                }),
                expiresAt: firestore_1.Timestamp.fromMillis(finalExpiryMs),
                startedAt: firestore_1.Timestamp.fromMillis(nowMs),
                updatedAt: firestore_1.FieldValue.serverTimestamp(),
            },
            updatedAt: firestore_1.FieldValue.serverTimestamp(),
        }, { merge: true });
    });
    await (0, revenueCatClient_1.grantRevenueCatPromotional)({
        uid,
        apiKey: safeSecretValue(config_1.REVENUECAT_SECRET_API_KEY),
        endTimeMs: finalExpiryMs,
        duration: "three_day",
    });
    return {
        started: true,
        trialStartedAtMs: nowMs,
        contractorExpiresAtMs: finalExpiryMs,
        planSource: "TRIAL",
        serverNowMs: nowMs,
    };
});
/**
 * 3. Server-only Redeem Code verification & atomic 100-user 3-month unlock.
 * - Codes are stored ONLY as SHA-256 hashes in `redeem_codes/{codeHash}`.
 * - Case-insensitive and ignores extra spaces (leading, trailing, or internal).
 * - Raw codes are NEVER stored in the app bundle or logged.
 * - Rate-limited to 5 attempts per hour per user in `redeem_rate_limits/{uid}`.
 * - Enforces ONE redemption per user ID (`claims/{uid}`) AND per phone number
 *   (`phone_claims/{phoneHash}`) plus the 100-user cap (`usedCount < maxUses`)
 *   inside ONE atomic Firestore transaction so concurrent users cannot exceed 100.
 */
exports.redeemContractorCode = (0, https_1.onCall)({
    enforceAppCheck: true,
    region: "asia-south1",
    secrets: [config_1.REVENUECAT_SECRET_API_KEY],
}, async (request) => {
    if (!request.auth) {
        throw new https_1.HttpsError("unauthenticated", "Please sign in first.");
    }
    const rawCode = typeof request.data?.code === "string" ? request.data.code : "";
    const codeHash = (0, accessPolicy_1.hashRedeemCode)(rawCode);
    if (!codeHash) {
        throw new https_1.HttpsError("invalid-argument", config_1.REDEEM_MSG_INVALID);
    }
    (0, config_1.ensureAdminApp)();
    const db = (0, config_1.getDb)();
    const uid = request.auth.uid;
    const nowMs = Date.now();
    const rateRef = db.collection("redeem_rate_limits").doc(uid);
    const codeRef = db.collection("redeem_codes").doc(codeHash);
    const userClaimRef = codeRef.collection("claims").doc(uid);
    const userRef = db.collection("users").doc(uid);
    const logRef = db.collection("redeem_code_logs").doc();
    // Enforce 5 attempts/hour/user before checking the code hash.
    const rateCheck = await db.runTransaction(async (tx) => {
        const rateSnap = await tx.get(rateRef);
        const rateData = rateSnap.data() ?? {};
        const decision = (0, accessPolicy_1.evaluateRedeemRateLimit)({
            attempts: typeof rateData.attempts === "number" ? rateData.attempts : 0,
            windowStartMs: (0, config_1.toMillis)(rateData.windowStartAt),
            nowMs,
        });
        if (!decision.allowed) {
            return decision;
        }
        tx.set(rateRef, {
            uid,
            attempts: decision.attemptsInWindow,
            windowStartAt: firestore_1.Timestamp.fromMillis(decision.windowStartMs),
            updatedAt: firestore_1.FieldValue.serverTimestamp(),
        }, { merge: true });
        return decision;
    });
    if (!rateCheck.allowed) {
        throw new https_1.HttpsError("resource-exhausted", `Too many attempts. Please wait ${Math.ceil(rateCheck.retryAfterSeconds / 60)} minute(s) and try again.`);
    }
    const authPhone = typeof request.auth.token.phone_number === "string"
        ? request.auth.token.phone_number
        : "";
    let subscriptionStartMs = nowMs;
    let unlockedUntilMs = 0;
    let nextUsedCount = 0;
    let resolvedMaxUses = config_1.REDEEM_OFFER_MAX_USERS;
    await db.runTransaction(async (tx) => {
        const [codeSnap, userSnap, userClaimSnap] = await Promise.all([
            tx.get(codeRef),
            tx.get(userRef),
            tx.get(userClaimRef),
        ]);
        const userData = userSnap.data() ?? {};
        const rawPhone = authPhone || String(userData.phone || userData.mobileNumber || "");
        const phoneHash = (0, accessPolicy_1.hashPhoneForRedeemClaim)(rawPhone);
        const phoneClaimRef = phoneHash
            ? codeRef.collection("phone_claims").doc(phoneHash)
            : null;
        const phoneClaimSnap = phoneClaimRef ? await tx.get(phoneClaimRef) : null;
        const codeData = codeSnap.data() ?? {};
        const usedCount = typeof codeData.usedCount === "number" ? codeData.usedCount : 0;
        const maxUses = typeof codeData.maxUses === "number"
            ? codeData.maxUses
            : codeData.maxUses === null
                ? null
                : config_1.REDEEM_OFFER_MAX_USERS;
        const decision = (0, accessPolicy_1.evaluateRedeemTransactionDecision)({
            codeExists: codeSnap.exists,
            active: codeData.active === true,
            expiresAtMs: (0, config_1.toMillis)(codeData.expiresAt),
            usedCount,
            maxUses,
            alreadyClaimedByUser: userClaimSnap.exists,
            alreadyClaimedByPhone: Boolean(phoneClaimSnap?.exists),
            nowMs,
        });
        if (!decision.allowed) {
            throw new https_1.HttpsError(decision.errorCode || "failed-precondition", decision.message);
        }
        const durationDays = typeof codeData.durationDays === "number" && codeData.durationDays > 0
            ? codeData.durationDays
            : config_1.CONTRACTOR_PLAN_DAYS;
        const currentEval = (0, accessPolicy_1.evaluateContractorAccess)(userData, nowMs);
        subscriptionStartMs =
            currentEval.isActive && currentEval.expiresAtMs && currentEval.expiresAtMs > nowMs
                ? nowMs
                : nowMs;
        unlockedUntilMs = (0, accessPolicy_1.computeRenewalExpiryMs)(currentEval.expiresAtMs, nowMs, durationDays);
        nextUsedCount = decision.nextUsedCount ?? usedCount + 1;
        resolvedMaxUses = decision.maxUses ?? maxUses;
        tx.update(codeRef, {
            usedCount: nextUsedCount,
            lastUsedAt: firestore_1.Timestamp.fromMillis(nowMs),
            updatedAt: firestore_1.FieldValue.serverTimestamp(),
        });
        tx.set(userClaimRef, {
            uid,
            phoneHash: phoneHash || null,
            subscriptionStartAt: firestore_1.Timestamp.fromMillis(subscriptionStartMs),
            subscriptionEndAt: firestore_1.Timestamp.fromMillis(unlockedUntilMs),
            redeemedAt: firestore_1.Timestamp.fromMillis(nowMs),
        });
        if (phoneClaimRef && phoneHash) {
            tx.set(phoneClaimRef, {
                uid,
                phoneHash,
                redeemedAt: firestore_1.Timestamp.fromMillis(nowMs),
            });
        }
        tx.set(userRef, {
            subscription_started_at: firestore_1.Timestamp.fromMillis(subscriptionStartMs),
            contractor_expires_at: firestore_1.Timestamp.fromMillis(unlockedUntilMs),
            plan_source: "REDEEM_CODE",
            subscription: {
                ...(0, razorpayPolicy_1.buildSubscriptionField)({
                    status: "active",
                    source: "REDEEM_CODE",
                    expiresAtMs: unlockedUntilMs,
                    startedAtMs: subscriptionStartMs,
                    planId: "redeem_code",
                    billingMode: "pay_once",
                }),
                expiresAt: firestore_1.Timestamp.fromMillis(unlockedUntilMs),
                startedAt: firestore_1.Timestamp.fromMillis(subscriptionStartMs),
                updatedAt: firestore_1.FieldValue.serverTimestamp(),
            },
            updatedAt: firestore_1.FieldValue.serverTimestamp(),
        }, { merge: true });
        tx.set(logRef, {
            uid,
            codeHashPrefix: codeHash.slice(0, 12),
            usedCountAfter: nextUsedCount,
            durationDays,
            previousExpiresAt: currentEval.expiresAtMs
                ? firestore_1.Timestamp.fromMillis(currentEval.expiresAtMs)
                : null,
            subscriptionStartAt: firestore_1.Timestamp.fromMillis(subscriptionStartMs),
            newExpiresAt: firestore_1.Timestamp.fromMillis(unlockedUntilMs),
            redeemedAt: firestore_1.Timestamp.fromMillis(nowMs),
        });
    });
    await (0, revenueCatClient_1.grantRevenueCatPromotional)({
        uid,
        apiKey: safeSecretValue(config_1.REVENUECAT_SECRET_API_KEY),
        endTimeMs: unlockedUntilMs,
    });
    return {
        unlocked: true,
        message: config_1.REDEEM_MSG_SUCCESS,
        subscriptionStartMs,
        contractorExpiresAtMs: unlockedUntilMs,
        planSource: "REDEEM_CODE",
        redeemedCount: nextUsedCount,
        maxUses: resolvedMaxUses,
        serverNowMs: nowMs,
        remainingAttemptsThisHour: rateCheck.remainingAttempts,
    };
});
/**
 * 3b. Admin stats endpoint showing how many users have redeemed a code (`X / 100`).
 * Accessible ONLY to Firebase custom-claim admins (`token.admin === true`)
 * or callers supplying the `ADMIN_STATS_KEY` secret. Never returns raw codes.
 */
exports.getRedeemCodeStats = (0, https_1.onCall)({
    enforceAppCheck: true,
    region: "asia-south1",
    secrets: [config_1.ADMIN_STATS_KEY],
}, async (request) => {
    if (!request.auth) {
        throw new https_1.HttpsError("unauthenticated", "Please sign in first.");
    }
    const isAdminClaim = request.auth.token.admin === true;
    const suppliedKey = typeof request.data?.adminKey === "string" ? request.data.adminKey.trim() : "";
    const configuredKey = safeSecretValue(config_1.ADMIN_STATS_KEY);
    const hasValidKey = Boolean(configuredKey) &&
        Boolean(suppliedKey) &&
        (0, config_1.timingSafeEquals)(suppliedKey, configuredKey);
    if (!isAdminClaim && !hasValidKey) {
        throw new https_1.HttpsError("permission-denied", "Admin access required.");
    }
    (0, config_1.ensureAdminApp)();
    const db = (0, config_1.getDb)();
    const rawCode = typeof request.data?.code === "string" ? request.data.code : "";
    const targetHash = rawCode ? (0, accessPolicy_1.hashRedeemCode)(rawCode) : null;
    const docs = targetHash
        ? [await db.collection("redeem_codes").doc(targetHash).get()].filter((d) => d.exists)
        : (await db.collection("redeem_codes").limit(20).get()).docs;
    const codes = docs.map((doc) => {
        const data = doc.data() ?? {};
        const usedCount = typeof data.usedCount === "number" ? data.usedCount : 0;
        const maxUses = typeof data.maxUses === "number" ? data.maxUses : config_1.REDEEM_OFFER_MAX_USERS;
        return {
            codeHashPrefix: doc.id.slice(0, 12),
            label: String(data.label || ""),
            active: data.active === true,
            usedCount,
            maxUses,
            remainingSlots: Math.max(0, maxUses - usedCount),
            summary: `${usedCount} / ${maxUses}`,
            durationDays: typeof data.durationDays === "number" ? data.durationDays : config_1.CONTRACTOR_PLAN_DAYS,
        };
    });
    return {
        codes,
        serverNowMs: Date.now(),
    };
});
/**
 * 4. Creates a per-order ₹49 INR UPI order (`contractor_orders/{orderId}`).
 * - When Cashfree PG secrets (`CASHFREE_APP_ID`, `CASHFREE_SECRET_KEY`) are configured,
 *   creates a real Cashfree PG order & UPI intent/QR session so payment auto-unlocks via
 *   the signed `contractorPaymentWebhook`.
 * - When Cashfree PG secrets are NOT configured yet, honestly returns `gatewayConfigured: false`
 *   along with the per-order `upi://pay?pa=6363345412@ybl&pn=TAVORYA&am=49&cu=INR&tr=orderId` URI
 *   and NEVER fakes automatic unlock.
 */
exports.createContractorUpiOrder = (0, https_1.onCall)({
    enforceAppCheck: true,
    region: "asia-south1",
    secrets: [config_1.CASHFREE_APP_ID, config_1.CASHFREE_SECRET_KEY],
}, async (request) => {
    if (!request.auth) {
        throw new https_1.HttpsError("unauthenticated", "Please sign in first.");
    }
    (0, config_1.ensureAdminApp)();
    const db = (0, config_1.getDb)();
    const uid = request.auth.uid;
    const nowMs = Date.now();
    const randomHex = crypto.randomBytes(4).toString("hex");
    const orderId = `TAV_C_${nowMs}_${randomHex}`.slice(0, 40);
    const userSnap = await db.collection("users").doc(uid).get();
    const userData = userSnap.data() ?? {};
    const customerName = String(userData.displayName || "TAVORYA Contractor").slice(0, 80);
    const customerEmail = String(userData.email || request.auth.token.email || `${uid}@tavorya.app`);
    const rawPhone = String(userData.phone || userData.mobileNumber || "9999999999").replace(/[^0-9]/g, "");
    const customerPhone = rawPhone.length >= 10 ? rawPhone.slice(-10) : "9999999999";
    const fallbackUpiUri = (0, accessPolicy_1.buildUpiIntentUri)({
        orderId,
        amountInr: config_1.CONTRACTOR_PRICE_INR,
        note: `TAVORYA Contractor 3M Plan (${orderId})`,
        vpa: config_1.UPI_PAYEE_VPA,
        payeeName: config_1.UPI_PAYEE_NAME,
    });
    const cfAppId = safeSecretValue(config_1.CASHFREE_APP_ID);
    const cfSecret = safeSecretValue(config_1.CASHFREE_SECRET_KEY);
    let gatewayConfigured = false;
    let paymentSessionId = "";
    let upiIntentUri = fallbackUpiUri;
    let qrPayload = fallbackUpiUri;
    let gatewayNotice = "Direct personal UPI (6363345412@ybl) cannot send automatic payment confirmation to the server. Configure Cashfree PG secrets in Firebase Secret Manager for instant webhook auto-unlock, or use Google Play Billing / a Redeem Code.";
    if (cfAppId && cfSecret) {
        try {
            const orderRes = await fetch(`${config_1.CASHFREE_API_BASE}/orders`, {
                method: "POST",
                headers: {
                    "Content-Type": "application/json",
                    "x-api-version": "2023-08-01",
                    "x-client-id": cfAppId,
                    "x-client-secret": cfSecret,
                },
                body: JSON.stringify({
                    order_id: orderId,
                    order_amount: config_1.CONTRACTOR_PRICE_INR,
                    order_currency: "INR",
                    customer_details: {
                        customer_id: uid.replace(/[^a-zA-Z0-9_-]/g, "_").slice(0, 48),
                        customer_name: customerName,
                        customer_email: customerEmail,
                        customer_phone: customerPhone,
                    },
                    order_note: "TAVORYA Contractor 3-Month Access",
                }),
            });
            if (orderRes.ok) {
                const orderJson = (await orderRes.json());
                paymentSessionId = String(orderJson.payment_session_id || "");
                if (paymentSessionId) {
                    // Request UPI link + QR payload from Cashfree Pay Order API
                    const payRes = await fetch(`${config_1.CASHFREE_API_BASE}/orders/sessions`, {
                        method: "POST",
                        headers: {
                            "Content-Type": "application/json",
                            "x-api-version": "2023-08-01",
                        },
                        body: JSON.stringify({
                            payment_session_id: paymentSessionId,
                            payment_method: {
                                upi: {
                                    channel: "link",
                                },
                            },
                        }),
                    });
                    if (payRes.ok) {
                        const payJson = (await payRes.json());
                        const gatewayUri = payJson.data?.payload?.default ||
                            payJson.data?.payload?.gpay ||
                            payJson.data?.payload?.phonepe;
                        if (gatewayUri) {
                            upiIntentUri = gatewayUri;
                            qrPayload = gatewayUri;
                        }
                    }
                    gatewayConfigured = true;
                    gatewayNotice =
                        "Verified Cashfree UPI order created. Your Contractor access unlocks automatically within seconds of payment.";
                }
            }
            else {
                logger.warn("Cashfree order creation returned non-2xx", {
                    status: orderRes.status,
                    orderId,
                });
            }
        }
        catch (err) {
            logger.error("Cashfree order creation failed", {
                orderId,
                message: err instanceof Error ? err.message : String(err),
            });
        }
    }
    await db.collection("contractor_orders").doc(orderId).set({
        orderId,
        uid,
        amountInr: config_1.CONTRACTOR_PRICE_INR,
        currency: "INR",
        planDays: config_1.CONTRACTOR_PLAN_DAYS,
        provider: gatewayConfigured ? "CASHFREE_UPI" : "PERSONAL_UPI_FALLBACK",
        paymentSessionId: paymentSessionId || null,
        status: "CREATED",
        createdAt: firestore_1.Timestamp.fromMillis(nowMs),
        updatedAt: firestore_1.FieldValue.serverTimestamp(),
    });
    return {
        orderId,
        amountInr: config_1.CONTRACTOR_PRICE_INR,
        currency: "INR",
        upiVpa: config_1.UPI_PAYEE_VPA,
        upiIntentUri,
        qrPayload,
        gatewayConfigured,
        gatewayNotice,
        serverNowMs: nowMs,
    };
});
/**
 * 5. Signed Cashfree PG Webhook — ONLY authoritative unlock path for UPI/QR payments.
 * - Verifies HMAC-SHA256 signature (`x-webhook-signature` + `x-webhook-timestamp` over raw body).
 * - Matches `orderId` in `contractor_orders/{orderId}` and verifies exact ₹49 INR paid amount.
 * - Strictly idempotent: repeated webhook deliveries are safe no-ops.
 */
exports.contractorPaymentWebhook = (0, https_1.onRequest)({
    region: "asia-south1",
    cors: false,
    secrets: [config_1.CASHFREE_WEBHOOK_SECRET],
}, async (req, res) => {
    if (req.method !== "POST") {
        res.status(405).json({ error: "Method Not Allowed" });
        return;
    }
    const secret = safeSecretValue(config_1.CASHFREE_WEBHOOK_SECRET);
    const rawBody = req.rawBody ? req.rawBody.toString("utf8") : JSON.stringify(req.body || {});
    const signature = String(req.headers["x-webhook-signature"] || "");
    const timestamp = String(req.headers["x-webhook-timestamp"] || "");
    if (!(0, accessPolicy_1.verifyCashfreeWebhookSignature)({ rawBody, timestamp, signature, secret })) {
        logger.warn("Rejected Cashfree webhook with invalid HMAC signature");
        res.status(401).json({ error: "Invalid webhook signature" });
        return;
    }
    const verification = (0, accessPolicy_1.validateCashfreePaidWebhookPayload)(req.body, config_1.CONTRACTOR_PRICE_INR);
    if (!verification.valid || !verification.orderId) {
        logger.info("Ignored non-qualifying Cashfree webhook", {
            reason: verification.reason,
            orderId: verification.orderId,
        });
        res.status(200).json({ ok: true, ignored: true, reason: verification.reason });
        return;
    }
    (0, config_1.ensureAdminApp)();
    const db = (0, config_1.getDb)();
    const nowMs = Date.now();
    const orderRef = db.collection("contractor_orders").doc(verification.orderId);
    try {
        let alreadyProcessed = false;
        let unlockedUntilMs = 0;
        await db.runTransaction(async (tx) => {
            const orderSnap = await tx.get(orderRef);
            if (!orderSnap.exists) {
                throw new Error(`Unknown order ${verification.orderId}`);
            }
            const orderData = orderSnap.data() ?? {};
            if (orderData.status === "UNLOCKED") {
                alreadyProcessed = true;
                return;
            }
            const expectedAmount = typeof orderData.amountInr === "number" ? orderData.amountInr : config_1.CONTRACTOR_PRICE_INR;
            if (Math.abs((verification.amountInr ?? 0) - expectedAmount) >= 0.01) {
                throw new Error("Order amount mismatch");
            }
            const uid = String(orderData.uid || "").trim();
            if (!uid) {
                throw new Error("Order missing uid");
            }
            const userRef = db.collection("users").doc(uid);
            const userSnap = await tx.get(userRef);
            const userData = userSnap.data() ?? {};
            const currentEval = (0, accessPolicy_1.evaluateContractorAccess)(userData, nowMs);
            const planDays = typeof orderData.planDays === "number" && orderData.planDays > 0
                ? orderData.planDays
                : config_1.CONTRACTOR_PLAN_DAYS;
            unlockedUntilMs = (0, accessPolicy_1.computeRenewalExpiryMs)(currentEval.expiresAtMs, nowMs, planDays);
            tx.update(orderRef, {
                status: "UNLOCKED",
                gatewayPaymentId: verification.paymentId || null,
                unlockedUntil: firestore_1.Timestamp.fromMillis(unlockedUntilMs),
                webhookProcessedAt: firestore_1.Timestamp.fromMillis(nowMs),
                updatedAt: firestore_1.FieldValue.serverTimestamp(),
            });
            tx.set(userRef, {
                contractor_expires_at: firestore_1.Timestamp.fromMillis(unlockedUntilMs),
                plan_source: "GATEWAY_UPI",
                updatedAt: firestore_1.FieldValue.serverTimestamp(),
            }, { merge: true });
        });
        res.status(200).json({
            ok: true,
            idempotentReplay: alreadyProcessed,
            contractorExpiresAtMs: unlockedUntilMs || null,
        });
    }
    catch (err) {
        logger.error("Failed processing Cashfree webhook", {
            orderId: verification.orderId,
            message: err instanceof Error ? err.message : String(err),
        });
        res.status(400).json({ error: "Webhook processing failed" });
    }
});
/**
 * 6. Server-side Google Play Billing subscription verification.
 * Verifies the purchase token directly with Google Play Developer API (`subscriptionsv2`),
 * acknowledges if needed, stores token ownership idempotently in `play_purchases/{tokenHash}`,
 * and updates `users/{uid}.contractor_expires_at`.
 */
exports.verifyPlaySubscription = (0, https_1.onCall)({
    enforceAppCheck: true,
    region: "asia-south1",
    secrets: [config_1.PLAY_SERVICE_ACCOUNT_JSON],
}, async (request) => {
    if (!request.auth) {
        throw new https_1.HttpsError("unauthenticated", "Please sign in first.");
    }
    const purchaseToken = typeof request.data?.purchaseToken === "string"
        ? request.data.purchaseToken.trim()
        : "";
    const productId = typeof request.data?.productId === "string" && request.data.productId.trim()
        ? request.data.productId.trim()
        : config_1.PLAY_SUBSCRIPTION_PRODUCT_ID;
    if (!purchaseToken || purchaseToken.length < 16 || purchaseToken.length > 1024) {
        throw new https_1.HttpsError("invalid-argument", "Invalid Google Play purchase token.");
    }
    if (productId !== config_1.PLAY_SUBSCRIPTION_PRODUCT_ID) {
        throw new https_1.HttpsError("invalid-argument", "Unsupported subscription product ID.");
    }
    const serviceAccountJson = safeSecretValue(config_1.PLAY_SERVICE_ACCOUNT_JSON);
    if (!serviceAccountJson) {
        throw new https_1.HttpsError("failed-precondition", "Google Play server verification is not configured yet. Add PLAY_SERVICE_ACCOUNT_JSON in Firebase Secret Manager.");
    }
    (0, config_1.ensureAdminApp)();
    const db = (0, config_1.getDb)();
    const uid = request.auth.uid;
    const nowMs = Date.now();
    let accessToken;
    let playApiBody;
    try {
        accessToken = await getPlayDeveloperAccessToken(serviceAccountJson);
        playApiBody = await fetchPlaySubscriptionV2(accessToken, purchaseToken);
    }
    catch (err) {
        logger.error("Play Developer API verification error", {
            uid,
            message: err instanceof Error ? err.message : String(err),
        });
        throw new https_1.HttpsError("unavailable", "Could not verify your Google Play purchase right now. Please try again.");
    }
    const evalPlay = (0, accessPolicy_1.evaluatePlaySubscriptionState)(playApiBody, nowMs);
    if (!evalPlay.isActive || !evalPlay.expiryTimeMs) {
        throw new https_1.HttpsError("failed-precondition", `Google Play subscription is not active (${evalPlay.subscriptionState || "UNKNOWN"}).`);
    }
    if (evalPlay.needsAcknowledge) {
        await acknowledgePlaySubscription(accessToken, productId, purchaseToken);
    }
    const tokenHash = (0, config_1.sha256Hex)(purchaseToken);
    const purchaseRef = db.collection("play_purchases").doc(tokenHash);
    const userRef = db.collection("users").doc(uid);
    let finalExpiryMs = evalPlay.expiryTimeMs;
    await db.runTransaction(async (tx) => {
        const [purchaseSnap, userSnap] = await Promise.all([
            tx.get(purchaseRef),
            tx.get(userRef),
        ]);
        if (purchaseSnap.exists) {
            const existingUid = String(purchaseSnap.data()?.uid || "");
            if (existingUid && existingUid !== uid) {
                throw new https_1.HttpsError("permission-denied", "This Google Play purchase is already linked to another account.");
            }
        }
        const userData = userSnap.data() ?? {};
        const currentEval = (0, accessPolicy_1.evaluateContractorAccess)(userData, nowMs);
        // Never shorten an already-longer expiry (e.g., overlapping trial or redeem time).
        finalExpiryMs = Math.max(currentEval.expiresAtMs ?? 0, evalPlay.expiryTimeMs);
        tx.set(purchaseRef, {
            tokenHash,
            uid,
            productId,
            subscriptionState: evalPlay.subscriptionState,
            expiryTime: firestore_1.Timestamp.fromMillis(evalPlay.expiryTimeMs),
            verifiedAt: firestore_1.Timestamp.fromMillis(nowMs),
            updatedAt: firestore_1.FieldValue.serverTimestamp(),
        }, { merge: true });
        tx.set(userRef, {
            contractor_expires_at: firestore_1.Timestamp.fromMillis(finalExpiryMs),
            plan_source: "PLAY_BILLING",
            updatedAt: firestore_1.FieldValue.serverTimestamp(),
        }, { merge: true });
    });
    return {
        verified: true,
        contractorExpiresAtMs: finalExpiryMs,
        planSource: "PLAY_BILLING",
        subscriptionState: evalPlay.subscriptionState,
        serverNowMs: nowMs,
    };
});
/**
 * 7. Google Play Real-Time Developer Notifications (RTDN) Pub/Sub Push Webhook.
 * Handles renewals (`SUBSCRIPTION_RENEWED`) and revocations/refunds (`SUBSCRIPTION_REVOKED`,
 * `SUBSCRIPTION_EXPIRED`) automatically in Firestore.
 */
exports.playBillingRtdnWebhook = (0, https_1.onRequest)({
    region: "asia-south1",
    cors: false,
    secrets: [config_1.PLAY_SERVICE_ACCOUNT_JSON],
}, async (req, res) => {
    if (req.method !== "POST") {
        res.status(405).json({ error: "Method Not Allowed" });
        return;
    }
    const messageData = req.body?.message?.data;
    if (typeof messageData !== "string" || !messageData) {
        res.status(400).json({ error: "Missing Pub/Sub message data" });
        return;
    }
    let decoded;
    try {
        decoded = JSON.parse(Buffer.from(messageData, "base64").toString("utf8"));
    }
    catch {
        res.status(400).json({ error: "Malformed Pub/Sub payload" });
        return;
    }
    const subNotif = decoded.subscriptionNotification;
    if (!subNotif?.purchaseToken || decoded.packageName !== config_1.PLAY_PACKAGE_NAME) {
        res.status(200).json({ ok: true, ignored: true });
        return;
    }
    const serviceAccountJson = safeSecretValue(config_1.PLAY_SERVICE_ACCOUNT_JSON);
    if (!serviceAccountJson) {
        res.status(503).json({ error: "Play service account not configured" });
        return;
    }
    (0, config_1.ensureAdminApp)();
    const db = (0, config_1.getDb)();
    const nowMs = Date.now();
    const tokenHash = (0, config_1.sha256Hex)(subNotif.purchaseToken);
    const purchaseRef = db.collection("play_purchases").doc(tokenHash);
    const purchaseSnap = await purchaseRef.get();
    if (!purchaseSnap.exists) {
        res.status(200).json({ ok: true, ignored: "unknown_purchase_token" });
        return;
    }
    const uid = String(purchaseSnap.data()?.uid || "");
    if (!uid) {
        res.status(200).json({ ok: true, ignored: "missing_uid" });
        return;
    }
    try {
        const accessToken = await getPlayDeveloperAccessToken(serviceAccountJson);
        const apiBody = await fetchPlaySubscriptionV2(accessToken, subNotif.purchaseToken);
        const evalPlay = (0, accessPolicy_1.evaluatePlaySubscriptionState)(apiBody, nowMs);
        const notifType = subNotif.notificationType ?? 0;
        const isImmediateRevoke = notifType === 12 || notifType === 13 || evalPlay.isRevoked;
        await db.runTransaction(async (tx) => {
            const userRef = db.collection("users").doc(uid);
            if (isImmediateRevoke) {
                tx.set(userRef, {
                    contractor_expires_at: firestore_1.Timestamp.fromMillis(nowMs),
                    plan_source: "PLAY_BILLING",
                    updatedAt: firestore_1.FieldValue.serverTimestamp(),
                }, { merge: true });
            }
            else if (evalPlay.isActive && evalPlay.expiryTimeMs) {
                tx.set(userRef, {
                    contractor_expires_at: firestore_1.Timestamp.fromMillis(evalPlay.expiryTimeMs),
                    plan_source: "PLAY_BILLING",
                    updatedAt: firestore_1.FieldValue.serverTimestamp(),
                }, { merge: true });
            }
            tx.set(purchaseRef, {
                subscriptionState: evalPlay.subscriptionState,
                lastNotificationType: notifType,
                expiryTime: evalPlay.expiryTimeMs
                    ? firestore_1.Timestamp.fromMillis(evalPlay.expiryTimeMs)
                    : null,
                updatedAt: firestore_1.FieldValue.serverTimestamp(),
            }, { merge: true });
        });
        res.status(200).json({ ok: true, state: evalPlay.subscriptionState });
    }
    catch (err) {
        logger.error("Play RTDN webhook failed", {
            message: err instanceof Error ? err.message : String(err),
        });
        res.status(500).json({ error: "RTDN processing error" });
    }
});
//# sourceMappingURL=contractorAccess.js.map