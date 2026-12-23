"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
exports.getAdminSubscriptionReport = exports.reviewManualUtr = exports.submitManualUtr = void 0;
const firestore_1 = require("firebase-admin/firestore");
const https_1 = require("firebase-functions/v2/https");
const config_1 = require("../config");
const routeNotification_1 = require("../notifications/routeNotification");
const subscriptionPolicy_1 = require("./subscriptionPolicy");
const subscriptionService_1 = require("./subscriptionService");
async function assertManualUtrEnabled() {
    if ((process.env.ENABLE_MANUAL_UTR_FALLBACK || "").trim().toLowerCase() === "true") {
        return;
    }
    const cfgSnap = await (0, config_1.getDb)().collection("app_config").doc("payments").get();
    if (cfgSnap.exists && cfgSnap.data()?.enableManualUtrFallback === true) {
        return;
    }
    throw new https_1.HttpsError("failed-precondition", "MANUAL_UTR_DISABLED");
}
function assertAdminCaller(request) {
    if (!request.auth) {
        throw new https_1.HttpsError("unauthenticated", "Authentication required.");
    }
    const email = String(request.auth.token?.email || "");
    if (!(0, subscriptionPolicy_1.isAdminUser)(email, request.auth.token)) {
        throw new https_1.HttpsError("permission-denied", "ADMIN_ONLY");
    }
}
/**
 * Optional manual UTR fallback (strictly behind server feature flag — OFF by default).
 * Rejects duplicate UTRs atomically using sha256(utr) as doc ID and rate-limits submissions.
 */
exports.submitManualUtr = (0, https_1.onCall)({
    region: "asia-south1",
}, async (request) => {
    if (!request.auth) {
        throw new https_1.HttpsError("unauthenticated", "Authentication required.");
    }
    (0, config_1.ensureAdminApp)();
    await assertManualUtrEnabled();
    const uid = request.auth.uid;
    const rawRole = String(request.data?.role || "").trim().toUpperCase();
    const rawPlanId = String(request.data?.planId || "").trim().toLowerCase();
    const rawUtr = String(request.data?.utrNumber || "");
    const planCheck = (0, subscriptionPolicy_1.resolvePlanForRole)(rawRole, rawPlanId);
    if (!planCheck.ok) {
        throw new https_1.HttpsError("failed-precondition", planCheck.errorCode);
    }
    if (!(0, subscriptionPolicy_1.isValidUtrNumber)(rawUtr)) {
        throw new https_1.HttpsError("invalid-argument", "INVALID_UTR");
    }
    const plan = planCheck.plan;
    const normalizedUtr = (0, subscriptionPolicy_1.normalizeUtrNumber)(rawUtr);
    const utrHash = (0, config_1.sha256Hex)(`utr:${normalizedUtr}`);
    const db = (0, config_1.getDb)();
    const nowMs = Date.now();
    // Per-user rate limit: max 5 UTR submissions per 24h
    const recentSnap = await db
        .collection("manual_utr_submissions")
        .where("userId", "==", uid)
        .where("createdAt", ">=", firestore_1.Timestamp.fromMillis(nowMs - config_1.DAY_MS))
        .limit(6)
        .get();
    if (recentSnap.size >= 5) {
        throw new https_1.HttpsError("resource-exhausted", "RATE_LIMITED");
    }
    const utrRef = db.collection("manual_utr_submissions").doc(utrHash);
    const userSnap = await db.collection("users").doc(uid).get();
    const userData = userSnap.data() ?? {};
    await db.runTransaction(async (tx) => {
        const existing = await tx.get(utrRef);
        if (existing.exists) {
            throw new https_1.HttpsError("already-exists", "DUPLICATE_UTR");
        }
        tx.set(utrRef, {
            submissionId: utrHash,
            utrNumber: normalizedUtr,
            userId: uid,
            userName: String(userData.displayName || ""),
            userEmail: String(userData.email || ""),
            role: plan.role,
            planId: plan.planId,
            billingCycle: plan.billingCycle,
            amountPaise: plan.amountPaise,
            amountInr: plan.amountInr,
            durationDays: plan.durationDays,
            payeeDisplayName: config_1.PAYEE_DISPLAY_NAME,
            status: "PENDING_VERIFICATION",
            reviewNote: "",
            createdAt: firestore_1.Timestamp.fromMillis(nowMs),
            updatedAt: firestore_1.FieldValue.serverTimestamp(),
        });
    });
    return {
        submissionId: utrHash,
        status: "PENDING_VERIFICATION",
        serverNowMs: nowMs,
    };
});
/**
 * Admin-only callable to approve or reject a pending manual UTR submission.
 * On approval, atomically unlocks the user's role and generates an invoice.
 */
