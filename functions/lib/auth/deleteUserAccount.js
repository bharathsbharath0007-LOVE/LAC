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
exports.deleteUserAccount = void 0;
const auth_1 = require("firebase-admin/auth");
const logger = __importStar(require("firebase-functions/logger"));
const https_1 = require("firebase-functions/v2/https");
const config_1 = require("../config");
async function deleteCollectionBatch(collectionRef, batchSize = 100) {
    const db = (0, config_1.getDb)();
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
exports.deleteUserAccount = (0, https_1.onCall)({
    enforceAppCheck: true,
    region: "asia-south1",
}, async (request) => {
    if (!request.auth) {
        throw new https_1.HttpsError("unauthenticated", "Authentication required.");
    }
    (0, config_1.ensureAdminApp)();
    const uid = request.auth.uid;
    const db = (0, config_1.getDb)();
    const userRef = db.collection("users").doc(uid);
    await deleteCollectionBatch(userRef.collection("notifications"));
    await deleteCollectionBatch(userRef.collection("search_history"));
    await deleteCollectionBatch(userRef.collection("lucky_chat"));
    await userRef.delete();
    await (0, auth_1.getAuth)().deleteUser(uid);
    logger.info("Deleted user account and subcollections", { uid });
    return { ok: true };
});
//# sourceMappingURL=deleteUserAccount.js.map