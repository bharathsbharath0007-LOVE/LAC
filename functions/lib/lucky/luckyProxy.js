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
exports.askLuckyStream = exports.askLuckyAssistant = void 0;
exports.trimLuckyHistory = trimLuckyHistory;
exports.estimateTokens = estimateTokens;
exports.evaluateLuckyRateLimitAndBudget = evaluateLuckyRateLimitAndBudget;
exports.buildLuckySystemPrompt = buildLuckySystemPrompt;
const auth_1 = require("firebase-admin/auth");
const firestore_1 = require("firebase-admin/firestore");
const logger = __importStar(require("firebase-functions/logger"));
const https_1 = require("firebase-functions/v2/https");
const config_1 = require("../config");
const LANGUAGE_NAMES = {
    en: "English",
    hi: "Hindi",
    ta: "Tamil",
    te: "Telugu",
    ml: "Malayalam",
    kn: "Kannada",
};
const CLAUDE_MODEL = process.env.ANTHROPIC_MODEL || "claude-sonnet-4-20250514";
const GEMINI_MODEL = process.env.GEMINI_MODEL || "gemini-3.5-flash-lite";
// Lightweight warm-instance cache for single-turn common queries (5-minute TTL)
const LUCKY_CACHE_TTL_MS = 5 * 60 * 1000;
const LUCKY_CACHE_MAX = 100;
const luckyReplyCache = new Map();
function getCachedReply(key) {
    const entry = luckyReplyCache.get(key);
    if (!entry)
        return null;
    if (Date.now() > entry.expiresAt) {
        luckyReplyCache.delete(key);
        return null;
    }
    return entry.reply;
}
function setCachedReply(key, reply) {
    if (!reply.trim())
        return;
    if (luckyReplyCache.size >= LUCKY_CACHE_MAX) {
        const oldest = luckyReplyCache.keys().next().value;
        if (oldest)
            luckyReplyCache.delete(oldest);
    }
    luckyReplyCache.set(key, { reply, expiresAt: Date.now() + LUCKY_CACHE_TTL_MS });
}
/**
 * Pure helper (unit-tested): trims chat history to the last ~20 valid alternating turns
 * and caps individual turn length to control latency and token spend.
 */
function trimLuckyHistory(rawHistory, maxMessages = config_1.LUCKY_MAX_HISTORY_MESSAGES) {
    if (!Array.isArray(rawHistory))
        return [];
    const cleaned = [];
    for (const item of rawHistory) {
        if (!item || typeof item !== "object")
            continue;
        const roleRaw = String(item.role || "").toLowerCase();
        const contentRaw = String(item.content || "").trim();
        if (!contentRaw)
            continue;
        const role = roleRaw === "assistant" || roleRaw === "model" ? "assistant" : "user";
        cleaned.push({ role, content: contentRaw.slice(0, 2500) });
    }
    return cleaned.slice(-Math.max(1, maxMessages));
}
/**
 * Pure helper (unit-tested): estimates tokens from character count (~4 chars/token).
 */
function estimateTokens(text) {
    return Math.max(1, Math.ceil((text || "").length / 4));
}
/**
 * Pure helper (unit-tested): enforces per-user hourly/daily rate limits and daily token/cost caps.
 */
