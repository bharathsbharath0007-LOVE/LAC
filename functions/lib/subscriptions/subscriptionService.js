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
exports.reconcilePendingSubscriptionOrders = exports.razorpayWebhook = exports.verifySubscriptionOrderStatus = exports.verifyPayment = exports.createUpiQr = exports.createOrder = exports.createSubscriptionOrder = exports.startFreeTrial = exports.getSubscriptionPlans = void 0;
exports.writeRoleEntitlementAndInvoice = writeRoleEntitlementAndInvoice;
const firestore_1 = require("firebase-admin/firestore");
const logger = __importStar(require("firebase-functions/logger"));
const https_1 = require("firebase-functions/v2/https");
const scheduler_1 = require("firebase-functions/v2/scheduler");
const config_1 = require("../config");
const routeNotification_1 = require("../notifications/routeNotification");
const subscriptionPolicy_1 = require("./subscriptionPolicy");
const RAZORPAY_API_BASE = "https://api.razorpay.com/v1";
async function isManualUtrFallbackEnabled() {
    if ((process.env.ENABLE_MANUAL_UTR_FALLBACK || "").trim().toLowerCase() === "true") {
        return true;
    }
    try {
        const cfgSnap = await (0, config_1.getDb)().collection("app_config").doc("payments").get();
        return cfgSnap.exists && cfgSnap.data()?.enableManualUtrFallback === true;
    }
    catch {
        return false;
    }
}
async function writeRoleEntitlementAndInvoice(params) {
    const db = (0, config_1.getDb)();
    const nowMs = params.nowMs ?? Date.now();
    const userRef = db.collection("users").doc(params.uid);
    const subDocRef = db.collection("subscriptions").doc(params.uid);
    const accessField = params.role === "CONTRACTOR" ? "contractorAccessUntil" : "labourAccessUntil";
    const canonicalSource = (0, subscriptionPolicy_1.toCanonicalBillingSource)(params.source);
    const gstin = (process.env.MERCHANT_GSTIN || "").trim();
    const gst = (0, subscriptionPolicy_1.computeGstBreakdown)(params.amountPaise, gstin.length > 0);
    const dateObj = new Date(nowMs);
    const yearMonth = `${dateObj.getUTCFullYear()}-${String(dateObj.getUTCMonth() + 1).padStart(2, "0")}`;
    const year = String(dateObj.getUTCFullYear());
    const invoiceNumber = (0, subscriptionPolicy_1.buildInvoiceNumber)(nowMs, `${params.uid}:${params.externalRef}`);
    const invoiceId = `inv_${(0, config_1.sha256Hex)(`${params.source}:${params.externalRef}:${params.uid}`).slice(0, 24)}`;
    let finalEndAtMs = nowMs;
    await db.runTransaction(async (tx) => {
        const [userSnap, subSnap] = await Promise.all([tx.get(userRef), tx.get(subDocRef)]);
        const userData = userSnap.data() ?? {};
        const subData = subSnap.data() ?? {};
        const existingEntitlement = (0, subscriptionPolicy_1.evaluateRoleEntitlement)(userData, params.role, nowMs);
        const existingSourcesRaw = subData.sources?.[params.role] ?? {};
        const mergedSourcesMs = {
            play: (0, config_1.toMillis)(existingSourcesRaw.play) ?? 0,
            razorpay: (0, config_1.toMillis)(existingSourcesRaw.razorpay) ?? 0,
            redeem: (0, config_1.toMillis)(existingSourcesRaw.redeem) ?? 0,
            trial: (0, config_1.toMillis)(existingSourcesRaw.trial) ?? 0,
            manual_utr: (0, config_1.toMillis)(existingSourcesRaw.manual_utr) ?? 0,
        };
        const currentMaxMs = Math.max(existingEntitlement.hasAccess ? existingEntitlement.endAtMs : 0, (0, subscriptionPolicy_1.computeMergedAccessExpiry)(mergedSourcesMs, nowMs).latestExpiryMs);
        const sourceExpiryMs = typeof params.overrideEndAtMs === "number" && params.overrideEndAtMs > nowMs
            ? params.overrideEndAtMs
            : (0, subscriptionPolicy_1.computeExtendedExpiryMs)(currentMaxMs > nowMs ? currentMaxMs : null, params.durationDays, nowMs);
        mergedSourcesMs[canonicalSource] = Math.max(mergedSourcesMs[canonicalSource] ?? 0, sourceExpiryMs);
        const merged = (0, subscriptionPolicy_1.computeMergedAccessExpiry)(mergedSourcesMs, nowMs);
        finalEndAtMs = Math.max(sourceExpiryMs, merged.latestExpiryMs);
        const status = params.source === "FREE_TRIAL" ? "TRIAL" : "ACTIVE";
        const endTs = firestore_1.Timestamp.fromMillis(finalEndAtMs);
        const sourceEndTs = firestore_1.Timestamp.fromMillis(sourceExpiryMs);
        tx.set(userRef, {
            [accessField]: endTs,
            entitlements: {
                [params.role]: {
                    active: finalEndAtMs > nowMs,
                    status,
                    planId: params.planId,
                    source: canonicalSource,
                    expiresAt: endTs,
                    updatedAt: firestore_1.FieldValue.serverTimestamp(),
                },
            },
            subscriptions: {
                [params.role]: {
                    role: params.role,
                    status,
                    planId: params.planId,
                    billingCycle: params.billingCycle,
                    source: params.source,
                    canonicalSource: merged.bestSource,
                    startAt: firestore_1.Timestamp.fromMillis(nowMs),
                    endAt: endTs,
                    autoRenewing: params.autoRenewing,
                    willCancelAtEnd: false,
                    gracePeriodUntil: null,
                    expiry3DayNotified: false,
                    lastPaymentRef: params.externalRef,
                    updatedAt: firestore_1.FieldValue.serverTimestamp(),
                },
            },
            updatedAt: firestore_1.FieldValue.serverTimestamp(),
        }, { merge: true });
        // Canonical subscriptions/{uid} document shared across Play Billing, Razorpay, and Redeem Code.
        // Rule: when multiple sources exist, effective access = the latest expiry.
        tx.set(subDocRef, {
            uid: params.uid,
            role: params.role,
            status,
            planId: params.planId,
            billingCycle: params.billingCycle,
            source: merged.bestSource,
            lastGrantedSource: canonicalSource,
            expiresAt: endTs,
            expiry3DayNotified: false,
            roles: {
                [params.role]: {
                    role: params.role,
                    status,
                    planId: params.planId,
                    billingCycle: params.billingCycle,
                    source: merged.bestSource,
                    expiresAt: endTs,
                    autoRenewing: params.autoRenewing,
                    lastPaymentRef: params.externalRef,
                    updatedAt: firestore_1.FieldValue.serverTimestamp(),
                },
            },
            sources: {
                [params.role]: {
                    [canonicalSource]: sourceEndTs,
                },
            },
            updatedAt: firestore_1.FieldValue.serverTimestamp(),
        }, { merge: true });
        if (params.source !== "FREE_TRIAL") {
            const invRef = db.collection("subscription_invoices").doc(invoiceId);
            tx.set(invRef, {
                invoiceId,
                invoiceNumber,
                userId: params.uid,
                userName: String(userData.displayName || ""),
                userEmail: String(userData.email || ""),
                role: params.role,
                planId: params.planId,
                billingCycle: params.billingCycle,
                source: params.source,
                canonicalSource,
                merchantName: config_1.PAYEE_DISPLAY_NAME,
                merchantGstin: gstin,
                currency: "INR",
                amountPaise: gst.totalPaise,
                amountInr: Math.round(gst.totalPaise / 100),
                taxablePaise: gst.taxablePaise,
                gstPaise: gst.gstPaise,
                gstRatePercent: gst.gstRatePercent,
                status: params.invoiceStatus ?? (gst.totalPaise === 0 ? "FREE_REDEEM" : "PAID"),
                externalRef: params.externalRef,
                yearMonth,
                year,
                periodStartAt: firestore_1.Timestamp.fromMillis(nowMs),
                periodEndAt: endTs,
                createdAt: firestore_1.Timestamp.fromMillis(nowMs),
                updatedAt: firestore_1.FieldValue.serverTimestamp(),
            }, { merge: true });
        }
    });
    return { endAtMs: finalEndAtMs, invoiceId, invoiceNumber };
}
/**
 * Returns server-authoritative plan metadata (NEVER secrets or private keys).
 */
