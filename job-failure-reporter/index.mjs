const API_KEY_HEADER = "X-Authorization";

export async function handler(record) {
  await report(record, await readApiKey(process.env.INTERNAL_API_KEY_PARAM), process.env.CALLBACK_BASE_URL);
}

async function readApiKey(name) {
  const { SSMClient, GetParameterCommand } = await import("@aws-sdk/client-ssm");
  const answer = await new SSMClient({}).send(new GetParameterCommand({ Name: name, WithDecryption: true }));
  return answer.Parameter.Value;
}

export async function report(record, key, baseUrl) {
  const job = record.requestPayload;
  if (!job?.callback_url) {
    console.error(`No callback_url in the event of ${record.requestContext?.functionArn}, nothing to report`);
    return;
  }
  // The key goes only to the service: the url comes from an event anyone allowed to invoke a worker can write.
  if (new URL(job.callback_url).origin !== new URL(baseUrl).origin) {
    console.error(`callback_url of job ${job.job_uid} is not under ${baseUrl}, not reporting`);
    return;
  }

  const message = record.responsePayload?.errorMessage ?? record.requestContext?.condition ?? "worker died";
  const response = await fetch(job.callback_url, {
    method: "POST",
    redirect: "manual",
    headers: { "Content-Type": "application/json", [API_KEY_HEADER]: key },
    body: JSON.stringify({ status: "Failed", error: { type: "WorkerDied", message } }),
  });
  // Thrown so Lambda retries the report: an unreported job stays Started forever.
  if (!response.ok) throw new Error(`callback for job ${job.job_uid} answered ${response.status}`);

  console.log(`Reported job ${job.job_uid} as Failed: ${message}`);
}
