import test from "node:test";
import assert from "node:assert/strict";
import worker, { parseTitleModelContent, resetRateLimitsForTest } from "../src/index.js";

const env = { APP_ACCESS_PASSWORD: "secret", OPENROUTER_API_KEY: "key" };

test("parseTitleModelContent accepts complete batch only", () => {
  const content = JSON.stringify({ segments: [
    { segmentIndex: 2, title: "雨停以后", summary: "街道重新亮起来。" },
    { segmentIndex: 1, title: "清晨车站", summary: "人物在车站等待出发。" },
  ]});
  assert.deepEqual(parseTitleModelContent(content, [1, 2]).map((s) => s.segmentIndex), [1, 2]);
  assert.equal(parseTitleModelContent(content, [1, 3]), null);
  assert.equal(parseTitleModelContent("not json", [1]), null);
});

test("titles route requires access password", async () => {
  resetRateLimitsForTest();
  const response = await worker.fetch(new Request("https://example.com/api/titles", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ segments: [{ segmentIndex: 1, text: "正文" }] }),
  }), env);
  assert.equal(response.status, 401);
  assert.equal((await response.json()).code, "AUTH_FAILED");
});

test("titles route returns normalized batch and hides upstream details", async () => {
  resetRateLimitsForTest();
  const originalFetch = globalThis.fetch;
  globalThis.fetch = async () => new Response(JSON.stringify({
    choices: [{ message: { content: JSON.stringify({ segments: [
      { segmentIndex: 1, title: "清晨车站", summary: "人物在车站等待出发。" },
    ]}) } }],
  }), { status: 200, headers: { "Content-Type": "application/json" } });
  try {
    const response = await worker.fetch(new Request("https://example.com/api/titles", {
      method: "POST",
      headers: { "Content-Type": "application/json", "x-app-access-password": "secret" },
      body: JSON.stringify({ segments: [{ segmentIndex: 1, text: "清晨的车站里，人们等待出发。" }] }),
    }), env);
    assert.equal(response.status, 200);
    assert.deepEqual(await response.json(), { segments: [
      { segmentIndex: 1, title: "清晨车站", summary: "人物在车站等待出发。" },
    ]});
  } finally { globalThis.fetch = originalFetch; }
});

test("titles upstream failure uses stable code", async () => {
  resetRateLimitsForTest();
  const originalFetch = globalThis.fetch;
  globalThis.fetch = async () => new Response("upstream secret detail", { status: 500 });
  try {
    const response = await worker.fetch(new Request("https://example.com/api/titles", {
      method: "POST",
      headers: { "Content-Type": "application/json", "x-app-access-password": "secret" },
      body: JSON.stringify({ segments: [{ segmentIndex: 1, text: "正文" }] }),
    }), env);
    assert.equal(response.status, 502);
    const body = await response.json();
    assert.equal(body.code, "UPSTREAM_UNAVAILABLE");
    assert.equal(JSON.stringify(body).includes("secret detail"), false);
  } finally { globalThis.fetch = originalFetch; }
});