exports.getSubscriptionPlans = (0, https_1.onCall)({
    region: "asia-south1",
}, async (request) => {
    if (!request.auth) {
        throw new https_1.HttpsError("unauthenticated", "Authentication required.");
    }
    (0, config_1.ensureAdminApp)();
    const db = (0, config_1.getDb)();
    const nowMs = Date.now();
    const userSnap = await db.collection("users").doc(request.auth.uid).get();
    const userData = userSnap.data() ?? {};
    const catalog = (0, subscriptionPolicy_1.getServerPlanCatalog)();
    const manualUtrEnabled = await isManualUtrFallbackEnabled();
    const staticUpiId = manualUtrEnabled ? (process.env.PAYEE_UPI_ID || "").trim() : "";
    return {
        merchantDisplayName: config_1.PAYEE_DISPLAY_NAME,
        freeTrialDays: config_1.DEFAULT_FREE_TRIAL_DAYS,
        serverNowMs: nowMs,
        manualUtrFallbackEnabled: manualUtrEnabled,
        manualUtrPayeeUpiId: staticUpiId,
        contractorEntitlement: (0, subscriptionPolicy_1.evaluateRoleEntitlement)(userData, "CONTRACTOR", nowMs),
        labourEntitlement: (0, subscriptionPolicy_1.evaluateRoleEntitlement)(userData, "LABOUR", nowMs),
        plans: Object.values(catalog),
    };
});
/**
 * Starts a server-verified 3-day free trial for CONTRACTOR or LABOUR.
 * Strictly one trial per account AND per phone number AND per device hash.
 */
exports.startFreeTrial = (0, https_1.onCall)({
    region: "asia-south1",
}, async (request) => {
    if (!request.auth) {
        throw new https_1.HttpsError("unauthenticated", "Authentication required.");
    }
    const rawRole = String(request.data?.role || "").trim().toUpperCase();
    if (rawRole !== "CONTRACTOR" && rawRole !== "LABOUR") {
        throw new https_1.HttpsError("invalid-argument", "INVALID_ROLE");
    }
    const role = rawRole;
    const rawDeviceHash = String(request.data?.deviceFingerprint || "").trim();
    const deviceHash = rawDeviceHash.length >= 16 && rawDeviceHash.length <= 128
        ? (0, config_1.sha256Hex)(`dev:${rawDeviceHash}`)
        : "";
    (0, config_1.ensureAdminApp)();
    const db = (0, config_1.getDb)();
    const uid = request.auth.uid;
    const nowMs = Date.now();
    const trialEndMs = (0, subscriptionPolicy_1.computeTrialEndMs)(nowMs, config_1.DEFAULT_FREE_TRIAL_DAYS);
    const accessField = role === "CONTRACTOR" ? "contractorAccessUntil" : "labourAccessUntil";
    let alreadyActive = false;
    let activeEndAtMs = trialEndMs;
    await db.runTransaction(async (tx) => {
        const userRef = db.collection("users").doc(uid);
        const userSnap = await tx.get(userRef);
        const userData = userSnap.data() ?? {};
        const existing = (0, subscriptionPolicy_1.evaluateRoleEntitlement)(userData, role, nowMs);
        if (existing.hasAccess) {
            alreadyActive = true;
            activeEndAtMs = existing.endAtMs;
            return;
        }
        const accountClaimRef = db.collection("trial_claims").doc(`acct_${(0, config_1.sha256Hex)(`${uid}:${role}`)}`);
        const phoneNormalized = (0, config_1.normalizePhone)(String(userData.mobileNumber || ""));
        const phoneClaimRef = phoneNormalized
            ? db.collection("trial_claims").doc(`phone_${(0, config_1.sha256Hex)(`${phoneNormalized}:${role}`)}`)
            : null;
        const deviceClaimRef = deviceHash
            ? db.collection("trial_claims").doc(`dev_${(0, config_1.sha256Hex)(`${deviceHash}:${role}`)}`)
            : null;
        const [acctSnap, phoneSnap, devSnap] = await Promise.all([
            tx.get(accountClaimRef),
            phoneClaimRef ? tx.get(phoneClaimRef) : Promise.resolve(null),
            deviceClaimRef ? tx.get(deviceClaimRef) : Promise.resolve(null),
        ]);
        if (acctSnap.exists || phoneSnap?.exists || devSnap?.exists) {
            throw new https_1.HttpsError("failed-precondition", "TRIAL_ALREADY_USED");
        }
        const claimPayload = {
            uid,
            role,
            claimedAt: firestore_1.Timestamp.fromMillis(nowMs),
            expiresAt: firestore_1.Timestamp.fromMillis(trialEndMs),
        };
        tx.set(accountClaimRef, claimPayload);
        if (phoneClaimRef)
            tx.set(phoneClaimRef, claimPayload);
        if (deviceClaimRef)
            tx.set(deviceClaimRef, claimPayload);
        tx.set(userRef, {
            [accessField]: firestore_1.Timestamp.fromMillis(trialEndMs),
            subscriptions: {
                [role]: {
                    role,
                    status: "TRIAL",
                    planId: `${role.toLowerCase()}_trial_3d`,
                    billingCycle: "MONTHLY",
                    source: "FREE_TRIAL",
                    canonicalSource: "trial",
                    startAt: firestore_1.Timestamp.fromMillis(nowMs),
                    endAt: firestore_1.Timestamp.fromMillis(trialEndMs),
                    autoRenewing: false,
                    willCancelAtEnd: true,
                    trialDay2Notified: false,
                    trialLastDayNotified: false,
                    updatedAt: firestore_1.FieldValue.serverTimestamp(),
                },
            },
            updatedAt: firestore_1.FieldValue.serverTimestamp(),
        }, { merge: true });
        tx.set(db.collection("subscriptions").doc(uid), {
            uid,
            role,
            status: "TRIAL",
            planId: `${role.toLowerCase()}_trial_3d`,
            source: "trial",
            expiresAt: firestore_1.Timestamp.fromMillis(trialEndMs),
            roles: {
                [role]: {
                    role,
                    status: "TRIAL",
                    planId: `${role.toLowerCase()}_trial_3d`,
                    source: "trial",
                    expiresAt: firestore_1.Timestamp.fromMillis(trialEndMs),
                    updatedAt: firestore_1.FieldValue.serverTimestamp(),
                },
            },
            sources: {
                [role]: {
                    trial: firestore_1.Timestamp.fromMillis(trialEndMs),
                },
            },
            updatedAt: firestore_1.FieldValue.serverTimestamp(),
        }, { merge: true });
    });
    if (!alreadyActive) {
        await (0, routeNotification_1.routeNotificationCore)({
            uid: uid,
            type: "system",
            priority: "normal",
            title: "3-Day Free Trial Activated",
            body: role === "CONTRACTOR"
                ? "Your 3-day free Contractor trial is active. Explore all tools now!"
                : "Your 3-day free Problem Page trial is active. Help customers nearby now!",
            actionLabel: "View Plan",
            actionRoute: "open_subscription",
        });
    }
    return {
        started: !alreadyActive,
        alreadyActive,
        role,
        status: alreadyActive ? "ACTIVE" : "TRIAL",
        endAtMs: activeEndAtMs,
        serverNowMs: nowMs,
        daysLeft: Math.max(1, Math.ceil((activeEndAtMs - nowMs) / config_1.DAY_MS)),
    };
});
/**
 * Creates a server-authoritative Razorpay order (UPI Intent + Dynamic QR + Cards).
 * Amount and payee ("LAC company") come strictly from server configuration.
 */
