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
exports.grantRevenueCatPromotional = grantRevenueCatPromotional;
exports.revokeRevenueCatPromotional = revokeRevenueCatPromotional;
exports.verifyRevenueCatWebhookAuth = verifyRevenueCatWebhookAuth;
exports.parseRevenueCatWebhookEvent = parseRevenueCatWebhookEvent;
const logger = __importStar(require("firebase-functions/logger"));
const config_1 = require("../config");
/**
 * Grants or extends the RevenueCat `"contractor_pro"` promotional entitlement for a Firebase uid.
 * Supports either an explicit `endTimeMs` (so existing time is never shortened) or a named `duration`.
 * Never throws if RevenueCat secret key is not configured yet — returns `{ synced: false }` cleanly.
 */
async function grantRevenueCatPromotional(params) {
    const apiKey = (params.apiKey || "").trim();
    const uid = (params.uid || "").trim();
    if (!apiKey) {
        return { synced: false, reason: "revenuecat_not_configured" };
    }
    if (!uid) {
        return { synced: false, reason: "missing_uid" };
    }
    const body = {};
    if (typeof params.endTimeMs === "number" && Number.isFinite(params.endTimeMs) && params.endTimeMs > Date.now()) {
        body.end_time_ms = Math.floor(params.endTimeMs);
    }
    else {
        body.duration = params.duration || "monthly";
    }
    const url = `${config_1.REVENUECAT_API_BASE}/subscribers/${encodeURIComponent(uid)}/entitlements/${encodeURIComponent(config_1.REVENUECAT_ENTITLEMENT_ID)}/promotional`;
    try {
        const res = await fetch(url, {
            method: "POST",
            headers: {
                Authorization: `Bearer ${apiKey}`,
                "Content-Type": "application/json",
                Accept: "application/json",
            },
            body: JSON.stringify(body),
        });
        if (!res.ok) {
            logger.warn("RevenueCat promotional grant returned non-2xx", {
                status: res.status,
                uid,
            });
            return { synced: false, reason: `http_${res.status}` };
        }
        const json = (await res.json());
        const ent = json.subscriber?.entitlements?.[config_1.REVENUECAT_ENTITLEMENT_ID];
        const expiresAtMs = (0, config_1.toMillis)(ent?.expires_date);
        return { synced: true, expiresAtMs };
    }
    catch (err) {
        logger.error("RevenueCat promotional grant failed", {
            uid,
            message: err instanceof Error ? err.message : String(err),
        });
        return { synced: false, reason: "network_error" };
    }
}
/**
 * Revokes all promotional grants on `"contractor_pro"` (used when a Razorpay payment is refunded).
 */
async function revokeRevenueCatPromotional(params) {
    const apiKey = (params.apiKey || "").trim();
    const uid = (params.uid || "").trim();
    if (!apiKey || !uid) {
        return { synced: false, reason: "not_configured" };
    }
    const url = `${config_1.REVENUECAT_API_BASE}/subscribers/${encodeURIComponent(uid)}/entitlements/${encodeURIComponent(config_1.REVENUECAT_ENTITLEMENT_ID)}/revoke_promotionals`;
    try {
        const res = await fetch(url, {
            method: "POST",
            headers: {
                Authorization: `Bearer ${apiKey}`,
                "Content-Type": "application/json",
                Accept: "application/json",
            },
        });
        if (!res.ok) {
            logger.warn("RevenueCat revoke_promotionals returned non-2xx", {
                status: res.status,
                uid,
            });
            return { synced: false, reason: `http_${res.status}` };
        }
        return { synced: true };
    }
    catch (err) {
        logger.error("RevenueCat revoke_promotionals failed", {
            uid,
            message: err instanceof Error ? err.message : String(err),
        });
        return { synced: false, reason: "network_error" };
    }
}
/**
 * Constant-time bearer secret check for incoming RevenueCat webhooks.
 */
function verifyRevenueCatWebhookAuth(authHeader, configuredSecret) {
    const secret = (configuredSecret || "").trim();
    const raw = (authHeader || "").trim();
    if (!secret || !raw)
        return false;
    const token = raw.toLowerCase().startsWith("bearer ")
        ? raw.slice(7).trim()
        : raw;
    return (0, config_1.timingSafeEquals)(token, secret);
}
/**
 * Pure parser mapping RevenueCat webhook events to canonical `users/{uid}.subscription` updates.
 * Recognizes `"contractor_pro"` entitlement and handles trials, renewals, cancellations, expirations, and refunds.
 */
