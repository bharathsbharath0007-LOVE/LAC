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
exports.revealWorkerPhone = void 0;
exports.evaluateContactRevealRateLimit = evaluateContactRevealRateLimit;
exports.assertContractorRole = assertContractorRole;
exports.canRevealWorkerContact = canRevealWorkerContact;
const firestore_1 = require("firebase-admin/firestore");
const logger = __importStar(require("firebase-functions/logger"));
const https_1 = require("firebase-functions/v2/https");
const config_1 = require("../config");
/**
 * Pure helper (unit-tested): enforces per-contractor hourly and daily phone reveal limits
 * to prevent bulk scraping of worker phone numbers.
 */
function evaluateContactRevealRateLimit(params) {
    const nowMs = params.nowMs ?? Date.now();
    const hourlyLimit = params.hourlyLimit ?? config_1.CONTACT_REVEAL_HOURLY_LIMIT;
    const dailyLimit = params.dailyLimit ?? config_1.CONTACT_REVEAL_DAILY_LIMIT;
    const hourWindowStart = typeof params.hourWindowStartMs === "number" &&
        nowMs - params.hourWindowStartMs < config_1.HOUR_MS
        ? params.hourWindowStartMs
        : nowMs;
    const currentHourly = typeof params.hourWindowStartMs === "number" &&
        nowMs - params.hourWindowStartMs < config_1.HOUR_MS
        ? Math.max(0, params.hourlyCount ?? 0)
        : 0;
    const dayWindowStart = typeof params.dayWindowStartMs === "number" &&
        nowMs - params.dayWindowStartMs < config_1.DAY_MS
        ? params.dayWindowStartMs
        : nowMs;
    const currentDaily = typeof params.dayWindowStartMs === "number" &&
        nowMs - params.dayWindowStartMs < config_1.DAY_MS
        ? Math.max(0, params.dailyCount ?? 0)
        : 0;
    if (currentHourly >= hourlyLimit) {
        return {
            allowed: false,
            reason: "hourly_limit_exceeded",
            nextHourlyCount: currentHourly,
            nextDailyCount: currentDaily,
            nextHourWindowStartMs: hourWindowStart,
            nextDayWindowStartMs: dayWindowStart,
            remainingHour: 0,
            remainingDay: Math.max(0, dailyLimit - currentDaily),
        };
    }
    if (currentDaily >= dailyLimit) {
        return {
            allowed: false,
            reason: "daily_limit_exceeded",
            nextHourlyCount: currentHourly,
            nextDailyCount: currentDaily,
            nextHourWindowStartMs: hourWindowStart,
            nextDayWindowStartMs: dayWindowStart,
            remainingHour: Math.max(0, hourlyLimit - currentHourly),
            remainingDay: 0,
        };
    }
    const nextHourlyCount = currentHourly + 1;
    const nextDailyCount = currentDaily + 1;
    return {
        allowed: true,
        nextHourlyCount,
        nextDailyCount,
        nextHourWindowStartMs: hourWindowStart,
        nextDayWindowStartMs: dayWindowStart,
        remainingHour: Math.max(0, hourlyLimit - nextHourlyCount),
        remainingDay: Math.max(0, dailyLimit - nextDailyCount),
    };
}
/**
 * Server-side Contractor role guard (unit-tested):
 * Contractor role is 100% free and unlocked — requires only role == CONTRACTOR.
 */
function assertContractorRole(userData) {
    const role = String(userData?.role || "").trim().toUpperCase();
    if (role !== "CONTRACTOR") {
        throw new https_1.HttpsError("permission-denied", "Switch to the Contractor role to view worker phone numbers.");
    }
    return { role: "CONTRACTOR", planSource: "FREE" };
}
/**
 * Pure authorization evaluator (unit-tested): determines whether a contractor
 * is permitted to view a worker's phone number.
 */
