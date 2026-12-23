"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
exports.setRedeemCodeActive = exports.redeemSubscriptionCode = exports.redeemCode = void 0;
exports.evaluateRedeemTransactionRules = evaluateRedeemTransactionRules;
const firestore_1 = require("firebase-admin/firestore");
const https_1 = require("firebase-functions/v2/https");
const config_1 = require("../config");
const routeNotification_1 = require("../notifications/routeNotification");
const subscriptionPolicy_1 = require("./subscriptionPolicy");
const CAMPAIGN_DOC_ID = "bharath1629_launch";
/**
 * Pure validator for atomic redeem transactions (unit-tested for 101st user,
 * duplicate uid, inactive code, and role eligibility).
 */
function evaluateRedeemTransactionRules(params) {
    if (!params.codeDoc) {
        return { ok: false, code: "INVALID_CODE" };
    }
    if (params.alreadyRedeemedByUid) {
        return { ok: false, code: "ALREADY_USED" };
    }
    if (params.codeDoc.active === false) {
        return { ok: false, code: "CODE_EXPIRED" };
    }
    const allowedRoles = Array.isArray(params.codeDoc.roles)
        ? params.codeDoc.roles.map((r) => String(r).trim().toUpperCase())
        : ["CONTRACTOR", "LABOUR"];
    if (!allowedRoles.includes(params.userRole)) {
        return { ok: false, code: "ROLE_MISMATCH" };
    }
    const maxUses = Math.max(1, Number(params.codeDoc.maxUses || 100));
    const usedCount = Math.max(0, Number(params.codeDoc.usedCount || 0));
    if (usedCount >= maxUses) {
        return { ok: false, code: "LIMIT_REACHED" };
    }
    const grantDays = Math.max(1, Number(params.codeDoc.grantDays || 30));
    return { ok: true, nextUsedCount: usedCount + 1, maxUses, grantDays };
}
async function executeRedeemCodeFlow(params) {
    const normalizedCode = (0, subscriptionPolicy_1.normalizeRedeemCode)(params.rawCode);
    (0, config_1.ensureAdminApp)();
    const db = (0, config_1.getDb)();
    const nowMs = Date.now();
    const rateRef = db.collection("redeem_rate_limits").doc(params.uid);
    // 1. Check brute-force rate limit (5 failed attempts / hour / uid) BEFORE lookup
    const rateSnap = await rateRef.get();
    const rateData = rateSnap.data() ?? {};
    const rateCheck = (0, subscriptionPolicy_1.evaluateRedeemRateLimit)({
        failedAttempts: typeof rateData.failedAttempts === "number" ? rateData.failedAttempts : 0,
        lockedUntilMs: (0, config_1.toMillis)(rateData.lockedUntil),
        windowStartMs: (0, config_1.toMillis)(rateData.windowStartAt),
        nowMs,
        maxFailedAttempts: config_1.REDEEM_MAX_FAILED_ATTEMPTS,
        lockoutMs: params.lockoutMs,
    });
    if (!rateCheck.allowed) {
        throw new https_1.HttpsError("resource-exhausted", `RATE_LIMITED:${rateCheck.retryAfterSeconds}`);
    }
    const recordFailureAndThrow = async (errorCode) => {
        const next = (0, subscriptionPolicy_1.recordFailedRedeemAttempt)({
            failedAttempts: rateCheck.failedAttempts,
            windowStartMs: (0, config_1.toMillis)(rateData.windowStartAt),
            nowMs,
            maxFailedAttempts: config_1.REDEEM_MAX_FAILED_ATTEMPTS,
            lockoutMs: params.lockoutMs,
        });
        await rateRef.set({
            userId: params.uid,
            failedAttempts: next.nextFailedAttempts,
            windowStartAt: firestore_1.Timestamp.fromMillis(next.nextWindowStartMs),
            lockedUntil: next.nextLockedUntilMs > 0 ? firestore_1.Timestamp.fromMillis(next.nextLockedUntilMs) : null,
            updatedAt: firestore_1.FieldValue.serverTimestamp(),
        }, { merge: true });
        if (next.nextLockedUntilMs > nowMs) {
            const retrySec = Math.max(1, Math.ceil((next.nextLockedUntilMs - nowMs) / 1000));
            throw new https_1.HttpsError("resource-exhausted", `RATE_LIMITED:${retrySec}`);
        }
        throw new https_1.HttpsError("invalid-argument", errorCode);
    };
    if (!normalizedCode || normalizedCode.length < 4 || normalizedCode.length > 40) {
        return recordFailureAndThrow("INVALID_CODE");
    }
    const codeHash = (0, subscriptionPolicy_1.hashRedeemCode)(normalizedCode);
    const redeemCodeRef = db.collection("redeemCodes").doc(codeHash);
    const redemptionRef = db.collection("redemptions").doc(params.uid);
    const userRef = db.collection("users").doc(params.uid);
    const subDocRef = db.collection("subscriptions").doc(params.uid);
    const campaignRef = db.collection("redeem_campaigns").doc(CAMPAIGN_DOC_ID);
    const accountClaimRef = db.collection("redeem_claims_account").doc(params.uid);
    const deviceHash = params.rawDeviceFingerprint.length >= 16 && params.rawDeviceFingerprint.length <= 128
        ? (0, config_1.sha256Hex)(`redeem_dev:${params.rawDeviceFingerprint}`)
        : "";
    const deviceClaimRef = deviceHash
        ? db.collection("redeem_claims_device").doc(deviceHash)
        : null;
    const defaults = (0, subscriptionPolicy_1.getRedeemCampaignDefaults)();
    const expectedDefaultHash = (0, subscriptionPolicy_1.getExpectedRedeemCodeHash)();
    const matchesDefaultServerHash = (0, subscriptionPolicy_1.timingSafeEqualsSafe)(codeHash, expectedDefaultHash);
    let resolvedRole = "CONTRACTOR";
    let newEndAtMs = nowMs;
    let slotNumber = 0;
    let grantDays = defaults.rewardDays;
    let maxUses = defaults.maxUses;
    let invalidCode = false;
    await db.runTransaction(async (tx) => {
        const [codeSnap, redemptionSnap, userSnap, subSnap, campaignSnap, acctClaimSnap, devClaimSnap,] = await Promise.all([
            tx.get(redeemCodeRef),
            tx.get(redemptionRef),
            tx.get(userRef),
            tx.get(subDocRef),
            tx.get(campaignRef),
            tx.get(accountClaimRef),
            deviceClaimRef ? tx.get(deviceClaimRef) : Promise.resolve(null),
        ]);
        const userData = userSnap.data() ?? {};
        const actualRoleRaw = String(userData.role || params.requestedRole || "").trim().toUpperCase();
        if (actualRoleRaw !== "CONTRACTOR" && actualRoleRaw !== "LABOUR") {
            throw new https_1.HttpsError("invalid-argument", "INVALID_ROLE");
        }
        if (params.requestedRole &&
            params.requestedRole !== actualRoleRaw &&
            (params.requestedRole === "CONTRACTOR" || params.requestedRole === "LABOUR")) {
            throw new https_1.HttpsError("permission-denied", "ROLE_MISMATCH");
        }
        resolvedRole = actualRoleRaw;
        const normalizedPhone = (0, config_1.normalizePhone)(String(userData.mobileNumber || ""));
        const phoneClaimRef = normalizedPhone
            ? db.collection("redeem_claims_phone").doc((0, config_1.sha256Hex)(`redeem_phone:${normalizedPhone}`))
            : null;
        const phoneClaimSnap = phoneClaimRef ? await tx.get(phoneClaimRef) : null;
        // Resolve code doc from `redeemCodes/{hash}` (populated by seedRedeemCode.js).
        // If not yet seeded in `redeemCodes` AND hash matches server config, bootstrap cleanly once.
        let codeDoc = codeSnap.exists ? codeSnap.data() : null;
        if (!codeDoc && matchesDefaultServerHash) {
            const legacyCampaign = campaignSnap.exists ? (campaignSnap.data() ?? {}) : {};
            codeDoc = {
                codeHash,
                active: legacyCampaign.active !== false,
                usedCount: Math.max(0, Number(legacyCampaign.usedCount || 0)),
                maxUses: Math.max(1, Number(legacyCampaign.maxUses || defaults.maxUses)),
                grantDays: Math.max(1, Number(legacyCampaign.rewardDays || defaults.rewardDays)),
                roles: ["contractor", "labour"],
            };
        }
        if (!codeDoc) {
            invalidCode = true;
            return;
        }
        const alreadyRedeemed = redemptionSnap.exists ||
            acctClaimSnap.exists ||
            Boolean(phoneClaimSnap?.exists) ||
            Boolean(devClaimSnap?.exists);
        const ruleCheck = evaluateRedeemTransactionRules({
            alreadyRedeemedByUid: alreadyRedeemed,
            codeDoc: {
                active: codeDoc.active !== false,
                usedCount: Number(codeDoc.usedCount || 0),
                maxUses: Number(codeDoc.maxUses || defaults.maxUses),
                grantDays: Number(codeDoc.grantDays || defaults.rewardDays),
                roles: Array.isArray(codeDoc.roles) ? codeDoc.roles : ["contractor", "labour"],
            },
            userRole: resolvedRole,
        });
        if (!ruleCheck.ok) {
            switch (ruleCheck.code) {
                case "ALREADY_USED":
                    throw new https_1.HttpsError("already-exists", "ALREADY_USED");
                case "CODE_EXPIRED":
                    throw new https_1.HttpsError("failed-precondition", "CODE_EXPIRED");
                case "LIMIT_REACHED":
                    throw new https_1.HttpsError("resource-exhausted", "LIMIT_REACHED");
                case "ROLE_MISMATCH":
                    throw new https_1.HttpsError("permission-denied", "ROLE_MISMATCH");
                default:
                    invalidCode = true;
                    return;
            }
        }
        slotNumber = ruleCheck.nextUsedCount;
        maxUses = ruleCheck.maxUses;
        grantDays = ruleCheck.grantDays;
        const existingEntitlement = (0, subscriptionPolicy_1.evaluateRoleEntitlement)(userData, resolvedRole, nowMs);
        const subData = subSnap.data() ?? {};
        const existingSourcesRaw = subData.sources?.[resolvedRole] ?? {};
        const mergedSourcesMs = {
            play: (0, config_1.toMillis)(existingSourcesRaw.play) ?? 0,
            razorpay: (0, config_1.toMillis)(existingSourcesRaw.razorpay) ?? 0,
            redeem: (0, config_1.toMillis)(existingSourcesRaw.redeem) ?? 0,
            trial: (0, config_1.toMillis)(existingSourcesRaw.trial) ?? 0,
            manual_utr: (0, config_1.toMillis)(existingSourcesRaw.manual_utr) ?? 0,
        };
        const currentMaxMs = Math.max(existingEntitlement.hasAccess ? existingEntitlement.endAtMs : 0, (0, subscriptionPolicy_1.computeMergedAccessExpiry)(mergedSourcesMs, nowMs).latestExpiryMs);
        // Works whether or not trial is active: stacks onto max(now, currentExpiry) + grantDays
        const redeemExpiryMs = (0, subscriptionPolicy_1.computeExtendedExpiryMs)(currentMaxMs > nowMs ? currentMaxMs : null, grantDays, nowMs);
        mergedSourcesMs.redeem = Math.max(mergedSourcesMs.redeem ?? 0, redeemExpiryMs);
        const merged = (0, subscriptionPolicy_1.computeMergedAccessExpiry)(mergedSourcesMs, nowMs);
        newEndAtMs = Math.max(redeemExpiryMs, merged.latestExpiryMs);
        const endTs = firestore_1.Timestamp.fromMillis(newEndAtMs);
        const redeemEndTs = firestore_1.Timestamp.fromMillis(redeemExpiryMs);
        const accessField = resolvedRole === "CONTRACTOR" ? "contractorAccessUntil" : "labourAccessUntil";
        const recordRef = db.collection("redeem_records").doc(`rec_${params.uid}_${slotNumber}`);
        // Increment usedCount atomically in `redeemCodes/{hash}` and mirror to `redeem_campaigns`
        tx.set(redeemCodeRef, {
            codeHash,
            active: true,
            usedCount: slotNumber,
            maxUses,
            grantDays,
            roles: Array.isArray(codeDoc.roles) ? codeDoc.roles : ["contractor", "labour"],
            updatedAt: firestore_1.FieldValue.serverTimestamp(),
            ...(codeSnap.exists ? {} : { createdAt: firestore_1.Timestamp.fromMillis(nowMs) }),
        }, { merge: true });
        tx.set(campaignRef, {
            campaignId: CAMPAIGN_DOC_ID,
            active: true,
            usedCount: slotNumber,
            maxUses,
            rewardDays: grantDays,
            updatedAt: firestore_1.FieldValue.serverTimestamp(),
            ...(campaignSnap.exists ? {} : { createdAt: firestore_1.Timestamp.fromMillis(nowMs) }),
        }, { merge: true });
        // Write `redemptions/{uid}` and anti-abuse claim locks
        const claimPayload = {
            uid: params.uid,
            codeHash,
            role: resolvedRole,
            slotNumber,
            grantDays,
            campaignId: CAMPAIGN_DOC_ID,
            redeemedAt: firestore_1.Timestamp.fromMillis(nowMs),
            newExpiryAt: endTs,
        };
        tx.set(redemptionRef, claimPayload);
        tx.set(accountClaimRef, claimPayload);
        if (phoneClaimRef)
            tx.set(phoneClaimRef, claimPayload);
        if (deviceClaimRef)
            tx.set(deviceClaimRef, claimPayload);
        tx.set(recordRef, {
            recordId: recordRef.id,
            campaignId: CAMPAIGN_DOC_ID,
            codeHash,
            userId: params.uid,
            userName: String(userData.displayName || ""),
            userEmail: String(userData.email || ""),
            maskedPhone: (0, config_1.maskPhoneNumber)(String(userData.mobileNumber || "")),
            role: resolvedRole,
            slotNumber,
            rewardDays: grantDays,
            redeemedAt: firestore_1.Timestamp.fromMillis(nowMs),
            newExpiryAt: endTs,
        });
        // Write canonical `subscriptions/{uid}` with `source: "redeem"` (or latest expiry source)
        tx.set(subDocRef, {
            uid: params.uid,
            role: resolvedRole,
            status: "ACTIVE",
            planId: `${resolvedRole.toLowerCase()}_redeem_${grantDays}d`,
            billingCycle: "MONTHLY",
            source: merged.bestSource,
            lastGrantedSource: "redeem",
            expiresAt: endTs,
            expiry3DayNotified: false,
            roles: {
                [resolvedRole]: {
                    role: resolvedRole,
                    status: "ACTIVE",
                    planId: `${resolvedRole.toLowerCase()}_redeem_${grantDays}d`,
                    billingCycle: "MONTHLY",
                    source: merged.bestSource,
                    expiresAt: endTs,
                    autoRenewing: false,
                    lastPaymentRef: recordRef.id,
                    updatedAt: firestore_1.FieldValue.serverTimestamp(),
                },
            },
            sources: {
                [resolvedRole]: {
                    redeem: redeemEndTs,
                },
            },
            updatedAt: firestore_1.FieldValue.serverTimestamp(),
        }, { merge: true });
        // Mirror into `users/{uid}` for rules and legacy listeners
        tx.set(userRef, {
            [accessField]: endTs,
            entitlements: {
                [resolvedRole]: {
                    active: true,
                    status: "ACTIVE",
                    planId: `${resolvedRole.toLowerCase()}_redeem_${grantDays}d`,
                    source: "redeem",
                    expiresAt: endTs,
                    updatedAt: firestore_1.FieldValue.serverTimestamp(),
                },
            },
            subscriptions: {
                [resolvedRole]: {
                    role: resolvedRole,
                    status: "ACTIVE",
                    planId: `${resolvedRole.toLowerCase()}_redeem_${grantDays}d`,
                    billingCycle: "MONTHLY",
                    source: "REDEEM_CODE",
                    canonicalSource: merged.bestSource,
                    startAt: firestore_1.Timestamp.fromMillis(nowMs),
                    endAt: endTs,
                    autoRenewing: false,
                    willCancelAtEnd: true,
                    gracePeriodUntil: null,
                    expiry3DayNotified: false,
                    lastPaymentRef: recordRef.id,
                    updatedAt: firestore_1.FieldValue.serverTimestamp(),
                },
            },
            updatedAt: firestore_1.FieldValue.serverTimestamp(),
        }, { merge: true });
        // Zero-rupee invoice record for Payment History + Admin Monthly/Yearly Redeem Count
        const dateObj = new Date(nowMs);
        const yearMonth = `${dateObj.getUTCFullYear()}-${String(dateObj.getUTCMonth() + 1).padStart(2, "0")}`;
        const year = String(dateObj.getUTCFullYear());
        const invoiceId = `inv_redeem_${params.uid}_${slotNumber}`;
        tx.set(db.collection("subscription_invoices").doc(invoiceId), {
            invoiceId,
            invoiceNumber: (0, subscriptionPolicy_1.buildInvoiceNumber)(nowMs, invoiceId),
            userId: params.uid,
            userName: String(userData.displayName || ""),
            userEmail: String(userData.email || ""),
            role: resolvedRole,
            planId: `${resolvedRole.toLowerCase()}_redeem_${grantDays}d`,
            billingCycle: "MONTHLY",
            source: "REDEEM_CODE",
            canonicalSource: "redeem",
            merchantName: config_1.PAYEE_DISPLAY_NAME,
            merchantGstin: (process.env.MERCHANT_GSTIN || "").trim(),
            currency: "INR",
            amountPaise: 0,
            amountInr: 0,
            taxablePaise: 0,
            gstPaise: 0,
            gstRatePercent: 0,
            status: "FREE_REDEEM",
            externalRef: recordRef.id,
            yearMonth,
            year,
            periodStartAt: firestore_1.Timestamp.fromMillis(nowMs),
            periodEndAt: endTs,
            createdAt: firestore_1.Timestamp.fromMillis(nowMs),
            updatedAt: firestore_1.FieldValue.serverTimestamp(),
        });
        tx.delete(rateRef);
    });
    if (invalidCode) {
        return recordFailureAndThrow("INVALID_CODE");
    }
    await (0, routeNotification_1.routeNotificationCore)({
        uid: params.uid,
        type: "payment",
        priority: "normal",
        title: "Redeem Code Applied!",
        body: `You unlocked ${grantDays} days of ${resolvedRole.toLowerCase()} access (spot #${slotNumber} of ${maxUses}).`,
        actionLabel: "View Plan",
        actionRoute: "open_subscription",
    });
    return {
        redeemed: true,
        role: resolvedRole,
        rewardDays: grantDays,
        grantDays,
        slotNumber,
        maxUses,
        endAtMs: newEndAtMs,
        daysLeft: Math.max(1, Math.ceil((newEndAtMs - nowMs) / config_1.DAY_MS)),
        source: "redeem",
        serverNowMs: nowMs,
    };
}
/**
 * Primary callable `redeemCode(code)`:
 * - Requires Auth + App Check (`enforceAppCheck: true`).
 * - Looks up SHA-256 hash in `redeemCodes/{hash}`.
 * - Enforces max 5 failed attempts / hour / uid brute-force protection with cooldown.
 * - Atomic transaction: checks `redemptions/{uid}`, `usedCount < maxUses`, `active == true`,
 *   increments `usedCount`, writes `redemptions/{uid}`, and grants `source: "redeem"` access.
 */
