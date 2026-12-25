#!/usr/bin/env node
/**
 * Sequential Android device-matrix runner for Media Club.
 *
 * One emulator at a time (bounded resources), builds the debug + test APKs once,
 * runs the existing Compose/contract instrumentation tests and the deterministic
 * visual screenshot tour per profile, pulls screenshots, runs PNG heuristics,
 * compares against a previous run when present, writes run-report.md and
 * manifest.json, then leaves the manual review queue to review.mjs.
 *
 * Usage:
 *   node scripts/device-matrix/matrix.mjs [options]
 *   node scripts/device-matrix/review.mjs --run screenshots/device-matrix/<runId>
 */
import crypto from "node:crypto";
import fs from "node:fs";
import net from "node:net";
import path from "node:path";
import { spawn, spawnSync } from "node:child_process";
import { fileURLToPath } from "node:url";
import { analyzePng, fingerprintDistance } from "./lib/png.mjs";

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const REPO_ROOT = path.resolve(__dirname, "../..");
const DEFAULT_OUT_ROOT = path.join(REPO_ROOT, "screenshots", "device-matrix");
const APP_APK = path.join(REPO_ROOT, "app", "build", "outputs", "apk", "debug", "app-debug.apk");
const TEST_APK = path.join(
  REPO_ROOT,
  "app",
  "build",
  "outputs",
  "apk",
  "androidTest",
  "debug",
  "app-debug-androidTest.apk",
);
const APP_PACKAGE = "com.flo.mediaclub";
const VISUAL_TEST_CLASS = "com.flo.mediaclub.ui.DeviceMatrixVisualTest";
const IS_WIN = process.platform === "win32";

const DEFAULT_OPTIONS = {
  profiles: null,
  allProfiles: false,
  connected: false,
  serial: null,
  build: true,
  runTests: true,
  screenshots: true,
  baseline: undefined,
  noBaseline: false,
  outRoot: DEFAULT_OUT_ROOT,
  runId: null,
  keepAvd: false,
  gpu: "auto",
  bootTimeoutMs: 420_000,
  testTimeoutMs: 420_000,
  dryRun: false,
  verbose: false,
};

class CliError extends Error {}

function usage() {
  console.log(`Usage: node scripts/device-matrix/matrix.mjs [options]

Profiles are sequential emulators from scripts/device-matrix/profiles.json.
Each profile is booted -> tested -> screenshotted -> shut down & deleted before
the next one starts, so only one emulator is ever running.

Options:
  --profiles a,b          Run only these profile ids (default: profiles with enabledByDefault !== false)
  --all-profiles          Include optional profiles (enabledByDefault: false)
  --connected             Run against already-connected adb devices sequentially
  --serial <id>           With --connected, target only this adb serial
  --no-build              Reuse existing debug + androidTest APKs
  --no-tests              Skip the normal instrumentation test suite
  --no-screenshots        Skip the visual screenshot tour
  --baseline <runDir>     Compare screenshots with this previous run
  --no-baseline           Do not compare with a previous run
  --out-root <dir>        Output root (default: screenshots/device-matrix)
  --run-id <id>           Output run id (default: UTC timestamp)
  --keep-avd              Keep temporary AVDs after each profile (uses disk)
  --gpu <mode>            Emulator -gpu value (default: auto; e.g. host, swiftshader, software)
  --boot-timeout <ms>     Emulator boot timeout (default: 420000)
  --test-timeout <ms>     Single instrumentation timeout (default: 420000)
  --dry-run               Print the plan without building or booting
  --verbose               Print adb/matrix diagnostics
  --list-profiles         List profiles and whether their system image is installed
  --help                  Show this help

Output:
  <out-root>/<run-id>/manifest.json   machine-readable screenshot/device/test data
  <out-root>/<run-id>/run-report.md   short agent/human report
  <out-root>/<run-id>/devices/...     screenshots (PNG)
  <out-root>/<run-id>/logs/...        instrumentation + logcat logs

Manual review:
  node scripts/device-matrix/review.mjs --run <out-root>/<run-id> --open`);
}

function parseArgs(argv) {
  const opts = { ...DEFAULT_OPTIONS };
  for (let i = 0; i < argv.length; i += 1) {
    const arg = argv[i];
    const next = () => {
      i += 1;
      if (i >= argv.length) throw new CliError(`Missing value for ${arg}`);
      return argv[i];
    };
    if (arg === "--help" || arg === "-h") {
      usage();
      process.exit(0);
    } else if (arg === "--profiles") opts.profiles = next().split(",").map((s) => s.trim()).filter(Boolean);
    else if (arg === "--all-profiles") opts.allProfiles = true;
    else if (arg === "--connected") opts.connected = true;
    else if (arg === "--serial") opts.serial = next();
    else if (arg === "--no-build") opts.build = false;
    else if (arg === "--no-tests") opts.runTests = false;
    else if (arg === "--no-screenshots") opts.screenshots = false;
    else if (arg === "--baseline") opts.baseline = path.resolve(next());
    else if (arg === "--no-baseline") opts.noBaseline = true;
    else if (arg === "--out-root") opts.outRoot = path.resolve(next());
    else if (arg === "--run-id") opts.runId = next();
    else if (arg === "--keep-avd") opts.keepAvd = true;
    else if (arg === "--gpu") opts.gpu = next();
    else if (arg === "--boot-timeout") opts.bootTimeoutMs = Number(next());
    else if (arg === "--test-timeout") opts.testTimeoutMs = Number(next());
    else if (arg === "--dry-run") opts.dryRun = true;
    else if (arg === "--verbose") opts.verbose = true;
    else if (arg === "--list-profiles") opts.listProfiles = true;
    else if (arg.startsWith("--")) throw new CliError(`Unknown option: ${arg}`);
    else throw new CliError(`Unexpected argument: ${arg}`);
  }
  if (!Number.isFinite(opts.bootTimeoutMs) || opts.bootTimeoutMs <= 0) {
    throw new CliError("--boot-timeout must be a positive number of milliseconds");
  }
  if (!Number.isFinite(opts.testTimeoutMs) || opts.testTimeoutMs <= 0) {
    throw new CliError("--test-timeout must be a positive number of milliseconds");
  }
  return opts;
}

const sleep = (ms) => Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, ms);
const stamp = () => new Date().toISOString().slice(11, 19);
const log = (message) => console.log(`[${stamp()}] ${message}`);
const warn = (message) => console.warn(`[${stamp()}] WARNING: ${message}`);
const round = (value, digits) => {
  const factor = 10 ** digits;
  return Math.round(value * factor) / factor;
};

