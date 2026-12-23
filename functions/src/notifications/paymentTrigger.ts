import * as logger from "firebase-functions/logger";
import { onDocumentWritten } from "firebase-functions/v2/firestore";
import { FIRESTORE_DATABASE_ID } from "../config";
import { resolveHomeNotifications, routeNotificationCore } from "./routeNotification";

export type PaymentIssueStatus = "pending" | "delayed" | "failed" | "disputed";
const ISSUE_STATUSES = new Set<string>(["pending", "delayed", "failed", "disputed"]);
const SETTLED_STATUSES = new Set<string>(["settled", "paid"]);

export function classifyPaymentStatus(rawStatus: unknown): "issue" | "settled" | "ignore" {
  if (typeof rawStatus !== "string") return "ignore";
  const normalized = rawStatus.trim().toLowerCase();
  if (ISSUE_STATUSES.has(normalized)) return "issue";
  if (SETTLED_STATUSES.has(normalized)) return "settled";
  return "ignore";
}

export function buildPaymentAlertCopy(params: {
  status: string;
  amount: number;
  counterpartyName?: string;
  reason?: string;
}): { title: string; body: string; actionLabel: string } {
  const status = params.status.trim().toLowerCase();
  const formattedAmount = `₹${Math.max(0, Math.round(params.amount || 0))}`;
  const who = params.counterpartyName ? ` (${params.counterpartyName})` : "";
  const extra = params.reason ? ` ${params.reason}` : "";

  switch (status) {
    case "delayed":
      return {
        title: `Labour payment delayed (${formattedAmount})`,
        body: `Your wage payment of ${formattedAmount}${who} is delayed.${extra}`,
        actionLabel: "Review Payment",
      };
    case "failed":
      return {
        title: `Labour payment failed (${formattedAmount})`,
        body: `Payment of ${formattedAmount}${who} failed and needs attention.${extra}`,
        actionLabel: "Fix Payment",
      };
    case "disputed":
      return {
        title: `Labour payment disputed (${formattedAmount})`,
        body: `A dispute was raised on the ${formattedAmount}${who} payment.${extra}`,
        actionLabel: "Resolve Dispute",
      };
    default:
      return {
        title: `Labour payment pending (${formattedAmount})`,
        body: `Wage payment of ${formattedAmount}${who} is pending settlement.${extra}`,
        actionLabel: "View Payment",
      };
  }
}

async function handlePaymentDocumentChange(
  docId: string,
  beforeData: Record<string, unknown> | undefined,
  afterData: Record<string, unknown> | undefined
): Promise<void> {
  if (!afterData) return;

  const prevStatus = typeof beforeData?.status === "string" ? beforeData.status.trim().toLowerCase() : "";
  const nextStatus = typeof afterData.status === "string" ? afterData.status.trim().toLowerCase() : "";
  const prevDispute =
    typeof beforeData?.labourConfirmation === "string"
      ? beforeData.labourConfirmation.trim().toLowerCase()
      : "";
  const nextDispute =
    typeof afterData.labourConfirmation === "string"
      ? afterData.labourConfirmation.trim().toLowerCase()
      : "";

  const effectiveStatus = nextDispute === "disputed" ? "disputed" : nextStatus;
  const previousEffective = prevDispute === "disputed" ? "disputed" : prevStatus;

  if (effectiveStatus === previousEffective) {
    return;
  }

  const participants = Array.isArray(afterData.participantUids)
    ? afterData.participantUids.filter((u): u is string => typeof u === "string" && u.trim().length > 0)
    : [afterData.labourOwnerUid, afterData.contractorId].filter(
        (u): u is string => typeof u === "string" && u.trim().length > 0
      );

  const uniqueParticipants = Array.from(new Set(participants));
  if (uniqueParticipants.length === 0) return;

  const amount = Number(afterData.amountInr ?? afterData.amount ?? afterData.netPayable ?? 0);
  const classification = classifyPaymentStatus(effectiveStatus);
  const relatedEntityId = `payment_${docId}`;

  if (classification === "issue") {
    const copy = buildPaymentAlertCopy({
      status: effectiveStatus,
      amount,
      counterpartyName:
        typeof afterData.labourName === "string" ? afterData.labourName : undefined,
      reason:
        typeof afterData.reason === "string"
          ? afterData.reason
          : typeof afterData.disputeNote === "string"
          ? afterData.disputeNote
          : undefined,
    });

    await Promise.all(
      uniqueParticipants.map((uid) =>
        routeNotificationCore({
          uid,
          type: "payment",
          priority: "critical",
          title: copy.title,
          body: copy.body,
          actionLabel: copy.actionLabel,
          actionRoute: `payments/${docId}`,
          relatedEntityId,
          dedupeId: `pay_issue_${docId}_${effectiveStatus}`,
        })
      )
    );
    logger.info("Routed critical labour payment notification", {
      docId,
      status: effectiveStatus,
      recipients: uniqueParticipants.length,
    });
  } else if (classification === "settled") {
    await Promise.all(
      uniqueParticipants.map(async (uid) => {
        await resolveHomeNotifications(uid, relatedEntityId);
        await routeNotificationCore({
          uid,
          type: "payment",
          priority: "normal",
          title: `Payment settled (₹${Math.max(0, Math.round(amount))})`,
          body: "The labour payment has been settled. Any home alert for this payment has been cleared.",
          actionRoute: `payments/${docId}`,
          relatedEntityId,
          dedupeId: `pay_settled_${docId}`,
        });
      })
    );
    logger.info("Resolved critical payment notifications upon settlement", { docId });
  }
}

export const onPaymentStatusChanged = onDocumentWritten(
  {
    document: "payments/{paymentId}",
    database: FIRESTORE_DATABASE_ID,
    region: "asia-south1",
  },
  async (event) => {
    await handlePaymentDocumentChange(
      event.params.paymentId,
      event.data?.before.data() as Record<string, unknown> | undefined,
      event.data?.after.data() as Record<string, unknown> | undefined
    );
  }
);

export const onSalaryRecordStatusChanged = onDocumentWritten(
  {
    document: "salary_records/{salaryId}",
    database: FIRESTORE_DATABASE_ID,
    region: "asia-south1",
  },
  async (event) => {
    await handlePaymentDocumentChange(
      event.params.salaryId,
      event.data?.before.data() as Record<string, unknown> | undefined,
      event.data?.after.data() as Record<string, unknown> | undefined
    );
  }
);
