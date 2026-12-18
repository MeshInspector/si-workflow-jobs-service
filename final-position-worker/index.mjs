import { setTimeout as sleep } from "node:timers/promises";

const API_KEY_HEADER = "X-Authorization";
const MAX_ZIP_BYTES = 2 * 1024 * 1024;
const OUTPUT_FILE = "output.json";
const SERVICE_ATTEMPTS = 3;
const SERVICE_RETRY_DELAY_MS = 1000;

// A retried invoke is a second cold start, and two of them do not fit the worker's timeout.
export const MODEL_CLIENT_OPTIONS = { maxAttempts: 1 };

class JobFailure extends Error {
  constructor(type, message) {
    super(message);
    this.type = type;
  }
}

export async function handler(event) {
  await run(event, await readApiKey(process.env.INTERNAL_API_KEY_PARAM), invokeModel);
}

async function readApiKey(name) {
  const { SSMClient, GetParameterCommand } = await import("@aws-sdk/client-ssm");
  const answer = await new SSMClient({}).send(new GetParameterCommand({ Name: name, WithDecryption: true }));
  return answer.Parameter.Value;
}

async function invokeModel(functionName, payload) {
  const { LambdaClient, InvokeCommand } = await import("@aws-sdk/client-lambda");
  const answer = await new LambdaClient(MODEL_CLIENT_OPTIONS).send(
    new InvokeCommand({ FunctionName: functionName, Payload: Buffer.from(JSON.stringify(payload)) })
  );
  const text = Buffer.from(answer.Payload ?? []).toString();
  if (answer.FunctionError) throw new Error(`${functionName} failed with ${answer.FunctionError}: ${text.slice(0, 500)}`);
  return JSON.parse(text);
}

export async function run(event, key, invoke) {
  try {
    const zip = await download(event.input_files[0].download_url);
    const functionName = event.models.final_position.function_name;
    let answer;
    try {
      answer = await invoke(functionName, modelRequest(event, zip));
    } catch (error) {
      console.error(`Invoking ${functionName} for job ${event.job_uid} failed: ${error.message}`);
      throw new JobFailure("ModelUnavailable", "the final position model could not be run, try again later");
    }
    if (answer?.error) {
      throw new JobFailure(answer.error.type ?? "ModelError", answer.error.message ?? JSON.stringify(answer.error));
    }
    if (!answer?.teeth) {
      throw new JobFailure("ModelAnswerError", `the model answered without teeth: ${Object.keys(answer ?? {})}`);
    }

    const { files } = await callService(event.output_presigned_urls_url, key, { filePaths: [OUTPUT_FILE] });
    await upload(files.find((slot) => slot.name === OUTPUT_FILE).uploadUrl, JSON.stringify(answer));
    await callService(event.callback_url, key, { status: "Completed" });
    console.log(`Final position of job ${event.job_uid} is in ${OUTPUT_FILE}`);
  } catch (error) {
    if (!(error instanceof JobFailure)) throw error;

    console.error(`Final position of job ${event.job_uid} failed: ${error.type}: ${error.message}`);
    await callService(event.callback_url, key, {
      status: "Failed",
      error: { type: error.type, message: error.message },
    });
  }
}

function modelRequest(event, zip) {
  const model = event.models.final_position;
  const metadata = { ...event.metadata, model_id: model.model_id };
  if (event.case_id) metadata.case_id = event.case_id;

  const request = { zip_bytes_b64: zip.toString("base64"), model_version: model.model_id, metadata };
  if (event.locked_teeth) request.locked_teeth = event.locked_teeth;
  return request;
}

async function download(url) {
  const response = await fetch(url);
  if (!response.ok) {
    const message = `the ZIP answered ${response.status}`;
    const permanent = response.status >= 400 && response.status < 500 && response.status !== 429;
    throw permanent ? new JobFailure("InputDownloadError", message) : new Error(message);
  }

  const tooLarge = (size) =>
    new JobFailure("ClientInputError", `the ZIP is at least ${size} bytes, at most ${MAX_ZIP_BYTES} are allowed`);
  const declared = Number(response.headers.get("content-length"));
  if (declared > MAX_ZIP_BYTES) {
    await response.body?.cancel();
    throw tooLarge(declared);
  }

  // Counted while read, so a body bigger than it declared is never held whole; leaving the loop cancels it.
  const chunks = [];
  let size = 0;
  for await (const chunk of response.body) {
    size += chunk.length;
    if (size > MAX_ZIP_BYTES) throw tooLarge(size);
    chunks.push(chunk);
  }
  return Buffer.concat(chunks);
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

async function upload(url, text) {
  const response = await fetch(url, { method: "PUT", body: text });
  if (!response.ok) throw new Error(`upload of ${OUTPUT_FILE} answered ${response.status}`);
}