function resolveSdkRoot() {
  const candidates = [process.env.ANDROID_HOME, process.env.ANDROID_SDK_ROOT].filter(Boolean);
  for (const candidate of candidates) {
    if (fs.existsSync(candidate)) return candidate;
  }
  const which = spawnSync(IS_WIN ? "where.exe" : "which", ["adb"], { encoding: "utf8", windowsHide: true });
  if (which.status === 0 && which.stdout.trim()) {
    return path.dirname(path.dirname(which.stdout.split(/\r?\n/)[0].trim()));
  }
  throw new CliError("Android SDK not found. Set ANDROID_HOME or put adb on PATH.");
}

const SDK_ROOT = resolveSdkRoot();
const ADB = firstExisting([
  path.join(SDK_ROOT, "platform-tools", IS_WIN ? "adb.exe" : "adb"),
  "adb",
]);
const EMULATOR = firstExisting([
  path.join(SDK_ROOT, "emulator", IS_WIN ? "emulator.exe" : "emulator"),
  "emulator",
]);
const AVDMANAGER = firstExisting([
  path.join(SDK_ROOT, "cmdline-tools", "latest", "bin", IS_WIN ? "avdmanager.bat" : "avdmanager"),
  IS_WIN ? "avdmanager.bat" : "avdmanager",
]);

function firstExisting(candidates) {
  for (const candidate of candidates) {
    if (candidate.includes(path.sep) && fs.existsSync(candidate)) return candidate;
    if (!candidate.includes(path.sep)) return candidate;
  }
  return candidates[candidates.length - 1];
}

function runCommand(command, args, options = {}) {
  const isBatch = IS_WIN && /\.(bat|cmd)$/i.test(command);
  if (isBatch) {
    return spawnSync(process.env.ComSpec || "cmd.exe", ["/d", "/c", command, ...args], {
      windowsHide: true,
      timeout: options.timeout ?? 120_000,
      input: options.input,
      encoding: options.encoding ?? "utf8",
      maxBuffer: options.maxBuffer ?? 64 * 1024 * 1024,
      env: options.env ?? process.env,
    });
  }
  return spawnSync(command, args, {
    windowsHide: true,
    timeout: options.timeout ?? 120_000,
    input: options.input,
    encoding: options.encoding ?? "utf8",
    maxBuffer: options.maxBuffer ?? 64 * 1024 * 1024,
    env: options.env ?? process.env,
  });
}

function adbRaw(serial, args, options = {}) {
  const fullArgs = serial ? ["-s", serial, ...args] : args;
  return spawnSync(ADB, fullArgs, {
    encoding: options.encoding === null ? null : options.encoding ?? "utf8",
    maxBuffer: options.maxBuffer ?? 64 * 1024 * 1024,
    timeout: options.timeout ?? 120_000,
    windowsHide: true,
  });
}

function adb(serial, args, options = {}) {
  const result = adbRaw(serial, args, options);
  if (result.error) throw result.error;
  if (result.status !== 0) {
    const stderr = result.stderr ? result.stderr.toString().trim() : "";
    const stdout = result.stdout ? result.stdout.toString().trim() : "";
    throw new Error(
      `adb${serial ? ` -s ${serial}` : ""} ${args.join(" ")} failed (${result.status}): ${stderr || stdout}`,
    );
  }
  return result.stdout;
}

function adbMaybeText(serial, args) {
  const result = adbRaw(serial, args);
  if (result.error || result.status !== 0) return null;
  return result.stdout.trim();
}

function listConnectedDevices() {
  const out = adb(null, ["devices"]);
  return out
    .split(/\r?\n/)
    .slice(1)
    .map((line) => line.trim())
    .filter(Boolean)
    .map((line) => {
      const [serial, state, ...rest] = line.split(/\s+/);
      return { serial, state, details: rest.join(" ") };
    });
}

function systemImageStatus(packageId) {
  const parts = packageId.split(";");
  if (parts.length !== 4 || parts[0] !== "system-images") {
    return { installed: false, path: null, installCommand: `sdkmanager "${packageId}"` };
  }
  const dir = path.join(SDK_ROOT, parts[0], parts[1], parts[2], parts[3]);
  const installed = fs.existsSync(path.join(dir, "system.img"));
  return { installed, path: dir, installCommand: `sdkmanager "${packageId}"` };
}

function loadProfiles() {
  const file = path.join(__dirname, "profiles.json");
  const raw = JSON.parse(fs.readFileSync(file, "utf8"));
  if (!Array.isArray(raw.profiles) || raw.profiles.length === 0) {
    throw new CliError(`No profiles in ${file}`);
  }
  const required = ["id", "description", "apiLevel", "packageId", "device", "orientation", "fontScale"];
  for (const profile of raw.profiles) {
    for (const key of required) {
      if (profile[key] === undefined || profile[key] === null || profile[key] === "") {
        throw new CliError(`Profile ${profile.id ?? "<unknown>"} is missing "${key}" in ${file}`);
      }
    }
  }
  const config = {
    profiles: raw.profiles,
    reviewSpotChecks: Array.isArray(raw.reviewSpotChecks)
      ? raw.reviewSpotChecks.filter((item) => typeof item === "string" && item.trim())
      : ["library_ongoing/light", "library_charts/dark"],
  };
  return config;
}

function selectProfiles(allProfiles, requested, includeOptional = false) {
  if (!requested) {
    return includeOptional ? allProfiles : allProfiles.filter((p) => p.enabledByDefault !== false);
  }
  const known = new Set(allProfiles.map((p) => p.id));
  const unknown = requested.filter((id) => !known.has(id));
  if (unknown.length) throw new CliError(`Unknown profile(s): ${unknown.join(", ")}. Known: ${[...known].join(", ")}`);
  const wanted = new Set(requested);
  return allProfiles.filter((p) => wanted.has(p.id));
}

function makeRunDir(outRoot, requestedRunId) {
  fs.mkdirSync(outRoot, { recursive: true });
  const baseId = requestedRunId || new Date().toISOString().replace(/[-:]/g, "").replace(/\.\d+Z$/, "Z");
  let runId = baseId;
  let runDir = path.join(outRoot, runId);
  let suffix = 2;
  while (fs.existsSync(runDir)) {
    runId = `${baseId}-${suffix}`;
    runDir = path.join(outRoot, runId);
    suffix += 1;
  }
  return { runId, runDir };
}