function canRevealWorkerContact(params) {
    const uid = params.contractorUid.trim();
    if (!uid)
        return false;
    if (params.workerOwnerUid && params.workerOwnerUid === uid)
        return true;
    if (params.creatorUid && params.creatorUid === uid)
        return true;
    if (params.hasAcceptedHireRequest === true)
        return true;
    if (params.consentPublicContact === true)
        return true;
    if (Array.isArray(params.approvedContractorIds) && params.approvedContractorIds.includes(uid)) {
        return true;
    }
    return false;
}
/**
 * Server-enforced, rate-limited, and audit-logged worker phone reveal endpoint.
 * - Supports both registered labourers (`payment_details` / `users` fallback) AND
 *   contractor-added labourers (`laborProfiles/{id}/private/contact`).
 * - Authorizes via accepted hire request, explicit worker contact consent, or creator ownership.
 * - Handles null/missing phone numbers gracefully with `PHONE_NOT_AVAILABLE`.
 */
exports.revealWorkerPhone = (0, https_1.onCall)({
    region: "asia-south1",
}, async (request) => {
    if (!request.auth) {
        throw new https_1.HttpsError("unauthenticated", "Authentication required.");
    }
    const labourId = typeof request.data?.labourId === "string" ? request.data.labourId.trim() : "";
    const isManagedRequested = request.data?.isManagedProfile === true;
    if (!labourId || labourId.length > 120) {
        throw new https_1.HttpsError("invalid-argument", "Invalid worker ID.");
    }
    (0, config_1.ensureAdminApp)();
    const db = (0, config_1.getDb)();
    const uid = request.auth.uid;
    const nowMs = Date.now();
    const userSnap = await db.collection("users").doc(uid).get();
    const userData = userSnap.data() ?? {};
    const contractorAccess = assertContractorRole(userData);
    let mobileNumber = "";
    let upiId = "";
    let labourOwnerUid = "";
    let authorized = false;
    // 1. Check managed labour profile (`laborProfiles/{labourId}`) when requested or present
    const managedSnap = await db.collection("laborProfiles").doc(labourId).get();
    if (isManagedRequested || managedSnap.exists) {
        const managedData = managedSnap.data() ?? {};
        const creatorUid = String(managedData.createdBy || "");
        const claimedByUid = String(managedData.claimedByUid || "");
        labourOwnerUid = claimedByUid || creatorUid;
        const managedHireSnap = await db
            .collection("hireRequests")
            .doc(`${labourId}_${uid}`)
            .get();
        const managedHireStatus = String(managedHireSnap.data()?.status || "").toUpperCase();
        const hasAcceptedManagedHire = managedHireStatus === "ACCEPTED" || managedHireStatus === "CONFIRMED";
        authorized = canRevealWorkerContact({
            contractorUid: uid,
            workerOwnerUid: claimedByUid,
            creatorUid,
            consentPublicContact: managedData.contactPublicConsent === true,
            hasAcceptedHireRequest: hasAcceptedManagedHire,
        });
        if (!authorized) {
            throw new https_1.HttpsError("permission-denied", "CONTACT_REVEAL_NOT_AUTHORIZED");
        }
        const privateContactSnap = await db
            .collection("laborProfiles")
            .doc(labourId)
            .collection("private")
            .doc("contact")
            .get();
        const contactData = privateContactSnap.data() ?? {};
        mobileNumber = String(contactData.mobile || "").trim();
        upiId = String(contactData.upiId || "").trim();
    }
    else {
        // 2. Standard registered labourer (`payment_details/{labourId}` + `users/{ownerUid}` fallback)
        const paymentSnap = await db.collection("payment_details").doc(labourId).get();
        const paymentData = paymentSnap.data() ?? {};
        const profileSnap = await db.collection("labour_profiles").doc(labourId).get();
        const profileData = profileSnap.data() ?? {};
        labourOwnerUid = String(paymentData.userId || profileData.userId || (labourId.startsWith("u_") ? labourId.slice(2) : ""));
        // Check whether this contractor has an ACCEPTED or COMPLETED hire request with this worker
        let hasAcceptedHire = false;
        const hiresSnap = await db
            .collection("hire_requests")
            .where("contractorId", "==", uid)
            .where("labourId", "==", labourId)
            .limit(10)
            .get();
        hasAcceptedHire = hiresSnap.docs.some((doc) => {
            const st = String(doc.data()?.status || "").toUpperCase();
            return st === "ACCEPTED" || st === "COMPLETED";
        });
        const approvedIds = Array.isArray(paymentData.approvedContractorIds)
            ? paymentData.approvedContractorIds.map((v) => String(v))
            : [];
        authorized = canRevealWorkerContact({
            contractorUid: uid,
            workerOwnerUid: labourOwnerUid,
            consentPublicContact: paymentData.consentSubscribedContact === true,
            approvedContractorIds: approvedIds,
            hasAcceptedHireRequest: hasAcceptedHire,
        });
        if (!authorized) {
            throw new https_1.HttpsError("permission-denied", "CONTACT_REVEAL_NOT_AUTHORIZED");
        }
        mobileNumber = String(paymentData.mobileNumber || "").trim();
        upiId = String(paymentData.upiId || "").trim();
        // Fallback to users/{labourOwnerUid}.mobileNumber if payment_details phone is missing
        if (!mobileNumber && labourOwnerUid) {
            const ownerUserSnap = await db.collection("users").doc(labourOwnerUid).get();
            mobileNumber = String(ownerUserSnap.data()?.mobileNumber || "").trim();
        }
    }
    if (!mobileNumber) {
        throw new https_1.HttpsError("failed-precondition", "PHONE_NOT_AVAILABLE");
    }
    const rateRef = db.collection("contact_reveal_rate_limits").doc(uid);
    const logRef = db.collection("contact_reveal_logs").doc();
    let limitResult = null;
    await db.runTransaction(async (tx) => {
        const rateSnap = await tx.get(rateRef);
        const rateData = rateSnap.data() ?? {};
        limitResult = evaluateContactRevealRateLimit({
            hourlyCount: typeof rateData.hourlyCount === "number" ? rateData.hourlyCount : 0,
            hourWindowStartMs: (0, config_1.toMillis)(rateData.hourWindowStartAt),
            dailyCount: typeof rateData.dailyCount === "number" ? rateData.dailyCount : 0,
            dayWindowStartMs: (0, config_1.toMillis)(rateData.dayWindowStartAt),
            nowMs,
        });
        if (!limitResult.allowed) {
            return;
        }
        tx.set(rateRef, {
            userId: uid,
            hourlyCount: limitResult.nextHourlyCount,
            hourWindowStartAt: firestore_1.Timestamp.fromMillis(limitResult.nextHourWindowStartMs),
            dailyCount: limitResult.nextDailyCount,
            dayWindowStartAt: firestore_1.Timestamp.fromMillis(limitResult.nextDayWindowStartMs),
            lastRevealedAt: firestore_1.Timestamp.fromMillis(nowMs),
            updatedAt: firestore_1.FieldValue.serverTimestamp(),
        }, { merge: true });
        tx.set(logRef, {
            contractorUid: uid,
            labourId,
            labourOwnerUid,
            maskedPhone: (0, config_1.maskPhoneNumber)(mobileNumber),
            planSource: contractorAccess.planSource,
            revealedAt: firestore_1.Timestamp.fromMillis(nowMs),
        });
    });
    if (!limitResult || !limitResult.allowed) {
        const blocked = limitResult;
        logger.warn("Blocked bulk contact reveal attempt", {
            contractorUid: uid,
            reason: blocked?.reason || "rate_limited",
        });
        throw new https_1.HttpsError("resource-exhausted", blocked?.reason === "daily_limit_exceeded"
            ? "Daily phone reveal limit reached."
            : "Hourly phone reveal limit reached.");
    }
    const finalResult = limitResult;
    return {
        labourId,
        mobileNumber,
        upiId,
        revealsRemainingHour: finalResult.remainingHour,
        revealsRemainingDay: finalResult.remainingDay,
        serverNowMs: nowMs,
    };
});
//# sourceMappingURL=revealWorkerPhone.js.map