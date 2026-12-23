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
exports.onManagedHireRequestChanged = exports.onHireMessageCreated = exports.onHireRequestChanged = void 0;
exports.buildDirectHireNotification = buildDirectHireNotification;
exports.buildHireMessageNotification = buildHireMessageNotification;
exports.buildManagedHireNotification = buildManagedHireNotification;
const logger = __importStar(require("firebase-functions/logger"));
const firestore_1 = require("firebase-functions/v2/firestore");
const config_1 = require("../config");
const routeNotification_1 = require("./routeNotification");
/**
 * Pure, testable notification builder for `hire_requests/{hireId}` transitions.
 */
function buildDirectHireNotification(hireId, beforeData, afterData) {
    if (!afterData)
        return null;
    const prevStatus = typeof beforeData?.status === "string" ? beforeData.status.trim().toUpperCase() : "";
    const nextStatus = typeof afterData.status === "string" ? afterData.status.trim().toUpperCase() : "";
    if (!nextStatus || prevStatus === nextStatus)
        return null;
    const contractorId = typeof afterData.contractorId === "string" ? afterData.contractorId.trim() : "";
    const contractorName = typeof afterData.contractorName === "string" && afterData.contractorName.trim()
        ? afterData.contractorName.trim()
        : "Contractor";
    const labourOwnerUid = typeof afterData.labourOwnerUid === "string" ? afterData.labourOwnerUid.trim() : "";
    const labourName = typeof afterData.labourName === "string" && afterData.labourName.trim()
        ? afterData.labourName.trim()
        : "Worker";
    const jobTitle = typeof afterData.jobTitle === "string" && afterData.jobTitle.trim()
        ? afterData.jobTitle.trim()
        : "Construction Work";
    const wage = Number(afterData.offeredDailyWage ?? 0);
    const wageLabel = wage > 0 ? ` (₹${Math.round(wage)}/day)` : "";
    if (!beforeData && nextStatus === "PENDING" && labourOwnerUid && labourOwnerUid !== contractorId) {
        return {
            recipientUid: labourOwnerUid,
            title: "New Hire Request",
            body: `${contractorName} sent a hire request for ${jobTitle}${wageLabel}. Tap Accept, Reject, or Reply.`,
            actionLabel: "Open Chat",
            actionRoute: `hire_chat:${hireId}`,
            dedupeId: `fcm_hire_new_${hireId}`,
        };
    }
    if (nextStatus === "ACCEPTED" && contractorId && contractorId !== labourOwnerUid) {
        return {
            recipientUid: contractorId,
            title: "Hire Request Accepted",
            body: `${labourName} accepted your hire request for ${jobTitle}. You can chat or call now.`,
            actionLabel: "Open Chat",
            actionRoute: `hire_chat:${hireId}`,
            dedupeId: `fcm_hire_acc_${hireId}`,
        };
    }
    if ((nextStatus === "REJECTED" || nextStatus === "DECLINED") && contractorId && contractorId !== labourOwnerUid) {
        return {
            recipientUid: contractorId,
            title: "Hire Request Rejected",
            body: `${labourName} declined your hire request for ${jobTitle}.`,
            actionLabel: "View Offer",
            actionRoute: `hire_chat:${hireId}`,
            dedupeId: `fcm_hire_rej_${hireId}`,
        };
    }
    return null;
}
/**
 * Pure, testable notification builder for real-time `hire_requests/{hireId}/messages/{messageId}`.
 */
function buildHireMessageNotification(hireId, messageId, data) {
    if (!data)
        return null;
    const senderUid = typeof data.senderUid === "string" ? data.senderUid.trim() : "";
    const recipientUid = typeof data.recipientUid === "string" ? data.recipientUid.trim() : "";
    if (!senderUid || !recipientUid || senderUid === recipientUid)
        return null;
    const senderName = typeof data.senderName === "string" && data.senderName.trim()
        ? data.senderName.trim().slice(0, 60)
        : "LAC User";
    const rawText = typeof data.text === "string" ? data.text.trim() : "";
    if (!rawText)
        return null;
    const preview = rawText.length > 160 ? `${rawText.slice(0, 157)}...` : rawText;
    return {
        recipientUid,
        title: `Message from ${senderName}`,
        body: preview,
        actionLabel: "Reply",
        actionRoute: `hire_chat:${hireId}`,
        dedupeId: `fcm_hmsg_${messageId}`,
    };
}
/**
 * Pure, testable notification builder for managed `hireRequests/{requestId}` transitions.
 */
