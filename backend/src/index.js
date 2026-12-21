const MODEL = "fish-audio/s3-pro:free";
const TITLE_MODEL = "openrouter/free";
const MAX_TITLE_SEGMENTS = 64;
const MAX_TITLE_TEXT_CHARS = 2000;
const MAX_TEXT_CHARS = 4000;
const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
  "Access-Control-Allow-Headers": "Content-Type, x-app-access-password",
  "Access-Control-Max-Age": "86400",
};

// Best effort in-memory rate limiting per Worker isolate. This needs no paid
// Cloudflare add-on and stops casual abuse and password guessing from one IP.
// It is not a hard global quota: isolates are ephemeral and distributed, so
// Cloudflare dashboard Rate Limiting rules can still be added as a second layer.
export const RATE_LIMITS = {
  authFailure: { limit: 10, windowMs: 10 * 60 * 1000 },
  tts: { limit: 60, windowMs: 10 * 60 * 1000 },
  titles: { limit: 30, windowMs: 10 * 60 * 1000 },
};
const buckets = new Map();

export function checkRateLimit(key, rule, now = Date.now()) {
  const bucket = buckets.get(key);
  if (!bucket || now - bucket.windowStart >= rule.windowMs) {
    buckets.set(key, { windowStart: now, count: 1 });
    return { allowed: true, retryAfterSeconds: 0 };
  }
  bucket.count += 1;
  if (bucket.count <= rule.limit) return { allowed: true, retryAfterSeconds: 0 };
  return {
    allowed: false,
    retryAfterSeconds: Math.max(1, Math.ceil((bucket.windowStart + rule.windowMs - now) / 1000)),
  };
}

export function resetRateLimitsForTest() {
  buckets.clear();
}

function clientKey(request, scope) {
  const ip = request.headers.get("cf-connecting-ip") || "unknown";
  return `${scope}:${ip}`;
}

function json(data, status = 200, extraHeaders = {}) {
  return new Response(JSON.stringify(data), {
    status,
    headers: { ...corsHeaders, "Content-Type": "application/json; charset=utf-8", ...extraHeaders },
  });
}

export const ERROR_CODES = {
  AUTH_FAILED: "AUTH_FAILED",
  INVALID_REQUEST: "INVALID_REQUEST",
  TEXT_TOO_LONG: "TEXT_TOO_LONG",
  RATE_LIMITED: "RATE_LIMITED",
  UPSTREAM_TIMEOUT: "UPSTREAM_TIMEOUT",
  UPSTREAM_UNAVAILABLE: "UPSTREAM_UNAVAILABLE",
  MODEL_UNAVAILABLE: "MODEL_UNAVAILABLE",
  CONTENT_REJECTED: "CONTENT_REJECTED",
  SERVICE_NOT_CONFIGURED: "SERVICE_NOT_CONFIGURED",
  NOT_FOUND: "NOT_FOUND",
};

export function classifyUpstreamStatus(status) {
  if (status === 429) return { code: ERROR_CODES.RATE_LIMITED, status: 429 };
  if (status === 408 || status === 504) return { code: ERROR_CODES.UPSTREAM_TIMEOUT, status: 504 };
  if (status === 404) return { code: ERROR_CODES.MODEL_UNAVAILABLE, status: 502 };
  if (status === 422) return { code: ERROR_CODES.CONTENT_REJECTED, status: 422 };
  if (status === 400) return { code: ERROR_CODES.INVALID_REQUEST, status: 400 };
  if (status === 401 || status === 403) return { code: ERROR_CODES.MODEL_UNAVAILABLE, status: 502 };
  return { code: ERROR_CODES.UPSTREAM_UNAVAILABLE, status: 502 };
}

export function parseRetryAfterSeconds(value) {
  const seconds = Number.parseInt(value, 10);
  if (!Number.isFinite(seconds) || seconds <= 0) return 60;
  return Math.min(seconds, 3600);
}

function errorJson(code, message, status, retryAfterSeconds) {
  const body = { error: message, code };
  const headers = {};
  if (retryAfterSeconds) {
    body.retryAfterSeconds = retryAfterSeconds;
    headers["Retry-After"] = String(retryAfterSeconds);
  }
  return json(body, status, headers);
}

function tooManyRequests(retryAfterSeconds) {
  return errorJson(
    ERROR_CODES.RATE_LIMITED,
    "Too many requests, please retry later",
    429,
    retryAfterSeconds
  );
}