function evaluateLuckyRateLimitAndBudget(params) {
    const nowMs = params.nowMs ?? Date.now();
    const hourlyLimit = params.hourlyLimit ?? config_1.LUCKY_HOURLY_LIMIT;
    const dailyLimit = params.dailyLimit ?? config_1.LUCKY_DAILY_LIMIT;
    const dailyTokenCap = params.dailyTokenCap ?? config_1.LUCKY_DAILY_TOKEN_CAP;
    const inputTokens = Math.max(1, params.estimatedInputTokens ?? 200);
    const inHourWindow = typeof params.hourWindowStartMs === "number" &&
        nowMs - params.hourWindowStartMs < config_1.HOUR_MS;
    const inDayWindow = typeof params.dayWindowStartMs === "number" &&
        nowMs - params.dayWindowStartMs < config_1.DAY_MS;
    const curHourly = inHourWindow ? Math.max(0, params.hourlyCount ?? 0) : 0;
    const curDaily = inDayWindow ? Math.max(0, params.dailyCount ?? 0) : 0;
    const curTokens = inDayWindow ? Math.max(0, params.dailyTokens ?? 0) : 0;
    const nextHourWindowStartMs = inHourWindow ? params.hourWindowStartMs : nowMs;
    const nextDayWindowStartMs = inDayWindow ? params.dayWindowStartMs : nowMs;
    if (curHourly >= hourlyLimit) {
        return {
            allowed: false,
            reason: "hourly_rate_limited",
            nextHourlyCount: curHourly,
            nextDailyCount: curDaily,
            nextDailyTokens: curTokens,
            nextHourWindowStartMs,
            nextDayWindowStartMs,
            remainingHourly: 0,
            remainingDailyTokens: Math.max(0, dailyTokenCap - curTokens),
        };
    }
    if (curDaily >= dailyLimit) {
        return {
            allowed: false,
            reason: "daily_rate_limited",
            nextHourlyCount: curHourly,
            nextDailyCount: curDaily,
            nextDailyTokens: curTokens,
            nextHourWindowStartMs,
            nextDayWindowStartMs,
            remainingHourly: Math.max(0, hourlyLimit - curHourly),
            remainingDailyTokens: Math.max(0, dailyTokenCap - curTokens),
        };
    }
    if (curTokens + inputTokens > dailyTokenCap) {
        return {
            allowed: false,
            reason: "daily_cost_cap_reached",
            nextHourlyCount: curHourly,
            nextDailyCount: curDaily,
            nextDailyTokens: curTokens,
            nextHourWindowStartMs,
            nextDayWindowStartMs,
            remainingHourly: Math.max(0, hourlyLimit - curHourly),
            remainingDailyTokens: Math.max(0, dailyTokenCap - curTokens),
        };
    }
    const nextHourlyCount = curHourly + 1;
    const nextDailyCount = curDaily + 1;
    const nextDailyTokens = curTokens + inputTokens;
    return {
        allowed: true,
        nextHourlyCount,
        nextDailyCount,
        nextDailyTokens,
        nextHourWindowStartMs,
        nextDayWindowStartMs,
        remainingHourly: Math.max(0, hourlyLimit - nextHourlyCount),
        remainingDailyTokens: Math.max(0, dailyTokenCap - nextDailyTokens),
    };
}
/**
 * Pure helper (unit-tested): builds Lucky's compact, fast system prompt plus safe non-PII
 * LAC - Labourers-Attendance and Calculator feature context.
 */
