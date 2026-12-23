import { FieldValue, Timestamp } from "firebase-admin/firestore";
import * as logger from "firebase-functions/logger";
import { HttpsError, onCall, onRequest } from "firebase-functions/v2/https";
import * as crypto from "node:crypto";
import {
  ensureAdminApp,
  getDb,
  PAYEE_DISPLAY_NAME,
  RAZORPAY_KEY_ID,
  RAZORPAY_KEY_SECRET,
  RAZORPAY_WEBHOOK_SECRET,
  readSecretOrEnv,
  timingSafeEquals,
  toMillis,
} from "../config";
import { routeNotificationCore } from "../notifications/routeNotification";

export type WagePaymentStatus = "PENDING" | "PAID" | "FAILED" | "REFUNDED";

const RAZORPAY_API_BASE = "https://api.razorpay.com/v1";
const ORDER_REUSE_WINDOW_MS = 10 * 60 * 1000; // 10 minutes
const UPSTREAM_TIMEOUT_MS = 12_000;

export function validateWageAmountPaise(amountInr: unknown): number {
  const num = Number(amountInr);
  if (!Number.isFinite(num) || num < 1 || num > 100_000) {
    throw new HttpsError("invalid-argument", "INVALID_WAGE_AMOUNT");
  }
  return Math.round(num * 100);
}

export function verifyRazorpayHmac(
  rawBody: Buffer | string,
  signatureHeader: string,
  webhookSecret: string
): boolean {
  if (!signatureHeader || !webhookSecret) return false;
  const expected = crypto
    .createHmac("sha256", webhookSecret)
    .update(rawBody)
    .digest("hex");
  return timingSafeEquals(signatureHeader.trim().toLowerCase(), expected.toLowerCase());
}

/**
 * Verifies the official Razorpay Checkout payment signature:
 * HMAC-SHA256(`${orderId}|${razorpayPaymentId}`, keySecret)
 */
export function verifyRazorpayPaymentSignature(
  orderId: string,
  razorpayPaymentId: string,
  signature: string,
  keySecret: string
): boolean {
  const cleanOrderId = (orderId || "").trim();
  const cleanPaymentId = (razorpayPaymentId || "").trim();
  const cleanSig = (signature || "").trim().toLowerCase();
  if (!cleanOrderId || !cleanPaymentId || !cleanSig || !keySecret) return false;
  const expected = crypto
    .createHmac("sha256", keySecret)
    .update(`${cleanOrderId}|${cleanPaymentId}`, "utf8")
    .digest("hex")
    .toLowerCase();
  return timingSafeEquals(cleanSig, expected);
}

export function mapWageWebhookEventToStatus(eventName: string): WagePaymentStatus | null {
  switch (eventName.trim().toLowerCase()) {
    case "payment.captured":
    case "order.paid":
      return "PAID";
    case "payment.failed":
      return "FAILED";
    case "refund.created":
    case "refund.processed":
      return "REFUNDED";
    default:
      return null;
  }
}

/**
 * Strict payment state machine so delayed webhooks or retries can never corrupt final status.
 * - REFUNDED is terminal.
 * - PAID can only move to REFUNDED (never downgraded to FAILED).
 * - FAILED can recover to PAID (when a retry payment succeeds) or REFUNDED.
 * - PENDING can move to PAID, FAILED, or REFUNDED.
 */
export function canTransitionWageStatus(
  currentStatusRaw: string,
  nextStatus: WagePaymentStatus
): boolean {
  const current = (currentStatusRaw || "PENDING").trim().toUpperCase();
  if (current === nextStatus) return false;
  if (current === "REFUNDED") return false;
  if (current === "PAID") return nextStatus === "REFUNDED";
  return true;
}

/**
 * Checks whether an existing PENDING order can be safely reused to prevent duplicate
 * orders and make retry attempts feel instantaneous.
 */
export function isOrderReusable(
  docData: Record<string, unknown>,
  contractorId: string,
  expectedAmountPaise: number,
  nowMs: number
): boolean {
  if (!docData) return false;
  if (String(docData.status || "").toUpperCase() !== "PENDING") return false;
  if (String(docData.contractorId || "") !== contractorId) return false;
  if (Number(docData.amountPaise || 0) !== expectedAmountPaise) return false;
  if (!String(docData.orderId || "").trim()) return false;
  const createdMs = toMillis(docData.createdAt);
  if (createdMs === null) return false;
  return nowMs - createdMs >= 0 && nowMs - createdMs < ORDER_REUSE_WINDOW_MS;
}

