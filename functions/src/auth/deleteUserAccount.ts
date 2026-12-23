import { getAuth } from "firebase-admin/auth";
import * as logger from "firebase-functions/logger";
import { HttpsError, onCall } from "firebase-functions/v2/https";
import { ensureAdminApp, getDb } from "../config";

async function deleteCollectionBatch(
  collectionRef: FirebaseFirestore.CollectionReference,
  batchSize = 100
): Promise<void> {
  const db = getDb();
  let snap = await collectionRef.limit(batchSize).get();
  while (!snap.empty) {
    const batch = db.batch();
    snap.docs.forEach((doc) => batch.delete(doc.ref));
    await batch.commit();
    snap = await collectionRef.limit(batchSize).get();
  }
}

/**
 * Deletes the authenticated user's profile, subcollections, and Firebase Auth record.
 */
export const deleteUserAccount = onCall(
  {
    enforceAppCheck: true,
    region: "asia-south1",
  },
  async (request) => {
    if (!request.auth) {
      throw new HttpsError("unauthenticated", "Authentication required.");
    }

    ensureAdminApp();
    const uid = request.auth.uid;
    const db = getDb();
    const userRef = db.collection("users").doc(uid);

    await deleteCollectionBatch(userRef.collection("notifications"));
    await deleteCollectionBatch(userRef.collection("search_history"));
    await deleteCollectionBatch(userRef.collection("lucky_chat"));
    await userRef.delete();

    await getAuth().deleteUser(uid);
    logger.info("Deleted user account and subcollections", { uid });

    return { ok: true };
  }
);