exports.createSubscriptionOrder = (0, https_1.onCall)({
    region: "asia-south1",
    secrets: [config_1.RAZORPAY_KEY_ID, config_1.RAZORPAY_KEY_SECRET],
    minInstances: 1,
}, async (request) => {
    if (!request.auth) {
        throw new https_1.HttpsError("unauthenticated", "Authentication required.");
    }
    const uid = request.auth.uid;
    const rawRole = String(request.data?.role || "").trim().toUpperCase();
    const rawPlanId = String(request.data?.planId || "").trim().toLowerCase();
    const idempotencyKey = String(request.data?.idempotencyKey || "").trim();
    const planCheck = (0, subscriptionPolicy_1.resolvePlanForRole)(rawRole, rawPlanId);
    if (!planCheck.ok) {
        throw new https_1.HttpsError("failed-precondition", planCheck.errorCode);
    }
    const plan = planCheck.plan;
    (0, config_1.ensureAdminApp)();
    const db = (0, config_1.getDb)();
    const nowMs = Date.now();
    const userSnap = await db.collection("users").doc(uid).get();
    const userData = userSnap.data() ?? {};
    const actualUserRole = String(userData.role || "").trim().toUpperCase();
    if (actualUserRole && actualUserRole !== plan.role) {
        throw new https_1.HttpsError("permission-denied", "ROLE_MISMATCH");
    }
    const rzpKeyId = (0, config_1.readSecretOrEnv)(config_1.RAZORPAY_KEY_ID, "RAZORPAY_KEY_ID");
    const rzpKeySecret = (0, config_1.readSecretOrEnv)(config_1.RAZORPAY_KEY_SECRET, "RAZORPAY_KEY_SECRET");
    if (!rzpKeyId || !rzpKeySecret) {
        throw new https_1.HttpsError("failed-precondition", "GATEWAY_NOT_CONFIGURED");
    }
    // Deduplicate rapid double-taps via idempotency key
    if (idempotencyKey.length >= 8) {
        const existingSnap = await db
            .collection("subscription_orders")
            .where("userId", "==", uid)
            .where("idempotencyKey", "==", idempotencyKey)
            .where("status", "==", "PENDING")
            .limit(1)
            .get();
        if (!existingSnap.empty) {
            const prev = existingSnap.docs[0].data();
            const expiresAtMs = (0, config_1.toMillis)(prev.expiresAt) ?? 0;
            if (expiresAtMs > nowMs + 60_000) {
                return {
                    orderId: prev.orderId,
                    razorpayOrderId: prev.razorpayOrderId,
                    razorpayKeyId: rzpKeyId,
                    amountPaise: prev.amountPaise,
                    amountInr: Math.round(Number(prev.amountPaise || 0) / 100),
                    currency: "INR",
                    planId: prev.planId,
                    role: prev.role,
                    payeeDisplayName: config_1.PAYEE_DISPLAY_NAME,
                    checkoutUrl: String(prev.checkoutUrl || ""),
                    upiIntentUri: String(prev.upiIntentUri || ""),
                    qrContent: String(prev.qrContent || ""),
                    expiresAtMs,
                    serverNowMs: nowMs,
                };
            }
        }
    }
    const receipt = `tav_${uid.slice(0, 8)}_${nowMs}`.slice(0, 40);
    const authHeader = `Basic ${Buffer.from(`${rzpKeyId}:${rzpKeySecret}`).toString("base64")}`;
    // 1. Create Razorpay Order with exact server-fixed amount
    const orderRes = await fetch(`${RAZORPAY_API_BASE}/orders`, {
        method: "POST",
        headers: {
            Authorization: authHeader,
            "Content-Type": "application/json",
        },
        body: JSON.stringify({
            amount: plan.amountPaise,
            currency: "INR",
            receipt,
            notes: {
                uid,
                role: plan.role,
                planId: plan.planId,
                merchant: config_1.PAYEE_DISPLAY_NAME,
            },
        }),
    });
    if (!orderRes.ok) {
        const errText = await orderRes.text().catch(() => "");
        logger.error("Razorpay order creation failed", { status: orderRes.status, errText });
        throw new https_1.HttpsError("unavailable", "GATEWAY_ORDER_FAILED");
    }
    const rzpOrder = (await orderRes.json());
    const razorpayOrderId = String(rzpOrder.id || "").trim();
    if (!razorpayOrderId) {
        throw new https_1.HttpsError("unavailable", "GATEWAY_ORDER_FAILED");
    }
    // 2. Create Razorpay Dynamic UPI QR Code (single-use, fixed amount, closes after 15 min)
    let qrId = "";
    let qrContent = "";
    let qrImageUrl = "";
    let checkoutUrl = "";
    const expiresAtMs = nowMs + 15 * 60 * 1000;
    try {
        const qrRes = await fetch(`${RAZORPAY_API_BASE}/payments/qr_codes`, {
            method: "POST",
            headers: {
                Authorization: authHeader,
                "Content-Type": "application/json",
            },
            body: JSON.stringify({
                type: "upi_qr",
                name: config_1.PAYEE_DISPLAY_NAME,
                usage: "single_use",
                fixed_amount: true,
                payment_amount: plan.amountPaise,
                description: `${config_1.PAYEE_DISPLAY_NAME} - ${plan.planId}`,
                close_by: Math.floor(expiresAtMs / 1000),
                notes: {
                    uid,
                    role: plan.role,
                    planId: plan.planId,
                    razorpayOrderId,
                },
            }),
        });
        if (qrRes.ok) {
            const qrJson = (await qrRes.json());
            qrId = String(qrJson.id || "");
            qrImageUrl = String(qrJson.image_url || "");
            qrContent = String(qrJson.qr_string || "");
        }
    }
    catch (qrErr) {
        logger.warn("Razorpay QR creation fallback to Payment Link", {
            message: qrErr instanceof Error ? qrErr.message : String(qrErr),
        });
    }
    // 3. Create Razorpay Payment Link (supports UPI Intent + Cards + Dynamic QR inside hosted checkout)
    try {
        const linkRes = await fetch(`${RAZORPAY_API_BASE}/payment_links`, {
            method: "POST",
            headers: {
                Authorization: authHeader,
                "Content-Type": "application/json",
            },
            body: JSON.stringify({
                amount: plan.amountPaise,
                currency: "INR",
                accept_partial: false,
                expire_by: Math.floor(expiresAtMs / 1000),
                reference_id: receipt,
                description: `${config_1.PAYEE_DISPLAY_NAME} (${plan.role} ${plan.billingCycle})`,
                customer: {
                    name: String(userData.displayName || "Tavorya Member"),
                    email: String(userData.email || undefined) || undefined,
                    contact: (0, config_1.normalizePhone)(String(userData.mobileNumber || "")) || undefined,
                },
                notify: { sms: false, email: false },
                notes: {
                    uid,
                    role: plan.role,
                    planId: plan.planId,
                    razorpayOrderId,
                },
            }),
        });
        if (linkRes.ok) {
            const linkJson = (await linkRes.json());
            checkoutUrl = String(linkJson.short_url || "");
        }
    }
    catch (linkErr) {
        logger.warn("Razorpay payment_link creation warning", {
            message: linkErr instanceof Error ? linkErr.message : String(linkErr),
        });
    }
    const orderDocId = razorpayOrderId;
    const orderPayload = {
        orderId: orderDocId,
        razorpayOrderId,
        razorpayQrId: qrId,
        uid,
        userId: uid,
        participantUids: [uid],
        type: "subscription_checkout",
        role: plan.role,
        plan: plan.planId,
        planId: plan.planId,
        billingCycle: plan.billingCycle,
        amountPaise: plan.amountPaise,
        amountInr: plan.amountInr,
        durationDays: plan.durationDays,
        currency: "INR",
        payeeDisplayName: config_1.PAYEE_DISPLAY_NAME,
        status: "PENDING",
        idempotencyKey: idempotencyKey || receipt,
        checkoutUrl,
        upiIntentUri: qrContent.startsWith("upi://") ? qrContent : "",
        qrContent: qrContent || checkoutUrl,
        qrImageUrl,
        expiresAt: firestore_1.Timestamp.fromMillis(expiresAtMs),
        createdAt: firestore_1.Timestamp.fromMillis(nowMs),
        updatedAt: firestore_1.FieldValue.serverTimestamp(),
    };
    await Promise.all([
        db.collection("subscription_orders").doc(orderDocId).set(orderPayload),
        db.collection("payments").doc(orderDocId).set({ ...orderPayload, status: "created" }),
    ]);
    return {
        orderId: orderDocId,
        razorpayOrderId,
        razorpayKeyId: rzpKeyId,
        amountPaise: plan.amountPaise,
        amountInr: plan.amountInr,
        currency: "INR",
        planId: plan.planId,
        role: plan.role,
        payeeDisplayName: config_1.PAYEE_DISPLAY_NAME,
        checkoutUrl,
        upiIntentUri: qrContent.startsWith("upi://") ? qrContent : "",
        qrContent: qrContent || checkoutUrl,
        qrImageUrl,
        expiresAtMs,
        serverNowMs: nowMs,
    };
});
function formatPlanDisplayName(role, billingCycle) {
    const roleLabel = role === "CONTRACTOR" ? "Contractor" : "Labour Problem Page";
    const cycleLabel = billingCycle === "YEARLY" ? "Yearly Plan" : "Monthly Plan";
    return `${roleLabel} ${cycleLabel}`;
}
/**
 * Callable `createOrder(plan)`:
 * - Requires Firebase Auth + App Check (`enforceAppCheck: true`).
 * - Verifies caller's Firestore role matches requested plan.
 * - Reads exact price strictly server-side (paise).
 * - Creates Razorpay Order and writes `payments/{orderId}` (`status: "created"`).
 */
