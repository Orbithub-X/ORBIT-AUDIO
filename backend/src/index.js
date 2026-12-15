const MODEL = "fish-audio/s3-pro:free";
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

function tooManyRequests(retryAfterSeconds) {
  return json(
    { error: "Too many requests, please retry later" },
    429,
    { "Retry-After": String(retryAfterSeconds) }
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
      if (!env.APP_ACCESS_PASSWORD) return json({ error: "Server password is not configured" }, 503);
      let body;
      try { body = await request.json(); } catch { return json({ error: "Invalid JSON" }, 400); }
      if (constantTimeEqual(body.password, env.APP_ACCESS_PASSWORD)) {
        return json({ authenticated: true });
      }
      const check = checkRateLimit(clientKey(request, "auth-failure"), RATE_LIMITS.authFailure);
      if (!check.allowed) return tooManyRequests(check.retryAfterSeconds);
      return json({ error: "Unauthorized" }, 401);
    }

    if (url.pathname === "/api/tts" && request.method === "POST") {
      if (!authorized(request, env)) {
        const check = checkRateLimit(clientKey(request, "auth-failure"), RATE_LIMITS.authFailure);
        if (!check.allowed) return tooManyRequests(check.retryAfterSeconds);
        return json({ error: "Unauthorized" }, 401);
      }
      const check = checkRateLimit(clientKey(request, "tts"), RATE_LIMITS.tts);
      if (!check.allowed) return tooManyRequests(check.retryAfterSeconds);
      if (!env.OPENROUTER_API_KEY) return json({ error: "TTS service is not configured" }, 503);

      let body;
      try { body = await request.json(); } catch { return json({ error: "Invalid JSON" }, 400); }
      if (typeof body.text !== "string" || !body.text.trim()) return json({ error: "Text is required" }, 400);
      if (body.text.length > MAX_TEXT_CHARS) {
        return json({ error: `Text exceeds ${MAX_TEXT_CHARS} characters` }, 413);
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
          const status = upstream.status === 429 ? 429 : 502;
          return json({ error: "TTS provider request failed" }, status);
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
        return json({ error: "TTS provider connection failed" }, 502);
      }
    }

    return json({ error: "Not found" }, 404);
  },
};
