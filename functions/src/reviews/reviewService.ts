import { FieldValue } from "firebase-admin/firestore";
import * as logger from "firebase-functions/logger";
import { HttpsError, onCall } from "firebase-functions/v2/https";
import { ensureAdminApp, getDb } from "../config";

export interface ReviewSubmissionInput {
  hireId: string;
  rating: number;
  text: string;
}

export function validateReviewInput(data: Partial<ReviewSubmissionInput>): {
  hireId: string;
  rating: number;
  text: string;
} {
  const hireId = typeof data.hireId === "string" ? data.hireId.trim() : "";
  const rating = Number(data.rating);
  const text = typeof data.text === "string" ? data.text.trim().slice(0, 600) : "";

  if (!hireId || hireId.length > 160) {
    throw new HttpsError("invalid-argument", "INVALID_HIRE_ID");
  }
  if (!Number.isInteger(rating) || rating < 1 || rating > 5) {
    throw new HttpsError("invalid-argument", "INVALID_RATING_RANGE");
  }
  return { hireId, rating, text };
}

export function computeUpdatedAverageRating(
  currentRating: number,
  currentCount: number,
  newStars: number
): { nextRating: number; nextCount: number } {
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
export const submitLabourReview = onCall(
  {
    region: "asia-south1",
    enforceAppCheck: true,
    minInstances: 0,
  },
  async (request) => {
    if (!request.auth) {
      throw new HttpsError("unauthenticated", "Authentication required.");
    }
    const contractorId = request.auth.uid;
    const { hireId, rating, text } = validateReviewInput(
      (request.data ?? {}) as Partial<ReviewSubmissionInput>
    );

    ensureAdminApp();
    const db = getDb();

    const hireRef = db.collection("hire_requests").doc(hireId);
    const reviewRef = db.collection("reviews").doc(hireId);
    const legacyRatingRef = db.collection("worker_ratings").doc(hireId);

    const result = await db.runTransaction(async (tx) => {
      const hireSnap = await tx.get(hireRef);
      if (!hireSnap.exists) {
        throw new HttpsError("not-found", "HIRE_NOT_FOUND");
      }
      const hireData = hireSnap.data() ?? {};
      if (String(hireData.contractorId || "") !== contractorId) {
        throw new HttpsError("permission-denied", "NOT_HIRE_CONTRACTOR");
      }
      if (String(hireData.status || "").toUpperCase() !== "COMPLETED") {
        throw new HttpsError("failed-precondition", "HIRE_NOT_COMPLETED");
      }

      const existingReview = await tx.get(reviewRef);
      const existingLegacy = await tx.get(legacyRatingRef);
      if (existingReview.exists || existingLegacy.exists) {
        throw new HttpsError("already-exists", "REVIEW_ALREADY_SUBMITTED");
      }

      const labourId = String(hireData.labourId || "").trim();
      const labourOwnerUid = String(hireData.labourOwnerUid || "").trim();
      const contractorName = String(hireData.contractorName || "Contractor").trim().slice(0, 100);
      if (!labourId) {
        throw new HttpsError("failed-precondition", "MISSING_LABOUR_ID");
      }

      const labourRef = db.collection("labour_profiles").doc(labourId);
      const labourSnap = await tx.get(labourRef);
      const currentRating = Number(labourSnap.data()?.rating ?? 0);
      const currentCount = Number(labourSnap.data()?.ratingCount ?? 0);
      const { nextRating, nextCount } = computeUpdatedAverageRating(
        currentRating,
        currentCount,
        rating
      );

      const now = FieldValue.serverTimestamp();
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
  }
);