function buildLuckySystemPrompt(params) {
    const langName = LANGUAGE_NAMES[params.requestedLang] || "English";
    return [
        config_1.LUCKY_SYSTEM_PROMPT,
        `Language: Match the user's language automatically (default: ${langName}). Keep answers concise, clear, and easy to hear aloud.`,
        "App Guide (LAC - Labourers-Attendance and Calculator): All roles (Contractor, Labourer, Guest) are 100% free and unlocked. Attendance: mark Present/Half-Day/Absent/Overtime daily or labourer self check-in. Calculator: auto-calculates monthly net pay from daily wage, attendance, overtime, bonus, advances & deductions with PDF/WhatsApp slips. Hiring & Messages: Contractors hire workers instantly with real-time chat (Sending/Sent/Delivered/Seen ticks) and push alerts; Labourers accept, reject, or reply immediately. Payments: direct Contractor-to-Labourer UPI wage payments and confirmation ledger.",
        `Active role: ${params.role}`,
        params.activeAlerts && params.activeAlerts.length > 0
            ? `Active home alerts:\n${params.activeAlerts.join("\n")}`
            : "",
    ]
        .filter(Boolean)
        .join("\n");
}
async function loadUserLuckyContext(uid, requestedLangRaw) {
    const db = (0, config_1.getDb)();
    const userSnap = await db.collection("users").doc(uid).get();
    const userData = userSnap.data() ?? {};
    const requestedLang = typeof requestedLangRaw === "string" && requestedLangRaw in LANGUAGE_NAMES
        ? requestedLangRaw
        : typeof userData.languageCode === "string" && userData.languageCode in LANGUAGE_NAMES
            ? userData.languageCode
            : "en";
    const role = String(userData.role ?? "LABOUR");
    let activeAlerts = [];
    try {
        const alertsSnap = await db
            .collection("users")
            .doc(uid)
            .collection("notifications")
            .where("showOnHome", "==", true)
            .where("resolved", "==", false)
            .orderBy("createdAt", "desc")
            .limit(5)
            .get();
        activeAlerts = alertsSnap.docs.map((d) => {
            const data = d.data();
            return `- [${String(data.type)}] ${String(data.title)}: ${String(data.body)}`;
        });
    }
    catch {
        activeAlerts = [];
    }
    return {
        requestedLang,
        systemPrompt: buildLuckySystemPrompt({
            requestedLang,
            role,
            activeAlerts,
        }),
    };
}
async function reserveLuckyBudget(uid, estimatedInputTokens) {
    const db = (0, config_1.getDb)();
    const nowMs = Date.now();
    const usageRef = db.collection("lucky_usage").doc(uid);
    let decision;
    await db.runTransaction(async (tx) => {
        const snap = await tx.get(usageRef);
        const data = snap.data() ?? {};
        decision = evaluateLuckyRateLimitAndBudget({
            hourlyCount: typeof data.hourlyCount === "number" ? data.hourlyCount : 0,
            hourWindowStartMs: (0, config_1.toMillis)(data.hourWindowStartAt),
            dailyCount: typeof data.dailyCount === "number" ? data.dailyCount : 0,
            dailyTokens: typeof data.dailyTokens === "number" ? data.dailyTokens : 0,
            dayWindowStartMs: (0, config_1.toMillis)(data.dayWindowStartAt),
            estimatedInputTokens,
            nowMs,
        });
        if (!decision.allowed)
            return;
        tx.set(usageRef, {
            userId: uid,
            hourlyCount: decision.nextHourlyCount,
            hourWindowStartAt: firestore_1.Timestamp.fromMillis(decision.nextHourWindowStartMs),
            dailyCount: decision.nextDailyCount,
            dailyTokens: decision.nextDailyTokens,
            dayWindowStartAt: firestore_1.Timestamp.fromMillis(decision.nextDayWindowStartMs),
            updatedAt: firestore_1.FieldValue.serverTimestamp(),
        }, { merge: true });
    });
    return decision;
}
async function addOutputTokensToBudget(uid, outputTokens) {
    if (outputTokens <= 0)
        return;
    const db = (0, config_1.getDb)();
    await db
        .collection("lucky_usage")
        .doc(uid)
        .set({
        dailyTokens: firestore_1.FieldValue.increment(outputTokens),
        updatedAt: firestore_1.FieldValue.serverTimestamp(),
    }, { merge: true })
        .catch(() => undefined);
}
async function persistLuckyTurns(uid, userMessage, assistantReply, langCode) {
    const db = (0, config_1.getDb)();
    const chatCol = db.collection("users").doc(uid).collection("lucky_chat");
    const batch = db.batch();
    batch.set(chatCol.doc(), {
        sender: "user",
        text: userMessage.slice(0, 4000),
        languageCode: langCode,
        createdAt: firestore_1.FieldValue.serverTimestamp(),
    });
    batch.set(chatCol.doc(), {
        sender: "assistant",
        text: assistantReply.slice(0, 4000),
        languageCode: langCode,
        createdAt: firestore_1.FieldValue.serverTimestamp(),
    });
    await batch.commit().catch(() => undefined);
}
async function callClaudeNonStreaming(params) {
    const response = await fetch("https://api.anthropic.com/v1/messages", {
        method: "POST",
        signal: AbortSignal.timeout(25_000),
        headers: {
            "Content-Type": "application/json",
            "x-api-key": params.apiKey,
            "anthropic-version": "2023-06-01",
        },
        body: JSON.stringify({
            model: CLAUDE_MODEL,
            max_tokens: 1400,
            system: params.systemPrompt,
            tools: [
                {
                    type: "web_search_20250305",
                    name: "web_search",
                    max_uses: 3,
                },
            ],
            messages: params.messages.map((m) => ({
                role: m.role,
                content: m.content,
            })),
        }),
    });
    if (!response.ok) {
        const errPreview = (await response.text().catch(() => "")).slice(0, 240);
        logger.error("Claude API request failed", { status: response.status, errPreview });
        throw new Error(`Claude API error ${response.status}`);
    }
    const data = (await response.json());
    const reply = (data.content || [])
        .filter((b) => b.type === "text" && typeof b.text === "string")
        .map((b) => b.text)
        .join("")
        .trim();
    return reply || "Sorry, I could not generate an answer right now. Please try again.";
}
async function streamClaudeReply(params) {
    const response = await fetch("https://api.anthropic.com/v1/messages", {
        method: "POST",
        signal: AbortSignal.timeout(45_000),
        headers: {
            "Content-Type": "application/json",
            "x-api-key": params.apiKey,
            "anthropic-version": "2023-06-01",
        },
        body: JSON.stringify({
            model: CLAUDE_MODEL,
            max_tokens: 1400,
            stream: true,
            system: params.systemPrompt,
            tools: [
                {
                    type: "web_search_20250305",
                    name: "web_search",
                    max_uses: 3,
                },
            ],
            messages: params.messages.map((m) => ({
                role: m.role,
                content: m.content,
            })),
        }),
    });
    if (!response.ok || !response.body) {
        const errPreview = (await response.text().catch(() => "")).slice(0, 240);
        logger.error("Claude streaming request failed", { status: response.status, errPreview });
        throw new Error(`Claude streaming error ${response.status}`);
    }
    const reader = response.body.getReader();
    const decoder = new TextDecoder();
    let buffer = "";
    let fullText = "";
    while (true) {
        const { done, value } = await reader.read();
        if (done)
            break;
        buffer += decoder.decode(value, { stream: true });
        const lines = buffer.split("\n");
        buffer = lines.pop() || "";
        for (const line of lines) {
            if (!line.startsWith("data:"))
                continue;
            const raw = line.slice(5).trim();
            if (!raw || raw === "[DONE]")
                continue;
            try {
                const evt = JSON.parse(raw);
                if (evt.type === "content_block_delta" && evt.delta?.type === "text_delta" && evt.delta.text) {
                    fullText += evt.delta.text;
                    params.onDelta(evt.delta.text);
                }
            }
            catch {
                // ignore partial SSE control frames
            }
        }
    }
    return fullText.trim();
}
async function callGeminiFallback(params) {
    const endpoint = `https://generativelanguage.googleapis.com/v1beta/models/${GEMINI_MODEL}:generateContent`;
    const response = await fetch(endpoint, {
        method: "POST",
        signal: AbortSignal.timeout(18_000),
        headers: {
            "Content-Type": "application/json",
            "x-goog-api-key": params.apiKey,
        },
        body: JSON.stringify({
            systemInstruction: { parts: [{ text: params.systemPrompt }] },
            contents: params.messages.map((m) => ({
                role: m.role === "assistant" ? "model" : "user",
                parts: [{ text: m.content }],
            })),
            generationConfig: {
                temperature: 0.4,
                maxOutputTokens: 700,
            },
        }),
    });
    if (!response.ok) {
        logger.error("Gemini request failed", { status: response.status });
        throw new Error(`Gemini error ${response.status}`);
    }
    const payload = (await response.json());
    return (payload.candidates?.[0]?.content?.parts
        ?.map((p) => p.text ?? "")
        .join("")
        .trim() || "Sorry, I could not generate an answer right now. Please try again.");
}
async function streamGeminiReply(params) {
    const endpoint = `https://generativelanguage.googleapis.com/v1beta/models/${GEMINI_MODEL}:streamGenerateContent?alt=sse`;
    const response = await fetch(endpoint, {
        method: "POST",
        signal: AbortSignal.timeout(30_000),
        headers: {
            "Content-Type": "application/json",
            "x-goog-api-key": params.apiKey,
        },
        body: JSON.stringify({
            systemInstruction: { parts: [{ text: params.systemPrompt }] },
            contents: params.messages.map((m) => ({
                role: m.role === "assistant" ? "model" : "user",
                parts: [{ text: m.content }],
            })),
            generationConfig: {
                temperature: 0.4,
                maxOutputTokens: 700,
            },
        }),
    });
    if (!response.ok || !response.body) {
        logger.error("Gemini SSE stream failed", { status: response.status });
        throw new Error(`Gemini stream error ${response.status}`);
    }
    const reader = response.body.getReader();
    const decoder = new TextDecoder();
    let buffer = "";
    let fullText = "";
    while (true) {
        const { done, value } = await reader.read();
        if (done)
            break;
        buffer += decoder.decode(value, { stream: true });
        const lines = buffer.split("\n");
        buffer = lines.pop() || "";
        for (const line of lines) {
            if (!line.startsWith("data:"))
                continue;
            const raw = line.slice(5).trim();
            if (!raw || raw === "[DONE]")
                continue;
            try {
                const evt = JSON.parse(raw);
                const chunk = (evt.candidates?.[0]?.content?.parts || [])
                    .map((p) => p.text ?? "")
                    .join("");
                if (chunk) {
                    fullText += chunk;
                    params.onDelta(chunk);
                }
            }
            catch {
                // ignore partial SSE control frames
            }
        }
    }
    return fullText.trim();
}
/**
 * Callable Lucky AI Assistant endpoint (`askLuckyAssistant`):
 * - Uses Anthropic Claude API (with web search) when ANTHROPIC_API_KEY is configured,
 *   or falls back to Gemini API (with Google Search grounding).
 * - Accepts up to ~20 conversation history messages.
 * - Enforces per-user rate limits & daily token/cost caps.
 */
