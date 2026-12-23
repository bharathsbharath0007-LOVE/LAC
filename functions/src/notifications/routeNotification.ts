import { FieldValue } from "firebase-admin/firestore";
import { getMessaging } from "firebase-admin/messaging";
import * as logger from "firebase-functions/logger";
import { HttpsError, onCall } from "firebase-functions/v2/https";
import {
  ensureAdminApp,
  getDb,
  mapNotificationTypeToSettingKey,
  NotificationPriority,
  NotificationType,
  shouldShowOnHome,
} from "../config";

export interface RouteNotificationInput {
  uid: string;
  type: NotificationType;
  priority: NotificationPriority;
  title: string;
  body: string;
  actionLabel?: string;
  actionRoute?: string;
  relatedEntityId?: string;
  dedupeId?: string;
  highPriorityAndroid?: boolean;
  channelId?: string;
}

export interface RouteNotificationResult {
  notificationId: string;
  showOnHome: boolean;
  pushSentCount: number;
  prunedTokensCount: number;
}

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
export async function routeNotificationCore(
  input: RouteNotificationInput
): Promise<RouteNotificationResult> {
  ensureAdminApp();
  const db = getDb();

  const uid = input.uid.trim();
  if (!uid) {
    throw new Error("routeNotificationCore requires a non-empty uid");
  }

  const showOnHome = shouldShowOnHome(input.type, input.priority);
  const notificationsRef = db.collection("users").doc(uid).collection("notifications");
  const docRef = input.dedupeId ? notificationsRef.doc(input.dedupeId) : notificationsRef.doc();

  await docRef.set(
    {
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
      createdAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    },
    { merge: true }
  );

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
  const settings = (userData.notificationSettings ?? {}) as Record<string, unknown>;
  const settingKey = mapNotificationTypeToSettingKey(input.type);
  const categoryEnabled = settings[settingKey] !== false;

  const rawTokens = Array.isArray(userData.fcmTokens) ? userData.fcmTokens : [];
  const tokens = rawTokens.filter(
    (t): t is string => typeof t === "string" && t.trim().length > 0
  );

  if (!categoryEnabled || tokens.length === 0) {
    return {
      notificationId: docRef.id,
      showOnHome,
      pushSentCount: 0,
      prunedTokensCount: 0,
    };
  }

  const messaging = getMessaging();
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
        channelId:
          input.channelId ??
          (input.priority === "critical" ? "mitr_critical" : "mitr_general"),
      },
    },
  });

  const staleTokens: string[] = [];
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
        fcmTokens: FieldValue.arrayRemove(...staleTokens),
        updatedAt: FieldValue.serverTimestamp(),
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
export async function resolveHomeNotifications(
  uid: string,
  relatedEntityId: string
): Promise<number> {
  const db = getDb();
  const snap = await db
    .collection("users")
    .doc(uid)
    .collection("notifications")
    .where("relatedEntityId", "==", relatedEntityId)
    .where("resolved", "==", false)
    .get();

  if (snap.empty) return 0;

  const batch = db.batch();
  snap.docs.forEach((doc) => {
    batch.update(doc.ref, {
      resolved: true,
      updatedAt: FieldValue.serverTimestamp(),
    });
  });
  await batch.commit();
  return snap.size;
}

/**
 * Admin-only callable wrapper for routeNotification so operational offers/system announcements
 * always flow through the same routing rules and FCM pipeline.
 */
export const routeNotification = onCall(
  { enforceAppCheck: true, region: "asia-south1" },
  async (request) => {
    if (!request.auth) {
      throw new HttpsError("unauthenticated", "Authentication required.");
    }
    const email = request.auth.token.email;
    const isAdmin =
      email === "bharathsbharath0007@gmail.com" && request.auth.token.email_verified === true;
    if (!isAdmin) {
      throw new HttpsError("permission-denied", "Only authorized server admins can route notifications.");
    }

    const data = request.data as Partial<RouteNotificationInput>;
    const validTypes: NotificationType[] = ["role", "payment", "offer", "system"];
    const validPriorities: NotificationPriority[] = ["critical", "normal"];

    if (
      typeof data.uid !== "string" ||
      !data.uid.trim() ||
      !validTypes.includes(data.type as NotificationType) ||
      !validPriorities.includes(data.priority as NotificationPriority) ||
      typeof data.title !== "string" ||
      !data.title.trim() ||
      typeof data.body !== "string" ||
      !data.body.trim()
    ) {
      throw new HttpsError("invalid-argument", "Invalid notification payload.");
    }

    return routeNotificationCore({
      uid: data.uid.trim(),
      type: data.type as NotificationType,
      priority: data.priority as NotificationPriority,
      title: data.title.trim(),
      body: data.body.trim(),
      actionLabel: typeof data.actionLabel === "string" ? data.actionLabel.trim() : "",
      actionRoute: typeof data.actionRoute === "string" ? data.actionRoute.trim() : "",
      relatedEntityId: typeof data.relatedEntityId === "string" ? data.relatedEntityId.trim() : "",
    });
  }
);

/**
 * Allows the authenticated owner to acknowledge an informational critical Home card
 * (marking resolved = true & isRead = true server-side without granting client write access to `resolved`).
 */
export const acknowledgeHomeNotification = onCall(
  { enforceAppCheck: true, region: "asia-south1" },
  async (request) => {
    if (!request.auth) {
      throw new HttpsError("unauthenticated", "Authentication required.");
    }
    const notificationId =
      typeof request.data?.notificationId === "string" ? request.data.notificationId.trim() : "";
    if (!notificationId) {
      throw new HttpsError("invalid-argument", "notificationId is required.");
    }

    const uid = request.auth.uid;
    const db = getDb();
    const docRef = db.collection("users").doc(uid).collection("notifications").doc(notificationId);
    const snap = await docRef.get();
    if (!snap.exists) {
      throw new HttpsError("not-found", "Notification not found.");
    }

    await docRef.update({
      isRead: true,
      resolved: true,
      updatedAt: FieldValue.serverTimestamp(),
    });

    return { ok: true, notificationId };
  }
);
