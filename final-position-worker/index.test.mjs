import assert from "node:assert/strict";
import http from "node:http";
import { after, before, beforeEach, test } from "node:test";
import { MODEL_CLIENT_OPTIONS, run } from "./index.mjs";

const KEY = "test-internal-api-key";
const MODEL = "ml-tooth-positioning-test-pnnext_v15_v2_aws-lambda";
const ZIP = Buffer.from("PK zip bytes");
const ANSWER = { model_id: "pnnext_v15_v2_aws", adapter: "pnnext_v15_v2_aws", output_rotation_mode: "matrix", teeth: { "08": {} } };

let uploads;
let callbacks;
let callbackFailures;
let base;
const openResponses = [];

const server = http.createServer((request, response) => {
  const chunks = [];
  request.on("data", (chunk) => chunks.push(chunk));
  request.on("end", () => {
    const body = Buffer.concat(chunks).toString();
    const { pathname } = new URL(request.url, base);

    if (pathname === "/zip") {
      response.writeHead(200).end(ZIP);
    } else if (pathname === "/big") {
      response.writeHead(200).end(Buffer.alloc(2 * 1024 * 1024 + 1));
    } else if (pathname === "/chunked") {
      response.writeHead(200);
      for (let i = 0; i < 3; i++) response.write(Buffer.alloc(1024 * 1024));
      response.end();
    } else if (pathname === "/huge") {
      // Promises a gigabyte and sends a few bytes, so only a worker that reads the header finishes.
      response.writeHead(200, { "Content-Length": String(1024 ** 3) });
      response.write("PK");
      openResponses.push(response);
    } else if (pathname === "/gone") {
      response.writeHead(404).end();
    } else if (pathname === "/busy") {
      response.writeHead(503).end();
    } else if (pathname === "/job/output") {
      assert.equal(request.headers["x-authorization"], KEY);
      const files = JSON.parse(body).filePaths.map((name) => ({ id: name, name, uploadUrl: `${base}/s3/${name}` }));
      response.writeHead(201, { "Content-Type": "application/json" }).end(JSON.stringify({ files }));
    } else if (pathname.startsWith("/s3/")) {
      assert.equal(request.headers["content-length"], String(Buffer.byteLength(body)));
      uploads[pathname.slice("/s3/".length)] = body;
      response.writeHead(200).end();
    } else if (pathname === "/job/callback" && callbackFailures > 0) {
      callbackFailures--;
      response.writeHead(503).end();
    } else if (pathname === "/job/callback") {
      assert.equal(request.headers["x-authorization"], KEY);
      callbacks.push(JSON.parse(body));
      response.writeHead(204).end();
    } else {
      response.writeHead(500).end();
    }
  });
});

const event = (route = "/zip", extra = {}) => ({
  job_uid: "job",
  case_id: "FP-CASE",
  job_type: "final_position",
  callback_url: `${base}/job/callback`,
  output_presigned_urls_url: `${base}/job/output`,
  input_files: [{ download_url: `${base}${route}` }],
  models: { final_position: { model_id: "pnnext_v15_v2_aws", function_name: MODEL } },
  ...extra,
});

function modelAnswering(answer) {
  const calls = [];
  const invoke = async (functionName, payload) => {
    calls.push({ functionName, payload });
    return answer;
  };
  return { calls, invoke };
}

before(async () => {
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  base = `http://127.0.0.1:${server.address().port}`;
});

after(() => {
  openResponses.forEach((response) => response.destroy());
  server.close();
});

beforeEach(() => {
  uploads = {};
  callbacks = [];
  callbackFailures = 0;
});

test("writes the model's answer as output.json and reports Completed", async () => {
  const model = modelAnswering(ANSWER);

  await run(event(), KEY, model.invoke);

  assert.deepEqual(JSON.parse(uploads["output.json"]), ANSWER);
  assert.deepEqual(callbacks, [{ status: "Completed" }]);
  assert.equal(model.calls.length, 1);
  assert.equal(model.calls[0].functionName, MODEL);
  assert.equal(model.calls[0].payload.zip_bytes_b64, ZIP.toString("base64"));
  assert.equal(model.calls[0].payload.model_version, "pnnext_v15_v2_aws");
});