exports.createOrder = (0, https_1.onCall)({
    region: "asia-south1",
    enforceAppCheck: true,
    secrets: [config_1.RAZORPAY_KEY_ID, config_1.RAZORPAY_KEY_SECRET],
    minInstances: 1,
}, async (request) => {
    if (!request.auth) {
        throw new https_1.HttpsError("unauthenticated", "Authentication required.");
    }
    const uid = request.auth.uid;
    const rawPlan = String(request.data?.plan || request.data?.planId || "").trim().toLowerCase();
    const externalTransactionToken = String(request.data?.externalTransactionToken || "")
        .trim()
        .slice(0, 512);
    (0, config_1.ensureAdminApp)();
    const db = (0, config_1.getDb)();
    const nowMs = Date.now();
    const userSnap = await db.collection("users").doc(uid).get();
    const userData = userSnap.data() ?? {};
    const actualUserRole = String(userData.role || request.data?.role || "").trim().toUpperCase();
    const planCheck = (0, subscriptionPolicy_1.resolvePlanForRole)(actualUserRole, rawPlan);
    if (!planCheck.ok) {
        throw new https_1.HttpsError(planCheck.errorCode === "ROLE_MISMATCH" ? "permission-denied" : "invalid-argument", planCheck.errorCode);
    }
    const plan = planCheck.plan;
    const rzpKeyId = (0, config_1.readSecretOrEnv)(config_1.RAZORPAY_KEY_ID, "RAZORPAY_KEY_ID");
    const rzpKeySecret = (0, config_1.readSecretOrEnv)(config_1.RAZORPAY_KEY_SECRET, "RAZORPAY_KEY_SECRET");
    if (!rzpKeyId || !rzpKeySecret) {
        throw new https_1.HttpsError("failed-precondition", "GATEWAY_NOT_CONFIGURED");
    }
    const receipt = `lac_${uid.slice(0, 8)}_${nowMs}`.slice(0, 40);
    const authHeader = `Basic ${Buffer.from(`${rzpKeyId}:${rzpKeySecret}`).toString("base64")}`;
    const orderRes = await fetch(`${RAZORPAY_API_BASE}/orders`, {
        method: "POST",
        headers: {
            Authorization: authHeader,
            "Content-Type": "application/json",
        },
        body: JSON.stringify({
            amount: plan.amountPaise,
            currency: "INR",
            receipt,
            notes: {
                uid,
                plan: plan.planId,
                planId: plan.planId,
                role: plan.role,
                merchant: config_1.PAYEE_DISPLAY_NAME,
            },
        }),
    });
    if (!orderRes.ok) {
        const errText = await orderRes.text().catch(() => "");
        logger.error("createOrder Razorpay failure", { status: orderRes.status, errText });
        throw new https_1.HttpsError("unavailable", "GATEWAY_ORDER_FAILED");
    }
    const rzpOrder = (await orderRes.json());
    const orderId = String(rzpOrder.id || "").trim();
    if (!orderId) {
        throw new https_1.HttpsError("unavailable", "GATEWAY_ORDER_FAILED");
    }
    const expiresAtMs = nowMs + 15 * 60 * 1000;
    const planName = formatPlanDisplayName(plan.role, plan.billingCycle);
    const cardsEnabled = (process.env.RAZORPAY_CARDS_ENABLED || "true").trim().toLowerCase() !== "false";
    const paymentDoc = {
        orderId,
        razorpayOrderId: orderId,
        uid,
        userId: uid,
        participantUids: [uid],
        type: "subscription_checkout",
        plan: plan.planId,
        planId: plan.planId,
        planName,
        role: plan.role,
        billingCycle: plan.billingCycle,
        amountPaise: plan.amountPaise,
        amountInr: plan.amountInr,
        durationDays: plan.durationDays,
        currency: "INR",
        payeeDisplayName: config_1.PAYEE_DISPLAY_NAME,
        receipt,
        externalTransactionToken: externalTransactionToken || null,
        status: "created",
        expiresAt: firestore_1.Timestamp.fromMillis(expiresAtMs),
        createdAt: firestore_1.Timestamp.fromMillis(nowMs),
        updatedAt: firestore_1.FieldValue.serverTimestamp(),
    };
    await Promise.all([
        db.collection("payments").doc(orderId).set(paymentDoc),
        db.collection("subscription_orders").doc(orderId).set({
            ...paymentDoc,
            status: "PENDING",
        }),
    ]);
    return {
        orderId,
        razorpayOrderId: orderId,
        keyId: rzpKeyId,
        amountPaise: plan.amountPaise,
        amountInr: plan.amountInr,
        currency: "INR",
        plan: plan.planId,
        planName,
        role: plan.role,
        payeeName: config_1.PAYEE_DISPLAY_NAME,
        receipt,
        cardsEnabled,
        expiresAtMs,
        serverNowMs: nowMs,
    };
});
/**
 * Callable `createUpiQr(plan)`:
 * - Requires Firebase Auth + App Check (`enforceAppCheck: true`).
 * - Creates a single-use, fixed-amount dynamic Razorpay UPI QR valid for 15 minutes.
 * - Writes `payments/{qrId}` (`status: "created"`).
 */
exports.createUpiQr = (0, https_1.onCall)({
    region: "asia-south1",
    enforceAppCheck: true,
    secrets: [config_1.RAZORPAY_KEY_ID, config_1.RAZORPAY_KEY_SECRET],
    minInstances: 1,
}, async (request) => {
    if (!request.auth) {
        throw new https_1.HttpsError("unauthenticated", "Authentication required.");
    }
    const uid = request.auth.uid;
    const rawPlan = String(request.data?.plan || request.data?.planId || "").trim().toLowerCase();
    const externalTransactionToken = String(request.data?.externalTransactionToken || "")
        .trim()
        .slice(0, 512);
    (0, config_1.ensureAdminApp)();
    const db = (0, config_1.getDb)();
    const nowMs = Date.now();
    const userSnap = await db.collection("users").doc(uid).get();
    const userData = userSnap.data() ?? {};
    const actualUserRole = String(userData.role || request.data?.role || "").trim().toUpperCase();
    const planCheck = (0, subscriptionPolicy_1.resolvePlanForRole)(actualUserRole, rawPlan);
    if (!planCheck.ok) {
        throw new https_1.HttpsError(planCheck.errorCode === "ROLE_MISMATCH" ? "permission-denied" : "invalid-argument", planCheck.errorCode);
    }
    const plan = planCheck.plan;
    const rzpKeyId = (0, config_1.readSecretOrEnv)(config_1.RAZORPAY_KEY_ID, "RAZORPAY_KEY_ID");
    const rzpKeySecret = (0, config_1.readSecretOrEnv)(config_1.RAZORPAY_KEY_SECRET, "RAZORPAY_KEY_SECRET");
    if (!rzpKeyId || !rzpKeySecret) {
        throw new https_1.HttpsError("failed-precondition", "GATEWAY_NOT_CONFIGURED");
    }
    const expiresAtMs = nowMs + 15 * 60 * 1000;
    const planName = formatPlanDisplayName(plan.role, plan.billingCycle);
    const authHeader = `Basic ${Buffer.from(`${rzpKeyId}:${rzpKeySecret}`).toString("base64")}`;
    const qrRes = await fetch(`${RAZORPAY_API_BASE}/payments/qr_codes`, {
        method: "POST",
        headers: {
            Authorization: authHeader,
            "Content-Type": "application/json",
        },
        body: JSON.stringify({
            type: "upi_qr",
            name: config_1.PAYEE_DISPLAY_NAME,
            usage: "single_use",
            fixed_amount: true,
            payment_amount: plan.amountPaise,
            description: `${config_1.PAYEE_DISPLAY_NAME} - ${planName}`,
            close_by: Math.floor(expiresAtMs / 1000),
            notes: {
                uid,
                plan: plan.planId,
                planId: plan.planId,
                role: plan.role,
                merchant: config_1.PAYEE_DISPLAY_NAME,
            },
        }),
    });
    if (!qrRes.ok) {
        const errText = await qrRes.text().catch(() => "");
        logger.error("createUpiQr Razorpay failure", { status: qrRes.status, errText });
        throw new https_1.HttpsError("unavailable", "GATEWAY_QR_FAILED");
    }
    const qrJson = (await qrRes.json());
    const qrId = String(qrJson.id || "").trim();
    if (!qrId) {
        throw new https_1.HttpsError("unavailable", "GATEWAY_QR_FAILED");
    }
    const qrContent = String(qrJson.qr_string || "").trim();
    const imageUrl = String(qrJson.image_url || "").trim();
    const resolvedExpiresAtMs = typeof qrJson.close_by === "number" && qrJson.close_by > 0
        ? qrJson.close_by * 1000
        : expiresAtMs;
    const paymentDoc = {
        orderId: qrId,
        razorpayOrderId: qrId,
        razorpayQrId: qrId,
        uid,
        userId: uid,
        participantUids: [uid],
        type: "upi_qr",
        plan: plan.planId,
        planId: plan.planId,
        planName,
        role: plan.role,
        billingCycle: plan.billingCycle,
        amountPaise: plan.amountPaise,
        amountInr: plan.amountInr,
        durationDays: plan.durationDays,
        currency: "INR",
        payeeDisplayName: config_1.PAYEE_DISPLAY_NAME,
        qrContent,
        qrImageUrl: imageUrl,
        upiIntentUri: qrContent.startsWith("upi://") ? qrContent : "",
        externalTransactionToken: externalTransactionToken || null,
        status: "created",
        expiresAt: firestore_1.Timestamp.fromMillis(resolvedExpiresAtMs),
        createdAt: firestore_1.Timestamp.fromMillis(nowMs),
        updatedAt: firestore_1.FieldValue.serverTimestamp(),
    };
    await Promise.all([
        db.collection("payments").doc(qrId).set(paymentDoc),
        db.collection("subscription_orders").doc(qrId).set({
            ...paymentDoc,
            status: "PENDING",
        }),
    ]);
    return {
        qrId,
        orderId: qrId,
        qrContent,
        imageUrl,
        upiIntentUri: qrContent.startsWith("upi://") ? qrContent : "",
        amountPaise: plan.amountPaise,
        amountInr: plan.amountInr,
        currency: "INR",
        plan: plan.planId,
        planName,
        role: plan.role,
        payeeName: config_1.PAYEE_DISPLAY_NAME,
        expiresAtMs: resolvedExpiresAtMs,
        serverNowMs: nowMs,
    };
});
/**
 * Callable `verifyPayment({ orderId, paymentId, signature })`:
 * - SDK callback is a hint only; server verifies HMAC-SHA256(order_id|payment_id, RAZORPAY_KEY_SECRET)
 *   using constant-time compare, validates ownership & Razorpay payment status/amount, and grants
 *   access idempotently in `subscriptions/{uid}` + `users/{uid}`.
 */