function parseRevenueCatWebhookEvent(payload, nowMs = Date.now()) {
    if (!payload || typeof payload !== "object") {
        return { valid: false, reason: "invalid_payload" };
    }
    const root = payload;
    const event = (root.event && typeof root.event === "object" ? root.event : root);
    const eventId = String(event.id || "").trim();
    const eventType = String(event.type || "").trim().toUpperCase();
    const uid = String(event.app_user_id || event.original_app_user_id || "").trim();
    const productId = String(event.product_id || "").trim();
    const periodType = String(event.period_type || "").trim().toUpperCase();
    const store = String(event.store || "").trim().toUpperCase();
    const expiresAtMs = (0, config_1.toMillis)(event.expiration_at_ms ?? event.expires_date_ms);
    if (!eventType || !uid) {
        return { valid: false, reason: "missing_event_or_uid" };
    }
    // Filter strictly to contractor_pro when entitlement metadata is present.
    const entIds = Array.isArray(event.entitlement_ids)
        ? event.entitlement_ids.map((x) => String(x || "").trim())
        : [];
    const singleEnt = String(event.entitlement_id || "").trim();
    const allEnts = singleEnt ? [...entIds, singleEnt] : entIds;
    if (allEnts.length > 0 && !allEnts.includes(config_1.REVENUECAT_ENTITLEMENT_ID)) {
        return { valid: true, ignored: true, reason: "other_entitlement", eventId, uid, eventType };
    }
    const source = store === "PROMOTIONAL"
        ? periodType === "TRIAL"
            ? "TRIAL"
            : "RAZORPAY_UPI"
        : store === "PLAY_STORE"
            ? "REVENUECAT_PLAY"
            : "PLAY_BILLING";
    switch (eventType) {
        case "INITIAL_PURCHASE":
        case "RENEWAL":
        case "NON_RENEWING_PURCHASE":
        case "PRODUCT_CHANGE":
        case "UNCANCELLATION":
        case "TEMPORARY_ENTITLEMENT_GRANT": {
            const isTrial = periodType === "TRIAL";
            const active = typeof expiresAtMs === "number" && expiresAtMs > nowMs;
            return {
                valid: true,
                eventId: eventId || `rc_${eventType}_${uid}_${expiresAtMs || nowMs}`,
                uid,
                status: active ? (isTrial ? "trial" : "active") : "expired",
                source: isTrial ? "TRIAL" : source,
                expiresAtMs,
                productId,
                eventType,
            };
        }
        case "CANCELLATION": {
            // User turned off auto-renew; access stays active until expiresAtMs unless refunded/expired.
            const cancelReason = String(event.cancel_reason || "").trim().toUpperCase();
            if (cancelReason === "CUSTOMER_SUPPORT" || cancelReason === "BILLING_ERROR") {
                return {
                    valid: true,
                    eventId: eventId || `rc_refund_${uid}_${nowMs}`,
                    uid,
                    status: "expired",
                    source,
                    expiresAtMs: nowMs,
                    productId,
                    eventType,
                };
            }
            const stillValid = typeof expiresAtMs === "number" && expiresAtMs > nowMs;
            return {
                valid: true,
                eventId: eventId || `rc_cancel_${uid}_${nowMs}`,
                uid,
                status: stillValid ? (periodType === "TRIAL" ? "trial" : "active") : "expired",
                source,
                expiresAtMs: stillValid ? expiresAtMs : nowMs,
                productId,
                eventType,
            };
        }
        case "EXPIRATION":
        case "REFUND":
        case "BILLING_ISSUE": {
            const revokeNow = eventType === "REFUND" || eventType === "EXPIRATION";
            return {
                valid: true,
                eventId: eventId || `rc_${eventType}_${uid}_${nowMs}`,
                uid,
                status: revokeNow ? "expired" : (typeof expiresAtMs === "number" && expiresAtMs > nowMs ? "active" : "expired"),
                source,
                expiresAtMs: revokeNow ? nowMs : expiresAtMs,
                productId,
                eventType,
            };
        }
        default:
            return { valid: true, ignored: true, reason: `unhandled_${eventType}`, eventId, uid, eventType };
    }
}
//# sourceMappingURL=revenueCatClient.js.map