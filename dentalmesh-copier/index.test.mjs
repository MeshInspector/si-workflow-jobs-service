import assert from "node:assert/strict";
import fs from "node:fs/promises";
import http from "node:http";
import os from "node:os";
import path from "node:path";
import { after, before, beforeEach, test } from "node:test";
import { copy, extensionOf, removeLeftovers } from "./index.mjs";

const KEY = "test-internal-api-key";

const uploads = {};
const callbacks = [];
let callbackFailures = 0;
let base;

const server = http.createServer((request, response) => {
  const chunks = [];
  request.on("data", (chunk) => chunks.push(chunk));
  request.on("end", () => {
    const body = Buffer.concat(chunks).toString();
    const { pathname } = new URL(request.url, base);

    if (pathname === "/short/stl") {
      response.writeHead(302, { Location: "/files/stl" }).end();
    } else if (pathname === "/files/stl") {
      response.writeHead(200, { "Content-Disposition": 'attachment; filename="result.zip"' }).end("STL");
    } else if (pathname === "/files/report") {
      response.writeHead(200, { "Content-Type": "application/pdf" }).end("PDF");
    } else if (pathname === "/gone") {
      response.writeHead(404).end();
    } else if (pathname === "/busy") {
      response.writeHead(503).end();
    } else if (pathname === "/job/output") {
      assert.equal(request.headers["x-authorization"], KEY);
      const files = JSON.parse(body).filePaths.map((name) => ({ id: name, name, uploadUrl: `${base}/s3/${name}` }));
      response.writeHead(201, { "Content-Type": "application/json" }).end(JSON.stringify({ files }));
    } else if (pathname.startsWith("/s3/")) {
      assert.equal(request.headers["content-length"], String(body.length));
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

const event = (...files) => ({
  job_uid: "job",
  callback_url: `${base}/job/callback`,
  output_presigned_urls_url: `${base}/job/output`,
  files: files.map(([name, route]) => ({ name, download_url: `${base}${route}` })),
});

before(async () => {
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  base = `http://127.0.0.1:${server.address().port}`;
});
after(() => server.close());
beforeEach(() => {
  for (const name of Object.keys(uploads)) delete uploads[name];
  callbacks.length = 0;
  callbackFailures = 0;
});

test("copies every link under its name, then reports Completed", async () => {
  await copy(event(["stl", "/short/stl"], ["report", "/files/report"]), KEY);

  assert.deepEqual(uploads, { "stl.zip": "STL", "report.pdf": "PDF" });
  assert.deepEqual(callbacks, [{ status: "Completed" }]);
});

test("reports a link that is gone as Failed, and uploads nothing", async () => {
  await copy(event(["stl", "/files/stl"], ["report", "/gone"]), KEY);

  assert.deepEqual(uploads, {});
  assert.deepEqual(callbacks, [{ status: "Failed", error: { type: "ResultCopyError", message: "report answered 404" } }]);
});

test("leaves a transient failure to the service's resend, without reporting it", async () => {
  await assert.rejects(copy(event(["stl", "/busy"]), KEY), /stl answered 503/);

  assert.deepEqual(callbacks, []);
});

test("calls back again when the service is briefly unavailable", async () => {
  callbackFailures = 1;

  await copy(event(["stl", "/files/stl"]), KEY);

  assert.deepEqual(callbacks, [{ status: "Completed" }]);
});

test("removes what a timed-out run left in /tmp", async () => {
  const leftover = await fs.mkdtemp(path.join(os.tmpdir(), "dentalmesh-copier-"));
  await fs.writeFile(path.join(leftover, "stl.zip"), "partial");

  await removeLeftovers();

  await assert.rejects(fs.stat(leftover), { code: "ENOENT" });
});

test("takes the extension from the file name, the type, then the URL", () => {
  assert.equal(extensionOf("attachment; filename*=UTF-8''report%20v2.pdf", "application/zip", "https://x/a"), ".pdf");
  assert.equal(extensionOf(null, "application/zip; charset=binary", "https://x/a.rar"), ".zip");
  assert.equal(extensionOf(null, "application/octet-stream", "https://s3/bucket/result.rar?X-Amz-Signature=1"), ".rar");
  assert.equal(extensionOf(null, null, "https://url.dentalmesh.ai/WxYz1234"), "");
});