exports.verifyPayment = (0, https_1.onCall)({
    region: "asia-south1",
    enforceAppCheck: true,
    secrets: [config_1.RAZORPAY_KEY_ID, config_1.RAZORPAY_KEY_SECRET],
    minInstances: 1,
}, async (request) => {
    if (!request.auth) {
        throw new https_1.HttpsError("unauthenticated", "Authentication required.");
    }
    const uid = request.auth.uid;
    const orderId = String(request.data?.orderId || request.data?.razorpayOrderId || "").trim();
    const paymentId = String(request.data?.paymentId || request.data?.razorpayPaymentId || "").trim();
    const signature = String(request.data?.signature || request.data?.razorpaySignature || "").trim();
    if (!orderId || !paymentId || !signature) {
        throw new https_1.HttpsError("invalid-argument", "MISSING_PAYMENT_FIELDS");
    }
    const rzpKeyId = (0, config_1.readSecretOrEnv)(config_1.RAZORPAY_KEY_ID, "RAZORPAY_KEY_ID");
    const rzpKeySecret = (0, config_1.readSecretOrEnv)(config_1.RAZORPAY_KEY_SECRET, "RAZORPAY_KEY_SECRET");
    if (!rzpKeyId || !rzpKeySecret) {
        throw new https_1.HttpsError("failed-precondition", "GATEWAY_NOT_CONFIGURED");
    }
    if (!(0, subscriptionPolicy_1.verifyRazorpayPaymentSignature)(orderId, paymentId, signature, rzpKeySecret)) {
        logger.warn("verifyPayment rejected invalid HMAC signature", { uid, orderId });
        throw new https_1.HttpsError("permission-denied", "INVALID_SIGNATURE");
    }
    (0, config_1.ensureAdminApp)();
    const db = (0, config_1.getDb)();
    const nowMs = Date.now();
    const paymentRef = db.collection("payments").doc(orderId);
    const subOrderRef = db.collection("subscription_orders").doc(orderId);
    const [paymentSnap, subOrderSnap] = await Promise.all([paymentRef.get(), subOrderRef.get()]);
    const stored = (paymentSnap.exists ? paymentSnap.data() : subOrderSnap.data()) ?? null;
    if (!stored) {
        throw new https_1.HttpsError("not-found", "ORDER_NOT_FOUND");
    }
    const ownerUid = String(stored.uid || stored.userId || "");
    if (ownerUid !== uid) {
        throw new https_1.HttpsError("permission-denied", "ORDER_OWNER_MISMATCH");
    }
    const currentStatus = String(stored.status || "").toUpperCase();
    if (currentStatus === "PAID" || currentStatus === "CAPTURED") {
        return {
            verified: true,
            status: "PAID",
            unlocked: true,
            orderId,
            paymentId: String(stored.razorpayPaymentId || paymentId),
        };
    }
    // Double-check live status & amount with Razorpay Payments API (never trust client blindly)
    const authHeader = `Basic ${Buffer.from(`${rzpKeyId}:${rzpKeySecret}`).toString("base64")}`;
    const rzpPayRes = await fetch(`${RAZORPAY_API_BASE}/payments/${encodeURIComponent(paymentId)}`, {
        headers: { Authorization: authHeader },
    });
    if (!rzpPayRes.ok) {
        logger.warn("verifyPayment Razorpay lookup deferred to webhook", {
            orderId,
            status: rzpPayRes.status,
        });
        return { verified: false, status: "PENDING", unlocked: false, orderId, paymentId };
    }
    const rzpPay = (await rzpPayRes.json());
    if (rzpPay.order_id && rzpPay.order_id !== orderId) {
        throw new https_1.HttpsError("permission-denied", "ORDER_MISMATCH");
    }
    const validation = (0, subscriptionPolicy_1.validatePaymentAgainstOrder)({
        amountPaise: Number(stored.amountPaise || 0),
        currency: String(stored.currency || "INR"),
        planId: String(stored.planId || stored.plan || ""),
    }, {
        amountPaise: Number(rzpPay.amount || 0),
        currency: String(rzpPay.currency || "INR"),
        planId: String(rzpPay.notes?.planId || rzpPay.notes?.plan || ""),
    });
    if (!validation.ok) {
        logger.error("verifyPayment rejected tampered amount/currency/plan", {
            orderId,
            reason: validation.reason,
        });
        throw new https_1.HttpsError("failed-precondition", validation.reason);
    }
    const rzpStatus = String(rzpPay.status || "").toLowerCase();
    if (rzpStatus !== "captured") {
        // Authorized/created payments will finalize via webhook once captured
        return {
            verified: false,
            status: rzpStatus === "failed" ? "FAILED" : "PENDING",
            unlocked: false,
            orderId,
            paymentId,
        };
    }
    const dedupRef = db.collection("processedEvents").doc(`rzp_cap_${paymentId}`);
    const alreadyGranted = await db.runTransaction(async (tx) => {
        const snap = await tx.get(dedupRef);
        if (snap.exists)
            return true;
        tx.set(dedupRef, {
            source: "VERIFY_PAYMENT",
            orderId,
            paymentId,
            uid,
            processedAt: firestore_1.Timestamp.fromMillis(nowMs),
        });
        const paidPatch = {
            status: "PAID",
            razorpayPaymentId: paymentId,
            paidAt: firestore_1.Timestamp.fromMillis(nowMs),
            updatedAt: firestore_1.FieldValue.serverTimestamp(),
        };
        tx.set(paymentRef, paidPatch, { merge: true });
        tx.set(subOrderRef, paidPatch, { merge: true });
        return false;
    });
    const role = String(stored.role || "CONTRACTOR");
    if (!alreadyGranted) {
        await writeRoleEntitlementAndInvoice({
            uid,
            role,
            planId: String(stored.planId || stored.plan || ""),
            billingCycle: String(stored.billingCycle || "MONTHLY") === "YEARLY" ? "YEARLY" : "MONTHLY",
            source: "RAZORPAY",
            amountPaise: Number(stored.amountPaise || 0),
            durationDays: Number(stored.durationDays || 30),
            externalRef: paymentId,
            autoRenewing: false,
            nowMs,
        });
        await (0, routeNotification_1.routeNotificationCore)({
            uid,
            type: "payment",
            priority: "normal",
            title: "Subscription Active",
            body: `Verified payment to ${config_1.PAYEE_DISPLAY_NAME}. Your ${role.toLowerCase()} features are unlocked.`,
            actionLabel: "View Plan",
            actionRoute: "open_subscription",
        });
    }
    return {
        verified: true,
        status: "PAID",
        unlocked: true,
        orderId,
        paymentId,
    };
});
async function reconcileSingleRazorpayOrder(orderDocId, rzpKeyId, rzpKeySecret) {
    const db = (0, config_1.getDb)();
    const orderRef = db.collection("subscription_orders").doc(orderDocId);
    const paymentRef = db.collection("payments").doc(orderDocId);
    const [orderSnap, paymentSnap] = await Promise.all([orderRef.get(), paymentRef.get()]);
    const order = (orderSnap.exists ? orderSnap.data() : paymentSnap.data()) ?? null;
    if (!order)
        return { status: "NOT_FOUND", unlocked: false };
    const currentStatus = String(order.status || "PENDING").toUpperCase();
    if (currentStatus === "PAID" || currentStatus === "CAPTURED") {
        return { status: "PAID", unlocked: true };
    }
    if (currentStatus === "REFUNDED" || currentStatus === "CANCELLED") {
        return { status: currentStatus, unlocked: false };
    }
    const nowMs = Date.now();
    const expiresAtMs = (0, config_1.toMillis)(order.expiresAt) ?? 0;
    const authHeader = `Basic ${Buffer.from(`${rzpKeyId}:${rzpKeySecret}`).toString("base64")}`;
    const isUpiQr = String(order.type || "").toLowerCase() === "upi_qr" || orderDocId.startsWith("qr_");
    const rzpOrderId = String(order.razorpayOrderId || orderDocId);
    const lookupUrl = isUpiQr
        ? `${RAZORPAY_API_BASE}/payments/qr_codes/${encodeURIComponent(rzpOrderId)}/payments`
        : `${RAZORPAY_API_BASE}/orders/${encodeURIComponent(rzpOrderId)}/payments`;
    const payRes = await fetch(lookupUrl, {
        headers: { Authorization: authHeader },
    });
    if (payRes.ok) {
        const payJson = (await payRes.json());
        const items = Array.isArray(payJson.items) ? payJson.items : [];
        const captured = items.find((p) => String(p.status || "").toLowerCase() === "captured" &&
            (0, subscriptionPolicy_1.validatePaymentAgainstOrder)({
                amountPaise: Number(order.amountPaise || 0),
                currency: String(order.currency || "INR"),
                planId: String(order.planId || order.plan || ""),
            }, {
                amountPaise: Number(p.amount || 0),
                currency: String(p.currency || "INR"),
            }).ok);
        if (captured?.id) {
            const eventKey = `rzp_cap_${captured.id}`;
            const processedRef = db.collection("processedEvents").doc(eventKey);
            const already = await db.runTransaction(async (tx) => {
                const snap = await tx.get(processedRef);
                if (snap.exists)
                    return true;
                tx.set(processedRef, {
                    source: "RAZORPAY_RECONCILE",
                    orderId: orderDocId,
                    paymentId: captured.id,
                    processedAt: firestore_1.Timestamp.fromMillis(nowMs),
                });
                const paidPatch = {
                    status: "PAID",
                    razorpayPaymentId: captured.id,
                    paidAt: firestore_1.Timestamp.fromMillis(nowMs),
                    updatedAt: firestore_1.FieldValue.serverTimestamp(),
                };
                tx.set(orderRef, paidPatch, { merge: true });
                tx.set(paymentRef, paidPatch, { merge: true });
                return false;
            });
            if (!already) {
                const uid = String(order.uid || order.userId || "");
                const role = String(order.role || "CONTRACTOR");
                await writeRoleEntitlementAndInvoice({
                    uid,
                    role,
                    planId: String(order.planId || order.plan || ""),
                    billingCycle: String(order.billingCycle || "MONTHLY") === "YEARLY" ? "YEARLY" : "MONTHLY",
                    source: "RAZORPAY",
                    amountPaise: Number(order.amountPaise || 0),
                    durationDays: Number(order.durationDays || 30),
                    externalRef: captured.id,
                    autoRenewing: false,
                    nowMs,
                });
                await (0, routeNotification_1.routeNotificationCore)({
                    uid,
                    type: "payment",
                    priority: "normal",
                    title: "Subscription Unlocked",
                    body: `Payment received by ${config_1.PAYEE_DISPLAY_NAME}. Your ${role.toLowerCase()} plan is now active.`,
                    actionLabel: "View Plan",
                    actionRoute: "open_subscription",
                });
            }
            return { status: "PAID", unlocked: true };
        }
        const failedOnly = items.length > 0 && items.every((p) => String(p.status || "").toLowerCase() === "failed");
        if (failedOnly && (0, subscriptionPolicy_1.shouldApplyPaymentStatusTransition)(currentStatus, "FAILED")) {
            const patch = { status: "FAILED", updatedAt: firestore_1.FieldValue.serverTimestamp() };
            await Promise.all([
                orderRef.set(patch, { merge: true }),
                paymentRef.set(patch, { merge: true }),
            ]);
            return { status: "FAILED", unlocked: false };
        }
    }
    if ((0, subscriptionPolicy_1.isQrCodeExpired)(expiresAtMs, nowMs) && (0, subscriptionPolicy_1.shouldApplyPaymentStatusTransition)(currentStatus, "EXPIRED")) {
        const patch = { status: "EXPIRED", updatedAt: firestore_1.FieldValue.serverTimestamp() };
        await Promise.all([
            orderRef.set(patch, { merge: true }),
            paymentRef.set(patch, { merge: true }),
        ]);
        return { status: "EXPIRED", unlocked: false };
    }
    return { status: "PENDING", unlocked: false };
}
/**
 * Allows the app (on resume or after UPI return) to trigger a server-side Razorpay status check.
 * NEVER trusts client status claims — always queries Razorpay directly.
 */
