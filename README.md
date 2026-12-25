# workflow-jobs-service

One API in front of every asynchronous SI ML job — segmentation, articulation, CBCT
segmentation and final position — plus the registry of models those jobs pick from. All job types share a
lifecycle: one DynamoDB record, files in one CMS case, one set of status transitions. A new type is a
`JobType` value and a handler, not a new service.

|                                                            |         |
|------------------------------------------------------------|---------|
| `GET /status`, `GET /v1/segmentation/models`               | done    |
| segmentation: create / start / poll / callback             | done    |
| articulation: create / start / poll / callback             | done    |
| `GET /v1/articulation/models` and its direct invocation    | done    |
| `POST /v1/segmentation/models/{modelId}` direct invocation | done    |
| CBCT segmentation via DentalMesh: create / start / poll    | done    |
| CBCT result copier Lambda                                  | done    |
| idempotency, DynamoDB storage, UUIDv7 ids                  | done    |
| `GET /v1/<type>?caseCode=&status=`: the jobs of a case     | done    |
| `GET /v1/workflow-jobs`: jobs of every type, for the portal | done    |
| timeout of stuck jobs                                      | done    |
| final position: create / start / poll / callback, worker   | done    |
| `GET /v1/final-position/models` and its direct invocation  | done    |
| tooth positioning, cancellation                            | not yet |

## The flow

```
POST /v1/segmentation                -> 201 { id, files[{id, name, uploadUrl}] }
     { caseCode, files:[{path | name, referenceId?, role?, occlusalDirection?}], referenceId? }

     client PUTs each file it named to its uploadUrl


POST /v1/segmentation/{id}/start     -> 200, no body
     { occlusalModelId?, cylindricalModelId?, metadata? }   — body optional

     geom Lambda runs, asks for output URLs, uploads, calls back

GET  /v1/segmentation/{id}           -> 200 { id, status, referenceId, error,
                                              createdAt, startedAt, finishedAt, input[], output[] }

GET  /v1/segmentation?caseCode=&status=  -> 200 [ { id, status, ... } ]   — status optional
```

- `status`: `Created`, `Started`, `Completed`, `Failed`.
- **A job lives in a case.** Nothing is stored in this service's bucket: inputs are read from the case and
  the result is written to it, under `<jobType.caseResultFolder>/<job id>/` — `segmentation/result`,
  `articulation/result`, `cbct/segmentation-result`. Create checks the inputs with the caller's own token
  (400 if the case or a file cannot be read) and needs both `cms_cases_read` and `cms_cases_write` (else
  403); every later CMS call carries a 5-minute token of the job's own user with those, plus
  `view_all_account_cases` and the job type's own permission if the user had them at create, and passes
  `ignoreLock=true`, so a case open in a desktop app does not block the job. Whether the user may reach
  the case is CMS's business on every call. A root admin needs neither case permission: their job belongs
  to the case's own account, is charged to it, and its token carries all four permissions; a root admin
  starts and reads any account's jobs.
- **An input is either in the case already or uploaded through the job.** `path` names a file already in
  the case; `name` asks for an upload slot instead, and create answers with a 15-minute CMS upload URL into
  `<route>/<job id>/input/<name>`, so everything a job touches sits in its own folder: `input/`,
  `request.json`, `result/`. Start marks those uploads complete in CMS before the worker is sent; CMS takes
  that at face value, so a file never PUT fails at the worker, not at start.
- A worker gets 15-minute CMS download URLs for its inputs, so it must fetch them soon after start: an
  invocation that waits longer in the Lambda queue fails to download.
- `input` lists what the job was created with; `output` fills in only at `Completed`. Each entry is named
  by its path in the case, with no type field — tell entries apart by `name`. Only a `Completed` job's
  files carry a `downloadUrl` (15 minutes, signed with the reader's token, null for a file the reader can
  no longer read): a running job is polled often, and each signing is a CMS call.
- A `Completed` callback first marks the uploads complete in CMS, since the case shows a file only after
  that. The job then waits in `poller-index` (`pollerName = charge`) until the poller records the job
  type's CMS metered action on its case — `AI_SEGMENTATION`, `AI_ARTICULATION`, `AI_CBCT_SEGMENTATION`, `AI_FINAL_POSITION` —
  which charges it through billing-service. A billing outage, or a case locked by another user (423,
  metered actions take no `ignoreLock`), is retried on the next poll; CMS answers 502 when billing refuses
  the charge, no credits included, which is logged and not retried. A `Failed` job is not charged. The
  charge carries `<meteredAction>:<job id>` as its idempotency key, so a retry after a dropped connection or a
  lost save is answered with the first charge instead of a second one. A client must not record the metered
  action itself any more.
- **One segmentation job segments one scan, or both jaws.** Without `role` the job is one scan and
  answers with `output.ply`, `output.bin`, `output.json`. With `role` (`upper` / `lower`) on every file,
  each file is a jaw: the worker segments them in parallel, each with `jawType` set to its role and
  `occlusal` to its own `occlusalDirection` when it has one, and each answers with `<role>.ply`,
  `<role>.bin`, `<role>.json`. Roles on some files only, a jaw twice, or `occlusalDirection` without a
  role is 400. The job fails when either jaw does, and its `error` names the jaw. It is still one job,
  so it is charged once.