function buildBasicAuth(keyId: string, keySecret: string): string {
  return "Basic " + Buffer.from(`${keyId}:${keySecret}`).toString("base64");
}

async function fetchWithTimeout(
  url: string,
  init: RequestInit,
  timeoutMs: number = UPSTREAM_TIMEOUT_MS
): Promise<Response> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    return await fetch(url, { ...init, signal: controller.signal });
  } finally {
    clearTimeout(timer);
  }
}

async function safeNotify(params: {
  uid: string;
  title: string;
  body: string;
  orderId: string;
  dedupeId: string;
  priority: "critical" | "normal";
}): Promise<void> {
  if (!params.uid) return;
  try {
    await routeNotificationCore({
      uid: params.uid,
      type: "payment",
      priority: params.priority,
      title: params.title,
      body: params.body,
      actionRoute: `payment:${params.orderId}`,
      relatedEntityId: params.orderId,
      dedupeId: params.dedupeId,
    });
  } catch (err) {
    logger.warn("Non-fatal notification routing error", { orderId: params.orderId, err });
  }
}

async function applyWagePaymentStatusTx(params: {
  orderId: string;
  nextStatus: WagePaymentStatus;
  paymentId: string;
  paymentMethod?: string;
  eventSource: string;
  failureReason?: string;
  refundId?: string;
}): Promise<{
  found: boolean;
  duplicate: boolean;
  data: Record<string, unknown>;
  finalStatus: WagePaymentStatus;
}> {
  ensureAdminApp();
  const db = getDb();
  const docRef = db.collection("payments").doc(params.orderId);

  return db.runTransaction(async (tx) => {
    const snap = await tx.get(docRef);
    if (!snap.exists) {
      return {
        found: false,
        duplicate: false,
        data: {},
        finalStatus: "PENDING" as WagePaymentStatus,
      };
    }

    const current = (snap.data() ?? {}) as Record<string, unknown>;
    const currentStatus = String(current.status || "PENDING").toUpperCase() as WagePaymentStatus;
    if (!canTransitionWageStatus(currentStatus, params.nextStatus)) {
      return { found: true, duplicate: true, data: current, finalStatus: currentStatus };
    }

    const updatePatch: Record<string, unknown> = {
      status: params.nextStatus,
      lastWebhookEvent: params.eventSource,
      updatedAt: FieldValue.serverTimestamp(),
    };
    if (params.paymentId) {
      updatePatch.razorpayPaymentId = params.paymentId;
    }
    if (params.paymentMethod) {
      updatePatch.paymentMethod = params.paymentMethod;
    }
    if (params.nextStatus === "PAID") {
      updatePatch.paidAt = Timestamp.now();
      updatePatch.failureReason = "";
    } else if (params.nextStatus === "FAILED") {
      updatePatch.failureReason = (params.failureReason || "Payment failed").slice(0, 240);
    } else if (params.nextStatus === "REFUNDED") {
      updatePatch.refundedAt = Timestamp.now();
      if (params.refundId) updatePatch.refundId = params.refundId;
    }

    tx.update(docRef, updatePatch);

    const salaryRecordId = String(current.salaryRecordId || "").trim();
    if (params.nextStatus === "PAID" && salaryRecordId) {
      tx.set(
        db.collection("salary_records").doc(salaryRecordId),
        {
          status: "PAID",
          upiRef: params.paymentId || params.orderId,
          paidDate: new Date().toISOString().slice(0, 10),
          updatedAt: FieldValue.serverTimestamp(),
        },
        { merge: true }
      );
    }

    return {
      found: true,
      duplicate: false,
      data: { ...current, ...updatePatch },
      finalStatus: params.nextStatus,
    };
  });
}

