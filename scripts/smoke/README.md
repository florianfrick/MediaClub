# Scripted smoke tests

Smoke tests are scripted end-to-end checks that a deployed or running system
still works through its real entry points and real storage, using a small set of
disposable data. They are faster and more repeatable than tapping through the
app by hand, but they do not replace unit/contract/UI tests:

- **Unit/contract/UI tests** pin down rules and wire formats in isolation.
- **Smoke tests** catch wiring, credentials, permissions, infrastructure, and
  storage behavior that only fails once everything is put together.
- **Manual emulator/Cognito checks** are still the only way to verify the real
  sign-in browser flow; the scripted harness bypasses Cognito by invoking the
  deployed Lambda with crafted API Gateway events carrying fake `sub` claims.

## Safety rules

- Every run gets a unique id and uses only `smoke-<runId>-<alias>` users and
  `smoke-<runId> ...` club names. It never uses a real user's Cognito `sub`.
- The script deletes the rows it created when it finishes (clubs, users,
  invites, device tokens, notifications/outbox/fanout rows, and any shared
  media row only when `trackMediaIfNew` recorded that it did not exist before).
  Re-run with `--keep` to inspect rows afterwards.
- Do not point `--table` at a table shared with unrelated apps, and never use
  the script to bulk-rewrite or delete pre-existing rows.

## Running

Prerequisites: Node.js 18+ and AWS CLI v2 (`aws --version`) on `PATH`. Local
targets also need the local backend loop from the main `README.md` (DynamoDB
Local on `:8000`, `:backend:run` on `:8080`). Lambda targets use the caller's
normal AWS credential chain and the deployed stack's default function/table
names.

```powershell
# Local backend + DynamoDB Local
node scripts/smoke.mjs baseline --target local

# Deployed stack (invokes Lambda with crafted API Gateway events)
node scripts/smoke.mjs baseline --target lambda

# Inspect requests/responses
node scripts/smoke.mjs baseline --target lambda --verbose

# Keep rows for inspection instead of cleaning up
node scripts/smoke.mjs --run-id mytest01 --target local --keep
```

Target/output options (`--url`, `--function`, `--region`, `--table`,
`--dynamo-endpoint`, `--run-id`, `--keep`, `--verbose`) are listed by
`node scripts/smoke.mjs --help`. Defaults can also come from environment
variables (`MEDIACLUB_SMOKE_TARGET`, `MEDIACLUB_SMOKE_URL`,
`MEDIACLUB_LAMBDA_NAME`, `AWS_REGION`/`MEDIACLUB_REGION`, `TABLE_NAME`,
`DYNAMODB_ENDPOINT`).

## Testing a unique feature

Write a small scenario module that uses the same harness, then run it with
`run <module.mjs>`. The harness merges the scenario's users/clubs into the
same automatic cleanup. Use `--target lambda` once the feature is deployed, or
`--target local` for the fast inner loop.

```js
// scripts/smoke/my-feature.mjs
export default {
  name: "my new feature",
  async run(h) {
    const club = await h.createClub({ as: "alex", name: `smoke-${h.runId} feature` });
    const invite = await h.createInvite(club.id, { as: "alex" });
    h.expectStatus(
      await h.request("POST", "/clubs/join", {
        as: "maya",
        body: { code: invite.code, memberName: "Smoke maya" },
      }),
      201,
      "maya joins",
    );

    // If the feature adds shared catalogue media, call this *before* adding it
    // so cleanup deletes the MEDIA row only when this run created it.
    // h.trackMediaIfNew("hardcover:101");

    const response = await h.request("GET", `/clubs/${club.id}/library`, { as: "maya" });
    h.expectStatus(response, 200, "library after join");
    h.check(
      response.body.members.some((member) => member.id === h.user("maya")),
      "maya is a library member",
    );

    // If you call a mutation directly instead of a create helper, track the
    // created resource explicitly:
    // h.trackClub(response.body.club.id); h.trackInvite(code); h.trackDeviceToken(token);
  },
};
```

```powershell
node scripts/smoke.mjs run scripts/smoke/my-feature.mjs --target local
```

Harness helpers:

| Helper | Purpose |
| --- | --- |
| `h.request(method, pathWithQuery, { as, body, anonymous })` | Send one request as a fake `smoke-<runId>-<alias>` user (or anonymously) and parse the JSON response |
| `h.expectStatus(response, expected, label)` | Assert an HTTP status, printing the response body on failure |
| `h.check(condition, label)` / `h.equal(actual, expected, label)` | Assertions with readable smoke output |
| `h.createClub({ as, name, privacy, memberName })` | `POST /clubs` with defaults and automatic club tracking |
| `h.createInvite(clubId, { as, memberName, kind = "INVITE" })` | `POST /clubs/{id}/invites` (`REQUEST` or `INVITE`) with automatic invite tracking |
| `h.registerDeviceToken({ as, fid })` | Register an Android Firebase Installation ID (FID) and track it for cleanup |
| `h.user(alias)` | The generated fake user id for an alias (`smoke-<runId>-<alias>`) |
| `h.trackClub(id)`, `h.trackInvite(code)`, `h.trackDeviceToken(token)` | Register resources created via raw requests for cleanup |
| `h.trackMediaIfNew(mediaId)` | Call before adding a title: schedules `MEDIA#<mediaId>` cleanup only if it was absent |

Custom scenarios can be committed when they cover a durable feature journey,
or kept temporary for a one-off slice verification.