function improveBaseline(runDir, manifest, opts) {
  if (opts.noBaseline) return { baseline: null, entries: manifest.entries };
  let baselineDir = opts.baseline ? path.resolve(opts.baseline) : null;
  if (!baselineDir && opts.baseline === undefined) {
    const candidates = fs
      .readdirSync(path.dirname(runDir), { withFileTypes: true })
      .filter((d) => d.isDirectory())
      .map((d) => path.join(path.dirname(runDir), d.name))
      .filter((dir) => dir !== runDir && fs.existsSync(path.join(dir, "manifest.json")))
      .map((dir) => {
        const stat = fs.statSync(path.join(dir, "manifest.json"));
        return { dir, mtimeMs: stat.mtimeMs };
      })
      .sort((a, b) => b.mtimeMs - a.mtimeMs);
    if (candidates.length) baselineDir = candidates[0].dir;
  }
  if (!baselineDir) return { baseline: null, entries: manifest.entries };
  const baselineManifestPath = path.join(baselineDir, "manifest.json");
  if (!fs.existsSync(baselineManifestPath)) {
    warn(`Baseline manifest not found at ${baselineManifestPath}; skipping comparison`);
    return { baseline: null, entries: manifest.entries };
  }
  const baselineManifest = JSON.parse(fs.readFileSync(baselineManifestPath, "utf8"));
  const baselineEntries = new Map();
  for (const entry of baselineManifest.entries ?? []) {
    baselineEntries.set(`${entry.profileId}/${entry.screenId}/${entry.theme}`, entry);
  }
  let compared = 0;
  for (const entry of manifest.entries) {
    if (entry.dynamic) continue;
    const prior = baselineEntries.get(`${entry.profileId}/${entry.screenId}/${entry.theme}`);
    if (!prior) continue;
    compared += 1;
    const distance = fingerprintDistance(entry.fingerprint, prior.fingerprint);
    const changed = entry.sha256 !== prior.sha256 || entry.width !== prior.width || entry.height !== prior.height;
    entry.baseline = {
      runId: baselineManifest.runId ?? path.basename(baselineDir),
      sha256: prior.sha256 ?? null,
      visualDistance: distance,
      changed,
    };
    if (changed) {
      entry.flags.push("changed_vs_baseline");
      entry.flagDetails.changed = {
        baselineRunId: entry.baseline.runId,
        visualDistance: distance,
      };
    }
  }
  // A failed/partial prior run with no matching screenshots is not a useful baseline.
  if (compared === 0) return { baseline: null, entries: manifest.entries };
  return { baseline: baselineManifest.runId ?? path.basename(baselineDir), entries: manifest.entries };
}

function flagMessages(entry) {
  return entry.flags.map((flag) => {
    if (flag === "changed_vs_baseline") {
      const details = entry.flagDetails.changed ?? {};
      return `Changed vs baseline ${details.baselineRunId ?? ""} (visual distance ${details.visualDistance ?? "n/a"})`;
    }
    if (flag === "blank_or_near_uniform") {
      return "Near-uniform or blank image (possibly a failed render)";
    }
    if (flag === "very_dark") return "Almost entirely dark (luma < 8)";
    if (flag === "very_bright") return "Almost entirely bright (luma > 247)";
    if (flag === "too_small") return "Screenshot dimensions are unexpectedly small";
    if (flag === "analysis_error") return "PNG could not be analysed";
    if (flag === "check_failed") {
      const errors = entry.flagDetails.checkErrors ?? [];
      return `Expected UI content was not displayed: ${errors.join("; ")}`;
    }
    return flag;
  });
}

function writeReport(runDir, manifest) {
  const lines = [];
  lines.push(`# Device matrix run ${manifest.runId}`);
  lines.push("");
  lines.push(`- Created: ${manifest.createdAt}`);
  lines.push(`- App: ${manifest.appVersionName ?? "?"} (code ${manifest.appVersionCode ?? "?"})`);
  lines.push(`- Baseline: ${manifest.baselineRunId ?? "none"}`);
  lines.push("");
  const completed = manifest.profiles.filter((p) => p.status === "passed" || p.status === "failed");
  const passed = manifest.profiles.filter((p) => p.status === "passed");
  const failed = manifest.profiles.filter((p) => p.status === "failed");
  const skipped = manifest.profiles.filter((p) => p.status === "skipped");
  const flagged = manifest.entries.filter((e) => e.flags.length > 0);
  const spotChecks = manifest.entries.filter((e) => e.spotCheck);
  const queue = manifest.entries.filter((e) => e.needsReview);
  const autoPassed = manifest.entries.length - queue.length;
  const failedTests = manifest.profiles.filter(
    (p) => p.functionalTests?.status === "failed" || p.visualCapture?.status === "failed",
  );
  lines.push("## Summary");
  lines.push("");
  lines.push(`- Profiles: ${passed.length} passed, ${failed.length} failed, ${skipped.length} skipped`);
  lines.push(`- Screenshots: ${manifest.entries.length} captured`);
  lines.push(
    `- Manual review queue: ${queue.length} (${flagged.length} flagged, ${spotChecks.length} spot checks); ${autoPassed} auto-passed`,
  );
  lines.push(`- Instrumentation failures: ${failedTests.length}`);
  if (manifest.issues.length) lines.push(`- Run issues: ${manifest.issues.length}`);
  lines.push("");
  lines.push("## Profiles");
  lines.push("");
  lines.push("| Profile | Device | API | Screenshot | Functional tests | Visual capture | Queued | Status |");
  lines.push("| --- | --- | --- | --- | --- | --- | --- | --- |");
  for (const profile of manifest.profiles) {
    const device = profile.device ?? {};
    const dims = device.screenshotDimensions ?? "";
    const functional = profile.functionalTests ? profile.functionalTests.status : "skipped";
    const visual = profile.visualCapture ? profile.visualCapture.status : "skipped";
    const profileQueued = manifest.entries.filter(
      (e) => e.profileId === profile.id && e.needsReview,
    ).length;
    lines.push(
      `| ${profile.id} | ${[device.manufacturer, device.model].filter(Boolean).join(" ") || "-"} | ${device.sdk ?? profile.apiLevel ?? "-"} | ${dims || "-"} | ${functional} | ${visual} | ${profileQueued} | ${profile.status}${profile.skipReason ? ` (${profile.skipReason})` : ""} |`,
    );
  }
  lines.push("");
  if (failedTests.length || manifest.issues.length) {
    lines.push("## Failures and issues");
    lines.push("");
    for (const profile of failedTests) {
      if (profile.functionalTests?.status === "failed") {
        lines.push(`- **${profile.id} functional tests failed**: ${profile.functionalTests.outputFile}`);
      }
      if (profile.visualCapture?.status === "failed") {
        lines.push(`- **${profile.id} visual capture failed**: ${profile.visualCapture.outputFile}`);
      }
    }
    for (const issue of manifest.issues) {
      lines.push(`- **${issue.profileId ?? "run"}** (${issue.kind}): ${issue.message}`);
    }
    lines.push("");
  }
  lines.push("## Manual review queue");
  lines.push("");
  const queueForReport = manifest.entries.filter((e) => e.needsReview);
  if (!queueForReport.length) {
    lines.push("No screenshots need manual review.");
  } else {
    for (const entry of queueForReport.sort((a, b) => a.id.localeCompare(b.id))) {
      const reason = entry.flagged
        ? `flagged: ${entry.flagMessages.join("; ")}`
        : "spot check (no automated flags)";
      lines.push(`- \`${entry.id}\` — ${reason}`);
      lines.push(`  - file: \`${entry.file}\` · ${entry.width}x${entry.height}`);
    }
  }
  lines.push("");
  lines.push("## Manual review");
  lines.push("");
  lines.push("```powershell");
  lines.push(`node scripts/device-matrix/review.mjs --run "${path.relative(REPO_ROOT, runDir).replace(/\\/g, "/")}" --open`);
  lines.push("```");
  lines.push("");
  lines.push(
    "The review app serves only the manual review queue by default: automated flags plus the configured per-device spot checks. It stores Pass/Fail/Unsure verdicts in review-state.json and writes review-summary.md. All captures remain in the All tab for inspection.",
  );
  lines.push("");
  fs.writeFileSync(path.join(runDir, "run-report.md"), lines.join("\n"));
}

