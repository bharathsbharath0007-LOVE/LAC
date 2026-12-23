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
exports.acknowledgeHomeNotification = exports.routeNotification = void 0;
exports.routeNotificationCore = routeNotificationCore;
exports.resolveHomeNotifications = resolveHomeNotifications;
const firestore_1 = require("firebase-admin/firestore");
const messaging_1 = require("firebase-admin/messaging");
const logger = __importStar(require("firebase-functions/logger"));
const https_1 = require("firebase-functions/v2/https");
const config_1 = require("../config");
const INVALID_FCM_ERROR_CODES = new Set([
    "messaging/registration-token-not-registered",
    "messaging/invalid-registration-token",
    "messaging/invalid-argument",
]);
/**
 * Central notification router. Every server-generated notification MUST pass through this function.
 *
 * Routing invariant:
 * - Critical role-change and labour payment issues -> showOnHome = true (Home + Notifications)
 * - Offers, updates, reminders, system messages, receipts -> showOnHome = false (Notifications ONLY)
 */
async function routeNotificationCore(input) {
    (0, config_1.ensureAdminApp)();
    const db = (0, config_1.getDb)();
    const uid = input.uid.trim();
    if (!uid) {
        throw new Error("routeNotificationCore requires a non-empty uid");
    }
    const showOnHome = (0, config_1.shouldShowOnHome)(input.type, input.priority);
    const notificationsRef = db.collection("users").doc(uid).collection("notifications");
    const docRef = input.dedupeId ? notificationsRef.doc(input.dedupeId) : notificationsRef.doc();
    await docRef.set({
        type: input.type,
        priority: input.priority,
        title: input.title.slice(0, 140),
        body: input.body.slice(0, 500),
        isRead: false,
        resolved: !showOnHome,
        showOnHome,
        actionLabel: input.actionLabel ?? "",
        actionRoute: input.actionRoute ?? "",
        relatedEntityId: input.relatedEntityId ?? "",
        createdAt: firestore_1.FieldValue.serverTimestamp(),
        updatedAt: firestore_1.FieldValue.serverTimestamp(),
    }, { merge: true });
    // Respect user's per-category notification preferences and prune stale FCM tokens
    const userSnap = await db.collection("users").doc(uid).get();
    if (!userSnap.exists) {
        return {
            notificationId: docRef.id,
            showOnHome,
            pushSentCount: 0,
            prunedTokensCount: 0,
        };
    }
    const userData = userSnap.data() ?? {};
    const settings = (userData.notificationSettings ?? {});
    const settingKey = (0, config_1.mapNotificationTypeToSettingKey)(input.type);
    const categoryEnabled = settings[settingKey] !== false;
    const rawTokens = Array.isArray(userData.fcmTokens) ? userData.fcmTokens : [];
    const tokens = rawTokens.filter((t) => typeof t === "string" && t.trim().length > 0);
    if (!categoryEnabled || tokens.length === 0) {
        return {
            notificationId: docRef.id,
            showOnHome,
            pushSentCount: 0,
            prunedTokensCount: 0,
        };
    }
    const messaging = (0, messaging_1.getMessaging)();
    const response = await messaging.sendEachForMulticast({
        tokens,
        notification: {
            title: input.title.slice(0, 120),
            body: input.body.slice(0, 240),
        },
        data: {
            notificationId: docRef.id,
            type: input.type,
            priority: input.priority,
            showOnHome: String(showOnHome),
            actionRoute: input.actionRoute ?? "",
            relatedEntityId: input.relatedEntityId ?? "",
        },
        android: {
            priority: input.highPriorityAndroid || input.priority === "critical" ? "high" : "normal",
            notification: {
                channelId: input.channelId ??
                    (input.priority === "critical" ? "mitr_critical" : "mitr_general"),
            },
        },
    });
    const staleTokens = [];
    response.responses.forEach((res, idx) => {
        if (!res.success && res.error && INVALID_FCM_ERROR_CODES.has(res.error.code)) {
            staleTokens.push(tokens[idx]);
        }
    });
    if (staleTokens.length > 0) {
        await db
            .collection("users")
            .doc(uid)
            .update({
            fcmTokens: firestore_1.FieldValue.arrayRemove(...staleTokens),
            updatedAt: firestore_1.FieldValue.serverTimestamp(),
        });
        logger.info("Pruned stale FCM tokens", { uid, count: staleTokens.length });
    }
    return {
        notificationId: docRef.id,
        showOnHome,
        pushSentCount: response.successCount,
        prunedTokensCount: staleTokens.length,
    };
}
/**
 * Resolves all active Home priority cards matching a relatedEntityId (e.g., settled labour payment).
 */
