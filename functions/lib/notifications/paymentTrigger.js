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
exports.onSalaryRecordStatusChanged = exports.onPaymentStatusChanged = void 0;
exports.classifyPaymentStatus = classifyPaymentStatus;
exports.buildPaymentAlertCopy = buildPaymentAlertCopy;
const logger = __importStar(require("firebase-functions/logger"));
const firestore_1 = require("firebase-functions/v2/firestore");
const config_1 = require("../config");
const routeNotification_1 = require("./routeNotification");
const ISSUE_STATUSES = new Set(["pending", "delayed", "failed", "disputed"]);
const SETTLED_STATUSES = new Set(["settled", "paid"]);
function classifyPaymentStatus(rawStatus) {
    if (typeof rawStatus !== "string")
        return "ignore";
    const normalized = rawStatus.trim().toLowerCase();
    if (ISSUE_STATUSES.has(normalized))
        return "issue";
    if (SETTLED_STATUSES.has(normalized))
        return "settled";
    return "ignore";
}
function buildPaymentAlertCopy(params) {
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
async function handlePaymentDocumentChange(docId, beforeData, afterData) {
    if (!afterData)
        return;
    const prevStatus = typeof beforeData?.status === "string" ? beforeData.status.trim().toLowerCase() : "";
    const nextStatus = typeof afterData.status === "string" ? afterData.status.trim().toLowerCase() : "";
    const prevDispute = typeof beforeData?.labourConfirmation === "string"
        ? beforeData.labourConfirmation.trim().toLowerCase()
        : "";
    const nextDispute = typeof afterData.labourConfirmation === "string"
        ? afterData.labourConfirmation.trim().toLowerCase()
        : "";
    const effectiveStatus = nextDispute === "disputed" ? "disputed" : nextStatus;
    const previousEffective = prevDispute === "disputed" ? "disputed" : prevStatus;
    if (effectiveStatus === previousEffective) {
        return;
    }
    const participants = Array.isArray(afterData.participantUids)
        ? afterData.participantUids.filter((u) => typeof u === "string" && u.trim().length > 0)
        : [afterData.labourOwnerUid, afterData.contractorId].filter((u) => typeof u === "string" && u.trim().length > 0);
    const uniqueParticipants = Array.from(new Set(participants));
    if (uniqueParticipants.length === 0)
        return;
    const amount = Number(afterData.amountInr ?? afterData.amount ?? afterData.netPayable ?? 0);
    const classification = classifyPaymentStatus(effectiveStatus);
    const relatedEntityId = `payment_${docId}`;
    if (classification === "issue") {
        const copy = buildPaymentAlertCopy({
            status: effectiveStatus,
            amount,
            counterpartyName: typeof afterData.labourName === "string" ? afterData.labourName : undefined,
            reason: typeof afterData.reason === "string"
                ? afterData.reason
                : typeof afterData.disputeNote === "string"
                    ? afterData.disputeNote
                    : undefined,
        });
        await Promise.all(uniqueParticipants.map((uid) => (0, routeNotification_1.routeNotificationCore)({
            uid,
            type: "payment",
            priority: "critical",
            title: copy.title,
            body: copy.body,
            actionLabel: copy.actionLabel,
            actionRoute: `payments/${docId}`,
            relatedEntityId,
            dedupeId: `pay_issue_${docId}_${effectiveStatus}`,
        })));
        logger.info("Routed critical labour payment notification", {
            docId,
            status: effectiveStatus,
            recipients: uniqueParticipants.length,
        });
    }
    else if (classification === "settled") {
        await Promise.all(uniqueParticipants.map(async (uid) => {
            await (0, routeNotification_1.resolveHomeNotifications)(uid, relatedEntityId);
            await (0, routeNotification_1.routeNotificationCore)({
                uid,
                type: "payment",
                priority: "normal",
                title: `Payment settled (₹${Math.max(0, Math.round(amount))})`,
                body: "The labour payment has been settled. Any home alert for this payment has been cleared.",
                actionRoute: `payments/${docId}`,
                relatedEntityId,
                dedupeId: `pay_settled_${docId}`,
            });
        }));
        logger.info("Resolved critical payment notifications upon settlement", { docId });
    }
}
exports.onPaymentStatusChanged = (0, firestore_1.onDocumentWritten)({
    document: "payments/{paymentId}",
    database: config_1.FIRESTORE_DATABASE_ID,
    region: "asia-south1",
}, async (event) => {
    await handlePaymentDocumentChange(event.params.paymentId, event.data?.before.data(), event.data?.after.data());
});
exports.onSalaryRecordStatusChanged = (0, firestore_1.onDocumentWritten)({
    document: "salary_records/{salaryId}",
    database: config_1.FIRESTORE_DATABASE_ID,
    region: "asia-south1",
}, async (event) => {
    await handlePaymentDocumentChange(event.params.salaryId, event.data?.before.data(), event.data?.after.data());
});
//# sourceMappingURL=paymentTrigger.js.map