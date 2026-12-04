const MODEL = "fish-audio/s3-pro:free";
const MAX_TEXT_CHARS = 4000;
const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
  "Access-Control-Allow-Headers": "Content-Type, x-app-access-password",
  "Access-Control-Max-Age": "86400",
};

function json(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: { ...corsHeaders, "Content-Type": "application/json; charset=utf-8" },
  });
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
      return constantTimeEqual(body.password, env.APP_ACCESS_PASSWORD)
        ? json({ authenticated: true })
        : json({ error: "Unauthorized" }, 401);
    }

    if (url.pathname === "/api/tts" && request.method === "POST") {
      if (!authorized(request, env)) return json({ error: "Unauthorized" }, 401);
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
            "HTTP-Referer": "https://github.com/Orbithub-X/ORBIT-VOICE",
            "X-Title": "ORBIT VOICE",
          },
          body: JSON.stringify({ model: MODEL, input: body.text, response_format: "mp3" }),
        });
        if (!upstream.ok) {
          const detail = (await upstream.text()).slice(0, 1200);
          return json({ error: "TTS provider request failed", status: upstream.status, detail }, 502);
        }
        return new Response(upstream.body, {
          status: 200,
          headers: {
            ...corsHeaders,
            "Content-Type": "audio/mpeg",
            "Cache-Control": "no-store",
            "Content-Disposition": "inline; filename=orbit-voice.mp3",
          },
        });
      } catch (error) {
        return json({ error: "TTS provider connection failed", detail: String(error).slice(0, 300) }, 502);
      }
    }

    return json({ error: "Not found" }, 404);
  },
};