exports.verifySubscriptionOrderStatus = (0, https_1.onCall)({
    region: "asia-south1",
    secrets: [config_1.RAZORPAY_KEY_ID, config_1.RAZORPAY_KEY_SECRET],
    minInstances: 1,
}, async (request) => {
    if (!request.auth) {
        throw new https_1.HttpsError("unauthenticated", "Authentication required.");
    }
    const orderId = String(request.data?.orderId || "").trim();
    if (!orderId || orderId.length > 100) {
        throw new https_1.HttpsError("invalid-argument", "Invalid order ID.");
    }
    (0, config_1.ensureAdminApp)();
    const db = (0, config_1.getDb)();
    const [orderSnap, paymentSnap] = await Promise.all([
        db.collection("subscription_orders").doc(orderId).get(),
        db.collection("payments").doc(orderId).get(),
    ]);
    const stored = (paymentSnap.exists ? paymentSnap.data() : orderSnap.data()) ?? null;
    if (!stored) {
        throw new https_1.HttpsError("not-found", "ORDER_NOT_FOUND");
    }
    const ownerUid = String(stored.uid || stored.userId || "");
    if (ownerUid !== request.auth.uid) {
        throw new https_1.HttpsError("permission-denied", "ORDER_OWNER_MISMATCH");
    }
    const rzpKeyId = (0, config_1.readSecretOrEnv)(config_1.RAZORPAY_KEY_ID, "RAZORPAY_KEY_ID");
    const rzpKeySecret = (0, config_1.readSecretOrEnv)(config_1.RAZORPAY_KEY_SECRET, "RAZORPAY_KEY_SECRET");
    if (!rzpKeyId || !rzpKeySecret) {
        return { status: String(stored.status || "PENDING"), unlocked: false };
    }
    return reconcileSingleRazorpayOrder(orderId, rzpKeyId, rzpKeySecret);
});
async function applyRazorpayRefundRevocation(params) {
    const db = (0, config_1.getDb)();
    const userRef = db.collection("users").doc(params.uid);
    const subRef = db.collection("subscriptions").doc(params.uid);
    const accessField = params.role === "CONTRACTOR" ? "contractorAccessUntil" : "labourAccessUntil";
    await db.runTransaction(async (tx) => {
        const subSnap = await tx.get(subRef);
        const subData = subSnap.data() ?? {};
        const existingSourcesRaw = subData.sources?.[params.role] ?? {};
        // Clear ONLY razorpay expiry; preserve any other active source (e.g. play or redeem)
        const remainingSources = {
            play: (0, config_1.toMillis)(existingSourcesRaw.play) ?? 0,
            razorpay: 0,
            redeem: (0, config_1.toMillis)(existingSourcesRaw.redeem) ?? 0,
            trial: (0, config_1.toMillis)(existingSourcesRaw.trial) ?? 0,
            manual_utr: (0, config_1.toMillis)(existingSourcesRaw.manual_utr) ?? 0,
        };
        const merged = (0, subscriptionPolicy_1.computeMergedAccessExpiry)(remainingSources, params.nowMs);
        const nextEndMs = merged.hasAccess ? merged.latestExpiryMs : params.nowMs - 1000;
        const nextStatus = merged.hasAccess ? (merged.bestSource === "trial" ? "TRIAL" : "ACTIVE") : "REFUNDED";
        const endTs = firestore_1.Timestamp.fromMillis(nextEndMs);
        tx.set(userRef, {
            [accessField]: endTs,
            entitlements: {
                [params.role]: {
                    active: merged.hasAccess,
                    status: nextStatus,
                    source: merged.bestSource,
                    expiresAt: endTs,
                    updatedAt: firestore_1.FieldValue.serverTimestamp(),
                },
            },
            subscriptions: {
                [params.role]: {
                    status: nextStatus,
                    source: merged.hasAccess ? merged.bestSource.toUpperCase() : "RAZORPAY",
                    canonicalSource: merged.bestSource,
                    endAt: endTs,
                    autoRenewing: false,
                    willCancelAtEnd: true,
                    updatedAt: firestore_1.FieldValue.serverTimestamp(),
                },
            },
            updatedAt: firestore_1.FieldValue.serverTimestamp(),
        }, { merge: true });
        tx.set(subRef, {
            uid: params.uid,
            role: params.role,
            status: nextStatus,
            source: merged.bestSource,
            expiresAt: endTs,
            roles: {
                [params.role]: {
                    status: nextStatus,
                    source: merged.bestSource,
                    expiresAt: endTs,
                    updatedAt: firestore_1.FieldValue.serverTimestamp(),
                },
            },
            sources: {
                [params.role]: {
                    razorpay: null,
                },
            },
            updatedAt: firestore_1.FieldValue.serverTimestamp(),
        }, { merge: true });
    });
    const invQuery = await db
        .collection("subscription_invoices")
        .where("userId", "==", params.uid)
        .where("externalRef", "==", params.paymentId || params.orderId)
        .limit(1)
        .get();
    if (!invQuery.empty) {
        await invQuery.docs[0].ref.set({ status: "REFUNDED", updatedAt: firestore_1.FieldValue.serverTimestamp() }, { merge: true });
    }
}
/**
 * Razorpay Webhook endpoint with strict HMAC-SHA256 verification on RAW body,
 * event-id idempotency, amount/currency/plan verification, out-of-order protection,
 * QR credit support, refund revocation, and FCM notifications.
 */