exports.redeemCode = (0, https_1.onCall)({
    region: "asia-south1",
    enforceAppCheck: true,
    minInstances: 1,
}, async (request) => {
    if (!request.auth) {
        throw new https_1.HttpsError("unauthenticated", "Authentication required.");
    }
    return executeRedeemCodeFlow({
        uid: request.auth.uid,
        rawCode: String(request.data?.code || ""),
        requestedRole: String(request.data?.role || "").trim().toUpperCase(),
        rawDeviceFingerprint: String(request.data?.deviceFingerprint || "").trim(),
        lockoutMs: config_1.HOUR_MS,
    });
});
/**
 * Backward-compatible alias `redeemSubscriptionCode` delegating to the exact same atomic transaction.
 */
exports.redeemSubscriptionCode = (0, https_1.onCall)({
    region: "asia-south1",
}, async (request) => {
    if (!request.auth) {
        throw new https_1.HttpsError("unauthenticated", "Authentication required.");
    }
    return executeRedeemCodeFlow({
        uid: request.auth.uid,
        rawCode: String(request.data?.code || ""),
        requestedRole: String(request.data?.role || "").trim().toUpperCase(),
        rawDeviceFingerprint: String(request.data?.deviceFingerprint || "").trim(),
        lockoutMs: config_1.HOUR_MS,
    });
});
/**
 * Admin-only callable to disable or re-enable a redeem code in `redeemCodes/{hash}`.
 */