async function notifyStatusChange(
  orderId: string,
  status: WagePaymentStatus,
  data: Record<string, unknown>,
  reason?: string
): Promise<void> {
  const contractorId = String(data.contractorId || "");
  const labourOwnerUid = String(data.labourOwnerUid || "");
  const amountInr = Number(data.amountInr || 0);

  if (status === "PAID") {
    await Promise.all([
      safeNotify({
        uid: labourOwnerUid,
        title: "Wage Payment Received",
        body: `₹${Math.round(amountInr)} payment verified for order ${orderId.slice(-8)}.`,
        orderId,
        dedupeId: `wage_paid_${orderId}`,
        priority: "normal",
      }),
      safeNotify({
        uid: contractorId,
        title: "Wage Payment Confirmed",
        body: `₹${Math.round(amountInr)} payment succeeded (Order ${orderId.slice(-8)}).`,
        orderId,
        dedupeId: `wage_paid_c_${orderId}`,
        priority: "normal",
      }),
    ]);
  } else if (status === "FAILED" && contractorId) {
    await safeNotify({
      uid: contractorId,
      title: "Wage Payment Failed",
      body: reason
        ? `Order ${orderId.slice(-8)} failed: ${reason}`
        : `Payment for order ${orderId.slice(-8)} did not complete. No amount was settled.`,
      orderId,
      dedupeId: `wage_failed_${orderId}`,
      priority: "critical",
    });
  } else if (status === "REFUNDED") {
    await safeNotify({
      uid: contractorId,
      title: "Wage Payment Refunded",
      body: `₹${Math.round(amountInr)} for order ${orderId.slice(-8)} was refunded.`,
      orderId,
      dedupeId: `wage_refunded_${orderId}`,
      priority: "normal",
    });
  }
}

/**
 * Creates a server-verified Razorpay order for real-world Contractor-to-Labourer wage payments.
 * - Reuses a fresh (<10 min) PENDING order for the same salary record & amount to avoid duplicates.
 * - Writes an initial PENDING record at `payments/{orderId}` (orderId as doc ID for idempotency).
 * - Uses strict timeouts and 1 automatic retry for transient upstream errors.
 */
export const createWagePaymentOrder = onCall(
  {
    region: "asia-south1",
    enforceAppCheck: true,
    secrets: [RAZORPAY_KEY_ID, RAZORPAY_KEY_SECRET],
    minInstances: 0,
    memory: "256MiB",
    timeoutSeconds: 30,
  },
  async (request) => {
    if (!request.auth) {
      throw new HttpsError("unauthenticated", "Authentication required.");
    }
    const contractorId = request.auth.uid;
    const raw = (request.data ?? {}) as Record<string, unknown>;
    const labourId = String(raw.labourId || "").trim();
    const labourOwnerUid = String(raw.labourOwnerUid || "").trim();
    const salaryRecordId = String(raw.salaryRecordId || "").trim();
    const hireId = String(raw.hireId || "").trim();
    const purpose = String(raw.purpose || "WAGE_PAYMENT").trim().toUpperCase().slice(0, 40);
    const amountPaise = validateWageAmountPaise(raw.amountInr);

    if (!labourOwnerUid && purpose !== "WALLET_TOPUP") {
      throw new HttpsError("invalid-argument", "MISSING_RECIPIENT");
    }
    if (labourOwnerUid && labourOwnerUid === contractorId && purpose !== "WALLET_TOPUP") {
      throw new HttpsError("invalid-argument", "SELF_PAYMENT_NOT_ALLOWED");
    }

    const keyId = readSecretOrEnv(RAZORPAY_KEY_ID, "RAZORPAY_KEY_ID");
    const keySecret = readSecretOrEnv(RAZORPAY_KEY_SECRET, "RAZORPAY_KEY_SECRET");
    if (!keyId || !keySecret) {
      throw new HttpsError("failed-precondition", "GATEWAY_NOT_CONFIGURED");
    }

    ensureAdminApp();
    const db = getDb();

    // Fast path: reuse a fresh PENDING order for this exact salary record & amount
    if (salaryRecordId) {
      try {
        const existingSnap = await db
          .collection("payments")
          .where("salaryRecordId", "==", salaryRecordId)
          .limit(10)
          .get();
        const nowMs = Date.now();
        for (const doc of existingSnap.docs) {
          const d = doc.data() as Record<string, unknown>;
          if (String(d.status || "").toUpperCase() === "PAID" && String(d.contractorId || "") === contractorId) {
            throw new HttpsError("already-exists", "ALREADY_PAID");
          }
          if (isOrderReusable(d, contractorId, amountPaise, nowMs)) {
            return {
              orderId: String(d.orderId),
              keyId,
              amountPaise,
              currency: String(d.currency || "INR"),
              payeeName: PAYEE_DISPLAY_NAME,
              receipt: String(d.receipt || ""),
              reused: true,
            };
          }
        }
      } catch (err) {
        if (err instanceof HttpsError) throw err;
        logger.warn("Order reuse check skipped due to read error", { salaryRecordId, err });
      }
    }

    const receipt = `wage_${Date.now()}_${crypto.randomBytes(4).toString("hex")}`.slice(0, 40);
    const authHeader = buildBasicAuth(keyId, keySecret);
    const bodyJson = JSON.stringify({
      amount: amountPaise,
      currency: "INR",
      receipt,
      notes: {
        purpose,
        contractorId,
        labourId,
        labourOwnerUid,
        salaryRecordId,
        hireId,
      },
    });

    let rzpRes: Response | null = null;
    let lastErr: unknown = null;
    for (let attempt = 0; attempt < 2; attempt++) {
      try {
        rzpRes = await fetchWithTimeout(`${RAZORPAY_API_BASE}/orders`, {
          method: "POST",
          headers: {
            Authorization: authHeader,
            "Content-Type": "application/json",
          },
          body: bodyJson,
        });
        if (rzpRes.ok || rzpRes.status < 500) break;
        logger.warn("Transient Razorpay 5xx on order create, retrying", {
          attempt,
          status: rzpRes.status,
        });
      } catch (err) {
        lastErr = err;
        logger.warn("Network/timeout error on Razorpay order create, retrying", { attempt, err });
      }
    }

    if (!rzpRes) {
      logger.error("Razorpay order creation failed after retry", { lastErr });
      throw new HttpsError("unavailable", "ORDER_CREATE_FAILED");
    }

    if (!rzpRes.ok) {
      const errText = await rzpRes.text();
      logger.error("Razorpay wage order creation failed", { status: rzpRes.status, errText });
      if (rzpRes.status === 401 || rzpRes.status === 403) {
        throw new HttpsError("failed-precondition", "GATEWAY_AUTH_FAILED");
      }
      throw new HttpsError("internal", "ORDER_CREATE_FAILED");
    }

    const orderJson = (await rzpRes.json()) as { id: string; amount: number; currency: string };
    const orderId = String(orderJson.id || "").trim();
    if (!orderId) {
      throw new HttpsError("internal", "ORDER_ID_MISSING");
    }

    const participants = Array.from(
      new Set([contractorId, labourOwnerUid].filter((s) => s.length > 0))
    );

    await db.collection("payments").doc(orderId).set({
      orderId,
      receipt,
      purpose,
      contractorId,
      labourId,
      labourOwnerUid,
      salaryRecordId,
      hireId,
      participantUids: participants,
      amountPaise,
      amountInr: amountPaise / 100,
      currency: orderJson.currency || "INR",
      payeeName: PAYEE_DISPLAY_NAME,
      status: "PENDING",
      provider: "RAZORPAY",
      createdAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp(),
    });

    return {
      orderId,
      keyId,
      amountPaise,
      currency: orderJson.currency || "INR",
      payeeName: PAYEE_DISPLAY_NAME,
      receipt,
      reused: false,
    };
  }
);