exports.askLuckyAssistant = (0, https_1.onCall)({
    enforceAppCheck: true,
    region: "asia-south1",
    secrets: [config_1.ANTHROPIC_API_KEY, config_1.GEMINI_API_KEY],
}, async (request) => {
    if (!request.auth) {
        throw new https_1.HttpsError("unauthenticated", "Please sign in to chat with Lucky.");
    }
    const message = typeof request.data?.message === "string" ? request.data.message.trim() : "";
    if (!message || message.length > 2000) {
        throw new https_1.HttpsError("invalid-argument", "Please enter a question between 1 and 2000 characters.");
    }
    (0, config_1.ensureAdminApp)();
    const uid = request.auth.uid;
    const history = trimLuckyHistory(request.data?.history, config_1.LUCKY_MAX_HISTORY_MESSAGES);
    const messages = [
        ...history,
        { role: "user", content: message },
    ].slice(-config_1.LUCKY_MAX_HISTORY_MESSAGES);
    const estimatedInputTokens = messages.reduce((sum, m) => sum + estimateTokens(m.content), 250);
    const budget = await reserveLuckyBudget(uid, estimatedInputTokens);
    if (!budget.allowed) {
        throw new https_1.HttpsError("resource-exhausted", budget.reason === "daily_cost_cap_reached"
            ? "You have reached today's Lucky AI usage limit. Please try again tomorrow."
            : "You are sending messages too quickly. Please wait a bit before asking Lucky again.");
    }
    const ctx = await loadUserLuckyContext(uid, typeof request.data?.languageCode === "string" ? request.data.languageCode : undefined);
    const claudeKey = config_1.ANTHROPIC_API_KEY.value()?.trim() || "";
    const geminiKey = config_1.GEMINI_API_KEY.value()?.trim() || "";
    let reply = "";
    let provider = "none";
    try {
        if (claudeKey) {
            provider = "claude";
            reply = await callClaudeNonStreaming({
                apiKey: claudeKey,
                systemPrompt: ctx.systemPrompt,
                messages,
            });
        }
        else if (geminiKey) {
            provider = "gemini";
            reply = await callGeminiFallback({
                apiKey: geminiKey,
                systemPrompt: ctx.systemPrompt,
                messages,
            });
        }
        else {
            throw new https_1.HttpsError("failed-precondition", "Lucky backend LLM key is not configured yet.");
        }
    }
    catch (err) {
        if (err instanceof https_1.HttpsError)
            throw err;
        throw new https_1.HttpsError("unavailable", "Lucky is busy right now. Please try again in a moment.");
    }
    await Promise.all([
        addOutputTokensToBudget(uid, estimateTokens(reply)),
        persistLuckyTurns(uid, message, reply, ctx.requestedLang),
    ]);
    return {
        reply,
        languageCode: ctx.requestedLang,
        provider,
        remainingHourly: budget.remainingHourly,
        remainingDailyTokens: budget.remainingDailyTokens,
    };
});
/**
 * Streaming SSE Lucky AI endpoint (`askLuckyStream`):
 * - Verifies Firebase ID token (`Authorization: Bearer <idToken>`)
 * - Streams real-time SSE chunks: `data: {"delta":"..."}\n\n`
 * - Uses Claude API streaming + web search (or Gemini fallback), NEVER exposing API keys in the APK.
 */
