import assert from "node:assert/strict";
import test from "node:test";
import worker, { classifyUpstreamStatus, parseRetryAfterSeconds, resetRateLimitsForTest } from "../src/index.js";

test("upstream statuses classify into stable error codes", () => {
  assert.equal(classifyUpstreamStatus(429).code, "RATE_LIMITED");
  assert.equal(classifyUpstreamStatus(408).code, "UPSTREAM_TIMEOUT");
  assert.equal(classifyUpstreamStatus(504).code, "UPSTREAM_TIMEOUT");
  assert.equal(classifyUpstreamStatus(404).code, "MODEL_UNAVAILABLE");
  assert.equal(classifyUpstreamStatus(422).code, "CONTENT_REJECTED");
  assert.equal(classifyUpstreamStatus(400).code, "INVALID_REQUEST");
  assert.equal(classifyUpstreamStatus(503).code, "UPSTREAM_UNAVAILABLE");
});

test("retry after parsing falls back and caps", () => {
  assert.equal(parseRetryAfterSeconds("30"), 30);
  assert.equal(parseRetryAfterSeconds(null), 60);
  assert.equal(parseRetryAfterSeconds("99999"), 3600);
});

test("auth failure returns stable code without details", async () => {
  resetRateLimitsForTest();
  const env = { APP_ACCESS_PASSWORD: "correct" };
  const response = await worker.fetch(new Request("https://example.com/api/auth", {
    method: "POST",
    headers: { "cf-connecting-ip": "5.6.7.8", "Content-Type": "application/json" },
    body: JSON.stringify({ password: "wrong" }),
  }), env);
  assert.equal(response.status, 401);
  const body = await response.json();
  assert.equal(body.code, "AUTH_FAILED");
});