exports.setRedeemCodeActive = (0, https_1.onCall)({
    region: "asia-south1",
    enforceAppCheck: true,
}, async (request) => {
    if (!request.auth) {
        throw new https_1.HttpsError("unauthenticated", "Authentication required.");
    }
    const email = String(request.auth.token?.email || "");
    if (!(0, subscriptionPolicy_1.isAdminUser)(email, request.auth.token)) {
        throw new https_1.HttpsError("permission-denied", "ADMIN_ONLY");
    }
    const rawHash = String(request.data?.codeHash || "").trim().toLowerCase();
    const rawCode = String(request.data?.code || "").trim();
    const active = request.data?.active === true;
    const codeHash = rawHash.length === 64 ? rawHash : rawCode ? (0, subscriptionPolicy_1.hashRedeemCode)(rawCode) : "";
    if (!codeHash || codeHash.length !== 64) {
        throw new https_1.HttpsError("invalid-argument", "INVALID_CODE_HASH");
    }
    (0, config_1.ensureAdminApp)();
    const db = (0, config_1.getDb)();
    await db.collection("redeemCodes").doc(codeHash).set({
        codeHash,
        active,
        updatedBy: email || request.auth.uid,
        updatedAt: firestore_1.FieldValue.serverTimestamp(),
    }, { merge: true });
    await db.collection("redeem_campaigns").doc(CAMPAIGN_DOC_ID).set({ active, updatedAt: firestore_1.FieldValue.serverTimestamp() }, { merge: true });
    return { ok: true, codeHash, active };
});
//# sourceMappingURL=redeemCodeService.js.map