exports.razorpayWebhook = (0, https_1.onRequest)({
    region: "asia-south1",
    secrets: [config_1.RAZORPAY_WEBHOOK_SECRET],
    minInstances: 1,
}, async (req, res) => {
    if (req.method !== "POST") {
        res.status(405).json({ error: "Method Not Allowed" });
        return;
    }
    const webhookSecret = (0, config_1.readSecretOrEnv)(config_1.RAZORPAY_WEBHOOK_SECRET, "RAZORPAY_WEBHOOK_SECRET");
    const signature = String(req.headers["x-razorpay-signature"] || "");
    const rawBody = req.rawBody ? req.rawBody : Buffer.from(JSON.stringify(req.body || {}), "utf8");
    if (!(0, subscriptionPolicy_1.verifyRazorpayWebhookSignature)(rawBody, signature, webhookSecret)) {
        logger.warn("Rejected Razorpay webhook with invalid HMAC signature");
        res.status(401).json({ error: "Invalid signature" });
        return;
    }
    (0, config_1.ensureAdminApp)();
    const db = (0, config_1.getDb)();
    const nowMs = Date.now();
    const eventName = String(req.body?.event || "").trim().toLowerCase();
    const paymentEntity = req.body?.payload?.payment?.entity ?? {};
    const refundEntity = req.body?.payload?.refund?.entity ?? {};
    const qrEntity = req.body?.payload?.qr_code?.entity ?? {};
    const eventHeaderId = String(req.headers["x-razorpay-event-id"] || "").trim();
    const paymentId = String(paymentEntity.id || refundEntity.payment_id || "").trim();
    const qrId = String(qrEntity.id || "").trim();
    const orderId = String(paymentEntity.order_id ||
        paymentEntity.notes?.razorpayOrderId ||
        qrEntity.notes?.razorpayOrderId ||
        qrId ||
        "").trim();
    const dedupKey = `rzp_${(0, config_1.sha256Hex)(eventHeaderId || `${eventName}:${paymentId}:${orderId}`).slice(0, 32)}`;
    const processedRef = db.collection("processedEvents").doc(dedupKey);
    try {
        const alreadyProcessed = await db.runTransaction(async (tx) => {
            const snap = await tx.get(processedRef);
            if (snap.exists)
                return true;
            tx.set(processedRef, {
                source: "RAZORPAY_WEBHOOK",
                event: eventName,
                paymentId,
                orderId,
                processedAt: firestore_1.Timestamp.fromMillis(nowMs),
            });
            return false;
        });
        if (alreadyProcessed) {
            res.status(200).json({ ok: true, duplicate: true });
            return;
        }
        if (eventName === "payment.captured" || eventName === "order.paid" || eventName === "qr_code.credited") {
            if (!orderId) {
                logger.warn("Razorpay webhook missing orderId/qrId", { eventName, paymentId });
                res.status(200).json({ ok: true, ignored: true });
                return;
            }
            const paymentDocRef = db.collection("payments").doc(orderId);
            const subOrderRef = db.collection("subscription_orders").doc(orderId);
            const [paySnap, subSnap] = await Promise.all([paymentDocRef.get(), subOrderRef.get()]);
            const order = (paySnap.exists ? paySnap.data() : subSnap.data()) ?? null;
            if (!order) {
                logger.warn("Razorpay webhook unknown orderId", { orderId });
                res.status(200).json({ ok: true, ignored: true });
                return;
            }
            const payloadAmount = Number(paymentEntity.amount || qrEntity.payment_amount || 0);
            const payloadCurrency = String(paymentEntity.currency || "INR");
            const payloadPlan = String(paymentEntity.notes?.plan ||
                paymentEntity.notes?.planId ||
                qrEntity.notes?.plan ||
                qrEntity.notes?.planId ||
                "");
            const validation = (0, subscriptionPolicy_1.validatePaymentAgainstOrder)({
                amountPaise: Number(order.amountPaise || 0),
                currency: String(order.currency || "INR"),
                planId: String(order.planId || order.plan || ""),
            }, {
                amountPaise: payloadAmount,
                currency: payloadCurrency,
                planId: payloadPlan,
            });
            if (!validation.ok) {
                logger.error("Rejected Razorpay webhook due to order validation failure", {
                    orderId,
                    reason: validation.reason,
                });
                const mismatchPatch = {
                    status: validation.reason,
                    capturedAmountPaise: payloadAmount,
                    updatedAt: firestore_1.FieldValue.serverTimestamp(),
                };
                await Promise.all([
                    paymentDocRef.set(mismatchPatch, { merge: true }),
                    subOrderRef.set(mismatchPatch, { merge: true }),
                ]);
                res.status(200).json({ ok: false, reason: validation.reason.toLowerCase() });
                return;
            }
            const currentStatus = String(order.status || "").toUpperCase();
            if ((0, subscriptionPolicy_1.shouldApplyPaymentStatusTransition)(currentStatus, "PAID")) {
                // Cross-event idempotency lock on paymentId so verifyPayment + webhook never double-grant
                const grantKey = paymentId ? `rzp_cap_${paymentId}` : `rzp_ord_${orderId}`;
                const grantLockRef = db.collection("processedEvents").doc(grantKey);
                const alreadyGranted = await db.runTransaction(async (tx) => {
                    const lockSnap = await tx.get(grantLockRef);
                    if (lockSnap.exists)
                        return true;
                    tx.set(grantLockRef, {
                        source: "RAZORPAY_WEBHOOK_GRANT",
                        orderId,
                        paymentId,
                        processedAt: firestore_1.Timestamp.fromMillis(nowMs),
                    });
                    const paidPatch = {
                        status: "PAID",
                        razorpayPaymentId: paymentId || orderId,
                        paidAt: firestore_1.Timestamp.fromMillis(nowMs),
                        updatedAt: firestore_1.FieldValue.serverTimestamp(),
                    };
                    tx.set(paymentDocRef, paidPatch, { merge: true });
                    tx.set(subOrderRef, paidPatch, { merge: true });
                    return false;
                });
                if (!alreadyGranted) {
                    const uid = String(order.uid || order.userId || "");
                    const role = String(order.role || "CONTRACTOR");
                    await writeRoleEntitlementAndInvoice({
                        uid,
                        role,
                        planId: String(order.planId || order.plan || ""),
                        billingCycle: String(order.billingCycle || "MONTHLY") === "YEARLY" ? "YEARLY" : "MONTHLY",
                        source: "RAZORPAY",
                        amountPaise: Number(order.amountPaise || 0),
                        durationDays: Number(order.durationDays || 30),
                        externalRef: paymentId || orderId,
                        autoRenewing: false,
                        nowMs,
                    });
                    await (0, routeNotification_1.routeNotificationCore)({
                        uid,
                        type: "payment",
                        priority: "normal",
                        title: "Subscription Active",
                        body: `Verified payment to ${config_1.PAYEE_DISPLAY_NAME}. Your ${role.toLowerCase()} features are unlocked.`,
                        actionLabel: "View Plan",
                        actionRoute: "open_subscription",
                    });
                }
            }
        }
        else if (eventName === "payment.failed" && orderId) {
            const paymentDocRef = db.collection("payments").doc(orderId);
            const subOrderRef = db.collection("subscription_orders").doc(orderId);
            const [paySnap, subSnap] = await Promise.all([paymentDocRef.get(), subOrderRef.get()]);
            const order = (paySnap.exists ? paySnap.data() : subSnap.data()) ?? {};
            const currentStatus = String(order.status || "").toUpperCase();
            if ((0, subscriptionPolicy_1.shouldApplyPaymentStatusTransition)(currentStatus, "FAILED")) {
                const failPatch = {
                    status: "FAILED",
                    failureReason: String(paymentEntity.error_description || "Payment failed"),
                    updatedAt: firestore_1.FieldValue.serverTimestamp(),
                };
                await Promise.all([
                    paymentDocRef.set(failPatch, { merge: true }),
                    subOrderRef.set(failPatch, { merge: true }),
                ]);
                const uid = String(order.uid || order.userId || "");
                if (uid) {
                    await (0, routeNotification_1.routeNotificationCore)({
                        uid,
                        type: "payment",
                        priority: "normal",
                        title: "Payment Not Completed",
                        body: `Your subscription payment to ${config_1.PAYEE_DISPLAY_NAME} could not be completed. No active plan was changed.`,
                        actionLabel: "View Plans",
                        actionRoute: "open_subscription",
                    });
                }
            }
        }
        else if (eventName === "refund.created" || eventName === "refund.processed") {
            let targetOrderData = null;
            let resolvedOrderId = orderId;
            if (orderId) {
                const [pSnap, sSnap] = await Promise.all([
                    db.collection("payments").doc(orderId).get(),
                    db.collection("subscription_orders").doc(orderId).get(),
                ]);
                targetOrderData = (pSnap.exists ? pSnap.data() : sSnap.data()) ?? null;
            }
            if (!targetOrderData && paymentId) {
                const q = await db
                    .collection("subscription_orders")
                    .where("razorpayPaymentId", "==", paymentId)
                    .limit(1)
                    .get();
                if (!q.empty) {
                    resolvedOrderId = q.docs[0].id;
                    targetOrderData = q.docs[0].data() ?? null;
                }
            }
            if (targetOrderData && resolvedOrderId) {
                const currentStatus = String(targetOrderData.status || "").toUpperCase();
                if ((0, subscriptionPolicy_1.shouldApplyPaymentStatusTransition)(currentStatus, "REFUNDED")) {
                    const refundPatch = {
                        status: "REFUNDED",
                        refundedAt: firestore_1.Timestamp.fromMillis(nowMs),
                        updatedAt: firestore_1.FieldValue.serverTimestamp(),
                    };
                    await Promise.all([
                        db.collection("payments").doc(resolvedOrderId).set(refundPatch, { merge: true }),
                        db.collection("subscription_orders").doc(resolvedOrderId).set(refundPatch, { merge: true }),
                    ]);
                    const uid = String(targetOrderData.uid || targetOrderData.userId || "");
                    const role = String(targetOrderData.role || "CONTRACTOR");
                    if (uid) {
                        await applyRazorpayRefundRevocation({
                            uid,
                            role,
                            paymentId,
                            orderId: resolvedOrderId,
                            nowMs,
                        });
                        await (0, routeNotification_1.routeNotificationCore)({
                            uid,
                            type: "payment",
                            priority: "normal",
                            title: "Refund Processed",
                            body: `Your payment refund from ${config_1.PAYEE_DISPLAY_NAME} has been processed.`,
                            actionLabel: "View Plan",
                            actionRoute: "open_subscription",
                        });
                    }
                }
            }
        }
        res.status(200).json({ ok: true });
    }
    catch (err) {
        logger.error("Razorpay webhook processing error", {
            error: err instanceof Error ? err.message : String(err),
        });
        res.status(500).json({ error: "Webhook error" });
    }
});
/**
 * Scheduled job (every 15 min):
 * 1. Reconciles pending Razorpay orders & dynamic UPI QRs so no paid user is stuck.
 * 2. Sends Day 2 & Last Day trial expiry reminders (deduplicated).
 * 3. Sends 3-days-before-expiry FCM reminders for active paid/redeem subscriptions.
 */