- A job id belongs to its own routes: reading or starting an articulation job under `/v1/segmentation`
  (or the other way round) is a 404, not a job run through the wrong pipeline.
- **A case's jobs** of one type come from `GET /v1/<type>?caseCode=`, newest first, optionally only one
  `status` (an unknown one is 400). Entries carry no files — read one job for them. It lists the caller's
  own account's jobs on that case, so another account's case answers an empty list; a root admin gets the
  case's own account. A query on `account-case-index`, which holds a job only from its first save after
  the index was added.
- **Jobs of every type** come from `GET /v1/workflow-jobs?caseCode=&userId=&accountId=&limit=&cursor=`,
  newest first, `limit` jobs a page (50 by default, at most 200), with `nextCursor` to pass back as `cursor`.
  Each entry adds `type` (the route) and `userId`, and carries no files. Any user may call it:
  a user sees their own jobs; `account_admin` or `view_all_account_cases` sees the whole account and may name
  a `userId`; a root admin may name an `accountId`, else gets the named case's own account, or their own.
  Naming more than one may see is 403. These rules live in `AccessControlService`.
- **The case history shows a job's start and failure**: `POST /v1/cases/{code}/workflow-job-events` in CMS with
  the job's own token, so the entry names the job's user (`AI segmentation job was started by …`, `… failed:
  <error>`). Completion needs no entry of its own: the charge already writes `AI segmentation v2 was performed`.
  Best effort, like `request.json`: a CMS failure is logged and the job goes on.
- **A stuck job is failed by the poller.** Every job not watched otherwise sits in `poller-index` under
  `pollerName = timeout` from create on: a `Created` job not started within `jobs.created-timeout` (24 h) is
  `Failed` with `The job was not started within 24 hours`, a `Started` geom job with no callback after
  `jobs.started-timeout` (1 h) with `The worker did not report a result`. Jobs created before this have no
  `pollerName` and are not timed out.
- `error` is set only when `status` is `Failed`. Timestamps are ISO-8601; `startedAt` is null before
  start, `finishedAt` before a terminal status.
- Field names, status strings and camelCase follow the `cps` job API. Paths differ because `/v1/jobs*`
  on the shared ALB belongs to `cps`.
- Start is a command: it takes the model ids and, optionally, `metadata`, and answers with nothing. A
  `cps`-shaped start body still gets 200 — undeclared fields are ignored.
- `metadata` — a JSON object for the worker, handed over as it arrived. It carries the case parameters
  of the worker's own task.json (`method`, `postprocess`, whatever a newer worker learns to read), whose
  meaning this service has no type for — the same footing as the body of a direct model invocation. It
  does not repeat what the API types: files, roles, directions and model ids stay where they are. The
  worker lays it over its defaults field by field. The one check here is size, and it is on the whole
  event the worker is invoked with — URLs, models, `metadata` together have to fit an asynchronous
  Lambda invocation (256 KB), else 400 before the job changes state. Not stored — a start invokes the
  worker synchronously, so there is nothing to keep it for.
- `referenceId` — one on the job, one per input file. Stored, echoed back, never interpreted. The
  per-file one is how a result maps back to its record, since outputs carry no link to inputs.
- Model ids default to whatever is `default` for that type. An override is looked up in the registry
  that type belongs to, and used as given without checking its type within it; an id that registry
  does not declare is 400. The job records in `meta` the ids it actually ran with.
- Outputs are not linked to inputs: a scan yields `.ply`, `.bin` and `output.json` belonging to the job
  as a whole. (`cps` has `inputFileId` and fills it with "the first input file",
  which only holds while one input yields one output.)
- File paths must be unique within a job. Same for output paths.

### Articulation

The same four calls, one path along: `/v1/articulation` instead of `/v1/segmentation`. The job type is
never a field of a request — the route already says which job this is.

```
POST /v1/articulation                -> 201 { id, files[{id, name, uploadUrl}] }
     { caseCode, files:[{path | name, role, occlusalDirection?}, {path | name, role, occlusalDirection?}], referenceId? }

POST /v1/articulation/{id}/start     -> 200, no body
     { articulationModelId?, occlusalModelId?, metadata? }   — body optional

GET  /v1/articulation/{id}           -> 200, the same job shape segmentation answers with
```

- **Exactly two scans, one per jaw.** `role` is `upper` or `lower`, and anything else — one file, three
  files, two uppers — is 400. Which file is which is never inferred from the order or the name: it is
  what tooth numbering follows, and getting it wrong is a wrong answer rather than an error.
- `occlusalDirection` — optional `[x, y, z]` per scan, in that scan's own coordinates, pointing at the
  opposing jaw. It sits on the file rather than on the job because it describes one scan; the worker's
  task.json names the pair `occlusal_upper` / `occlusal_lower`, and this service maps to that. A scan
  that states none has its direction estimated from the mesh, which is the normal case.
- Output is `output.json`, and it **is** the answer: `status` plus `transform` — quaternion,
  translation and a 3x4 matrix — in the coordinates the two scans arrived in. Apply it to the points of
  the upper scan and they land on the lower one, in occlusion. It is a transform, not a mesh.
  `pair.png` is the picture the network was shown, kept for looking at afterwards; nothing reads it.
- The segmentation the job ran on the way comes with it: `upper.ply`, `upper.bin`, `lower.ply`,
  `lower.bin` — per jaw, the same files a segmentation job answers with — so one run answers both.