exports.reviewManualUtr = (0, https_1.onCall)({
    region: "asia-south1",
}, async (request) => {
    assertAdminCaller(request);
    const submissionId = String(request.data?.submissionId || "").trim();
    const decision = String(request.data?.decision || "").trim().toUpperCase();
    const reviewNote = String(request.data?.reviewNote || "").trim().slice(0, 240);
    if (!submissionId || (decision !== "APPROVED" && decision !== "REJECTED")) {
        throw new https_1.HttpsError("invalid-argument", "Invalid UTR review request.");
    }
    (0, config_1.ensureAdminApp)();
    const db = (0, config_1.getDb)();
    const nowMs = Date.now();
    const ref = db.collection("manual_utr_submissions").doc(submissionId);
    let submissionData = {};
    await db.runTransaction(async (tx) => {
        const snap = await tx.get(ref);
        if (!snap.exists) {
            throw new https_1.HttpsError("not-found", "SUBMISSION_NOT_FOUND");
        }
        submissionData = snap.data() ?? {};
        if (String(submissionData.status || "") !== "PENDING_VERIFICATION") {
            throw new https_1.HttpsError("failed-precondition", "ALREADY_REVIEWED");
        }
        tx.set(ref, {
            status: decision,
            reviewNote,
            reviewedBy: String(request.auth?.token?.email || request.auth?.uid || ""),
            reviewedAt: firestore_1.Timestamp.fromMillis(nowMs),
            updatedAt: firestore_1.FieldValue.serverTimestamp(),
        }, { merge: true });
    });
    const targetUid = String(submissionData.userId || "");
    const role = String(submissionData.role || "CONTRACTOR");
    if (decision === "APPROVED" && targetUid) {
        await (0, subscriptionService_1.writeRoleEntitlementAndInvoice)({
            uid: targetUid,
            role,
            planId: String(submissionData.planId || ""),
            billingCycle: String(submissionData.billingCycle || "MONTHLY") === "YEARLY" ? "YEARLY" : "MONTHLY",
            source: "MANUAL_UTR",
            amountPaise: Number(submissionData.amountPaise || 0),
            durationDays: Number(submissionData.durationDays || 30),
            externalRef: `UTR:${String(submissionData.utrNumber || submissionId)}`,
            autoRenewing: false,
            nowMs,
        });
        await (0, routeNotification_1.routeNotificationCore)({
            uid: targetUid,
            type: "payment",
            priority: "normal",
            title: "Payment Verified",
            body: `Your UTR payment to ${config_1.PAYEE_DISPLAY_NAME} was approved. Your ${role.toLowerCase()} plan is active.`,
            actionLabel: "View Plan",
            actionRoute: "open_subscription",
        });
    }
    else if (decision === "REJECTED" && targetUid) {
        await (0, routeNotification_1.routeNotificationCore)({
            uid: targetUid,
            type: "payment",
            priority: "normal",
            title: "UTR Payment Not Verified",
            body: reviewNote || "We could not match your UTR reference. Please check and try UPI or Play Store.",
            actionLabel: "View Plans",
            actionRoute: "open_subscription",
        });
    }
    return {
        submissionId,
        status: decision,
        serverNowMs: nowMs,
    };
});
/**
 * Admin-only Revenue, Subscription, Redeem Code, and Pending UTR Analytics Dashboard.
 */