test("keeps its own model_id and case_id over the caller's metadata, and passes the locked teeth", async () => {
  const model = modelAnswering(ANSWER);

  await run(event("/zip", { metadata: { k: "v", model_id: "evil", case_id: "evil" }, locked_teeth: [4, 18] }), KEY, model.invoke);

  assert.deepEqual(model.calls[0].payload.metadata, { k: "v", model_id: "pnnext_v15_v2_aws", case_id: "FP-CASE" });
  assert.deepEqual(model.calls[0].payload.locked_teeth, [4, 18]);
});

test("sends no locked_teeth when the job named none", async () => {
  const model = modelAnswering(ANSWER);

  await run(event(), KEY, model.invoke);

  assert.equal("locked_teeth" in model.calls[0].payload, false);
});

test("fails a ZIP over 2 MB without running the model", async () => {
  const model = modelAnswering(ANSWER);

  await run(event("/big"), KEY, model.invoke);

  assert.equal(model.calls.length, 0);
  assert.deepEqual(uploads, {});
  assert.equal(callbacks[0].status, "Failed");
  assert.equal(callbacks[0].error.type, "ClientInputError");
});

test("refuses a ZIP whose declared size is over 2 MB without reading it", { timeout: 5000 }, async () => {
  const model = modelAnswering(ANSWER);

  await run(event("/huge"), KEY, model.invoke);

  assert.equal(model.calls.length, 0);
  assert.equal(callbacks[0].status, "Failed");
  assert.equal(callbacks[0].error.type, "ClientInputError");
});

test("refuses a ZIP sent without a length once it grows over 2 MB", async () => {
  const model = modelAnswering(ANSWER);

  await run(event("/chunked"), KEY, model.invoke);

  assert.equal(model.calls.length, 0);
  assert.equal(callbacks[0].error.type, "ClientInputError");
});

test("reports the model's own error", async () => {
  await run(event(), KEY, modelAnswering({ error: { type: "ClientInputError", message: "bad zip" } }).invoke);

  assert.deepEqual(uploads, {});
  assert.deepEqual(callbacks, [{ status: "Failed", error: { type: "ClientInputError", message: "bad zip" } }]);
});

test("reports a model that could not be invoked as ModelUnavailable, naming nothing internal", async () => {
  const unavailable = async () => {
    throw new Error("User: arn:aws:sts::123456789012:assumed-role/x is not authorized");
  };

  await run(event(), KEY, unavailable);

  assert.deepEqual(uploads, {});
  assert.equal(callbacks[0].status, "Failed");
  assert.equal(callbacks[0].error.type, "ModelUnavailable");
  assert.doesNotMatch(callbacks[0].error.message, /arn:|123456789012|ml-tooth-positioning/);
});

test("invokes the model once: a retry would be a second cold start", () => {
  assert.equal(MODEL_CLIENT_OPTIONS.maxAttempts, 1);
});

test("fails an answer without teeth", async () => {
  await run(event(), KEY, modelAnswering({ model_id: "x" }).invoke);

  assert.deepEqual(uploads, {});
  assert.equal(callbacks[0].status, "Failed");
  assert.equal(callbacks[0].error.type, "ModelAnswerError");
});

test("fails an input the case no longer serves", async () => {
  await run(event("/gone"), KEY, modelAnswering(ANSWER).invoke);

  assert.equal(callbacks[0].status, "Failed");
  assert.equal(callbacks[0].error.type, "InputDownloadError");
});

test("throws on an input that is only unavailable, without a callback", async () => {
  await assert.rejects(run(event("/busy"), KEY, modelAnswering(ANSWER).invoke));

  assert.deepEqual(callbacks, []);
});

test("retries a callback the service could not take", async () => {
  callbackFailures = 1;

  await run(event(), KEY, modelAnswering(ANSWER).invoke);

  assert.deepEqual(callbacks, [{ status: "Completed" }]);
});