function constantTimeEqual(a, b) {
  if (typeof a !== "string" || typeof b !== "string") return false;
  const encoder = new TextEncoder();
  const aa = encoder.encode(a);
  const bb = encoder.encode(b);
  let diff = aa.length ^ bb.length;
  const length = Math.max(aa.length, bb.length);
  for (let i = 0; i < length; i++) diff |= (aa[i] || 0) ^ (bb[i] || 0);
  return diff === 0;
}

function cleanTitleText(value, max) {
  return String(value || "").replace(/\s+/g, " ").trim().slice(0, max);
}

export function parseTitleModelContent(content, expectedIndexes) {
  if (typeof content !== "string") return null;
  const start = content.indexOf("{");
  const end = content.lastIndexOf("}");
  if (start < 0 || end <= start) return null;
  let parsed;
  try { parsed = JSON.parse(content.slice(start, end + 1)); } catch { return null; }
  if (!Array.isArray(parsed.segments) || parsed.segments.length !== expectedIndexes.length) return null;
  const byIndex = new Map();
  for (const segment of parsed.segments) {
    const segmentIndex = Number(segment?.segmentIndex);
    const title = cleanTitleText(segment?.title, 32);
    const summary = cleanTitleText(segment?.summary, 120);
    if (!Number.isInteger(segmentIndex) || !title || !summary || byIndex.has(segmentIndex)) return null;
    byIndex.set(segmentIndex, { segmentIndex, title, summary });
  }
  if (expectedIndexes.some((index) => !byIndex.has(index))) return null;
  return expectedIndexes.map((index) => byIndex.get(index));
}

function authorized(request, env) {
  const supplied = request.headers.get("x-app-access-password") || "";
  return Boolean(env.APP_ACCESS_PASSWORD) &&
    constantTimeEqual(supplied, env.APP_ACCESS_PASSWORD);
}

