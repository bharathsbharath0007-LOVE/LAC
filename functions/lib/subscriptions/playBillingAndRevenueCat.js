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
exports.syncPlayPurchase = exports.revenuecatWebhook = void 0;
const firestore_1 = require("firebase-admin/firestore");
const logger = __importStar(require("firebase-functions/logger"));
const https_1 = require("firebase-functions/v2/https");
const config_1 = require("../config");
const routeNotification_1 = require("../notifications/routeNotification");
const subscriptionPolicy_1 = require("./subscriptionPolicy");
const subscriptionService_1 = require("./subscriptionService");
const REVENUECAT_API_BASE = "https://api.revenuecat.com/v1";
/**
 * RevenueCat / Google Play Billing server-to-server webhook.
 * Handles INITIAL_PURCHASE, RENEWAL, PRODUCT_CHANGE (monthly -> yearly),
 * CANCELLATION, BILLING_ISSUE (grace/retry), EXPIRATION, and REFUND/REVOCATION.
 */
exports.revenuecatWebhook = (0, https_1.onRequest)({
    region: "asia-south1",
    secrets: [config_1.REVENUECAT_WEBHOOK_AUTH_TOKEN],
    minInstances: 1,
}, async (req, res) => {
    if (req.method !== "POST") {
        res.status(405).json({ error: "Method Not Allowed" });
        return;
    }
    const expectedToken = (0, config_1.readSecretOrEnv)(config_1.REVENUECAT_WEBHOOK_AUTH_TOKEN, "REVENUECAT_WEBHOOK_AUTH_TOKEN");
    const authHeader = String(req.headers.authorization || "");
    if (!(0, subscriptionPolicy_1.verifyRevenueCatAuthHeader)(authHeader, expectedToken)) {
        logger.warn("Rejected RevenueCat webhook with invalid authorization header");
        res.status(401).json({ error: "Unauthorized" });
        return;
    }
    (0, config_1.ensureAdminApp)();
    const db = (0, config_1.getDb)();
    const nowMs = Date.now();
    const event = req.body?.event ?? {};
    const eventId = String(event.id || "").trim();
    const eventType = String(event.type || "").trim().toUpperCase();
    const appUserId = String(event.app_user_id || "").trim();
    const productId = String(event.product_id || event.new_product_id || "").trim();
    const transactionId = String(event.transaction_id || event.original_transaction_id || eventId);
    const expirationAtMs = Number(event.expiration_at_ms || 0);
    const gracePeriodExpirationMs = Number(event.grace_period_expiration_at_ms || 0);
    const priceInPurchasedCurrency = Number(event.price_in_purchased_currency || 0);
    if (!appUserId || !productId || !eventType) {
        res.status(400).json({ error: "Missing required event fields" });
        return;
    }
    const plan = (0, subscriptionPolicy_1.resolvePlanByPlayProductId)(productId);
    if (!plan) {
        logger.warn("RevenueCat webhook received unknown productId", { productId, eventType });
        res.status(200).json({ ok: true, ignored: true });
        return;
    }
    const dedupKey = `rc_${(0, config_1.sha256Hex)(eventId || `${eventType}:${appUserId}:${transactionId}:${expirationAtMs}`).slice(0, 32)}`;
    const processedRef = db.collection("processedEvents").doc(dedupKey);
    try {
        const alreadyProcessed = await db.runTransaction(async (tx) => {
            const snap = await tx.get(processedRef);
            if (snap.exists)
                return true;
            tx.set(processedRef, {
                source: "REVENUECAT_WEBHOOK",
                eventType,
                appUserId,
                productId,
                transactionId,
                processedAt: firestore_1.Timestamp.fromMillis(nowMs),
            });
            return false;
        });
        if (alreadyProcessed) {
            res.status(200).json({ ok: true, duplicate: true });
            return;
        }
        const mapped = (0, subscriptionPolicy_1.mapRevenueCatEventToStatus)(eventType);
        const role = plan.role;
        const accessField = role === "CONTRACTOR" ? "contractorAccessUntil" : "labourAccessUntil";
        if (mapped.isCharge) {
            const chargePaise = Number.isFinite(priceInPurchasedCurrency) && priceInPurchasedCurrency > 0
                ? Math.round(priceInPurchasedCurrency * 100)
                : plan.amountPaise;
            await (0, subscriptionService_1.writeRoleEntitlementAndInvoice)({
                uid: appUserId,
                role,
                planId: plan.planId,
                billingCycle: plan.billingCycle,
                source: "GOOGLE_PLAY",
                amountPaise: chargePaise,
                durationDays: plan.durationDays,
                externalRef: transactionId,
                autoRenewing: true,
                nowMs,
                overrideEndAtMs: expirationAtMs > nowMs ? expirationAtMs : undefined,
            });
            await (0, routeNotification_1.routeNotificationCore)({
                uid: appUserId,
                type: "payment",
                priority: "normal",
                title: eventType === "RENEWAL" ? "Subscription Renewed" : "Subscription Active",
                body: `Your ${role.toLowerCase()} Google Play subscription with ${config_1.PAYEE_DISPLAY_NAME} is active.`,
                actionLabel: "View Plan",
                actionRoute: "open_subscription",
            });
        }
        else {
            const playEndMs = mapped.isRevoke
                ? 0
                : mapped.status === "GRACE_PERIOD"
                    ? Math.max(expirationAtMs, gracePeriodExpirationMs, nowMs + 3 * 24 * 60 * 60 * 1000)
                    : mapped.status === "EXPIRED"
                        ? Math.min(expirationAtMs || nowMs, nowMs - 1000)
                        : Math.max(expirationAtMs, nowMs);
            const subRef = db.collection("subscriptions").doc(appUserId);
            const subSnap = await subRef.get();
            const subData = subSnap.data() ?? {};
            const existingSourcesRaw = subData.sources?.[role] ?? {};
            const otherSourcesMaxMs = Math.max(Number(existingSourcesRaw.razorpay?.toMillis?.() ?? 0), Number(existingSourcesRaw.redeem?.toMillis?.() ?? 0), Number(existingSourcesRaw.trial?.toMillis?.() ?? 0), Number(existingSourcesRaw.manual_utr?.toMillis?.() ?? 0));
            const effectiveEndMs = Math.max(playEndMs, otherSourcesMaxMs);
            const stillHasOtherActiveSource = otherSourcesMaxMs > nowMs && effectiveEndMs === otherSourcesMaxMs;
            const resolvedStatus = stillHasOtherActiveSource ? "ACTIVE" : mapped.status;
            const endTs = firestore_1.Timestamp.fromMillis(effectiveEndMs > 0 ? effectiveEndMs : nowMs - 1000);
            await Promise.all([
                db.collection("users").doc(appUserId).set({
                    [accessField]: endTs,
                    entitlements: {
                        [role]: {
                            active: effectiveEndMs > nowMs && (!mapped.isRevoke || stillHasOtherActiveSource),
                            status: resolvedStatus,
                            planId: plan.planId,
                            source: stillHasOtherActiveSource ? "merged" : "play",
                            expiresAt: endTs,
                            updatedAt: firestore_1.FieldValue.serverTimestamp(),
                        },
                    },
                    subscriptions: {
                        [role]: {
                            role,
                            status: resolvedStatus,
                            planId: plan.planId,
                            billingCycle: plan.billingCycle,
                            source: "GOOGLE_PLAY",
                            endAt: endTs,
                            gracePeriodUntil: gracePeriodExpirationMs > 0
                                ? firestore_1.Timestamp.fromMillis(gracePeriodExpirationMs)
                                : null,
                            autoRenewing: resolvedStatus === "ACTIVE" && !stillHasOtherActiveSource,
                            willCancelAtEnd: mapped.status === "CANCELLED_ACTIVE" ||
                                mapped.status === "EXPIRED" ||
                                mapped.status === "REFUNDED",
                            lastPaymentRef: transactionId,
                            updatedAt: firestore_1.FieldValue.serverTimestamp(),
                        },
                    },
                    updatedAt: firestore_1.FieldValue.serverTimestamp(),
                }, { merge: true }),
                subRef.set({
                    uid: appUserId,
                    role,
                    status: resolvedStatus,
                    expiresAt: endTs,
                    roles: {
                        [role]: {
                            status: resolvedStatus,
                            expiresAt: endTs,
                            updatedAt: firestore_1.FieldValue.serverTimestamp(),
                        },
                    },
                    sources: {
                        [role]: {
                            play: playEndMs > 0 ? firestore_1.Timestamp.fromMillis(playEndMs) : null,
                        },
                    },
                    updatedAt: firestore_1.FieldValue.serverTimestamp(),
                }, { merge: true }),
            ]);
            if (mapped.isRevoke && transactionId) {
                const invSnap = await db
                    .collection("subscription_invoices")
                    .where("userId", "==", appUserId)
                    .where("externalRef", "==", transactionId)
                    .limit(1)
                    .get();
                if (!invSnap.empty) {
                    await invSnap.docs[0].ref.set({ status: "REFUNDED", updatedAt: firestore_1.FieldValue.serverTimestamp() }, { merge: true });
                }
            }
        }
        res.status(200).json({ ok: true });
    }
    catch (err) {
        logger.error("RevenueCat webhook error", {
            error: err instanceof Error ? err.message : String(err),
        });
        res.status(500).json({ error: "Webhook processing error" });
    }
});
/**
 * Server-side Google Play / RevenueCat purchase & Restore Purchases verifier.
 * Queries RevenueCat REST API using the server-only secret key and updates Firestore.
 */
