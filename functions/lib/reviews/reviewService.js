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
exports.submitLabourReview = void 0;
exports.validateReviewInput = validateReviewInput;
exports.computeUpdatedAverageRating = computeUpdatedAverageRating;
const firestore_1 = require("firebase-admin/firestore");
const logger = __importStar(require("firebase-functions/logger"));
const https_1 = require("firebase-functions/v2/https");
const config_1 = require("../config");
function validateReviewInput(data) {
    const hireId = typeof data.hireId === "string" ? data.hireId.trim() : "";
    const rating = Number(data.rating);
    const text = typeof data.text === "string" ? data.text.trim().slice(0, 600) : "";
    if (!hireId || hireId.length > 160) {
        throw new https_1.HttpsError("invalid-argument", "INVALID_HIRE_ID");
    }
    if (!Number.isInteger(rating) || rating < 1 || rating > 5) {
        throw new https_1.HttpsError("invalid-argument", "INVALID_RATING_RANGE");
    }
    return { hireId, rating, text };
}
function computeUpdatedAverageRating(currentRating, currentCount, newStars) {
    const safeCount = Number.isFinite(currentCount) && currentCount >= 0 ? Math.floor(currentCount) : 0;
    const safeRating = Number.isFinite(currentRating) && currentRating > 0 ? currentRating : 0;
    const safeStars = Math.min(5, Math.max(1, Math.round(newStars)));
    const nextCount = safeCount + 1;
    const total = safeRating * safeCount + safeStars;
    const nextRating = Math.round((total / nextCount) * 10) / 10;
    return { nextRating, nextCount };
}
/**
 * Server-authoritative review submission.
 * - Verifies a COMPLETED hire exists between the caller (contractor) and the worker.
 * - Enforces strictly one review per hire (`reviews/{hireId}` as doc ID).
 * - Updates the worker's average rating and count inside a single Firestore transaction.
 */
exports.submitLabourReview = (0, https_1.onCall)({
    region: "asia-south1",
    enforceAppCheck: true,
    minInstances: 0,
}, async (request) => {
    if (!request.auth) {
        throw new https_1.HttpsError("unauthenticated", "Authentication required.");
    }
    const contractorId = request.auth.uid;
    const { hireId, rating, text } = validateReviewInput((request.data ?? {}));
    (0, config_1.ensureAdminApp)();
    const db = (0, config_1.getDb)();
    const hireRef = db.collection("hire_requests").doc(hireId);
    const reviewRef = db.collection("reviews").doc(hireId);
    const legacyRatingRef = db.collection("worker_ratings").doc(hireId);
    const result = await db.runTransaction(async (tx) => {
        const hireSnap = await tx.get(hireRef);
        if (!hireSnap.exists) {
            throw new https_1.HttpsError("not-found", "HIRE_NOT_FOUND");
        }
        const hireData = hireSnap.data() ?? {};
        if (String(hireData.contractorId || "") !== contractorId) {
            throw new https_1.HttpsError("permission-denied", "NOT_HIRE_CONTRACTOR");
        }
        if (String(hireData.status || "").toUpperCase() !== "COMPLETED") {
            throw new https_1.HttpsError("failed-precondition", "HIRE_NOT_COMPLETED");
        }
        const existingReview = await tx.get(reviewRef);
        const existingLegacy = await tx.get(legacyRatingRef);
        if (existingReview.exists || existingLegacy.exists) {
            throw new https_1.HttpsError("already-exists", "REVIEW_ALREADY_SUBMITTED");
        }
        const labourId = String(hireData.labourId || "").trim();
        const labourOwnerUid = String(hireData.labourOwnerUid || "").trim();
        const contractorName = String(hireData.contractorName || "Contractor").trim().slice(0, 100);
        if (!labourId) {
            throw new https_1.HttpsError("failed-precondition", "MISSING_LABOUR_ID");
        }
        const labourRef = db.collection("labour_profiles").doc(labourId);
        const labourSnap = await tx.get(labourRef);
        const currentRating = Number(labourSnap.data()?.rating ?? 0);
        const currentCount = Number(labourSnap.data()?.ratingCount ?? 0);
        const { nextRating, nextCount } = computeUpdatedAverageRating(currentRating, currentCount, rating);
        const now = firestore_1.FieldValue.serverTimestamp();
        tx.set(reviewRef, {
            hireId,
            labourId,
            labourOwnerUid,
            contractorId,
            contractorName,
            rating,
            text,
            createdAt: now,
        });
        // Mirror into legacy worker_ratings/{hireId} so existing queries stay consistent
        tx.set(legacyRatingRef, {
            hireId,
            labourId,
            labourOwnerUid,
            contractorId,
            contractorName,
            stars: rating,
            comment: text,
            createdAt: now,
        });
        if (labourSnap.exists) {
            tx.update(labourRef, {
                rating: nextRating,
                ratingCount: nextCount,
                lastRatedHireId: hireId,
                updatedAt: now,
            });
        }
        tx.update(hireRef, {
            rated: true,
            updatedAt: now,
        });
        return { reviewId: hireId, labourId, rating: nextRating, ratingCount: nextCount };
    });
    logger.info("Submitted verified labour review", {
        hireId,
        contractorId,
        labourId: result.labourId,
        rating: result.rating,
    });
    return result;
});
//# sourceMappingURL=reviewService.js.map