export default {
  async fetch(request, env) {
    if (request.method === "OPTIONS") return new Response(null, { status: 204, headers: corsHeaders });
    const url = new URL(request.url);

    if (url.pathname === "/api/auth" && request.method === "POST") {
      if (!env.APP_ACCESS_PASSWORD) return errorJson(ERROR_CODES.SERVICE_NOT_CONFIGURED, "Server password is not configured", 503);
      let body;
      try { body = await request.json(); } catch { return errorJson(ERROR_CODES.INVALID_REQUEST, "Invalid JSON", 400); }
      if (constantTimeEqual(body.password, env.APP_ACCESS_PASSWORD)) {
        return json({ authenticated: true });
      }
      const check = checkRateLimit(clientKey(request, "auth-failure"), RATE_LIMITS.authFailure);
      if (!check.allowed) return tooManyRequests(check.retryAfterSeconds);
      return errorJson(ERROR_CODES.AUTH_FAILED, "Unauthorized", 401);
    }

    if (url.pathname === "/api/tts" && request.method === "POST") {
      if (!authorized(request, env)) {
        const check = checkRateLimit(clientKey(request, "auth-failure"), RATE_LIMITS.authFailure);
        if (!check.allowed) return tooManyRequests(check.retryAfterSeconds);
        return errorJson(ERROR_CODES.AUTH_FAILED, "Unauthorized", 401);
      }
      const check = checkRateLimit(clientKey(request, "tts"), RATE_LIMITS.tts);
      if (!check.allowed) return tooManyRequests(check.retryAfterSeconds);
      if (!env.OPENROUTER_API_KEY) return errorJson(ERROR_CODES.SERVICE_NOT_CONFIGURED, "TTS service is not configured", 503);

      let body;
      try { body = await request.json(); } catch { return errorJson(ERROR_CODES.INVALID_REQUEST, "Invalid JSON", 400); }
      if (typeof body.text !== "string" || !body.text.trim()) return errorJson(ERROR_CODES.INVALID_REQUEST, "Text is required", 400);
      if (body.text.length > MAX_TEXT_CHARS) {
        return errorJson(ERROR_CODES.TEXT_TOO_LONG, `Text exceeds ${MAX_TEXT_CHARS} characters`, 413);
      }

      try {
        const upstream = await fetch("https://openrouter.ai/api/v1/audio/speech", {
          method: "POST",
          headers: {
            "Authorization": `Bearer ${env.OPENROUTER_API_KEY}`,
            "Content-Type": "application/json",
            "HTTP-Referer": "https://github.com/Orbithub-X/ORBIT-AUDIO",
            "X-Title": "Orbit Audio",
          },
          body: JSON.stringify({ model: MODEL, input: body.text, response_format: "mp3" }),
        });
        if (!upstream.ok) {
          // Do not forward upstream response details to clients.
          console.log(`TTS upstream failed with status ${upstream.status}`);
          const classified = classifyUpstreamStatus(upstream.status);
          const retryAfter = classified.code === ERROR_CODES.RATE_LIMITED
            ? parseRetryAfterSeconds(upstream.headers.get("retry-after"))
            : undefined;
          return errorJson(classified.code, "TTS provider request failed", classified.status, retryAfter);
        }
        return new Response(upstream.body, {
          status: 200,
          headers: {
            ...corsHeaders,
            "Content-Type": "audio/mpeg",
            "Cache-Control": "no-store",
            "Content-Disposition": "inline; filename=orbit-audio.mp3",
          },
        });
      } catch {
        console.log("TTS upstream connection failed");
        return errorJson(ERROR_CODES.UPSTREAM_UNAVAILABLE, "TTS provider connection failed", 502);
      }
    }

    if (url.pathname === "/api/titles" && request.method === "POST") {
      if (!authorized(request, env)) {
        const check = checkRateLimit(clientKey(request, "auth-failure"), RATE_LIMITS.authFailure);
        if (!check.allowed) return tooManyRequests(check.retryAfterSeconds);
        return errorJson(ERROR_CODES.AUTH_FAILED, "Unauthorized", 401);
      }
      const check = checkRateLimit(clientKey(request, "titles"), RATE_LIMITS.titles);
      if (!check.allowed) return tooManyRequests(check.retryAfterSeconds);
      if (!env.OPENROUTER_API_KEY) return errorJson(ERROR_CODES.SERVICE_NOT_CONFIGURED, "Title service is not configured", 503);
      let body;
      try { body = await request.json(); } catch { return errorJson(ERROR_CODES.INVALID_REQUEST, "Invalid JSON", 400); }
      if (!Array.isArray(body.segments) || body.segments.length === 0 || body.segments.length > MAX_TITLE_SEGMENTS) {
        return errorJson(ERROR_CODES.INVALID_REQUEST, "Segments are required", 400);
      }
      const segments = [];
      const seen = new Set();
      for (const segment of body.segments) {
        const segmentIndex = Number(segment?.segmentIndex);
        const text = typeof segment?.text === "string" ? segment.text.trim() : "";
        if (!Number.isInteger(segmentIndex) || segmentIndex <= 0 || seen.has(segmentIndex) || !text) {
          return errorJson(ERROR_CODES.INVALID_REQUEST, "Invalid segment", 400);
        }
        if (text.length > MAX_TITLE_TEXT_CHARS) {
          return errorJson(ERROR_CODES.TEXT_TOO_LONG, "Segment text is too long", 413);
        }
        seen.add(segmentIndex);
        segments.push({ segmentIndex, text });
      }
      try {
        const upstream = await fetch("https://openrouter.ai/api/v1/chat/completions", {
          method: "POST",
          headers: {
            "Authorization": `Bearer ${env.OPENROUTER_API_KEY}`,
            "Content-Type": "application/json",
            "HTTP-Referer": "https://github.com/Orbithub-X/ORBIT-AUDIO",
            "X-Title": "Orbit Audio",
          },
          body: JSON.stringify({
            model: TITLE_MODEL,
            temperature: 0.2,
            messages: [
              {
                role: "system",
                content: "为中文朗读文章的每个分段生成小标题和一句话摘要。只输出 JSON，不要解释。格式：{\"segments\":[{\"segmentIndex\":1,\"title\":\"8至16字小标题\",\"summary\":\"一句话摘要。\"}]}。段数和段号必须与输入完全一致。标题不要书名号和句号。摘要只概括原文，不评价，不编造。",
              },
              { role: "user", content: JSON.stringify({ segments }) },
            ],
          }),
        });
        if (!upstream.ok) {
          console.log(`Titles upstream failed with status ${upstream.status}`);
          const classified = classifyUpstreamStatus(upstream.status);
          const retryAfter = classified.code === ERROR_CODES.RATE_LIMITED
            ? parseRetryAfterSeconds(upstream.headers.get("retry-after"))
            : undefined;
          return errorJson(classified.code, "Title provider request failed", classified.status, retryAfter);
        }
        const data = await upstream.json().catch(() => null);
        const content = data?.choices?.[0]?.message?.content;
        const titles = parseTitleModelContent(content, segments.map((s) => s.segmentIndex));
        if (!titles) {
          return errorJson(ERROR_CODES.UPSTREAM_UNAVAILABLE, "Title provider returned invalid data", 502);
        }
        return json({ segments: titles });
      } catch {
        console.log("Titles upstream connection failed");
        return errorJson(ERROR_CODES.UPSTREAM_UNAVAILABLE, "Title provider connection failed", 502);
      }
    }

    return errorJson(ERROR_CODES.NOT_FOUND, "Not found", 404);
  },
};
