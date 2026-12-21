import { execFileSync } from "node:child_process";
import crypto from "node:crypto";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";

export class SmokeFailure extends Error {}

export function newRunId() {
  return crypto.randomBytes(3).toString("hex");
}

function serializeBody(body) {
  if (body === undefined || body === null) return undefined;
  return typeof body === "string" ? body : JSON.stringify(body);
}

function parseMaybeJson(text) {
  if (text === undefined || text === null || text === "") return null;
  try {
    return JSON.parse(text);
  } catch {
    return text;
  }
}

function syncSleep(ms) {
  Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, ms);
}

/**
 * Multi-user smoke harness for the MediaClub API.
 *
 * Local target: sends HTTP requests to `:backend:run` with `X-Dev-User-Id`.
 * Lambda target: invokes the deployed `mediaclub-api` Lambda with crafted API
 * Gateway HTTP API v2 events carrying fake Cognito `sub` claims (never a real
 * user's credentials). Cleanup removes every row created for the run's unique
 * `smoke-<runId>-*` users and clubs.
 */
export class SmokeHarness {
  constructor(options) {
    this.target = options.target;
    this.runId = options.runId;
    this.baseUrl = options.baseUrl;
    this.functionName = options.functionName;
    this.region = options.region;
    this.tableName = options.tableName;
    this.dynamoEndpoint = options.dynamoEndpoint;
    this.keep = Boolean(options.keep);
    this.verbose = Boolean(options.verbose);

    this.users = new Map();
    this.usedSubs = new Set();
    this.clubs = new Set();
    this.invites = new Set();
    this.deviceTokens = new Set();
    this.mediaToDelete = new Set();
    this.tempDir = fs.mkdtempSync(path.join(os.tmpdir(), "mediaclub-smoke-"));
    this.responseFile = path.join(this.tempDir, "lambda-response.json");
  }

  user(alias = "alex") {
    if (!/^[a-z0-9][a-z0-9_-]*$/.test(alias)) {
      throw new SmokeFailure(`Invalid smoke user alias '${alias}' (use lowercase letters, digits, _ or -).`);
    }
    if (!this.users.has(alias)) {
      this.users.set(alias, `smoke-${this.runId}-${alias}`);
    }
    const sub = this.users.get(alias);
    this.usedSubs.add(sub);
    return sub;
  }

  pass(message) {
    console.log(`  ✓ ${message}`);
  }

  check(condition, message) {
    if (!condition) throw new SmokeFailure(message);
    this.pass(message);
  }

  equal(actual, expected, message) {
    if (JSON.stringify(actual) !== JSON.stringify(expected)) {
      throw new SmokeFailure(
        `${message}: expected ${JSON.stringify(expected)}, got ${JSON.stringify(actual)}`,
      );
    }
    this.pass(message);
  }

  expectStatus(response, expected, label) {
    const allowed = Array.isArray(expected) ? expected : [expected];
    if (!allowed.includes(response.status)) {
      const body = typeof response.body === "string" ? response.body : JSON.stringify(response.body);
      throw new SmokeFailure(
        `${label}: expected HTTP ${allowed.join("/")}, got ${response.status}: ${body}`,
      );
    }
    return response;
  }

  async request(method, pathWithQuery, { as = "alex", body, anonymous = false } = {}) {
    const [pathPart, query = ""] = pathWithQuery.split("?", 2);
    const bodyText = serializeBody(body);
    let response;
    if (this.target === "local") {
      response = await this.localRequest(method, pathPart, query, bodyText, as, anonymous);
    } else if (this.target === "lambda") {
      response = this.lambdaRequest(method, pathPart, query, bodyText, as, anonymous);
    } else {
      throw new SmokeFailure(`Unknown smoke target '${this.target}' (expected 'local' or 'lambda').`);
    }
    if (this.verbose) {
      const who = anonymous ? "anonymous" : this.user(as);
      const bodyPreview = response.raw ? ` ${response.raw.slice(0, 500)}` : "";
      console.log(`    ${method} ${pathWithQuery} [${who}] -> ${response.status}${bodyPreview}`);
    }
    return response;
  }

  async localRequest(method, pathPart, query, bodyText, as, anonymous) {
    const headers = {};
    if (bodyText !== undefined) headers["Content-Type"] = "application/json; charset=utf-8";
    if (!anonymous) headers["X-Dev-User-Id"] = this.user(as);
    const url = `${this.baseUrl.replace(/\/$/, "")}${pathPart}${query ? `?${query}` : ""}`;
    let response;
    try {
      response = await fetch(url, {
        method,
        headers,
        body: bodyText,
        signal: AbortSignal.timeout(30_000),
      });
    } catch (error) {
      throw new SmokeFailure(`Could not reach local backend at ${url}: ${error.message}`);
    }
    const raw = await response.text();
    return { status: response.status, raw, body: parseMaybeJson(raw) };
  }