/**
 * Fast real-time verification callable invoked immediately after Razorpay Checkout returns success.
 * - Verifies HMAC-SHA256(`${orderId}|${razorpayPaymentId}`, RAZORPAY_KEY_SECRET).
 * - Confirms authoritative state directly with Razorpay REST API (`GET /v1/payments/{id}`).
 * - Idempotently updates `payments/{orderId}` and `salary_records/{salaryRecordId}` inside a transaction
 *   so users see confirmed PAID status in under a second (webhook remains the async fallback).
 */
export const verifyWagePayment = onCall(
  {
    region: "asia-south1",
    enforceAppCheck: true,
    secrets: [RAZORPAY_KEY_ID, RAZORPAY_KEY_SECRET],
    minInstances: 0,
    memory: "256MiB",
    timeoutSeconds: 30,
  },
  async (request) => {
    if (!request.auth) {
      throw new HttpsError("unauthenticated", "Authentication required.");
    }
    const uid = request.auth.uid;
    const raw = (request.data ?? {}) as Record<string, unknown>;
    const orderId = String(raw.orderId || "").trim();
    const razorpayPaymentId = String(raw.razorpayPaymentId || "").trim();
    const razorpaySignature = String(raw.razorpaySignature || "").trim();

    if (!orderId || !razorpayPaymentId || !razorpaySignature) {
      throw new HttpsError("invalid-argument", "MISSING_PAYMENT_PROOF");
    }

    const keyId = readSecretOrEnv(RAZORPAY_KEY_ID, "RAZORPAY_KEY_ID");
    const keySecret = readSecretOrEnv(RAZORPAY_KEY_SECRET, "RAZORPAY_KEY_SECRET");
    if (!keyId || !keySecret) {
      throw new HttpsError("failed-precondition", "GATEWAY_NOT_CONFIGURED");
    }

    ensureAdminApp();
    const db = getDb();
    const snap = await db.collection("payments").doc(orderId).get();
    if (!snap.exists) {
      throw new HttpsError("not-found", "ORDER_NOT_FOUND");
    }
    const existing = (snap.data() ?? {}) as Record<string, unknown>;
    if (String(existing.contractorId || "") !== uid) {
      throw new HttpsError("permission-denied", "NOT_ORDER_OWNER");
    }

    if (!verifyRazorpayPaymentSignature(orderId, razorpayPaymentId, razorpaySignature, keySecret)) {
      logger.warn("Rejected verifyWagePayment with invalid signature", { orderId, uid });
      throw new HttpsError("permission-denied", "INVALID_SIGNATURE");
    }

    // Confirm authoritative payment state directly with Razorpay
    let nextStatus: WagePaymentStatus = "PENDING";
    let paymentMethod = "";
    let failureReason = "";

    try {
      const rzpRes = await fetchWithTimeout(`${RAZORPAY_API_BASE}/payments/${encodeURIComponent(razorpayPaymentId)}`, {
        method: "GET",
        headers: { Authorization: buildBasicAuth(keyId, keySecret) },
      });
      if (!rzpRes.ok) {
        logger.warn("Razorpay payment fetch returned non-OK", { status: rzpRes.status, orderId });
        throw new HttpsError("unavailable", "VERIFY_UPSTREAM_FAILED");
      }
      const pJson = (await rzpRes.json()) as {
        id?: string;
        order_id?: string;
        amount?: number;
        status?: string;
        captured?: boolean;
        method?: string;
        error_description?: string;
      };
      if (String(pJson.order_id || "") !== orderId) {
        throw new HttpsError("permission-denied", "ORDER_MISMATCH");
      }
      if (Number(pJson.amount || 0) !== Number(existing.amountPaise || 0)) {
        throw new HttpsError("permission-denied", "AMOUNT_MISMATCH");
      }
      paymentMethod = String(pJson.method || "");
      const rzpStatus = String(pJson.status || "").toLowerCase();
      if (pJson.captured === true || rzpStatus === "captured") {
        nextStatus = "PAID";
      } else if (rzpStatus === "failed") {
        nextStatus = "FAILED";
        failureReason = String(pJson.error_description || "Payment failed");
      } else if (rzpStatus === "refunded") {
        nextStatus = "REFUNDED";
      } else {
        // authorized / created — still settling; webhook or Check Status will finalize
        nextStatus = "PENDING";
      }
    } catch (err) {
      if (err instanceof HttpsError) throw err;
      logger.warn("Razorpay payment verify fetch failed", { orderId, err });
      throw new HttpsError("unavailable", "VERIFY_UPSTREAM_FAILED");
    }

    if (nextStatus !== "PENDING") {
      const txResult = await applyWagePaymentStatusTx({
        orderId,
        nextStatus,
        paymentId: razorpayPaymentId,
        paymentMethod,
        eventSource: "verify_callable",
        failureReason,
      });
      if (txResult.found && !txResult.duplicate) {
        await notifyStatusChange(orderId, txResult.finalStatus, txResult.data, failureReason);
      }
      return {
        orderId,
        status: txResult.finalStatus,
        razorpayPaymentId: String(txResult.data.razorpayPaymentId || razorpayPaymentId),
        amountInr: Number(txResult.data.amountInr ?? existing.amountInr ?? 0),
        failureReason: String(txResult.data.failureReason || failureReason),
        salaryRecordId: String(txResult.data.salaryRecordId || existing.salaryRecordId || ""),
        updatedAtMs: Date.now(),
      };
    }

    return {
      orderId,
      status: String(existing.status || "PENDING"),
      razorpayPaymentId,
      amountInr: Number(existing.amountInr || 0),
      failureReason: String(existing.failureReason || ""),
      salaryRecordId: String(existing.salaryRecordId || ""),
      updatedAtMs: Date.now(),
    };
  }
);