function buildApks(opts) {
  if (!opts.build) {
    log("Skipping Gradle build (--no-build); reusing existing APKs");
    return;
  }
  log("Building debug APK and androidTest APK once for all profiles...");
  const gradlew = path.join(REPO_ROOT, IS_WIN ? "gradlew.bat" : "gradlew");
  const args = ["--no-daemon", ":app:assembleDebug", ":app:assembleDebugAndroidTest"];
  const result = IS_WIN
    ? spawnSync(process.env.ComSpec || "cmd.exe", ["/d", "/c", gradlew, ...args], {
        cwd: REPO_ROOT,
        stdio: "inherit",
        windowsHide: true,
      })
    : spawnSync(gradlew, args, { cwd: REPO_ROOT, stdio: "inherit" });
  if (result.error) throw result.error;
  if (result.status !== 0) throw new CliError(`Gradle build failed with exit code ${result.status}`);
}

function assertApks() {
  for (const file of [APP_APK, TEST_APK]) {
    if (!fs.existsSync(file)) {
      throw new CliError(
        `Missing ${path.relative(REPO_ROOT, file)}. Run without --no-build or run :app:assembleDebug :app:assembleDebugAndroidTest.`,
      );
    }
  }
}

function avdNameFor(profileId) {
  return `mediaclub-dm-${profileId}-${process.pid}`;
}

function deleteAvd(name) {
  if (!/^mediaclub-dm-/.test(name)) return;
  for (let attempt = 1; attempt <= 3; attempt += 1) {
    const result = runCommand(AVDMANAGER, ["delete", "avd", "-n", name], { timeout: 60_000 });
    if (result.status === 0) return;
    if (attempt < 3) sleep(2000);
  }
  // Emulator shutdown can briefly keep the AVD locked; remove only our own
  // generated temp AVD prefix as a fallback, never a user AVD.
  const home = process.env.USERPROFILE || process.env.HOME;
  if (home) {
    const avdRoot = path.join(home, ".android", "avd");
    try {
      fs.rmSync(path.join(avdRoot, `${name}.avd`), { recursive: true, force: true });
      fs.rmSync(path.join(avdRoot, `${name}.ini`), { force: true });
    } catch (error) {
      warn(`could not remove temporary AVD ${name}: ${error.message}`);
    }
  }
}
let verboseEnabled = false;
function optsVerbose() {
  return verboseEnabled;
}

function createAvd(profile, name) {
  deleteAvd(name);
  const result = runCommand(
    AVDMANAGER,
    [
      "create",
      "avd",
      "--force",
      "--name",
      name,
      "--package",
      profile.packageId,
      "--device",
      profile.device,
    ],
    { timeout: 120_000, input: "no\n" },
  );
  if (result.error) throw result.error;
  if (result.status !== 0) {
    throw new Error(
      `avdmanager create failed for ${profile.id}: ${(result.stderr || result.stdout || "").toString().trim()}`,
    );
  }
}

function findFreeEmulatorPort() {
  return new Promise((resolve, reject) => {
    const tryPort = (port) => {
      if (port > 5584) {
        reject(new Error("No free emulator port in 5554..5584"));
        return;
      }
      const server = net.createServer();
      server.once("error", () => tryPort(port + 2));
      server.once("listening", () => {
        server.close(() => resolve(port));
      });
      server.listen(port, "127.0.0.1");
    };
    tryPort(5554);
  });
}

async function startEmulator(profile, avdName, opts, logsDir) {
  const port = await findFreeEmulatorPort();
  const serial = `emulator-${port}`;
  const memoryMb = Number(profile.memoryMb ?? 2048);
  const cores = Number(profile.cores ?? 2);
  const args = [
    "-avd",
    avdName,
    "-port",
    String(port),
    "-no-window",
    "-no-audio",
    "-no-boot-anim",
    "-no-snapshot",
    "-gpu",
    opts.gpu,
    "-memory",
    String(memoryMb),
    "-cores",
    String(cores),
    ...(Array.isArray(profile.emulatorArgs) ? profile.emulatorArgs : []),
  ];
  log(
    `Starting ${profile.id} on ${serial} (gpu=${opts.gpu}, memory=${memoryMb}MB, cores=${cores}, one at a time)`,
  );
  const logFile = path.join(logsDir, `${profile.id}-emulator.log`);
  const out = fs.openSync(logFile, "a");
  const child = spawn(EMULATOR, args, {
    stdio: ["ignore", out, out],
    windowsHide: true,
  });
  child.on("error", () => {});
  fs.closeSync(out);
  return { child, serial, port };
}