exports.getAdminSubscriptionReport = (0, https_1.onCall)({
    region: "asia-south1",
}, async (request) => {
    assertAdminCaller(request);
    (0, config_1.ensureAdminApp)();
    const db = (0, config_1.getDb)();
    const nowMs = Date.now();
    const [usersSnap, invoicesSnap, campaignSnap, redeemRecordsSnap, pendingUtrSnap] = await Promise.all([
        db.collection("users").limit(1000).get(),
        db.collection("subscription_invoices").orderBy("createdAt", "desc").limit(1000).get(),
        db.collection("redeem_campaigns").doc("bharath1629_launch").get(),
        db.collection("redeem_records").orderBy("redeemedAt", "desc").limit(100).get(),
        db
            .collection("manual_utr_submissions")
            .where("status", "==", "PENDING_VERIFICATION")
            .limit(50)
            .get(),
    ]);
    const roleCounts = {
        CONTRACTOR: { active: 0, trial: 0, grace: 0, cancelledActive: 0, expired: 0, refunded: 0 },
        LABOUR: { active: 0, trial: 0, grace: 0, cancelledActive: 0, expired: 0, refunded: 0 },
    };
    for (const doc of usersSnap.docs) {
        const data = doc.data();
        for (const role of ["CONTRACTOR", "LABOUR"]) {
            const ent = (0, subscriptionPolicy_1.evaluateRoleEntitlement)(data, role, nowMs);
            switch (ent.status) {
                case "ACTIVE":
                    roleCounts[role].active++;
                    break;
                case "TRIAL":
                    roleCounts[role].trial++;
                    break;
                case "GRACE_PERIOD":
                case "BILLING_RETRY":
                    roleCounts[role].grace++;
                    break;
                case "CANCELLED_ACTIVE":
                    roleCounts[role].cancelledActive++;
                    break;
                case "EXPIRED":
                    roleCounts[role].expired++;
                    break;
                case "REFUNDED":
                    roleCounts[role].refunded++;
                    break;
                default:
                    break;
            }
        }
    }
    let totalRevenuePaise = 0;
    let contractorRevenuePaise = 0;
    let labourRevenuePaise = 0;
    let refundedPaise = 0;
    let playRevenuePaise = 0;
    let razorpayRevenuePaise = 0;
    let manualUtrRevenuePaise = 0;
    let totalRedeemCount = 0;
    const emptyBucket = () => ({
        contractorPaise: 0,
        labourPaise: 0,
        totalPaise: 0,
        playPaise: 0,
        razorpayPaise: 0,
        manualUtrPaise: 0,
        redeemCount: 0,
    });
    const revenueByMonth = {};
    const revenueByYear = {};
    for (const doc of invoicesSnap.docs) {
        const inv = doc.data();
        const amountPaise = Number(inv.amountPaise || 0);
        const status = String(inv.status || "PAID").toUpperCase();
        const role = String(inv.role || "CONTRACTOR").toUpperCase();
        const rawSource = String(inv.canonicalSource || inv.source || "").trim().toUpperCase();
        const ym = String(inv.yearMonth || "unknown");
        const yr = String(inv.year || "unknown");
        if (!revenueByMonth[ym])
            revenueByMonth[ym] = emptyBucket();
        if (!revenueByYear[yr])
            revenueByYear[yr] = emptyBucket();
        if (status === "FREE_REDEEM" || rawSource === "REDEEM" || rawSource === "REDEEM_CODE") {
            totalRedeemCount++;
            revenueByMonth[ym].redeemCount++;
            revenueByYear[yr].redeemCount++;
            continue;
        }
        if (status === "REFUNDED") {
            refundedPaise += amountPaise;
            continue;
        }
        if (status !== "PAID" || amountPaise <= 0)
            continue;
        totalRevenuePaise += amountPaise;
        if (role === "LABOUR")
            labourRevenuePaise += amountPaise;
        else
            contractorRevenuePaise += amountPaise;
        const isPlay = rawSource === "PLAY" || rawSource === "GOOGLE_PLAY";
        const isManualUtr = rawSource === "MANUAL_UTR";
        if (isPlay) {
            playRevenuePaise += amountPaise;
            revenueByMonth[ym].playPaise += amountPaise;
            revenueByYear[yr].playPaise += amountPaise;
        }
        else if (isManualUtr) {
            manualUtrRevenuePaise += amountPaise;
            revenueByMonth[ym].manualUtrPaise += amountPaise;
            revenueByYear[yr].manualUtrPaise += amountPaise;
        }
        else {
            razorpayRevenuePaise += amountPaise;
            revenueByMonth[ym].razorpayPaise += amountPaise;
            revenueByYear[yr].razorpayPaise += amountPaise;
        }
        revenueByMonth[ym].totalPaise += amountPaise;
        if (role === "LABOUR")
            revenueByMonth[ym].labourPaise += amountPaise;
        else
            revenueByMonth[ym].contractorPaise += amountPaise;
        revenueByYear[yr].totalPaise += amountPaise;
        if (role === "LABOUR")
            revenueByYear[yr].labourPaise += amountPaise;
        else
            revenueByYear[yr].contractorPaise += amountPaise;
    }
    const campaignData = campaignSnap.data() ?? {};
    const redeemRecords = redeemRecordsSnap.docs.map((d) => {
        const r = d.data();
        return {
            recordId: d.id,
            userId: String(r.userId || ""),
            userName: String(r.userName || ""),
            userEmail: String(r.userEmail || ""),
            maskedPhone: String(r.maskedPhone || ""),
            role: String(r.role || ""),
            slotNumber: Number(r.slotNumber || 0),
            rewardDays: Number(r.rewardDays || 30),
            redeemedAtMs: (0, config_1.toMillis)(r.redeemedAt) ?? 0,
            newExpiryAtMs: (0, config_1.toMillis)(r.newExpiryAt) ?? 0,
        };
    });
    const pendingUtrs = pendingUtrSnap.docs.map((d) => {
        const u = d.data();
        return {
            submissionId: d.id,
            utrNumber: String(u.utrNumber || ""),
            userId: String(u.userId || ""),
            userName: String(u.userName || ""),
            userEmail: String(u.userEmail || ""),
            role: String(u.role || ""),
            planId: String(u.planId || ""),
            amountInr: Number(u.amountInr || 0),
            createdAtMs: (0, config_1.toMillis)(u.createdAt) ?? 0,
        };
    });
    return {
        merchantDisplayName: config_1.PAYEE_DISPLAY_NAME,
        serverNowMs: nowMs,
        roleCounts,
        revenue: {
            totalInr: Math.round(totalRevenuePaise / 100),
            contractorInr: Math.round(contractorRevenuePaise / 100),
            labourInr: Math.round(labourRevenuePaise / 100),
            refundedInr: Math.round(refundedPaise / 100),
            bySource: {
                playInr: Math.round(playRevenuePaise / 100),
                razorpayInr: Math.round(razorpayRevenuePaise / 100),
                manualUtrInr: Math.round(manualUtrRevenuePaise / 100),
                redeemCount: Math.max(totalRedeemCount, Number(campaignData.usedCount || 0)),
            },
            byMonth: Object.entries(revenueByMonth)
                .sort(([a], [b]) => b.localeCompare(a))
                .map(([month, v]) => ({
                month,
                contractorInr: Math.round(v.contractorPaise / 100),
                labourInr: Math.round(v.labourPaise / 100),
                totalInr: Math.round(v.totalPaise / 100),
                playInr: Math.round(v.playPaise / 100),
                razorpayInr: Math.round(v.razorpayPaise / 100),
                redeemCount: v.redeemCount,
            })),
            byYear: Object.entries(revenueByYear)
                .sort(([a], [b]) => b.localeCompare(a))
                .map(([year, v]) => ({
                year,
                contractorInr: Math.round(v.contractorPaise / 100),
                labourInr: Math.round(v.labourPaise / 100),
                totalInr: Math.round(v.totalPaise / 100),
                playInr: Math.round(v.playPaise / 100),
                razorpayInr: Math.round(v.razorpayPaise / 100),
                redeemCount: v.redeemCount,
            })),
        },
        redeemReport: {
            usedCount: Math.max(Number(campaignData.usedCount || 0), totalRedeemCount),
            maxUses: Number(campaignData.maxUses || 100),
            records: redeemRecords,
        },
        pendingUtrs,
    };
});
//# sourceMappingURL=manualUtrAndAdmin.js.map