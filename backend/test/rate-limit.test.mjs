import assert from "node:assert/strict";
import test from "node:test";
import worker, { checkRateLimit, resetRateLimitsForTest, RATE_LIMITS } from "../src/index.js";

test("rate limit allows up to the limit then blocks with retry-after", () => {
  resetRateLimitsForTest();
  const rule = { limit: 3, windowMs: 60_000 };
  assert.equal(checkRateLimit("k", rule, 0).allowed, true);
  assert.equal(checkRateLimit("k", rule, 1_000).allowed, true);
  assert.equal(checkRateLimit("k", rule, 2_000).allowed, true);
  const blocked = checkRateLimit("k", rule, 3_000);
  assert.equal(blocked.allowed, false);
  assert.equal(blocked.retryAfterSeconds, 57);
  assert.equal(checkRateLimit("k", rule, 61_000).allowed, true);
});

test("repeated auth failures are rate limited without leaking details", async () => {
  resetRateLimitsForTest();
  const env = { APP_ACCESS_PASSWORD: "correct", OPENROUTER_API_KEY: "secret" };
  let last;
  for (let i = 0; i < RATE_LIMITS.authFailure.limit + 1; i++) {
    last = await worker.fetch(new Request("https://example.com/api/auth", {
      method: "POST",
      headers: { "cf-connecting-ip": "1.2.3.4", "Content-Type": "application/json" },
      body: JSON.stringify({ password: "wrong" }),
    }), env);
  }
  assert.equal(last.status, 429);
  const body = await last.json();
  assert.equal(JSON.stringify(body).includes("correct"), false);
  assert.equal(JSON.stringify(body).includes("secret"), false);
});

test("tts requests are rate limited per ip", async () => {
  resetRateLimitsForTest();
  const env = { APP_ACCESS_PASSWORD: "correct", OPENROUTER_API_KEY: "secret" };
  let last;
  for (let i = 0; i < RATE_LIMITS.tts.limit + 1; i++) {
    last = await worker.fetch(new Request("https://example.com/api/tts", {
      method: "POST",
      headers: {
        "cf-connecting-ip": "5.6.7.8",
        "Content-Type": "application/json",
        "x-app-access-password": "correct",
      },
      body: JSON.stringify({ text: "" }),
    }), env);
  }
  assert.equal(last.status, 429);
});