function waitForBoot(serial, timeoutMs, opts) {
  const started = Date.now();
  let lastLog = 0;
  let lastError = "";
  let deviceOnlineAt = null;
  while (Date.now() - started < timeoutMs) {
    const elapsed = Date.now() - started;
    if (deviceOnlineAt === null) {
      // Avoid hammering `adb shell` while adbd is still starting; API 26 can
      // leave early shell clients hanging on Windows.
      const state = adbRaw(serial, ["get-state"], { timeout: 3_000 });
      if (state.status === 0 && String(state.stdout ?? "").trim() === "device") {
        deviceOnlineAt = Date.now();
        log(`  ${serial} adb online; settling before boot check...`);
        sleep(10_000);
      } else {
        if (state.error) lastError = state.error.message;
        else if (state.stderr) lastError = state.stderr.toString().trim();
        sleep(1_000);
      }
    } else {
      const result = adbRaw(serial, ["shell", "getprop", "sys.boot_completed"], { timeout: 5_000 });
      if (result.error) {
        lastError = result.error.message;
      } else if (result.status === 0) {
        const value = String(result.stdout ?? "").trim();
        if (value === "1") return true;
      } else if (result.stderr) {
        lastError = result.stderr.toString().trim();
      }
      sleep(2_500);
    }
    if (elapsed - lastLog >= 15_000) {
      lastLog = elapsed;
      log(`  waiting for ${serial} boot (${Math.round(elapsed / 1000)}s)...`);
    }
  }
  throw new Error(`Timed out waiting for ${serial} to boot${lastError ? `: ${lastError}` : ""}`);
}

function stopEmulator(serial, child) {
  if (!serial) return;
  try {
    adbRaw(serial, ["emu", "kill"], { timeout: 20_000 });
  } catch {
    // best effort below
  }
  const deadline = Date.now() + 20_000;
  while (Date.now() < deadline) {
    const devices = listConnectedDevices().map((d) => d.serial);
    if (!devices.includes(serial)) break;
    sleep(500);
  }
  if (child && !child.killed) {
    try {
      child.kill();
    } catch {
      // ignore
    }
  }
}

function waitForPackageManager(serial, timeoutMs, sleepFn = sleep) {
  const started = Date.now();
  let lastError = "";
  while (Date.now() - started < timeoutMs) {
    const pm = adbRaw(serial, ["shell", "pm", "path", "android"], { timeout: 10_000 });
    const packageService = adbRaw(serial, ["shell", "service", "check", "package"], { timeout: 10_000 });
    const activityService = adbRaw(serial, ["shell", "service", "check", "activity"], { timeout: 10_000 });
    const servicesReady =
      packageService.status === 0 &&
      /:\s*found/im.test(String(packageService.stdout ?? "")) &&
      activityService.status === 0 &&
      /:\s*found/im.test(String(activityService.stdout ?? ""));
    if (pm.status === 0 && /package:/.test(String(pm.stdout ?? "")) && servicesReady) {
      // Newer Play-Store emulator images briefly report boot_completed before
      // storage/package services settle; give them a moment before installing.
      sleepFn(5000);
      return;
    }
    if (pm.stderr) lastError = pm.stderr.toString().trim();
    else if (pm.error) lastError = pm.error.message;
    sleepFn(1500);
  }
  throw new Error(`Package manager did not become ready${lastError ? `: ${lastError}` : ""}`);
}

function configureEmulator(serial, profile, opts) {
  const set = (args) => {
    const result = adbRaw(serial, ["shell", ...args], { timeout: 30_000 });
    if (opts.verbose && result.status !== 0) {
      log(`  adb shell ${args.join(" ")} returned ${result.status}`);
    }
  };
  set(["settings", "put", "global", "window_animation_scale", "0"]);
  set(["settings", "put", "global", "transition_animation_scale", "0"]);
  set(["settings", "put", "global", "animator_duration_scale", "0"]);
  set(["settings", "put", "global", "device_provisioned", "1"]);
  set(["settings", "put", "secure", "user_setup_complete", "1"]);
  if (profile.wmSize) set(["wm", "size", String(profile.wmSize)]);
  if (profile.wmDensity) set(["wm", "density", String(profile.wmDensity)]);
  set(["settings", "put", "system", "font_scale", String(profile.fontScale ?? 1.0)]);
  set(["settings", "put", "system", "accelerometer_rotation", profile.orientation === "auto" ? "1" : "0"]);
  if (profile.orientation === "landscape") {
    set(["settings", "put", "system", "user_rotation", "1"]);
    set(["wm", "user-rotation", "lock", "1"]);
  } else if (profile.orientation === "portrait") {
    set(["settings", "put", "system", "user_rotation", "0"]);
    set(["wm", "user-rotation", "lock", "0"]);
  } else {
    set(["wm", "user-rotation", "free"]);
  }
  set(["svc", "power", "stayon", "true"]);
  set(["wm", "dismiss-keyguard"]);
  set(["input", "keyevent", "82"]);
  sleep(2500);
}

function readDeviceInfo(serial) {
  const prop = (name) => adbMaybeText(serial, ["shell", "getprop", name]) ?? "";
  const wmSize = adbMaybeText(serial, ["shell", "wm", "size"]) ?? "";
  const wmDensity = adbMaybeText(serial, ["shell", "wm", "density"]) ?? "";
  const fontScale = adbMaybeText(serial, ["shell", "settings", "get", "system", "font_scale"]) ?? "";
  return {
    manufacturer: prop("ro.product.manufacturer"),
    model: prop("ro.product.model"),
    device: prop("ro.product.device"),
    release: prop("ro.build.version.release"),
    sdk: prop("ro.build.version.sdk"),
    abi: prop("ro.product.cpu.abi"),
    fingerprint: prop("ro.build.fingerprint"),
    wmSize: wmSize.replace(/\r?\n/g, " · "),
    wmDensity: wmDensity.replace(/\r?\n/g, " · "),
    fontScale: fontScale.trim(),
  };
}

