import assert from "node:assert/strict";
import http from "node:http";
import { after, before, beforeEach, test } from "node:test";
import { report } from "./index.mjs";

const KEY = "test-internal-api-key";

const callbacks = [];
let status = 204;
let base;

const server = http.createServer((request, response) => {
  const chunks = [];
  request.on("data", (chunk) => chunks.push(chunk));
  request.on("end", () => {
    assert.equal(request.headers["x-authorization"], KEY);
    callbacks.push(JSON.parse(Buffer.concat(chunks).toString()));
    response.writeHead(status).end();
  });
});

const record = (responsePayload) => ({
  requestContext: { condition: "RetriesExhausted", functionArn: "arn:worker" },
  requestPayload: { job_uid: "job", callback_url: `${base}/job/callback` },
  responsePayload,
});

before(async () => {
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  base = `http://127.0.0.1:${server.address().port}`;
});
after(() => server.close());
beforeEach(() => {
  callbacks.length = 0;
  status = 204;
});

test("reports the worker's error as Failed", async () => {
  await report(record({ errorMessage: "Task timed out after 900.00 seconds" }), KEY, base);

  assert.deepEqual(callbacks, [
    { status: "Failed", error: { type: "WorkerDied", message: "Task timed out after 900.00 seconds" } },
  ]);
});

test("falls back to the condition when the worker left no error", async () => {
  await report(record(undefined), KEY, base);

  assert.equal(callbacks[0].error.message, "RetriesExhausted");
});

test("throws when the service refuses, so Lambda retries the report", async () => {
  status = 503;

  await assert.rejects(report(record({ errorMessage: "boom" }), KEY, base), /job job answered 503/);
});

test("ignores an event that carries no callback", async () => {
  await report({ requestContext: { functionArn: "arn:worker" }, requestPayload: { rawPath: "/health" } }, KEY, base);

  assert.deepEqual(callbacks, []);
});

test("keeps the key from a callback outside the service", async () => {
  await report(record({ errorMessage: "boom" }), KEY, "https://api.example.com/v1");

  assert.deepEqual(callbacks, []);
});