  lambdaRequest(method, pathPart, query, bodyText, as, anonymous) {
    const sub = anonymous ? null : this.user(as);
    const headers = bodyText !== undefined ? { "content-type": "application/json" } : {};
    const event = {
      version: "2.0",
      routeKey: "$default",
      rawPath: pathPart,
      rawQueryString: query,
      headers,
      requestContext: {
        http: {
          method,
          path: pathPart,
          protocol: "HTTP/1.1",
          sourceIp: "127.0.0.1",
          userAgent: "mediaclub-smoke",
        },
        ...(sub
          ? {
              authorizer: {
                jwt: {
                  claims: { sub },
                  scopes: [],
                },
              },
            }
          : {}),
        stage: "$default",
        requestId: `smoke-${this.runId}`,
        timeEpoch: Date.now(),
      },
      body: bodyText,
      isBase64Encoded: false,
    };
    if (fs.existsSync(this.responseFile)) fs.rmSync(this.responseFile, { force: true });
    const stdout = this.runAws([
      "lambda",
      "invoke",
      "--function-name",
      this.functionName,
      "--region",
      this.region,
      "--cli-binary-format",
      "raw-in-base64-out",
      "--payload",
      JSON.stringify(event),
      this.responseFile,
      "--output",
      "json",
    ]);
    let metadata = null;
    try {
      metadata = JSON.parse(stdout);
    } catch {
      // AWS CLI may print no JSON metadata on some versions; the response file is authoritative.
    }
    if (metadata && (metadata.FunctionError || (metadata.StatusCode ?? 200) >= 300)) {
      const rawResponse = fs.existsSync(this.responseFile)
        ? fs.readFileSync(this.responseFile, "utf8")
        : "";
      throw new SmokeFailure(
        `Lambda invocation failed (${metadata.FunctionError ?? `status ${metadata.StatusCode}`}): ${rawResponse}`,
      );
    }
    if (!fs.existsSync(this.responseFile)) {
      throw new SmokeFailure("aws lambda invoke did not write a response file.");
    }
    const lambdaResponse = JSON.parse(fs.readFileSync(this.responseFile, "utf8"));
    let raw = lambdaResponse.body ?? "";
    if (lambdaResponse.isBase64Encoded) {
      raw = Buffer.from(raw, "base64").toString("utf8");
    }
    return {
      status: lambdaResponse.statusCode ?? lambdaResponse.status,
      raw,
      body: parseMaybeJson(raw),
    };
  }

  trackClub(clubId) {
    if (!clubId) throw new SmokeFailure("Cannot track a blank club id.");
    this.clubs.add(clubId);
  }

  trackInvite(code) {
    if (!code) throw new SmokeFailure("Cannot track a blank invite code.");
    this.invites.add(code);
  }

  trackDeviceToken(token) {
    if (!token) throw new SmokeFailure("Cannot track a blank device token.");
    this.deviceTokens.add(token);
  }

  /**
   * Schedule deletion of a shared `MEDIA#<mediaId>` row only if it does not
   * already exist. Call this before adding a book/movie/show for the first time.
   */
  trackMediaIfNew(mediaId) {
    if (!mediaId) throw new SmokeFailure("Cannot track a blank media id.");
    if (this.mediaToDelete.has(mediaId)) return;
    const existing = this.ddbGet(`MEDIA#${mediaId}`, "META");
    if (!existing) this.mediaToDelete.add(mediaId);
  }

  async createClub({
    as = "alex",
    name = `smoke-${this.runId} club`,
    privacy = "PRIVATE",
    memberName = `Smoke ${as}`,
  } = {}) {
    const response = await this.request("POST", "/clubs", {
      as,
      body: { name, privacy, memberName },
    });
    this.expectStatus(response, 201, "create smoke club");
    this.trackClub(response.body.id);
    return response.body;
  }

  async createInvite(
    clubId,
    { as = "alex", memberName = `Smoke ${as}`, kind = "INVITE" } = {},
  ) {
    const response = await this.request("POST", `/clubs/${clubId}/invites`, {
      as,
      body: { kind, memberName },
    });
    this.expectStatus(response, 201, "create smoke invite");
    this.trackInvite(response.body.code);
    return response.body;
  }

  async registerDeviceToken({ as = "alex", token = `smoke-${this.runId}-device` } = {}) {
    const response = await this.request("POST", "/notifications/device-tokens", {
      as,
      body: { token, platform: "ANDROID" },
    });
    this.trackDeviceToken(token);
    return response;
  }

  summary() {
    return {
      runId: this.runId,
      target: this.target,
      users: Object.fromEntries(this.users),
      clubs: [...this.clubs],
      invites: [...this.invites],
      deviceTokens: [...this.deviceTokens],
      media: [...this.mediaToDelete],
    };
  }

