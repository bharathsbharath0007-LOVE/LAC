"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
exports.claimManagedLabourProfile = void 0;
exports.claimManagedLabourProfileCore = claimManagedLabourProfileCore;
const firestore_1 = require("firebase-admin/firestore");
const https_1 = require("firebase-functions/v2/https");
const config_1 = require("../config");
/**
 * Lets a labourer who registers with the same mobile number claim a contractor-created
 * `laborProfiles` document so they take ownership of their profile.
 */
async function claimManagedLabourProfileCore(uid, rawPhone) {
    const normalized = (0, config_1.normalizePhone)(rawPhone);
    if (!normalized) {
        throw new https_1.HttpsError("invalid-argument", "Enter a valid 10-digit mobile number.");
    }
    const phoneHash = (0, config_1.sha256Hex)(`labor_profile_phone_v1:${normalized}`);
    const db = (0, config_1.getDb)();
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
        if (!profileSnap.exists)
            return;
        const pData = profileSnap.data() ?? {};
        const existingClaimer = String(pData.claimedByUid || "").trim();
        if (existingClaimer && existingClaimer !== uid) {
            throw new https_1.HttpsError("already-exists", "This worker profile has already been claimed.");
        }
        workerName = String(pData.name || "");
        tx.update(profileRef, {
            claimedByUid: uid,
            isManaged: false,
            badge: "Claimed by worker",
            claimedAt: firestore_1.FieldValue.serverTimestamp(),
            updatedAt: firestore_1.FieldValue.serverTimestamp(),
        });
        tx.update(phoneIndexRef, {
            claimedByUid: uid,
            updatedAt: firestore_1.FieldValue.serverTimestamp(),
        });
    });
    return { claimed: true, profileId, workerName };
}
exports.claimManagedLabourProfile = (0, https_1.onCall)({
    enforceAppCheck: true,
    region: "asia-south1",
}, async (request) => {
    if (!request.auth) {
        throw new https_1.HttpsError("unauthenticated", "Please sign in first.");
    }
    (0, config_1.ensureAdminApp)();
    const db = (0, config_1.getDb)();
    const userSnap = await db.collection("users").doc(request.auth.uid).get();
    const rawPhone = String(request.data?.phone || "") ||
        String(request.auth.token.phone_number || "") ||
        String(userSnap.data()?.mobileNumber || userSnap.data()?.phone || "");
    return claimManagedLabourProfileCore(request.auth.uid, rawPhone);
});
//# sourceMappingURL=claimManagedLabourProfile.js.map