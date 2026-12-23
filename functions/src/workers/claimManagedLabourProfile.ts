import { FieldValue } from "firebase-admin/firestore";
import { HttpsError, onCall } from "firebase-functions/v2/https";
import { ensureAdminApp, getDb, normalizePhone, sha256Hex } from "../config";

/**
 * Lets a labourer who registers with the same mobile number claim a contractor-created
 * `laborProfiles` document so they take ownership of their profile.
 */
export async function claimManagedLabourProfileCore(
  uid: string,
  rawPhone: string
): Promise<{
  claimed: boolean;
  profileId?: string;
  workerName?: string;
}> {
  const normalized = normalizePhone(rawPhone);
  if (!normalized) {
    throw new HttpsError("invalid-argument", "Enter a valid 10-digit mobile number.");
  }
  const phoneHash = sha256Hex(`labor_profile_phone_v1:${normalized}`);
  const db = getDb();
  const phoneIndexRef = db.collection("laborProfilePhones").doc(phoneHash);
  const phoneIndexSnap = await phoneIndexRef.get();
  if (!phoneIndexSnap.exists) {
    return { claimed: false };
  }
  const profileId = String(phoneIndexSnap.data()?.profileId || "").trim();
  if (!profileId) {
    return { claimed: false };
  }

  const profileRef = db.collection("laborProfiles").doc(profileId);
  let workerName = "";

  await db.runTransaction(async (tx) => {
    const profileSnap = await tx.get(profileRef);
    if (!profileSnap.exists) return;
    const pData = profileSnap.data() ?? {};
    const existingClaimer = String(pData.claimedByUid || "").trim();
    if (existingClaimer && existingClaimer !== uid) {
      throw new HttpsError("already-exists", "This worker profile has already been claimed.");
    }
    workerName = String(pData.name || "");
    tx.update(profileRef, {
      claimedByUid: uid,
      isManaged: false,
      badge: "Claimed by worker",
      claimedAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    });
    tx.update(phoneIndexRef, {
      claimedByUid: uid,
      updatedAt: FieldValue.serverTimestamp(),
    });
  });

  return { claimed: true, profileId, workerName };
}

export const claimManagedLabourProfile = onCall(
  {
    enforceAppCheck: true,
    region: "asia-south1",
  },
  async (request) => {
    if (!request.auth) {
      throw new HttpsError("unauthenticated", "Please sign in first.");
    }
    ensureAdminApp();
    const db = getDb();
    const userSnap = await db.collection("users").doc(request.auth.uid).get();
    const rawPhone =
      String(request.data?.phone || "") ||
      String(request.auth.token.phone_number || "") ||
      String(userSnap.data()?.mobileNumber || userSnap.data()?.phone || "");
    return claimManagedLabourProfileCore(request.auth.uid, rawPhone);
  }
);