/**
 * On-demand status check callable (for the "Check Status" button on PENDING payments).
 * Queries Razorpay directly for all payment attempts on `orderId` and syncs Firestore idempotently.
 */
export const refreshWagePaymentStatus = onCall(
  {
    region: "asia-south1",
    enforceAppCheck: true,
    secrets: [RAZORPAY_KEY_ID, RAZORPAY_KEY_SECRET],
    minInstances: 0,
    memory: "256MiB",
    timeoutSeconds: 30,
  },
  async (request) => {
    if (!request.auth) {
      throw new HttpsError("unauthenticated", "Authentication required.");
    }
    const uid = request.auth.uid;
    const raw = (request.data ?? {}) as Record<string, unknown>;
    const orderId = String(raw.orderId || "").trim();
    if (!orderId) {
      throw new HttpsError("invalid-argument", "MISSING_ORDER_ID");
    }

    const keyId = readSecretOrEnv(RAZORPAY_KEY_ID, "RAZORPAY_KEY_ID");
    const keySecret = readSecretOrEnv(RAZORPAY_KEY_SECRET, "RAZORPAY_KEY_SECRET");
    if (!keyId || !keySecret) {
      throw new HttpsError("failed-precondition", "GATEWAY_NOT_CONFIGURED");
    }

    ensureAdminApp();
    const db = getDb();
    const snap = await db.collection("payments").doc(orderId).get();
    if (!snap.exists) {
      throw new HttpsError("not-found", "ORDER_NOT_FOUND");
    }
    const existing = (snap.data() ?? {}) as Record<string, unknown>;
    const participants = Array.isArray(existing.participantUids) ? existing.participantUids.map(String) : [];
    if (String(existing.contractorId || "") !== uid && !participants.includes(uid)) {
      throw new HttpsError("permission-denied", "NOT_ORDER_PARTICIPANT");
    }

    const currentStatus = String(existing.status || "PENDING").toUpperCase();
    if (currentStatus === "PAID" || currentStatus === "REFUNDED") {
      return {
        orderId,
        status: currentStatus,
        razorpayPaymentId: String(existing.razorpayPaymentId || ""),
        amountInr: Number(existing.amountInr || 0),
        failureReason: String(existing.failureReason || ""),
        salaryRecordId: String(existing.salaryRecordId || ""),
        updatedAtMs: toMillis(existing.updatedAt) ?? Date.now(),
      };
    }

    const rzpRes = await fetchWithTimeout(
      `${RAZORPAY_API_BASE}/orders/${encodeURIComponent(orderId)}/payments`,
      {
        method: "GET",
        headers: { Authorization: buildBasicAuth(keyId, keySecret) },
      }
    );
    if (!rzpRes.ok) {
      throw new HttpsError("unavailable", "STATUS_REFRESH_FAILED");
    }
    const listJson = (await rzpRes.json()) as {
      items?: Array<{
        id?: string;
        status?: string;
        captured?: boolean;
        method?: string;
        error_description?: string;
      }>;
    };
    const items = Array.isArray(listJson.items) ? listJson.items : [];
    const captured = items.find((i) => i.captured === true || String(i.status || "").toLowerCase() === "captured");
    const refunded = items.find((i) => String(i.status || "").toLowerCase() === "refunded");
    const latestFailed = items.find((i) => String(i.status || "").toLowerCase() === "failed");

    let resolvedStatus: WagePaymentStatus | null = null;
    let chosenPaymentId = String(existing.razorpayPaymentId || "");
    let chosenMethod = "";
    let chosenReason = "";

    if (refunded) {
      resolvedStatus = "REFUNDED";
      chosenPaymentId = String(refunded.id || chosenPaymentId);
      chosenMethod = String(refunded.method || "");
    } else if (captured) {
      resolvedStatus = "PAID";
      chosenPaymentId = String(captured.id || chosenPaymentId);
      chosenMethod = String(captured.method || "");
    } else if (latestFailed && items.every((i) => String(i.status || "").toLowerCase() === "failed")) {
      resolvedStatus = "FAILED";
      chosenPaymentId = String(latestFailed.id || chosenPaymentId);
      chosenMethod = String(latestFailed.method || "");
      chosenReason = String(latestFailed.error_description || "Payment failed");
    }

    if (resolvedStatus) {
      const txResult = await applyWagePaymentStatusTx({
        orderId,
        nextStatus: resolvedStatus,
        paymentId: chosenPaymentId,
        paymentMethod: chosenMethod,
        eventSource: "status_refresh",
        failureReason: chosenReason,
      });
      if (txResult.found && !txResult.duplicate) {
        await notifyStatusChange(orderId, txResult.finalStatus, txResult.data, chosenReason);
      }
      return {
        orderId,
        status: txResult.finalStatus,
        razorpayPaymentId: String(txResult.data.razorpayPaymentId || chosenPaymentId),
        amountInr: Number(txResult.data.amountInr ?? existing.amountInr ?? 0),
        failureReason: String(txResult.data.failureReason || chosenReason),
        salaryRecordId: String(txResult.data.salaryRecordId || existing.salaryRecordId || ""),
        updatedAtMs: Date.now(),
      };
    }

    return {
      orderId,
      status: currentStatus,
      razorpayPaymentId: chosenPaymentId,
      amountInr: Number(existing.amountInr || 0),
      failureReason: String(existing.failureReason || ""),
      salaryRecordId: String(existing.salaryRecordId || ""),
      updatedAtMs: Date.now(),
    };
  }
);