exports.syncPlayPurchase = (0, https_1.onCall)({
    region: "asia-south1",
    secrets: [config_1.REVENUECAT_SECRET_API_KEY],
}, async (request) => {
    if (!request.auth) {
        throw new https_1.HttpsError("unauthenticated", "Authentication required.");
    }
    const uid = request.auth.uid;
    const requestedRole = String(request.data?.role || "").trim().toUpperCase();
    if (requestedRole !== "CONTRACTOR" && requestedRole !== "LABOUR") {
        throw new https_1.HttpsError("invalid-argument", "INVALID_ROLE");
    }
    const role = requestedRole;
    (0, config_1.ensureAdminApp)();
    const db = (0, config_1.getDb)();
    const nowMs = Date.now();
    const rcSecretKey = (0, config_1.readSecretOrEnv)(config_1.REVENUECAT_SECRET_API_KEY, "REVENUECAT_SECRET_API_KEY");
    if (!rcSecretKey) {
        // Return current server-authoritative state when RevenueCat secret key is not yet configured
        const userSnap = await db.collection("users").doc(uid).get();
        const entitlement = (0, subscriptionPolicy_1.evaluateRoleEntitlement)(userSnap.data(), role, nowMs);
        return {
            synced: false,
            reason: "REVENUECAT_NOT_CONFIGURED",
            entitlement,
            serverNowMs: nowMs,
        };
    }
    const res = await fetch(`${REVENUECAT_API_BASE}/subscribers/${encodeURIComponent(uid)}`, {
        method: "GET",
        headers: {
            Authorization: `Bearer ${rcSecretKey}`,
            Accept: "application/json",
        },
    });
    if (!res.ok) {
        logger.warn("RevenueCat subscriber lookup failed", { uid, status: res.status });
        const userSnap = await db.collection("users").doc(uid).get();
        return {
            synced: false,
            reason: "REVENUECAT_UNAVAILABLE",
            entitlement: (0, subscriptionPolicy_1.evaluateRoleEntitlement)(userSnap.data(), role, nowMs),
            serverNowMs: nowMs,
        };
    }
    const body = (await res.json());
    const subscriptions = body.subscriber?.subscriptions ?? {};
    let bestPlanId = "";
    let bestExpiresMs = 0;
    let bestSub = null;
    for (const [productId, subInfo] of Object.entries(subscriptions)) {
        const plan = (0, subscriptionPolicy_1.resolvePlanByPlayProductId)(productId);
        if (!plan || plan.role !== role)
            continue; // Strict role isolation!
        const expMs = subInfo.expires_date ? Date.parse(subInfo.expires_date) : 0;
        if (Number.isFinite(expMs) && expMs > bestExpiresMs) {
            bestExpiresMs = expMs;
            bestPlanId = plan.planId;
            bestSub = subInfo;
        }
    }
    if (bestSub && bestPlanId) {
        const plan = (0, subscriptionPolicy_1.resolvePlanByPlayProductId)(bestPlanId);
        const refunded = Boolean(bestSub.refunded_at);
        const cancelled = Boolean(bestSub.unsubscribe_detected_at);
        const billingIssue = Boolean(bestSub.billing_issues_detected_at);
        const txnRef = String(bestSub.store_transaction_id || `rc_${bestPlanId}_${bestExpiresMs}`);
        if (!refunded && bestExpiresMs > nowMs) {
            await (0, subscriptionService_1.writeRoleEntitlementAndInvoice)({
                uid,
                role,
                planId: plan.planId,
                billingCycle: plan.billingCycle,
                source: "GOOGLE_PLAY",
                amountPaise: plan.amountPaise,
                durationDays: plan.durationDays,
                externalRef: txnRef,
                autoRenewing: !cancelled,
                nowMs,
                overrideEndAtMs: bestExpiresMs,
            });
            if (cancelled || billingIssue) {
                await db.collection("users").doc(uid).set({
                    subscriptions: {
                        [role]: {
                            status: billingIssue ? "GRACE_PERIOD" : "CANCELLED_ACTIVE",
                            autoRenewing: false,
                            willCancelAtEnd: cancelled,
                            updatedAt: firestore_1.FieldValue.serverTimestamp(),
                        },
                    },
                }, { merge: true });
            }
        }
        else if (refunded) {
            const accessField = role === "CONTRACTOR" ? "contractorAccessUntil" : "labourAccessUntil";
            const revokedTs = firestore_1.Timestamp.fromMillis(nowMs - 1000);
            await db.collection("users").doc(uid).set({
                [accessField]: revokedTs,
                entitlements: {
                    [role]: {
                        active: false,
                        status: "REFUNDED",
                        planId: plan.planId,
                        source: "GOOGLE_PLAY",
                        expiresAt: revokedTs,
                        updatedAt: firestore_1.FieldValue.serverTimestamp(),
                    },
                },
                subscriptions: {
                    [role]: {
                        status: "REFUNDED",
                        endAt: revokedTs,
                        autoRenewing: false,
                        willCancelAtEnd: true,
                        updatedAt: firestore_1.FieldValue.serverTimestamp(),
                    },
                },
            }, { merge: true });
        }
    }
    const updatedSnap = await db.collection("users").doc(uid).get();
    return {
        synced: true,
        entitlement: (0, subscriptionPolicy_1.evaluateRoleEntitlement)(updatedSnap.data(), role, nowMs),
        serverNowMs: nowMs,
    };
});
//# sourceMappingURL=playBillingAndRevenueCat.js.map