- **`GET /v1/articulation/models` lists both ids a start accepts**, so a client of this job type needs
  one call and no knowledge of the segmentation API. Its `type: articulation` entries come from the
  articulation registry, its `type: occlusal` ones from the segmentation registry; cylindrical models
  are left out, an articulation job has no use for one. Only the articulation entries can be *invoked*
  through `POST /v1/articulation/models/{modelId}` — listing a segmentation model is not permission to
  run it, and running one stays `allow_ai_segmentation`'s right at
  `POST /v1/segmentation/models/{modelId}`.
- `articulationModelId` is an *articulation* model. It defaults to whatever the articulation registry
  marks `default`; while it declares none, the job runs with no articulation network at all and
  `output.json` answers with the coarse alignment alone, saying so in its own `fallback` field. An id
  that is not in that registry is 400 — including a segmentation one.
- `occlusalModelId` is a *segmentation* model — the same network segmentation jobs use, asked once per
  jaw for its teeth. `GET /v1/segmentation/models` still lists it too, and `allow_ai_articulation` may
  still read that endpoint, so a client written before the articulation registry existed keeps
  working.

### CBCT segmentation

The same three client calls under `/v1/cbct-segmentation`, behind `allow_ai_cbct_segmentation`. The work
is done by [DentalMesh API v2](https://api.dentalmeshai.com/docs), not by geom, and this service drives it:

```
POST /v1/cbct-segmentation           -> 201 { id, files[{id, name, uploadUrl}], status }
     { caseCode, files:[{path | name}], referenceId? }         exactly one .zip/.rar, in the case or uploaded

POST /v1/cbct-segmentation/{id}/start -> 200, no body
     { parameters? }                  fields of the DentalMesh task, e.g. {order_type, metadata:{no_airway}}

GET  /v1/cbct-segmentation/{id}      -> the shared job shape; names are paths in the case, URLs once Completed
```

- **One job per `referenceId` in a case.** `referenceId` is the caller's own id for the job. A create whose
  case already has a job not `Failed` with the same `referenceId` and archive `path` answers
  with that job and its `status` — start it only while `Created` — so a rerun sends nothing to DentalMesh
  again and is not charged again. A `Failed` job does not count, so a rerun after a failure makes a new job.
  An archive named for upload is never matched. Two such creates at the same moment can still make two
  jobs: a double click is the client's to stop, with one `Idempotency-Key` per launch. Unlike that key,
  which replays one request's answer for a day, `referenceId` holds as long as the job does.
- **It lives in a case like every job**: the archive is read from the case, the result goes to
  `cbct/segmentation-result/<job id>/`. An archive gone from the case by start is 400 again there.
- **The poller submits, start does not.** Start checks the archive is in the case, saves the job `Started`
  and answers 200. The next poll finds no task and sends `POST /v2/task` (`guid` = the job id, `url` = a
  fresh 15-minute CMS download URL of the archive), so a first submit waits up to one
  `dentalmesh.poll-interval`. DentalMesh fetches the archive before it answers, so a submit goes through the
  `dentalmesh-submit` client with a 2-minute read timeout (a status read keeps 10 seconds), and its time is
  logged. The poll launches it and goes on to the next job, returning once its submits are done; a submit
  longer than the poll lock lets the next instance poll meanwhile. It records `meta.submittedAt` first and
  sends nothing for that job again for `dentalmesh.resubmit-after` (3 minutes), whichever instance polls
  next. A 409 is taken as "already submitted" when `GET /v2/task/{id}` finds the task, and so is a read
  timeout. A refusal can only reach the client through `GET`: a 422 fails the job with the refused fields.
  Any other failure, or a submit lost with its instance, leaves no task, and a later poll sends it again. A
  429 on a submit is only logged: the poll's next status request meets it too and ends the poll.
- **`parameters` is the rest of that task body**, opaque here the way `metadata` is for geom: laid over
  `{"order_type": "stl_access"}` (STL models only) key by key, so a client picks `order_type`, `metadata`
  (`no_combined_teeth`, `no_airway`, `no_mandible_nerve`, `lang`) or a field DentalMesh adds later without
  a deployment of this service. `guid` and `url` stay this service's — naming either is 400 — and the whole
  object is capped at 64 KB, since it is stored.
- **DentalMesh is never named to a client.** Not in `error`, not in an error response, not in the public
  Swagger: a failure reads `Segmentation could not be started, try again with a new job`,
  `Segmentation aborted` and the like, and a 422
  comes back as the refused fields and reasons alone, never DentalMesh's own answer.
- **It is paid for once `Completed`**, as every job: the poller records `AI_CBCT_SEGMENTATION` on the case.
  Whether an account may start at all is the permission's business: the Users API strips
  `allow_ai_cbct_segmentation` when the plan cannot pay.
- **What was ordered is stored** in `meta.dentalMeshRequest`: the effective body, defaults included,
  without the presigned `url`.
- **Nothing reads DentalMesh on a client's behalf.** It has no webhooks, so `JobPoller` asks it
  every `dentalmesh.poll-interval` about each job in `poller-index` — a sparse GSI on `pollerName`, which is
  `dentalmesh` from start and dropped at `Completed`/`Failed`. One instance polls per interval: a poll first takes a
  lock in the idempotency table and lets it expire instead of releasing it. DentalMesh takes at most
  10 requests per second from us, so a poll waits between requests to stay under
  `dentalmesh.max-requests-per-second` (5), stops when its lock expires, and goes
  through the jobs in a new order each time, so a backlog bigger than one poll is spread over the next
  ones. A 429 ends the poll.
- `pending`/`running`/`uploading` change nothing. `error`/`error_uploading`/`aborted` is `Failed` with
  DentalMesh's `error_description`, and so is a task DentalMesh has not known for
  `dentalmesh.not-found-grace` (10 minutes) after the first submit. Until then a 404 sends the submit
  again, as above. The first 404 marks `meta.notFoundSince` rather than failing, since a 404 from a proxy or a wrong base URL says nothing about the task. A task
  found again clears the mark. Any other status is logged
  as a warning and leaves the job `Started`: it is not failed on a guess.
- `success` invokes the **result copier** Lambda, which uploads through `output/presigned-urls` and calls
  back under `/v1/cbct-segmentation`, the same two endpoints geom uses. For CBCT the first answers with CMS
  upload URLs into the case, and a `Completed` callback first marks those uploads complete in CMS, since
  the case shows a file only after that. The event is its own, though:

  ```json
  {
    "job_uid": "...",
    "callback_url": ".../v1/cbct-segmentation/<job_uid>/callback",
    "output_presigned_urls_url": ".../v1/cbct-segmentation/<job_uid>/output/presigned-urls",
    "files": [{ "name": "stl", "download_url": "https://url.dentalmesh.ai/..." }]
  }
  ```

  One entry per link the task carries, which follows `order_type`. `name` says which result it is: `stl` (STL models, from `stl_url`), `report` (reformats report, PDF, from `ref_url`), `reformats`
  (reformats, DICOM, from `ref_images_url`).
  The copier names its output after it and picks the extension from the response. A `success` with no
  link at all is `Failed`.
- **The copier** lives in `dentalmesh-copier/` — plain Node, no dependencies, `node --test` there. It
  downloads every file to `/tmp` first, so a job completes with all of its output or none, then uploads
  and calls back with the internal API key it reads from SSM. A link that answers 4xx (not 429) is
  reported as `Failed`; any other failure is thrown and left unreported, since the Lambda runs with no
  retries of its own and the service resends it. It runs with 15 minutes, 1 GB, 10 GB of
  `/tmp`.
- **The copier is the one timeout here.** DentalMesh's link does not expire, so a copier that has not
  called back within `dentalmesh.copy-timeout` is sent again, up to `dentalmesh.copy-attempts` times, and
  the job is `Failed` after that. `meta` records `dentalMeshResults` (the links, by name),
  `copyDispatchedAt`, `copyAttempts`.

What a client reads in `error` of a `Failed` CBCT job, and what to do with it. A failed job is never
started again, so "try again" always means a new job:

| `error`                                                          | Means                                                                                            | Client                                         |
|------------------------------------------------------------------|--------------------------------------------------------------------------------------------------|------------------------------------------------|
| `parameters refused: <field>: <reason>`                          | DentalMesh refused the start parameters                                                          | fix `parameters`, new job                      |
| `Case <code> is not found or not available to the user`          | the case went away, or the job's account lost access to it, before the submit got through        | check the case and the account, new job        |
| `File on path <path> not found for case <code>`                  | the archive was removed from the case before the submit got through                              | put the archive back, new job                  |
| `Segmentation could not be started, try again with a new job`    | DentalMesh kept no task for `dentalmesh.not-found-grace` although it was sent again on every poll | new job, later; ours to look at if it repeats |
| DentalMesh's `error_description`, or `Segmentation <status>`     | DentalMesh ran the task and it failed                                                            | look at the archive, new job                   |
| `Segmentation finished without a result`                         | DentalMesh reported success with no link                                                         | new job; ours to look at                       |
| `Result copy did not finish after <n> attempts`                  | the result could not be copied into the case                                                     | new job; ours to look at                       |

### Final position

The same calls under `/v1/final-position`, behind `allow_ai_final_position`. The work is done by the
[final position worker](#final-position-worker-contract), which runs an `ml-tooth-positioning` model:

```
POST /v1/final-position              -> 201 { id, files[{id, name, uploadUrl}] }
     { caseCode, files:[{path | name}], referenceId? }         exactly one .zip, in the case or uploaded

POST /v1/final-position/{id}/start   -> 200, no body
     { modelId?, lockedTeeth?, metadata? }                     — body optional

GET  /v1/final-position/{id}         -> the shared job shape; output is output.json
GET  /v1/final-position?caseCode=&status=
```

- **The input is the ZIP the client builds**: `bases.json` and one `Crown_<tooth>.xyz` of 1024 points per
  tooth, at most 2 MB. Anything but one `.zip` is 400 at create; what is inside is checked by the model,
  and a ZIP it refuses fails the job with the model's own `ClientInputError`.
- `modelId` is a `GET /v1/final-position/models` id and defaults to the one marked `default`; any other id,
  a segmentation one included, is 400 and the job stays `Created`. The id run is recorded in
  `meta.finalPositionModelId`.
- `lockedTeeth` — tooth numbers, as in the ZIP, that must stay where they are. The model checks them.
- Output is `output.json` under `final-position/<job id>/result/`, and it **is** the answer: the model's
  reply unchanged — `model_id`, `adapter`, `output_rotation_mode` (`matrix`) and `teeth`, a MeshLib
  transform per tooth.
- **It is paid for once `Completed`**: the poller records `AI_FINAL_POSITION` on the case.
- **`GET /v1/final-position/models`** lists the `ml-tooth-positioning` registry, and
  `POST /v1/final-position/models/{modelId}` invokes one model directly, as for the other job types.

### Model preparation

Under `/v1/model-preparation`, behind `allow_model_preparation`. The work is done by `cloud-smileinspector`:
SmileInspector, run headless on the case, walks its workflow and saves the case back. There is nothing to upload,
so one call creates the job and starts it; the job is then read and listed like any other.

```
POST /v1/model-preparation   -> 201 { id, files: [], status: "Started" }
     { caseCode, referenceId?, stopAfter?, steps?, metadata? }
```

The job names no files: SmileInspector opens the case by its code, as Open Case does. A `NEW` case is made of
the jaw scans it finds in the case by their names (`upper`, `maxilla`, ... / `lower`, `mandible`, ...), so the
client uploads them to the case first. Any other case is its saved case, continued from the first step with work
left: a job that stopped after `MatchTeeth` is carried on by a later job with the steps after it.

Which workflow steps SmileInspector runs. Both fields take the steps it can run by itself: `Segmentation`,
`Articulation`, `MatchTeeth`, `RealGingiva`, `FinalPos`, `Staging`, `Attachments`.

| Body | Steps run |
|---|---|
| neither | the account's `technical.Workflow.FastForward.Enabled` list, up to `MatchTeeth` |
| `stopAfter` | the account's list, up to `stopAfter` |
| `steps` | only these, in the order above whatever order they come in, up to the last of them |
| both | only `steps`, up to `stopAfter`, which must be one of them |

- An unknown step, empty `steps`, a step named twice or a `stopAfter` outside `steps` is 400, and no job is
  created. Leaving a step out of `steps` is how a client switches it off - articulation, say.
- A job whose worker cannot be invoked is `Failed` at once ("The job could not be started") and the call answers
  5xx: with no start endpoint it could never leave `Created`. A retry creates a new job.
- What is run is recorded in `meta.stopAfter` and `meta.steps`, and goes to the worker as `stop_after` and
  `steps`; the worker sets `steps` as the `Enabled` list of the run.
- SmileInspector still runs an AI step only for a user allowed it, and a run that cannot reach its last step - a
  step it needs left out, a step without its permission - fails the job with SmileInspector's reason.
- `metadata` — case parameters for SmileInspector's task.json (`caseName`, `config`, ...), passed as they are.
- **It is paid for once `Completed`**: the poller records `MODEL_PREPARATION` on the case. The AI steps
  SmileInspector runs on the way are jobs of their own and are paid for as such.

## Geom Lambda contract

`start` invokes it asynchronously (`InvocationType=Event`):

```json
{
  "job_uid": "...",
  "job_type": "segmentation",
  "callback_url": ".../v1/segmentation/<job_uid>/callback",
  "output_presigned_urls_url": ".../v1/segmentation/<job_uid>/output/presigned-urls",
  "input_files": [{ "download_url": "https://s3/..." }, { "download_url": "https://s3/..." }],
  "models": {
    "occlusal":    { "model_id": "...", "function_name": "..." },
    "cylindrical": { "model_id": "...", "function_name": "..." }
  },
  "metadata": { "method": "cylindrical" }
}
```

`models` carries no order — the pipeline is the Lambda's business, not this service's. `metadata` is the
caller's start-body object, verbatim, for the worker to put into its task.json; the key is left out when
the caller sent none, so a worker that predates it sees the payload it always saw.

An articulation start invokes the same function with the same envelope. One payload serves both tasks;
`job_type` says which, and what differs is only that its inputs name their jaw:

```json
{
  "job_uid": "...",
  "job_type": "articulation",
  "callback_url": ".../v1/articulation/<job_uid>/callback",
  "output_presigned_urls_url": ".../v1/articulation/<job_uid>/output/presigned-urls",
  "input_files": [
    { "role": "upper", "download_url": "https://s3/...", "occlusal_direction": [0.0, 0.0, -1.0] },
    { "role": "lower", "download_url": "https://s3/..." }
  ],
  "models": {
    "occlusal":     { "model_id": "...", "function_name": "..." },
    "articulation": { "model_id": "...", "function_name": "..." }
  },
  "metadata": { "postprocess": true }
}
```

`role` is set only on files that have one — the two jaw scans are not interchangeable and nothing
downstream could tell them apart. Articulation always sets it; segmentation sets it when the caller gave
roles, and then sends `occlusal_direction` the same way.
`occlusal_direction` rides with the scan it describes; the worker's own task.json names the pair
`occlusal_upper` / `occlusal_lower`, and geom maps to that. `models.articulation` is absent while the
registry declares no default for the type, and the worker then asks no network. The two internal
endpoints are the same pair segmentation uses, under the articulation prefix.

`function_name` is the model Lambda resolved from the registry, so the geom Lambda can invoke it directly:
the route through this service is capped at 30s by API Gateway and a cold model needs longer to load than
that. It is handed over because geom is infrastructure of this pipeline rather than a client — the
registry a client reads still strips it.

It then reserves output slots with the exact paths it is about to write:

```json
{ "filePaths": ["labels/result.bin", "meta/report.json"] }
```

One CMS upload URL per path, in order, into the job's result folder in its case; it lives 15 minutes, so
upload right after asking. Asking twice returns the uid a path already has. Paths may nest but must not
start with `/` or contain `..` or `\`.

Finally it uploads and calls back:

```json
{ "status": "Failed", "error": { "type": "MeshDecodeError", "message": "scan_0_.ctm is not a mesh" } }
```

Only `Completed` and `Failed` are accepted. `error` is optional and lands in `errorMessage` as
`"type: message"`. A repeated callback is ignored, so a Lambda retry is safe.

Nothing else from the `cps` callback shape is accepted: `id` is in the path, `referenceId` is on the job,
the timestamps and echoed callback block are ignored even by `cps`, `meta` was never populated, and
`output` is registered up front.

The key travels in the header, never in the payload. The Lambda's role needs `ssm:GetParameter` and
`kms:Decrypt` via SSM on the same parameter this service validates against.

### How a model reports failure

A failed model still returns 200 — its handler catches everything and returns `{"error":{...}}`, so
Lambda's `functionError` stays null. The envelope is the only signal:

| `error.type` | Result |
|---|---|
| `ClientInputError`, `JSONDecodeError` | 400, message passed through — it is about the caller's payload |
| anything else, or a malformed envelope | 502 "Inference failed", message to the log only |

A real `functionError` — raised, timed out, out of memory — is also 502. So is an answer that is not a
JSON object.

## Final position worker contract

`final-position-worker/` — plain Node, no dependencies, `node --test` there. A final position start invokes
it asynchronously with the geom envelope:

```json
{
  "job_uid": "...",
  "case_id": "...",
  "job_type": "final_position",
  "callback_url": ".../v1/final-position/<job_uid>/callback",
  "output_presigned_urls_url": ".../v1/final-position/<job_uid>/output/presigned-urls",
  "input_files": [{ "download_url": "https://...", "path": "..." }],
  "models": { "final_position": { "model_id": "...", "function_name": "..." } },
  "locked_teeth": [4, 18],
  "metadata": { }
}
```

`locked_teeth` and `metadata` are left out when the caller sent none. The worker downloads the ZIP, invokes
`function_name` synchronously with `{ zip_bytes_b64, model_version, metadata, locked_teeth }` —
`model_version` is the model id, and `metadata` is the caller's with the worker's own `model_id` and
`case_id` over it — then reserves `output.json`, uploads the model's reply to it and calls back
`Completed`. It calls back `Failed` with:

| `error.type`              | When                                           |
|---------------------------|------------------------------------------------|
| `ClientInputError`        | the ZIP is over 2 MB, or the model refused it   |
| `InputDownloadError`      | the ZIP link answered 4xx (not 429)            |
| `ModelUnavailable`        | the model could not be invoked, or failed outright |
| `ModelAnswerError`        | the model replied without `teeth`              |
| the model's own `type`    | any other error envelope the model replied with |

The model is invoked once, with no SDK retries: a retry is a second cold start. Anything else is thrown:
the Lambda runs with no retries either, since its download link would be stale by then, and its
on-failure destination is `job-failure-reporter`, which calls back `Failed` with `WorkerDied`.

## Notable decisions

**Storage.** Job files live in their own table keyed by `jobUid` + `uid`. `uid` is a UUIDv7, so the sort
key returns them in creation order and the client's input order survives. Output rows are created only
when the worker asks for them.

**`meta`** holds what one job type records and the others have no notion of, so a new type adds no column
to the shared entity. Segmentation writes the model ids it resolved — what ran, not what the caller
named, since the caller may have named nothing. A `Map<String, String>`, so it is not queryable. Private
history; never in a response.

**Optimistic locking.** `WorkflowJob` carries a `@DynamoDbVersionAttribute`; the loser of a race gets 409
rather than overwriting the winner. The SDK does not write the new version back, so code that saves twice
must re-read in between.

**No timeout is inferred.** A job whose callback never arrives stays `Started`. The service cannot tell a
slow worker from a dead one, and answering `Failed` would make a client stop polling and resubmit while
the first run is still writing output. The read returns `createdAt`/`startedAt`/`finishedAt`; the client
applies its own deadline. A worker Lambda that dies silently - timeout, out of memory - is reported by
Lambda itself: the worker names `job-failure-reporter-<env>` as its on-failure destination, and that
function (`job-failure-reporter/`) posts `Failed` to the
`callback_url` of the event the worker was started with. CBCT jobs are the
exception: the poller knows DentalMesh finished, so a silent copier is resent, then failed.

**URL lifetimes.** Every file URL comes from CMS and lives 15 minutes: a worker fetches its inputs right
after start, and a Lambda retry within that window still works; a later one fails to download.

**`metadata` is opaque here on purpose.** The worker's task.json has a growing set of case parameters —
which pipeline to run, whether to settle the teeth after the network, the picture the network is shown —
and every one of them is the worker's to define and validate. Typing them here would put a copy of that
schema into this service and a deployment of it in front of every new knob, for fields this service never
reads. So a start carries them as one object, the way `POST /v1/{type}/models/{modelId}` carries a model's
request: the shape belongs to the other side. What stays typed is what this service acts on — files,
roles, directions, model ids — and `metadata` must not repeat those, so a parameter has one place to be
stated. It replaces the `meta.json` a client used to upload next to its scan, which this service never
saw and the worker had to recognize by content. The `Idempotency-Key` fingerprint covers the whole start
body, so a retried start with different `metadata` is refused like a different model override.

**Idempotency.** `Idempotency-Key` is optional on create and start.

- Claiming is a conditional `PutItem` in a table of its own, so two concurrent requests cannot both run.
- First answer is stored and replayed with `Idempotent-Replayed: true`.
- Same key, different request → 422. First request still running → 409 with `Retry-After`.
- Keys are scoped per **user**: a replay hands back a specific job.
- A claim is a lease (`idempotency.claim-lease-seconds`, 120) written before the work starts, so a
  process that dies mid-request leaves one behind; the next request takes over a lapsed lease rather
  than waiting it out. The stored answer that replaces it keeps `idempotency.answer-ttl-hours` (24).
- Create needs the key most: with no state to check, a retry after a network timeout makes a second job.
  Start has a state guard, but without a key its retry is a 409 indistinguishable from a real
  double-start.

**Internal endpoints take no key.** Each is idempotent on its own terms — state guard on the callback,
reuse-by-path on output URLs, no side effect on a model invocation. A claim table there would cost two
writes per call and hand workers 409 and 422 to handle.

**Model registry — one per publishing repository.** Each ML repository owns an SSM parameter
of its own: `ml-ios-segmentation` publishes `/services/ml-ios-segmentation/MODELS_REGISTRY` and
`ml-ios-articulation` publishes `/services/ml-ios-articulation/MODELS_REGISTRY` and `ml-tooth-positioning`
publishes `/services/ml-tooth-positioning/MODELS_REGISTRY` (`type: final_position`), each written by that
repository's own `terraform apply` from its `models.yaml`. `ModelRegistryFactory` builds one
`ModelRegistryService` per parameter, each cached for 5 minutes on its own, so an unreadable
articulation parameter cannot take segmentation down with it.

A model `type` (`occlusal`, `cylindrical`, `articulation`, `final_position`) belongs to exactly one registry, and that
is how `ModelResolver` knows which registry to resolve against. An occlusal id passed as
`articulationModelId` is therefore a 400 rather than a model of the wrong type handed to the worker.

A failed refresh serves the stale copy for `ml.registry.refresh-retry-seconds`; only a cold start with
nothing cached fails, with 503 rather than an empty registry. A type with no default is 503 for
segmentation, where a model has to run, and nothing at all for articulation, where the worker has an
answer without one. A registry that cannot be read is 503 either way — that is why the optional lookup
asks for "the default, or none" rather than catching the failure.

`lambda_function_name` is stripped before a registry reaches a client. A duplicated `model_id`
resolves to the first entry and logs a warning.

**Order of deployment.** An articulation `start` reads the articulation parameter even when the caller
named no model, because "no default declared" and "cannot read the registry" must not look the same.
So `ml-ios-articulation` has to be applied in an environment before this service is deployed there, or
every articulation start answers 503. Segmentation is unaffected: the two registries fail separately.
The same holds for `ml-tooth-positioning` and final position: its registry must declare `type` before
this service reads it, or every final position start and model list answers 503.

## Adding a job type

1. Add a `JobType` value — never rename existing ones, they are persisted.
2. Add a handler under `service/`, holding `create` and `start` and nothing else: `WorkflowJobService`
   already owns the record, the files, the read, the start and the callback. What a type adds is
   which models to resolve and what the worker is told. Pass its `JobType` to every shared call — that
   is what stops one type's job id being driven through another type's routes — and add the type's URL
   prefix as `JobType.route`, which is where the callback and output URLs come from.
3. Add the request DTOs in `dto/<type>/`; the response shapes in `dto/` are shared by every type. Route
   them under `/v1/<type>/...` — API Gateway routes are per prefix, so a new one needs its own, and an
   internal controller needs `@InternalApi`, which is what makes `InternalApiKeyFilter` check the key.
4. Reuse `WorkflowJobRepository`. A new access pattern needs a GSI in the table *and* in
   `DynamoDbTestContainer`.

## Authentication

Client endpoints take a Bearer JWT. The signature is checked by the API Gateway lambda authorizer; this
service only exchanges the token for permissions via the Users API. Each job type has a permission of
its own: `/v1/segmentation` needs `allow_ai_segmentation`, `/v1/articulation` needs
`allow_ai_articulation`, `/v1/final-position` needs `allow_ai_final_position`, and `root_admin` opens
any of them. The one crossing point is
`GET /v1/segmentation/models`, readable with either — an articulation job names an occlusal model of
its own. Running one is not: the invocation next to it stays behind `allow_ai_segmentation`. That
crossing is now a convenience rather than the only way in, since `GET /v1/articulation/models` lists
the occlusal models too. It crosses nothing in the other direction: a segmentation token neither reads
nor invokes `/v1/articulation/models`. `/status` and `/workflow-jobs-docs/**` are anonymous.

These endpoints are service-to-service and use a shared secret in `X-Authorization` — the callback and
the output-URL reservation, one pair per job type:

- `POST /v1/segmentation/{jobUid}/callback`
- `POST /v1/segmentation/{jobUid}/output/presigned-urls`
- `POST /v1/articulation/{jobUid}/callback`
- `POST /v1/articulation/{jobUid}/output/presigned-urls`
- `POST /v1/cbct-segmentation/{jobUid}/callback`
- `POST /v1/cbct-segmentation/{jobUid}/output/presigned-urls`
- `POST /v1/final-position/{jobUid}/callback`
- `POST /v1/final-position/{jobUid}/output/presigned-urls`

Their API Gateway routes carry no authorizer, so the key is the only gate. `InternalApiKeyFilter` checks
it for every route whose controller is `@InternalApi` — by the route the router matched, not by a path
pattern: the router takes more than one spelling of a path, and a trailing slash once reached these
handlers with no key at all. Compared in constant time against an SSM `SecureString` cached for
300s, so rotation needs no redeploy. Missing or wrong is 401, not 403. The header is deliberately not
`Authorization` — that one is the authorizer's identity source.

These routes rely on API Gateway preferring a full match over `{proxy+}`. If precedence behaves
otherwise the failure is loud: geom gets 401 from the authorizer instead of reaching the key check.

Everything under `/v1/segmentation/models` — the registry and the direct invocation next to it —
takes the JWT and `allow_ai_segmentation`, and `/v1/articulation/models` the same with
`allow_ai_articulation`, and `/v1/final-position/models` with `allow_ai_final_position`: geom and the final
position worker invoke models by function name, so no worker needs those routes.

`PermissionsResponseDto` mirrors the Users API including its billing block, though nothing branches on
it: the Users API already strips billable permissions when the plan cannot pay. Statuses are `String`,
not enums — a new value must not turn every request here into a 401.

## Running it

```bash
./gradlew clean build     # build + tests (needs Docker for LocalStack)
./gradlew run             # port 8080
./gradlew test --tests "*SegmentationModelsControllerTest*"
```

- http://localhost:8080/status
- http://localhost:8080/v1/segmentation/models
- http://localhost:8080/workflow-jobs-docs/private/ — Swagger UI

## Configuration

| Variable                          | Purpose                                                              | Default                                              |
|-----------------------------------|----------------------------------------------------------------------|------------------------------------------------------|
| `ENVIRONMENT`                     | environment marker in logs and metrics                               | `local`                                              |
| `AWS_REGION`                      |                                                                      | `us-east-1`                                          |
| `DYNAMODB_JOBS_TABLE_NAME`        | jobs table                                                           | `workflow-jobs`                                      |
| `DYNAMODB_JOB_FILES_TABLE_NAME`   | job files table                                                      | `workflow-job-files`                                 |
| `DYNAMODB_IDEMPOTENCY_TABLE_NAME` | idempotency claims                                                   | `workflow-jobs-idempotency`                          |
| `DYNAMODB_ENDPOINT`               | override for LocalStack                                              | unset                                                |
| `API_BASE_URL`                    | platform API, for the Users API client                               | `http://127.0.0.1:8000`                              |
| `CALLBACK_BASE_URL`               | base URL the geom Lambda calls back on                               | `http://127.0.0.1:8080`                              |
| `SEGMENTATION_MODELS_REGISTRY_PARAM` | SSM parameter with the segmentation registry                     | `/services/ml-ios-segmentation/MODELS_REGISTRY`    |
| `ARTICULATION_MODELS_REGISTRY_PARAM` | SSM parameter with the articulation registry                     | `/services/ml-ios-articulation/MODELS_REGISTRY`    |
| `FINAL_POSITION_MODELS_REGISTRY_PARAM` | SSM parameter with the final position registry                 | `/services/ml-tooth-positioning/MODELS_REGISTRY`   |
| `GEOM_LAMBDA_NAME`                | Lambda driving segmentation, named by the `dental-geometry-ml` stack | `dental-geometry-ml-dev`                             |
| `FINAL_POSITION_WORKER_LAMBDA_NAME` | Lambda running a final position job                              | `final-position-worker-dev`                          |
| `DENTALMESH_BASE_URL`             | DentalMesh API                                                       | `https://test-api.dentalmeshai.com`                  |
| `DENTALMESH_TOKEN_PARAM`          | SSM `SecureString` with the DentalMesh API key                       | `/services/workflow-jobs-service/DENTALMESH_TOKEN` |
| `DENTALMESH_COPIER_LAMBDA_NAME`   | Lambda copying a CBCT result into its case                           | `dentalmesh-result-copier-dev`                       |
| `INTERNAL_API_KEY_PARAM`          | SSM `SecureString` with the shared secret                            | `/services/workflow-jobs-service/INTERNAL_API_KEY` |
| `NEW_RELIC_*`                     | agent and metrics                                                    | unset                                                |

CORS origins live under `micronaut.server.cors.configurations.web` in `application.yml`.

## Stack

Kotlin 2.1.10, Java 21, Micronaut 4.10.14, KSP, Kotest 5 + MockK + Testcontainers. DynamoDB via the AWS
SDK v2 enhanced async client, S3 for artifacts. Runs behind an API Gateway HTTP API.

# License

The source code in this repository is licensed under the GNU General Public License v3.0 only (`GPL-3.0-only`). The full text is in [LICENSE](LICENSE).