/**
 * HTTPS webhook for real-world hiring/wage/wallet Razorpay payments.
 * - Verifies HMAC-SHA256 `x-razorpay-signature` using Secret Manager secret.
 * - Idempotently updates `payments/{orderId}` (`PAID` / `FAILED` / `REFUNDED`).
 * - Never downgrades `PAID` to `FAILED` or `REFUNDED` to anything else.
 * - Clients can NEVER write payment status; the app observes `payments/{orderId}` live.
 */
export const wageRazorpayWebhook = onRequest(
  {
    region: "asia-south1",
    secrets: [RAZORPAY_WEBHOOK_SECRET],
    minInstances: 0,
    memory: "256MiB",
    timeoutSeconds: 30,
  },
  async (req, res) => {
    if (req.method !== "POST") {
      res.status(405).json({ error: "Method Not Allowed" });
      return;
    }

    const secret = readSecretOrEnv(RAZORPAY_WEBHOOK_SECRET, "RAZORPAY_WEBHOOK_SECRET");
    const signature = String(req.headers["x-razorpay-signature"] || "");
    const rawBody = req.rawBody ?? Buffer.from(JSON.stringify(req.body ?? {}), "utf8");

    if (!verifyRazorpayHmac(rawBody, signature, secret)) {
      logger.warn("Rejected wageRazorpayWebhook with invalid signature");
      res.status(401).json({ error: "Invalid signature" });
      return;
    }

    const payload = (req.body ?? {}) as {
      event?: string;
      payload?: {
        payment?: { entity?: { id?: string; order_id?: string; method?: string; error_description?: string } };
        order?: { entity?: { id?: string } };
        refund?: { entity?: { id?: string; payment_id?: string } };
      };
    };

    const eventName = String(payload.event || "");
    const paymentEntity = payload.payload?.payment?.entity;
    const orderId = String(paymentEntity?.order_id || payload.payload?.order?.entity?.id || "").trim();
    const paymentId = String(paymentEntity?.id || payload.payload?.refund?.entity?.payment_id || "").trim();

    if (eventName.trim().toLowerCase() === "payment.authorized" && orderId && paymentId) {
      ensureAdminApp();
      const db = getDb();
      await db.collection("payments").doc(orderId).set(
        {
          razorpayPaymentId: paymentId,
          paymentMethod: String(paymentEntity?.method || ""),
          lastWebhookEvent: eventName,
          updatedAt: FieldValue.serverTimestamp(),
        },
        { merge: true }
      );
      res.status(200).json({ ok: true, authorized: true });
      return;
    }

    const nextStatus = mapWageWebhookEventToStatus(eventName);
    if (!nextStatus) {
      res.status(200).json({ ok: true, ignored: true });
      return;
    }
    if (!orderId) {
      res.status(200).json({ ok: true, ignored: true, reason: "no_order_id" });
      return;
    }

    const failureReason =
      nextStatus === "FAILED"
        ? String(paymentEntity?.error_description || "Payment failed")
        : "";
    const txResult = await applyWagePaymentStatusTx({
      orderId,
      nextStatus,
      paymentId,
      paymentMethod: String(paymentEntity?.method || ""),
      eventSource: eventName,
      failureReason,
      refundId: String(payload.payload?.refund?.entity?.id || ""),
    });

    if (txResult.found && !txResult.duplicate) {
      await notifyStatusChange(orderId, txResult.finalStatus, txResult.data, failureReason);
    }

    res.status(200).json({ ok: true });
  }
);
