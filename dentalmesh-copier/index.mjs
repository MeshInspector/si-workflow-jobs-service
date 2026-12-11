import fs from "node:fs";
import fsp from "node:fs/promises";
import http from "node:http";
import https from "node:https";
import os from "node:os";
import path from "node:path";
import { Readable } from "node:stream";
import { pipeline } from "node:stream/promises";
import { setTimeout as sleep } from "node:timers/promises";

const API_KEY_HEADER = "X-Authorization";
const TMP_PREFIX = "dentalmesh-copier-";
const SERVICE_ATTEMPTS = 3;
const SERVICE_RETRY_DELAY_MS = 1000;

const EXTENSION_BY_TYPE = {
  "application/zip": ".zip",
  "application/x-zip-compressed": ".zip",
  "application/pdf": ".pdf",
  "application/vnd.rar": ".rar",
  "application/x-rar-compressed": ".rar",
};

class PermanentError extends Error {}

export async function handler(event) {
  await removeLeftovers();
  await copy(event, await readApiKey(process.env.INTERNAL_API_KEY_PARAM));
}

export async function removeLeftovers() {
  for (const name of await fsp.readdir(os.tmpdir())) {
    if (name.startsWith(TMP_PREFIX)) {
      await fsp.rm(path.join(os.tmpdir(), name), { recursive: true, force: true });
    }
  }
}

async function readApiKey(name) {
  const { SSMClient, GetParameterCommand } = await import("@aws-sdk/client-ssm");
  const answer = await new SSMClient({}).send(new GetParameterCommand({ Name: name, WithDecryption: true }));
  return answer.Parameter.Value;
}

export async function copy(event, key) {
  const dir = await fsp.mkdtemp(path.join(os.tmpdir(), TMP_PREFIX));
  try {
    const downloaded = [];
    for (const file of event.files) {
      downloaded.push(await download(file, dir));
    }

    const { files: slots } = await callService(event.output_presigned_urls_url, key, {
      filePaths: downloaded.map((it) => it.name),
    });
    for (const file of downloaded) {
      await upload(slots.find((slot) => slot.name === file.name).uploadUrl, file.path);
    }

    await callService(event.callback_url, key, { status: "Completed" });
    console.log(`Copied ${downloaded.map((it) => it.name).join(", ")} for job ${event.job_uid}`);
  } catch (error) {
    if (!(error instanceof PermanentError)) throw error;

    console.error(`Cannot copy the result of job ${event.job_uid}: ${error.message}`);
    await callService(event.callback_url, key, {
      status: "Failed",
      error: { type: "ResultCopyError", message: error.message },
    });
  } finally {
    await fsp.rm(dir, { recursive: true, force: true });
  }
}

async function download(file, dir) {
  const response = await fetch(file.download_url);
  if (!response.ok) {
    const message = `${file.name} answered ${response.status}`;
    const permanent = response.status >= 400 && response.status < 500 && response.status !== 429;
    throw permanent ? new PermanentError(message) : new Error(message);
  }

  const name =
    file.name +
    extensionOf(response.headers.get("content-disposition"), response.headers.get("content-type"), response.url);
  const target = path.join(dir, name);
  await pipeline(Readable.fromWeb(response.body), fs.createWriteStream(target));
  return { name, path: target };
}

export function extensionOf(contentDisposition, contentType, url) {
  const fileName = /filename\*?=(?:UTF-8'')?"?([^";]+)"?/i.exec(contentDisposition ?? "")?.[1];
  const mediaType = contentType?.split(";")[0].trim().toLowerCase();

  return (
    (fileName && path.extname(decodeURIComponent(fileName))) ||
    EXTENSION_BY_TYPE[mediaType] ||
    path.extname(new URL(url).pathname)
  );
}

async function callService(url, key, body) {
  for (let attempt = 1; ; attempt++) {
    let response;
    try {
      response = await fetch(url, {
        method: "POST",
        headers: { "Content-Type": "application/json", [API_KEY_HEADER]: key },
        body: JSON.stringify(body),
      });
    } catch (error) {
      if (attempt === SERVICE_ATTEMPTS) throw error;
    }

    if (response?.ok) return response.status === 204 ? null : response.json();
    if (response && (response.status < 500 || attempt === SERVICE_ATTEMPTS)) {
      throw new Error(`${new URL(url).pathname} answered ${response.status}: ${await response.text()}`);
    }
    await sleep(SERVICE_RETRY_DELAY_MS * attempt);
  }
}

// Not fetch: a presigned PUT needs Content-Length, and fetch sends a stream chunked.
async function upload(url, file) {
  const { size } = await fsp.stat(file);
  const target = new URL(url);
  const lib = target.protocol === "https:" ? https : http;

  await new Promise((resolve, reject) => {
    const request = lib.request(target, { method: "PUT", headers: { "Content-Length": size } }, (response) => {
      response.resume();
      response.on("end", () =>
        response.statusCode < 300
          ? resolve()
          : reject(new Error(`upload of ${path.basename(file)} answered ${response.statusCode}`))
      );
    });
    request.on("error", reject);
    fs.createReadStream(file).on("error", reject).pipe(request);
  });
}