  cleanup() {
    if (this.keep) {
      console.log("Skipping cleanup (--keep).");
      this.dispose();
      return 0;
    }
    try {
      const keys = new Map();
      const addKey = (pk, sk) => {
        if (!pk || !sk) return;
        keys.set(`${pk}|${sk}`, { pk, sk });
      };
      const addQuery = (pk, include = () => true) => {
        for (const item of this.ddbQueryAll(pk)) {
          if (!include(item)) continue;
          addKey(item.PK?.S, item.SK?.S);
        }
      };

      for (const clubId of this.clubs) {
        addQuery(`CLUB#${clubId}`);
        addKey("CLUB_INDEX", `CLUB#${clubId}`);
      }
      for (const sub of this.usedSubs) addQuery(`USER#${sub}`);
      for (const code of this.invites) addQuery(`INVITE#${code}`);
      for (const token of this.deviceTokens) addQuery(`DEVICE#${token}`);
      for (const mediaId of this.mediaToDelete) addKey(`MEDIA#${mediaId}`, "META");

      const isSmokeUser = (item) => this.usedSubs.has(item.userId?.S);
      addQuery("OUTBOX", isSmokeUser);
      addQuery("PUSH_FAILURE", isSmokeUser);
      addQuery("NOTIFICATION_FANOUT", (item) => {
        const ids = (item.recipientIds?.L ?? []).map((entry) => entry.S);
        return ids.some((id) => id && this.usedSubs.has(id));
      });

      this.batchDelete([...keys.values()]);
      return keys.size;
    } finally {
      this.dispose();
    }
  }

  dispose() {
    if (this.tempDir) {
      fs.rmSync(this.tempDir, { recursive: true, force: true });
      this.tempDir = null;
    }
  }

  batchDelete(keys) {
    if (keys.length === 0) return;
    for (let start = 0; start < keys.length; start += 25) {
      let pending = keys.slice(start, start + 25).map((key) => ({
        DeleteRequest: {
          Key: { PK: { S: key.pk }, SK: { S: key.sk } },
        },
      }));
      for (let attempt = 1; attempt <= 5; attempt += 1) {
        const requestItems = { [this.tableName]: pending };
        const stdout = this.runDdb([
          "batch-write-item",
          "--request-items",
          JSON.stringify(requestItems),
        ]);
        const output = JSON.parse(stdout || "{}");
        const unprocessed = output.UnprocessedItems?.[this.tableName] ?? [];
        if (unprocessed.length === 0) break;
        if (attempt === 5) {
          throw new SmokeFailure(
            `Could not clean up ${unprocessed.length} DynamoDB smoke row(s); retry cleanup manually for run ${this.runId}.`,
          );
        }
        pending = unprocessed;
        syncSleep(200 * attempt);
      }
    }
  }

  ddbQueryAll(pk) {
    const items = [];
    let exclusiveStartKey = null;
    do {
      const args = [
        "query",
        "--table-name",
        this.tableName,
        "--key-condition-expression",
        "PK = :pk",
        "--expression-attribute-values",
        JSON.stringify({ ":pk": { S: pk } }),
        "--consistent-read",
      ];
      if (exclusiveStartKey) {
        args.push("--exclusive-start-key", JSON.stringify(exclusiveStartKey));
      }
      const output = JSON.parse(this.runDdb(args) || "{}");
      items.push(...(output.Items ?? []));
      exclusiveStartKey = output.LastEvaluatedKey ?? null;
    } while (exclusiveStartKey);
    return items;
  }

  ddbGet(pk, sk) {
    const output = JSON.parse(
      this.runDdb([
        "get-item",
        "--table-name",
        this.tableName,
        "--key",
        JSON.stringify({ PK: { S: pk }, SK: { S: sk } }),
        "--consistent-read",
      ]) || "{}",
    );
    return output.Item ?? null;
  }

  ddbEnv() {
    if (this.target !== "local") return {};
    return {
      AWS_ACCESS_KEY_ID: "local",
      AWS_SECRET_ACCESS_KEY: "local",
      AWS_DEFAULT_REGION: this.region,
      AWS_REGION: this.region,
    };
  }

  runDdb(args) {
    const full = ["dynamodb", ...args, "--region", this.region];
    if (this.target === "local") {
      full.push("--endpoint-url", this.dynamoEndpoint);
    }
    full.push("--output", "json");
    return this.runAws(full, { env: this.ddbEnv() });
  }

  runAws(args, { env = {} } = {}) {
    try {
      return execFileSync("aws", args, {
        encoding: "utf8",
        stdio: ["ignore", "pipe", "pipe"],
        env: { ...process.env, ...env },
        maxBuffer: 20 * 1024 * 1024,
      });
    } catch (error) {
      const stderr = error.stderr ? String(error.stderr).trim() : "";
      const stdout = error.stdout ? String(error.stdout).trim() : "";
      const detail = stderr || stdout || error.message;
      throw new SmokeFailure(`aws ${args.slice(0, 3).join(" ")} failed: ${detail}`);
    }
  }
}