async function resolveHomeNotifications(uid, relatedEntityId) {
    const db = (0, config_1.getDb)();
    const snap = await db
        .collection("users")
        .doc(uid)
        .collection("notifications")
        .where("relatedEntityId", "==", relatedEntityId)
        .where("resolved", "==", false)
        .get();
    if (snap.empty)
        return 0;
    const batch = db.batch();
    snap.docs.forEach((doc) => {
        batch.update(doc.ref, {
            resolved: true,
            updatedAt: firestore_1.FieldValue.serverTimestamp(),
        });
    });
    await batch.commit();
    return snap.size;
}
/**
 * Admin-only callable wrapper for routeNotification so operational offers/system announcements
 * always flow through the same routing rules and FCM pipeline.
 */
exports.routeNotification = (0, https_1.onCall)({ enforceAppCheck: true, region: "asia-south1" }, async (request) => {
    if (!request.auth) {
        throw new https_1.HttpsError("unauthenticated", "Authentication required.");
    }
    const email = request.auth.token.email;
    const isAdmin = email === "bharathsbharath0007@gmail.com" && request.auth.token.email_verified === true;
    if (!isAdmin) {
        throw new https_1.HttpsError("permission-denied", "Only authorized server admins can route notifications.");
    }
    const data = request.data;
    const validTypes = ["role", "payment", "offer", "system"];
    const validPriorities = ["critical", "normal"];
    if (typeof data.uid !== "string" ||
        !data.uid.trim() ||
        !validTypes.includes(data.type) ||
        !validPriorities.includes(data.priority) ||
        typeof data.title !== "string" ||
        !data.title.trim() ||
        typeof data.body !== "string" ||
        !data.body.trim()) {
        throw new https_1.HttpsError("invalid-argument", "Invalid notification payload.");
    }
    return routeNotificationCore({
        uid: data.uid.trim(),
        type: data.type,
        priority: data.priority,
        title: data.title.trim(),
        body: data.body.trim(),
        actionLabel: typeof data.actionLabel === "string" ? data.actionLabel.trim() : "",
        actionRoute: typeof data.actionRoute === "string" ? data.actionRoute.trim() : "",
        relatedEntityId: typeof data.relatedEntityId === "string" ? data.relatedEntityId.trim() : "",
    });
});
/**
 * Allows the authenticated owner to acknowledge an informational critical Home card
 * (marking resolved = true & isRead = true server-side without granting client write access to `resolved`).
 */
exports.acknowledgeHomeNotification = (0, https_1.onCall)({ enforceAppCheck: true, region: "asia-south1" }, async (request) => {
    if (!request.auth) {
        throw new https_1.HttpsError("unauthenticated", "Authentication required.");
    }
    const notificationId = typeof request.data?.notificationId === "string" ? request.data.notificationId.trim() : "";
    if (!notificationId) {
        throw new https_1.HttpsError("invalid-argument", "notificationId is required.");
    }
    const uid = request.auth.uid;
    const db = (0, config_1.getDb)();
    const docRef = db.collection("users").doc(uid).collection("notifications").doc(notificationId);
    const snap = await docRef.get();
    if (!snap.exists) {
        throw new https_1.HttpsError("not-found", "Notification not found.");
    }
    await docRef.update({
        isRead: true,
        resolved: true,
        updatedAt: firestore_1.FieldValue.serverTimestamp(),
    });
    return { ok: true, notificationId };
});
//# sourceMappingURL=routeNotification.js.map