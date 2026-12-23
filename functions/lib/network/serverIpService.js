"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
exports.api = void 0;
exports.fetchServerOutboundIp = fetchServerOutboundIp;
exports.handleMyIpRequest = handleMyIpRequest;
const v2_1 = require("firebase-functions/v2");
const https_1 = require("firebase-functions/v2/https");
const IPIFY_URL = "https://api.ipify.org?format=json";
/**
 * Fetches this server's current outbound IPv4 address from ipify.org on the backend.
 * Always runs server-side (never on the phone or browser) and logs the IP to server console.
 */
async function fetchServerOutboundIp(fetchImpl = fetch) {
    const response = await fetchImpl(IPIFY_URL, {
        method: "GET",
        headers: { Accept: "application/json" },
        signal: AbortSignal.timeout(10_000),
    });
    if (!response.ok) {
        throw new Error(`ipify returned HTTP ${response.status}`);
    }
    const data = (await response.json());
    const ip = typeof data?.ip === "string" ? data.ip.trim() : "";
    if (!ip) {
        throw new Error("ipify response did not contain a valid IP address");
    }
    // Log the server's current outbound IP to the server console on every call
    console.log(`[/api/my-ip] Server outbound IP: ${ip}`);
    v2_1.logger.info("Server outbound IP fetched via /api/my-ip", { ip });
    return { ip };
}
/**
 * HTTP handler for `/api/my-ip` (also accepts `/my-ip` when mounted under the `api` Cloud Function).
 */
async function handleMyIpRequest(req, res, fetchImpl = fetch) {
    const rawPath = (req.path || req.url || "/").split("?")[0].replace(/\/+$/, "") || "/";
    const isMyIpRoute = rawPath === "/my-ip" || rawPath === "/api/my-ip";
    if (!isMyIpRoute) {
        res.status(404).json({ error: "Not found" });
        return;
    }
    if ((req.method || "GET").toUpperCase() !== "GET") {
        res.status(405).json({ error: "Method not allowed. Use GET /api/my-ip." });
        return;
    }
    try {
        const result = await fetchServerOutboundIp(fetchImpl);
        res.setHeader?.("Cache-Control", "no-store");
        res.status(200).json(result);
    }
    catch (err) {
        const detail = err instanceof Error ? err.message : String(err);
        console.error(`[/api/my-ip] Failed to fetch server outbound IP: ${detail}`);
        v2_1.logger.error("Failed to fetch server outbound IP", { error: detail });
        res.status(502).json({
            error: "Unable to determine server outbound IP right now. Please try again shortly.",
        });
    }
}
/**
 * Public HTTP API router mounted at:
 * - https://asia-south1-tavorya.cloudfunctions.net/api/my-ip
 * - https://tavorya.web.app/api/my-ip (via Firebase Hosting rewrite)
 */
exports.api = (0, https_1.onRequest)({
    region: "asia-south1",
    cors: true,
    timeoutSeconds: 15,
    maxInstances: 10,
}, async (req, res) => {
    await handleMyIpRequest(req, res);
});
//# sourceMappingURL=serverIpService.js.map