exports.reconcilePendingSubscriptionOrders = (0, scheduler_1.onSchedule)({
    region: "asia-south1",
    schedule: "every 15 minutes",
    secrets: [config_1.RAZORPAY_KEY_ID, config_1.RAZORPAY_KEY_SECRET],
}, async () => {
    (0, config_1.ensureAdminApp)();
    const db = (0, config_1.getDb)();
    const nowMs = Date.now();
    const rzpKeyId = (0, config_1.readSecretOrEnv)(config_1.RAZORPAY_KEY_ID, "RAZORPAY_KEY_ID");
    const rzpKeySecret = (0, config_1.readSecretOrEnv)(config_1.RAZORPAY_KEY_SECRET, "RAZORPAY_KEY_SECRET");
    // 1. Reconcile pending orders & QR payments
    if (rzpKeyId && rzpKeySecret) {
        const pendingSnap = await db
            .collection("subscription_orders")
            .where("status", "==", "PENDING")
            .limit(50)
            .get();
        for (const doc of pendingSnap.docs) {
            const createdMs = (0, config_1.toMillis)(doc.data()?.createdAt) ?? 0;
            if (nowMs - createdMs < 90_000)
                continue; // Let live webhook arrive first
            try {
                await reconcileSingleRazorpayOrder(doc.id, rzpKeyId, rzpKeySecret);
            }
            catch (err) {
                logger.warn("Reconcile order error", {
                    orderId: doc.id,
                    message: err instanceof Error ? err.message : String(err),
                });
            }
        }
    }
    // 2. Trial reminders (Day 2 / Last Day) AND 3-days-before-expiry reminders for active plans
    const roles = ["CONTRACTOR", "LABOUR"];
    for (const role of roles) {
        const accessField = role === "CONTRACTOR" ? "contractorAccessUntil" : "labourAccessUntil";
        const upcomingSnap = await db
            .collection("users")
            .where(accessField, ">", firestore_1.Timestamp.fromMillis(nowMs))
            .where(accessField, "<=", firestore_1.Timestamp.fromMillis(nowMs + 3 * config_1.DAY_MS))
            .limit(150)
            .get();
        for (const userDoc of upcomingSnap.docs) {
            const data = userDoc.data() ?? {};
            const roleSub = data.subscriptions?.[role] ?? {};
            const status = String(roleSub.status || "").toUpperCase();
            const endMs = (0, config_1.toMillis)(roleSub.endAt) ?? (0, config_1.toMillis)(data[accessField]) ?? 0;
            const remainingMs = endMs - nowMs;
            if (remainingMs <= 0)
                continue;
            if (status === "TRIAL") {
                if (remainingMs <= config_1.DAY_MS && roleSub.trialLastDayNotified !== true) {
                    await (0, routeNotification_1.routeNotificationCore)({
                        uid: userDoc.id,
                        type: "system",
                        priority: "normal",
                        title: "Last Day of Free Trial",
                        body: role === "CONTRACTOR"
                            ? "Your Contractor free trial ends today. Subscribe now to keep uninterrupted access."
                            : "Your Problem Page free trial ends today. Subscribe for Rs 49/month to keep helping nearby customers.",
                        actionLabel: "Subscribe",
                        actionRoute: "open_subscription",
                    });
                    await userDoc.ref.set({ subscriptions: { [role]: { trialLastDayNotified: true } } }, { merge: true });
                }
                else if (remainingMs <= 2 * config_1.DAY_MS &&
                    remainingMs > config_1.DAY_MS &&
                    roleSub.trialDay2Notified !== true) {
                    await (0, routeNotification_1.routeNotificationCore)({
                        uid: userDoc.id,
                        type: "system",
                        priority: "normal",
                        title: "1 Day Left After Today",
                        body: "You are on Day 2 of your 3-day free trial. Upgrade anytime to avoid interruption.",
                        actionLabel: "View Plans",
                        actionRoute: "open_subscription",
                    });
                    await userDoc.ref.set({ subscriptions: { [role]: { trialDay2Notified: true } } }, { merge: true });
                }
            }
            else if ((status === "ACTIVE" || status === "CANCELLED_ACTIVE") &&
                roleSub.autoRenewing !== true &&
                remainingMs <= 3 * config_1.DAY_MS &&
                roleSub.expiry3DayNotified !== true) {
                const daysLeft = Math.max(1, Math.ceil(remainingMs / config_1.DAY_MS));
                await (0, routeNotification_1.routeNotificationCore)({
                    uid: userDoc.id,
                    type: "payment",
                    priority: "normal",
                    title: "Subscription Expiring Soon",
                    body: `Your ${role.toLowerCase()} plan expires in ${daysLeft} day${daysLeft === 1 ? "" : "s"}. Renew anytime to keep uninterrupted access.`,
                    actionLabel: "Renew Plan",
                    actionRoute: "open_subscription",
                });
                await Promise.all([
                    userDoc.ref.set({ subscriptions: { [role]: { expiry3DayNotified: true } } }, { merge: true }),
                    db.collection("subscriptions").doc(userDoc.id).set({ expiry3DayNotified: true, updatedAt: firestore_1.FieldValue.serverTimestamp() }, { merge: true }),
                ]);
            }
        }
    }
});
//# sourceMappingURL=subscriptionService.js.map