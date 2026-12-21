#!/usr/bin/env node
import path from "node:path";
import { pathToFileURL } from "node:url";
import { SmokeFailure, SmokeHarness, newRunId } from "./smoke/harness.mjs";
import baseline from "./smoke/baseline.mjs";

function usage() {
  return `Usage:
  node scripts/smoke.mjs [baseline] [options]
  node scripts/smoke.mjs run <scenario-module.mjs> [options]

Runs a scripted multi-user smoke journey against disposable smoke-<runId>-*
users and clubs, then deletes the rows created for the run.

Commands:
  baseline                 Run the built-in core club lifecycle journey (default).
  run <module.mjs>         Load a custom scenario module. The module's default
                           export is { name, run(harness) } (or a run function).

Options:
  --target local|lambda    local = :backend:run HTTP API with X-Dev-User-Id (default)
                           lambda = invoke deployed mediaclub-api Lambda via AWS CLI
  --url <url>              Local backend URL (default http://localhost:8080)
  --function <name>        Deployed Lambda function name (default mediaclub-api)
  --region <region>        AWS region for Lambda invoke/DynamoDB (default us-east-1)
  --table <name>           DynamoDB table used for cleanup (default MediaClub)
  --dynamo-endpoint <url>  DynamoDB Local endpoint for local cleanup
                           (default http://localhost:8000)
  --run-id <id>            Override the random run id (lowercase letters/digits)
  --keep                   Skip row cleanup and print the run identifiers
  --verbose                Log every request and response
  --help                   Show this help

Custom scenario modules receive a harness with:
  h.runId, h.user(alias)
  h.request(method, pathWithQuery, { as, body, anonymous }) -> { status, body, raw }
  h.expectStatus(response, expected, label), h.check(cond, label), h.equal(a, b, label)
  h.createClub(...), h.createInvite(clubId, ...), h.registerDeviceToken(...)
  h.trackClub(id), h.trackInvite(code), h.trackDeviceToken(token),
  h.trackMediaIfNew(mediaId)

See scripts/smoke/README.md for examples.`;
}

function parseArgs(argv) {
  const positional = [];
  const options = {};
  for (let index = 0; index < argv.length; index += 1) {
    const arg = argv[index];
    if (arg === "--help" || arg === "-h") {
      options.help = true;
    } else if (arg === "--keep" || arg === "--no-cleanup") {
      options.keep = true;
    } else if (arg === "--verbose") {
      options.verbose = true;
    } else if (arg.startsWith("--")) {
      const raw = arg.slice(2);
      const equals = raw.indexOf("=");
      let key;
      let value;
      if (equals >= 0) {
        key = raw.slice(0, equals);
        value = raw.slice(equals + 1);
      } else {
        key = raw;
        value = argv[index + 1];
        index += 1;
      }
      if (value === undefined) throw new SmokeFailure(`Missing value for --${key}`);
      const camel = key.replace(/-([a-z])/g, (_, letter) => letter.toUpperCase());
      options[camel] = value;
    } else {
      positional.push(arg);
    }
  }
  return { positional, options };
}

async function loadScenario(positional) {
  if (positional.length === 0 || positional[0] === "baseline") {
    return baseline;
  }
  if (positional[0] !== "run") {
    throw new SmokeFailure(`Unknown command '${positional[0]}'. Run with --help for usage.`);
  }
  const modulePath = positional[1];
  if (!modulePath) throw new SmokeFailure("run requires a scenario module path.");
  const resolved = path.resolve(process.cwd(), modulePath);
  const moduleUrl = pathToFileURL(resolved).href;
  const loaded = await import(moduleUrl);
  const exported = loaded.default ?? loaded.scenario;
  if (typeof exported === "function") {
    return { name: loaded.name ?? path.basename(modulePath), run: exported };
  }
  if (!exported || typeof exported.run !== "function") {
    throw new SmokeFailure(
      `Scenario module ${modulePath} must export default { name, async run(harness) } or a run function.`,
    );
  }
  return {
    name: exported.name ?? path.basename(modulePath),
    run: exported.run,
  };
}

async function main() {
  const { positional, options } = parseArgs(process.argv.slice(2));
  if (options.help) {
    console.log(usage());
    return;
  }
  const scenario = await loadScenario(positional);

  const target = options.target ?? process.env.MEDIACLUB_SMOKE_TARGET ?? "local";
  if (target !== "local" && target !== "lambda") {
    throw new SmokeFailure(`Invalid --target '${target}' (expected local or lambda).`);
  }
  const runId = (options.runId ?? newRunId()).toLowerCase();
  if (!/^[a-z0-9]{2,16}$/.test(runId)) {
    throw new SmokeFailure("--run-id must contain 2-16 lowercase letters or digits.");
  }
  const region =
    options.region ??
    process.env.MEDIACLUB_REGION ??
    process.env.AWS_REGION ??
    process.env.AWS_DEFAULT_REGION ??
    "us-east-1";
  const harness = new SmokeHarness({
    target,
    runId,
    baseUrl:
      options.url ??
      process.env.MEDIACLUB_SMOKE_URL ??
      "http://localhost:8080",
    functionName:
      options.function ??
      process.env.MEDIACLUB_LAMBDA_NAME ??
      "mediaclub-api",
    region,
    tableName: options.table ?? process.env.TABLE_NAME ?? "MediaClub",
    dynamoEndpoint:
      options.dynamoEndpoint ??
      process.env.DYNAMODB_ENDPOINT ??
      "http://localhost:8000",
    keep: Boolean(options.keep),
    verbose: Boolean(options.verbose),
  });

  let failed = false;
  const started = Date.now();
  console.log(`Smoke run ${runId}: ${scenario.name}`);
  console.log(
    `  target=${target} ` +
      (target === "local" ? `url=${harness.baseUrl}` : `function=${harness.functionName} region=${harness.region}`),
  );
  try {
    await scenario.run(harness);
    console.log(`PASS: ${scenario.name} (${Date.now() - started} ms)`);
  } catch (error) {
    failed = true;
    console.error(`FAIL: ${scenario.name}`);
    if (error instanceof SmokeFailure) {
      console.error(`  ${error.message}`);
    } else {
      console.error(error?.stack ?? String(error));
    }
  } finally {
    try {
      const removed = harness.cleanup();
      if (!options.keep) {
        console.log(`  Cleaned up ${removed} smoke row(s).`);
      } else {
        console.log(`  Kept smoke data for run ${runId}`);
        console.log(`  Run identifiers: ${JSON.stringify(harness.summary())}`);
      }
    } catch (error) {
      failed = true;
      console.error(`Cleanup failed: ${error?.message ?? String(error)}`);
      console.error(`Run identifiers: ${JSON.stringify(harness.summary())}`);
    } finally {
      harness.dispose();
    }
  }
  process.exitCode = failed ? 1 : 0;
}

main().catch((error) => {
  console.error(error instanceof SmokeFailure ? error.message : error?.stack ?? String(error));
  process.exitCode = 1;
});