function buildManagedHireNotification(requestId, beforeData, afterData) {
    if (!afterData)
        return null;
    const prevStatus = typeof beforeData?.status === "string" ? beforeData.status.trim().toUpperCase() : "";
    const nextStatus = typeof afterData.status === "string" ? afterData.status.trim().toUpperCase() : "";
    if (!nextStatus || prevStatus === nextStatus)
        return null;
    const requesterUid = typeof afterData.requesterUid === "string" ? afterData.requesterUid.trim() : "";
    const requesterName = typeof afterData.requesterName === "string" && afterData.requesterName.trim()
        ? afterData.requesterName.trim()
        : "Contractor";
    const creatorUid = typeof afterData.creatorUid === "string" ? afterData.creatorUid.trim() : "";
    const profileName = typeof afterData.profileName === "string" && afterData.profileName.trim()
        ? afterData.profileName.trim()
        : "Worker";
    if (!beforeData && nextStatus === "PENDING" && creatorUid && creatorUid !== requesterUid) {
        return {
            recipientUid: creatorUid,
            title: `Hire Request for ${profileName}`,
            body: `${requesterName} requested to hire ${profileName}. Accept or Reject now.`,
            actionLabel: "Review Request",
            actionRoute: `managed_hire:${requestId}`,
            dedupeId: `fcm_mhire_new_${requestId}`,
        };
    }
    if ((nextStatus === "ACCEPTED" || nextStatus === "CONFIRMED") && requesterUid && requesterUid !== creatorUid) {
        return {
            recipientUid: requesterUid,
            title: "Hire Request Accepted",
            body: `Your request for ${profileName} was accepted. Phone contact is now unlocked.`,
            actionLabel: "View Contact",
            actionRoute: `managed_hire:${requestId}`,
            dedupeId: `fcm_mhire_acc_${requestId}`,
        };
    }
    if ((nextStatus === "REJECTED" || nextStatus === "DECLINED") && requesterUid && requesterUid !== creatorUid) {
        return {
            recipientUid: requesterUid,
            title: "Hire Request Rejected",
            body: `Your hire request for ${profileName} was rejected.`,
            actionLabel: "View Details",
            actionRoute: `managed_hire:${requestId}`,
            dedupeId: `fcm_mhire_rej_${requestId}`,
        };
    }
    return null;
}
exports.onHireRequestChanged = (0, firestore_1.onDocumentWritten)({
    document: "hire_requests/{hireId}",
    database: config_1.FIRESTORE_DATABASE_ID,
    region: "asia-south1",
    minInstances: 1,
}, async (event) => {
    const payload = buildDirectHireNotification(event.params.hireId, event.data?.before.data(), event.data?.after.data());
    if (!payload)
        return;
    await (0, routeNotification_1.routeNotificationCore)({
        uid: payload.recipientUid,
        type: "offer",
        priority: "normal",
        highPriorityAndroid: true,
        channelId: "mitr_hire_requests",
        title: payload.title,
        body: payload.body,
        actionLabel: payload.actionLabel,
        actionRoute: payload.actionRoute,
        relatedEntityId: `hire_${event.params.hireId}`,
        dedupeId: payload.dedupeId,
    });
    logger.info("Dispatched hire_requests notification", {
        hireId: event.params.hireId,
        recipientUid: payload.recipientUid,
    });
});
exports.onHireMessageCreated = (0, firestore_1.onDocumentCreated)({
    document: "hire_requests/{hireId}/messages/{messageId}",
    database: config_1.FIRESTORE_DATABASE_ID,
    region: "asia-south1",
    minInstances: 1,
}, async (event) => {
    const payload = buildHireMessageNotification(event.params.hireId, event.params.messageId, event.data?.data());
    if (!payload)
        return;
    await (0, routeNotification_1.routeNotificationCore)({
        uid: payload.recipientUid,
        type: "offer",
        priority: "normal",
        highPriorityAndroid: true,
        channelId: "mitr_hire_requests",
        title: payload.title,
        body: payload.body,
        actionLabel: payload.actionLabel,
        actionRoute: payload.actionRoute,
        relatedEntityId: `hire_msg_${event.params.messageId}`,
        dedupeId: payload.dedupeId,
    });
    logger.info("Dispatched hire message push notification", {
        hireId: event.params.hireId,
        messageId: event.params.messageId,
        recipientUid: payload.recipientUid,
    });
});
exports.onManagedHireRequestChanged = (0, firestore_1.onDocumentWritten)({
    document: "hireRequests/{requestId}",
    database: config_1.FIRESTORE_DATABASE_ID,
    region: "asia-south1",
    minInstances: 1,
}, async (event) => {
    const payload = buildManagedHireNotification(event.params.requestId, event.data?.before.data(), event.data?.after.data());
    if (!payload)
        return;
    await (0, routeNotification_1.routeNotificationCore)({
        uid: payload.recipientUid,
        type: "offer",
        priority: "normal",
        highPriorityAndroid: true,
        channelId: "mitr_hire_requests",
        title: payload.title,
        body: payload.body,
        actionLabel: payload.actionLabel,
        actionRoute: payload.actionRoute,
        relatedEntityId: `managed_hire_${event.params.requestId}`,
        dedupeId: payload.dedupeId,
    });
    logger.info("Dispatched managed hireRequests notification", {
        requestId: event.params.requestId,
        recipientUid: payload.recipientUid,
    });
});
//# sourceMappingURL=hireTrigger.js.map