exports.askLuckyStream = (0, https_1.onRequest)({
    region: "asia-south1",
    cors: false,
    secrets: [config_1.ANTHROPIC_API_KEY, config_1.GEMINI_API_KEY],
}, async (req, res) => {
    if (req.method !== "POST") {
        res.status(405).json({ error: "Method Not Allowed" });
        return;
    }
    const authHeader = (req.header("authorization") || "").trim();
    const token = authHeader.startsWith("Bearer ") ? authHeader.slice(7).trim() : "";
    if (!token) {
        res.status(401).json({ error: "Missing Firebase ID token" });
        return;
    }
    (0, config_1.ensureAdminApp)();
    let uid;
    try {
        const decoded = await (0, auth_1.getAuth)().verifyIdToken(token);
        uid = decoded.uid;
    }
    catch {
        res.status(401).json({ error: "Invalid Firebase ID token" });
        return;
    }
    const body = (req.body || {});
    const message = typeof body.message === "string" ? body.message.trim() : "";
    if (!message || message.length > 2000) {
        res.status(400).json({ error: "Message must be 1 to 2000 characters." });
        return;
    }
    const history = trimLuckyHistory(body.history, config_1.LUCKY_MAX_HISTORY_MESSAGES);
    const messages = [
        ...history,
        { role: "user", content: message },
    ].slice(-config_1.LUCKY_MAX_HISTORY_MESSAGES);
    const estimatedInputTokens = messages.reduce((sum, m) => sum + estimateTokens(m.content), 250);
    const budget = await reserveLuckyBudget(uid, estimatedInputTokens);
    if (!budget.allowed) {
        res.status(429).json({
            error: budget.reason === "daily_cost_cap_reached"
                ? "Daily Lucky AI limit reached. Please try again tomorrow."
                : "Rate limit reached. Please wait a few minutes and try again.",
            reason: budget.reason,
        });
        return;
    }
    const ctx = await loadUserLuckyContext(uid, typeof body.languageCode === "string" ? body.languageCode : undefined);
    const claudeKey = config_1.ANTHROPIC_API_KEY.value()?.trim() || "";
    const geminiKey = config_1.GEMINI_API_KEY.value()?.trim() || "";
    if (!claudeKey && !geminiKey) {
        res.status(503).json({ error: "Lucky backend LLM key is not configured." });
        return;
    }
    res.setHeader("Content-Type", "text/event-stream; charset=utf-8");
    res.setHeader("Cache-Control", "no-cache, no-transform");
    res.setHeader("Connection", "keep-alive");
    let fullReply = "";
    let provider = "gemini";
    const cacheKey = history.length === 0 ? `${ctx.requestedLang}:${message.toLowerCase()}` : "";
    const cached = cacheKey ? getCachedReply(cacheKey) : null;
    try {
        if (cached) {
            provider = "cache";
            fullReply = cached;
            res.write(`data: ${JSON.stringify({ delta: cached })}\n\n`);
        }
        else if (geminiKey) {
            provider = "gemini";
            fullReply = await streamGeminiReply({
                apiKey: geminiKey,
                systemPrompt: ctx.systemPrompt,
                messages,
                onDelta: (delta) => {
                    res.write(`data: ${JSON.stringify({ delta })}\n\n`);
                },
            });
            if (cacheKey && fullReply)
                setCachedReply(cacheKey, fullReply);
        }
        else {
            provider = "claude";
            fullReply = await streamClaudeReply({
                apiKey: claudeKey,
                systemPrompt: ctx.systemPrompt,
                messages,
                onDelta: (delta) => {
                    res.write(`data: ${JSON.stringify({ delta })}\n\n`);
                },
            });
            if (cacheKey && fullReply)
                setCachedReply(cacheKey, fullReply);
        }
        await Promise.all([
            addOutputTokensToBudget(uid, estimateTokens(fullReply)),
            persistLuckyTurns(uid, message, fullReply, ctx.requestedLang),
        ]);
        res.write(`data: ${JSON.stringify({
            done: true,
            provider,
            languageCode: ctx.requestedLang,
            remainingHourly: budget.remainingHourly,
            remainingDailyTokens: budget.remainingDailyTokens,
        })}\n\n`);
        res.end();
    }
    catch (err) {
        logger.error("Lucky stream failed", {
            error: err instanceof Error ? err.message : String(err),
        });
        res.write(`data: ${JSON.stringify({
            error: "Lucky could not finish responding. Please tap Retry.",
        })}\n\n`);
        res.end();
    }
});
//# sourceMappingURL=luckyProxy.js.map