function installApks(serial, opts, sleepFn = sleep) {
  const nonTransient = /INSTALL_FAILED_UPDATE_INCOMPATIBLE|INSTALL_FAILED_INSUFFICIENT_STORAGE|INSTALL_PARSE_FAILED|INSTALL_FAILED_NO_MATCHING_ABIS|INSTALL_FAILED_VERSION_DOWNGRADE/i;
  for (const apk of [APP_APK, TEST_APK]) {
    let installed = false;
    let lastError = "";
    for (let attempt = 1; attempt <= 5; attempt += 1) {
      const result = adbRaw(serial, ["install", "-r", "-t", apk], { timeout: 180_000 });
      if (!result.error && result.status === 0 && !/Failure \[/i.test(String(result.stdout ?? ""))) {
        installed = true;
        if (opts.verbose) log(`  installed ${path.basename(apk)}`);
        break;
      }
      const detail = result.error
        ? result.error.message
        : `${result.stderr ?? ""}${result.stdout ?? ""}`.trim();
      lastError = detail;
      if (attempt === 5 || nonTransient.test(detail)) break;
      warn(
        `  install ${path.basename(apk)} attempt ${attempt} failed (${(detail.split(/\r?\n/)[1] || detail.split(/\r?\n/)[0] || "no detail").trim()}); retrying...`,
      );
      sleepFn(Math.min(15_000, 4000 * attempt));
    }
    if (!installed) {
      throw new Error(`adb install ${path.basename(apk)} failed: ${lastError}`);
    }
  }
}

function instrumentationComponent(serial) {
  const out = adbMaybeText(serial, ["shell", "pm", "list", "instrumentation"]) ?? "";
  const line = out
    .split(/\r?\n/)
    .map((l) => l.trim())
    .find((l) => l.includes(`target=${APP_PACKAGE}`) || l.includes(`target=${APP_PACKAGE})`));
  if (!line) {
    throw new Error(`No instrumentation found targeting ${APP_PACKAGE}`);
  }
  const match = line.match(/^instrumentation:([^\s]+)/);
  if (!match) throw new Error(`Could not parse instrumentation line: ${line}`);
  return match[1];
}

function parseInstrumentationOutput(output, exitCode, timedOut) {
  const failMatch = output.match(/FAILURES!!!\s*Tests run: (\d+),\s*Failures: (\d+)/);
  const okMatch = output.match(/(?:^|\n)OK \((\d+) tests?\)/);
  let status = "failed";
  let tests = null;
  let failures = null;
  if (okMatch) {
    status = timedOut || exitCode !== 0 ? "failed" : "passed";
    tests = Number(okMatch[1]);
    failures = 0;
  } else if (failMatch) {
    tests = Number(failMatch[1]);
    failures = Number(failMatch[2]);
  }
  return { status, tests, failures, exitCode, timedOut };
}

function runInstrumentation(serial, component, extraArgs, logFile, label, opts) {
  const args = ["shell", "am", "instrument", "-w", "-r", ...extraArgs, component];
  log(`  running ${label}...`);
  const result = adbRaw(serial, args, { timeout: opts.testTimeoutMs });
  const timedOut = result.error?.code === "ETIMEDOUT";
  const output = `${result.stdout ?? ""}${result.stderr ?? ""}${
    result.error ? `\n[spawn error: ${result.error.message}]` : ""
  }`;
  fs.writeFileSync(logFile, output);
  return {
    ...parseInstrumentationOutput(output, result.status, timedOut),
    outputFile: path.relative(REPO_ROOT, logFile).replace(/\\/g, "/"),
  };
}

function pullVisualTour(serial, profile, runDir) {
  const deviceDir = path.join(runDir, "devices", profile.id);
  fs.mkdirSync(deviceDir, { recursive: true });
  const manifestRaw = adbRaw(
    serial,
    ["exec-out", "run-as", APP_PACKAGE, "cat", "files/device-matrix/manifest.json"],
    { encoding: null, timeout: 30_000 },
  );
  if (manifestRaw.status !== 0) {
    throw new Error(
      `Could not read visual manifest via run-as: ${(manifestRaw.stderr || manifestRaw.stdout || "")
        .toString()
        .trim()}`,
    );
  }
  const visualManifest = JSON.parse(manifestRaw.stdout.toString("utf8"));
  const entries = [];
  for (const item of visualManifest.entries ?? []) {
    const safeFile = path.basename(item.file);
    const pulled = adbRaw(
      serial,
      ["exec-out", "run-as", APP_PACKAGE, "cat", `files/device-matrix/${safeFile}`],
      { encoding: null, timeout: 60_000 },
    );
    if (pulled.status !== 0) {
      throw new Error(`Could not pull ${safeFile}: ${(pulled.stderr || "").toString().trim()}`);
    }
    const destination = path.join(deviceDir, safeFile);
    fs.writeFileSync(destination, pulled.stdout);
    entries.push({ ...item, localPath: destination });
  }
  return { visualManifest, entries };
}

function analyzeEntry(profileId, item, runDir) {
  const relativeFile = path.relative(runDir, item.localPath).replace(/\\/g, "/");
  const buffer = fs.readFileSync(item.localPath);
  const sha256 = crypto.createHash("sha256").update(buffer).digest("hex");
  const entry = {
    id: `${profileId}/${item.id}/${item.theme}`,
    profileId,
    screenId: item.id,
    screenLabel: item.label,
    theme: item.theme,
    label: `${item.label} (${item.theme})`,
    file: relativeFile,
    sha256,
    width: item.width,
    height: item.height,
    flags: [],
    flagDetails: {},
    flagMessages: [],
    baseline: null,
    dynamic: item.dynamic === true,
  };
  try {
    const analysis = analyzePng(buffer);
    entry.width = analysis.width;
    entry.height = analysis.height;
    entry.fingerprint = analysis.fingerprint;
    entry.flags.push(...analysis.flags);
    Object.assign(entry.flagDetails, analysis.details);
  } catch (error) {
    entry.flags.push("analysis_error");
    entry.flagDetails.analysisError = error.message;
  }
  const checkErrors = Array.isArray(item.checkErrors) ? item.checkErrors : [];
  if (checkErrors.length) {
    entry.flags.push("check_failed");
    entry.flagDetails.checkErrors = checkErrors;
  }
  return entry;
}

function saveLogcat(serial, logsDir, profileId) {
  const result = adbRaw(serial, ["logcat", "-d", "-t", "2000"], { timeout: 30_000 });
  if (result.status === 0 && result.stdout) {
    fs.writeFileSync(path.join(logsDir, `${profileId}-logcat.txt`), result.stdout);
  }
}

async function runProfile(profile, ctx) {
  const { opts, runDir, manifest, logsDir } = ctx;
  const profileRecord = {
    id: profile.id,
    description: profile.description,
    apiLevel: profile.apiLevel,
    deviceProfile: profile.device,
    orientation: profile.orientation,
    requestedFontScale: profile.fontScale,
    status: "failed",
    device: null,
    functionalTests: null,
    visualCapture: null,
  };
  manifest.profiles.push(profileRecord);
  const image = systemImageStatus(profile.packageId);
  if (!image.installed) {
    profileRecord.status = "skipped";
    profileRecord.skipReason = `system image not installed (${image.installCommand})`;
    warn(`${profile.id}: ${profileRecord.skipReason}`);
    return;
  }

  let avdName = null;
  let emulator = null;
  try {
    avdName = avdNameFor(profile.id);
    log(`Profile ${profile.id}: ${profile.description}`);
    createAvd(profile, avdName);
    emulator = await startEmulator(profile, avdName, opts, logsDir);
    waitForBoot(emulator.serial, opts.bootTimeoutMs, opts);
    waitForPackageManager(emulator.serial, 60_000);
    log(`  booted ${profile.device} on ${emulator.serial}`);
    configureEmulator(emulator.serial, profile, opts);
    installApks(emulator.serial, opts);
    const component = instrumentationComponent(emulator.serial);
    const deviceInfo = readDeviceInfo(emulator.serial);
    profileRecord.device = deviceInfo;

    if (opts.runTests) {
      const functionalLog = path.join(logsDir, `${profile.id}-functional.txt`);
      profileRecord.functionalTests = runInstrumentation(
        emulator.serial,
        component,
        [],
        functionalLog,
        "instrumentation test suite",
        opts,
      );
      log(
        `  functional tests: ${profileRecord.functionalTests.status}${
          profileRecord.functionalTests.tests != null
            ? ` (${profileRecord.functionalTests.tests} tests, ${profileRecord.functionalTests.failures ?? "?"} failures)`
            : ""
        }`,
      );
    }

    if (opts.screenshots) {
      adbRaw(emulator.serial, ["shell", "run-as", APP_PACKAGE, "rm", "-rf", "files/device-matrix"], {
        timeout: 30_000,
      });
      const visualLog = path.join(logsDir, `${profile.id}-visual.txt`);
      profileRecord.visualCapture = runInstrumentation(
        emulator.serial,
        component,
        ["-e", "class", VISUAL_TEST_CLASS, "-e", "deviceMatrix", "true"],
        visualLog,
        "visual screenshot tour",
        opts,
      );
      log(
        `  visual capture: ${profileRecord.visualCapture.status}${
          profileRecord.visualCapture.tests != null ? ` (${profileRecord.visualCapture.tests} test)` : ""
        }`,
      );
      let pulled = null;
      try {
        // The visual test writes its manifest before failing on check errors, so
        // pull partial/checked captures even if instrumentation reported failure.
        pulled = pullVisualTour(emulator.serial, profile, runDir);
      } catch (error) {
        if (profileRecord.visualCapture.status === "passed") {
          profileRecord.visualCapture.status = "failed";
          manifest.issues.push({
            profileId: profile.id,
            kind: "screenshot-pull-failed",
            message: error.message,
          });
          warn(`  screenshot pull failed: ${error.message}`);
        } else {
          warn(`  no visual manifest to pull: ${error.message}`);
        }
      }
      if (pulled) {
        manifest.appVersionName = pulled.visualManifest.appVersionName ?? manifest.appVersionName;
        manifest.appVersionCode = pulled.visualManifest.appVersionCode ?? manifest.appVersionCode;
        const entries = pulled.entries.map((item) => analyzeEntry(profile.id, item, runDir));
        if (entries.length) {
          const first = entries.find((e) => e.theme === "light") ?? entries[0];
          profileRecord.device.screenshotDimensions = `${first.width}x${first.height}`;
        }
        profileRecord.visualCapture.screenshots = entries.length;
        manifest.entries.push(...entries);
        log(`  pulled ${entries.length} screenshots`);
      }
    }

    saveLogcat(emulator.serial, logsDir, profile.id);

    const functionalOk =
      !profileRecord.functionalTests || profileRecord.functionalTests.status === "passed";
    const visualOk = !profileRecord.visualCapture || profileRecord.visualCapture.status === "passed";
    profileRecord.status = functionalOk && visualOk ? "passed" : "failed";
    if (profileRecord.functionalTests?.status === "failed") {
      manifest.issues.push({
        profileId: profile.id,
        kind: "functional-tests-failed",
        message: `Instrumentation suite failed (${profileRecord.functionalTests.tests ?? "?"} tests, ${profileRecord.functionalTests.failures ?? "?"} failures)`,
      });
    }
    if (profileRecord.visualCapture?.status === "failed") {
      manifest.issues.push({
        profileId: profile.id,
        kind: "visual-capture-failed",
        message: "Visual screenshot tour failed",
      });
    }
  } catch (error) {
    profileRecord.status = "failed";
    manifest.issues.push({
      profileId: profile.id,
      kind: "profile-failed",
      message: error.message,
    });
    warn(`${profile.id} failed: ${error.message}`);
  } finally {
    if (emulator) {
      log(`  shutting down ${emulator.serial}`);
      stopEmulator(emulator.serial, emulator.child);
    }
    if (avdName) {
      if (opts.keepAvd) {
        log(`  keeping AVD ${avdName} (--keep-avd)`);
      } else {
        deleteAvd(avdName);
      }
    }
  }
}

async function runConnected(ctx) {
  const { opts, manifest, logsDir } = ctx;
  const connected = listConnectedDevices().filter((d) => d.state === "device");
  let targets = connected;
  if (opts.serial) targets = connected.filter((d) => d.serial === opts.serial);
  if (!targets.length) {
    throw new CliError(
      opts.serial
        ? `Connected device ${opts.serial} not found or unauthorized. Run: adb devices`
        : "No authorized connected devices. Connect a device with USB debugging or run without --connected.",
    );
  }
  if (connected.filter((d) => d.serial !== opts.serial).length > 1 && opts.verbose) {
    log(`Connected devices: ${connected.map((d) => d.serial).join(", ")}`);
  }
  for (const device of targets) {
    const profileId = sanitizeId(`connected_${device.serial}`);
    const profileRecord = {
      id: profileId,
      description: `Connected device ${device.serial}`,
      apiLevel: null,
      deviceProfile: "connected",
      orientation: "current",
      requestedFontScale: null,
      status: "failed",
      device: null,
      functionalTests: null,
      visualCapture: null,
    };
    manifest.profiles.push(profileRecord);
    try {
      log(`Connected profile ${profileId} (${device.serial})`);
      const deviceInfo = readDeviceInfo(device.serial);
      profileRecord.apiLevel = deviceInfo.sdk;
      profileRecord.device = deviceInfo;
      installApks(device.serial, opts);
      const component = instrumentationComponent(device.serial);
      if (opts.runTests) {
        profileRecord.functionalTests = runInstrumentation(
          device.serial,
          component,
          [],
          path.join(logsDir, `${profileId}-functional.txt`),
          "instrumentation test suite",
          opts,
        );
      }
      if (opts.screenshots) {
        adbRaw(device.serial, ["shell", "run-as", APP_PACKAGE, "rm", "-rf", "files/device-matrix"]);
        profileRecord.visualCapture = runInstrumentation(
          device.serial,
          component,
          ["-e", "class", VISUAL_TEST_CLASS, "-e", "deviceMatrix", "true"],
          path.join(logsDir, `${profileId}-visual.txt`),
          "visual screenshot tour",
          opts,
        );
        let pulled = null;
        try {
          pulled = pullVisualTour(device.serial, { id: profileId }, ctx.runDir);
        } catch (error) {
          if (profileRecord.visualCapture.status === "passed") {
            profileRecord.visualCapture.status = "failed";
            manifest.issues.push({
              profileId,
              kind: "screenshot-pull-failed",
              message: error.message,
            });
          }
          warn(`${profileId}: no visual manifest to pull: ${error.message}`);
        }
        if (pulled) {
          manifest.appVersionName = pulled.visualManifest.appVersionName ?? manifest.appVersionName;
          manifest.appVersionCode = pulled.visualManifest.appVersionCode ?? manifest.appVersionCode;
          const entries = pulled.entries.map((item) => analyzeEntry(profileId, item, ctx.runDir));
          if (entries.length) {
            const first = entries.find((e) => e.theme === "light") ?? entries[0];
            profileRecord.device.screenshotDimensions = `${first.width}x${first.height}`;
          }
          profileRecord.visualCapture.screenshots = entries.length;
          manifest.entries.push(...entries);
        }
      }
      saveLogcat(device.serial, logsDir, profileId);
      const functionalOk =
        !profileRecord.functionalTests || profileRecord.functionalTests.status === "passed";
      const visualOk = !profileRecord.visualCapture || profileRecord.visualCapture.status === "passed";
      profileRecord.status = functionalOk && visualOk ? "passed" : "failed";
      if (profileRecord.functionalTests?.status === "failed") {
        manifest.issues.push({
          profileId,
          kind: "functional-tests-failed",
          message: "Instrumentation suite failed",
        });
      }
      if (profileRecord.visualCapture?.status === "failed") {
        manifest.issues.push({ profileId, kind: "visual-capture-failed", message: "Visual screenshot tour failed" });
      }
    } catch (error) {
      profileRecord.status = "failed";
      manifest.issues.push({ profileId, kind: "profile-failed", message: error.message });
      warn(`${profileId} failed: ${error.message}`);
    }
  }
}

function sanitizeId(value) {
  return value.replace(/[^a-zA-Z0-9._-]+/g, "_").replace(/^_+|_+$/g, "");
}

async function main() {
  const opts = parseArgs(process.argv.slice(2));
  verboseEnabled = opts.verbose;
  const config = loadProfiles();
  const allProfiles = config.profiles;
  if (opts.listProfiles) {
    for (const profile of allProfiles) {
      const image = systemImageStatus(profile.packageId);
      const optional = profile.enabledByDefault === false ? " [optional: needs explicit --profiles]" : "";
      console.log(
        `${profile.id.padEnd(24)} ${image.installed ? "installed" : "MISSING  "}  API ${profile.apiLevel}  ${profile.device}  ${profile.orientation}  font ${profile.fontScale}  — ${profile.description}${optional}`,
      );
      if (!image.installed) console.log(`    install: ${image.installCommand}`);
    }
    return;
  }

  const profiles = opts.connected ? [] : selectProfiles(allProfiles, opts.profiles, opts.allProfiles);

  if (opts.dryRun) {
    console.log(`Would build APKs once${opts.build ? "" : " (skipped via --no-build)"}.`);
    if (opts.connected) {
      const devices = listConnectedDevices().filter((d) => d.state === "device");
      console.log(`Would run sequentially on connected devices: ${devices.map((d) => d.serial).join(", ") || "(none)"}`);
    } else {
      for (const profile of profiles) {
        const image = systemImageStatus(profile.packageId);
        console.log(
          `Would boot ${profile.id} (${profile.description}) one at a time: ${image.installed ? "image OK" : `IMAGE MISSING — ${image.installCommand}`}`,
        );
        if (image.installed) {
          console.log(`  tests=${opts.runTests} screenshots=${opts.screenshots} orientation=${profile.orientation} fontScale=${profile.fontScale}`);
        }
      }
    }
    return;
  }

  if (opts.build) buildApks(opts);
  assertApks();
  const { runId, runDir } = makeRunDir(opts.outRoot, opts.runId);
  const logsDir = path.join(runDir, "logs");
  fs.mkdirSync(logsDir, { recursive: true });
  const manifest = {
    schemaVersion: 1,
    runId,
    createdAt: new Date().toISOString(),
    repoRoot: REPO_ROOT,
    appVersionName: null,
    appVersionCode: null,
    baselineRunId: null,
    profiles: [],
    entries: [],
    issues: [],
  };
  log(`Run output: ${runDir}`);
  const ctx = { opts, runId, runDir, logsDir, manifest, reviewSpotChecks: config.reviewSpotChecks };

  try {
    if (opts.connected) {
      await runConnected(ctx);
    } else {
      for (const profile of profiles) {
        await runProfile(profile, ctx);
      }
    }
  } finally {
    const baselineResult = improveBaseline(runDir, manifest, opts);
    manifest.baselineRunId = baselineResult.baseline;
    const spotChecks = new Set(config.reviewSpotChecks);
    for (const entry of manifest.entries) {
      entry.flagged = entry.flags.length > 0;
      entry.spotCheck = spotChecks.has(`${entry.screenId}/${entry.theme}`);
      entry.needsReview = entry.flagged || entry.spotCheck;
      entry.reviewReason = entry.flagged ? "flagged" : entry.spotCheck ? "spot-check" : "auto-passed";
      entry.flagMessages = flagMessages(entry);
    }
    fs.writeFileSync(path.join(runDir, "manifest.json"), JSON.stringify(manifest, null, 2));
    writeReport(runDir, manifest);
    const failedProfiles = manifest.profiles.filter((p) => p.status === "failed").length;
    const skippedProfiles = manifest.profiles.filter((p) => p.status === "skipped").length;
    const flagged = manifest.entries.filter((e) => e.flagged).length;
    const queued = manifest.entries.filter((e) => e.needsReview).length;
    const autoPassed = manifest.entries.length - queued;
    log(
      `Captured ${manifest.entries.length} screenshots; manual queue ${queued} (${flagged} flagged, ${autoPassed} auto-passed); ${failedProfiles} failed profile(s); ${skippedProfiles} skipped.`,
    );
    log(`Report: ${path.relative(REPO_ROOT, path.join(runDir, "run-report.md")).replace(/\\/g, "/")}`);
    log(`Review: node scripts/device-matrix/review.mjs --run "${path.relative(REPO_ROOT, runDir).replace(/\\/g, "/")}" --open`);
    if (!manifest.profiles.some((p) => p.status !== "skipped")) {
      process.exitCode = 1;
    } else if (failedProfiles > 0) {
      process.exitCode = 1;
    }
  }
}

main().catch((error) => {
  if (error instanceof CliError) {
    console.error(`error: ${error.message}`);
    process.exitCode = 2;
  } else {
    console.error(error?.stack ?? String(error));
    process.exitCode = 1;
  }
});
