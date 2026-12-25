#!/usr/bin/env node
/**
 * Local-only browser review app for a device-matrix run.
 *
 * Serves screenshots one at a time, records Pass/Fail/Unsure verdicts and notes
 * in review-state.json, and keeps review-summary.md up to date.
 *
 * Usage:
 *   node scripts/device-matrix/review.mjs --run screenshots/device-matrix/<runId> [--open]
 *   node scripts/device-matrix/review.mjs --run <dir> --port 4173 --no-open
 */
import fs from "node:fs";
import http from "node:http";
import path from "node:path";
import { spawn } from "node:child_process";
import { fileURLToPath } from "node:url";

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const REPO_ROOT = path.resolve(__dirname, "../..");
const UI_FILE = path.join(__dirname, "review-ui.html");
const VALID_VERDICTS = new Set(["pass", "fail", "unsure"]);
const IS_WIN = process.platform === "win32";

function usage() {
  console.log(`Usage: node scripts/device-matrix/review.mjs [--run <runDir>] [options]

Options:
  --run <dir>      Device-matrix run directory (default: latest under screenshots/device-matrix)
  --port <n>       Local port (default: 0 = pick a free port)
  --no-open        Do not open the browser automatically
  --open           Open the browser automatically
  --help           Show this help

The server binds to 127.0.0.1 only and has no authentication (local browser only).
Verdicts are written atomically to <runDir>/review-state.json; a markdown report
is written to <runDir>/review-summary.md on every change.`);
}

function parseArgs(argv) {
  const opts = { run: null, port: 0, open: true };
  for (let i = 0; i < argv.length; i += 1) {
    const arg = argv[i];
    const next = () => {
      i += 1;
      if (i >= argv.length) throw new Error(`Missing value for ${arg}`);
      return argv[i];
    };
    if (arg === "--help" || arg === "-h") {
      usage();
      process.exit(0);
    } else if (arg === "--run") opts.run = next();
    else if (arg === "--port") opts.port = Number(next());
    else if (arg === "--no-open") opts.open = false;
    else if (arg === "--open") opts.open = true;
    else if (arg.startsWith("--")) throw new Error(`Unknown option: ${arg}`);
    else if (!opts.run) opts.run = arg;
    else throw new Error(`Unexpected argument: ${arg}`);
  }
  if (!Number.isInteger(opts.port) || opts.port < 0 || opts.port > 65535) {
    throw new Error("--port must be an integer between 0 and 65535");
  }
  return opts;
}

function latestRunDir() {
  const root = path.join(REPO_ROOT, "screenshots", "device-matrix");
  if (!fs.existsSync(root)) return null;
  const candidates = fs
    .readdirSync(root, { withFileTypes: true })
    .filter((d) => d.isDirectory() && fs.existsSync(path.join(root, d.name, "manifest.json")))
    .map((d) => {
      const dir = path.join(root, d.name);
      return { dir, mtimeMs: fs.statSync(path.join(dir, "manifest.json")).mtimeMs };
    })
    .sort((a, b) => b.mtimeMs - a.mtimeMs);
  return candidates[0]?.dir ?? null;
}

function readJson(file, fallback) {
  if (!fs.existsSync(file)) return fallback;
  try {
    return JSON.parse(fs.readFileSync(file, "utf8"));
  } catch (error) {
    throw new Error(`Could not parse ${file}: ${error.message}`);
  }
}

function escapeInline(value) {
  return String(value ?? "").replace(/`/g, "\\`").replace(/\r?\n/g, " ");
}

function writeAtomic(file, content) {
  const tmp = `${file}.tmp-${process.pid}`;
  fs.writeFileSync(tmp, content);
  fs.renameSync(tmp, file);
}

function setup() {
  const opts = parseArgs(process.argv.slice(2));
  const runDir = path.resolve(opts.run ?? latestRunDir() ?? "");
  if (!runDir || !fs.existsSync(runDir)) {
    throw new Error("Run directory not found. Pass --run screenshots/device-matrix/<runId> or run matrix.mjs first.");
  }
  const manifestPath = path.join(runDir, "manifest.json");
  if (!fs.existsSync(manifestPath)) {
    throw new Error(`No manifest.json in ${runDir}`);
  }
  const manifest = readJson(manifestPath, null);
  if (!Array.isArray(manifest.entries)) throw new Error(`manifest.json in ${runDir} has no entries array`);
  const statePath = path.join(runDir, "review-state.json");
  const summaryPath = path.join(runDir, "review-summary.md");
  const state = readJson(statePath, { schemaVersion: 1, runId: manifest.runId, verdicts: {} });
  if (!state.verdicts || typeof state.verdicts !== "object") state.verdicts = {};
  state.runId = manifest.runId;
  const entryIds = new Set(manifest.entries.map((entry) => entry.id));

  function counts() {
    const result = {
      total: manifest.entries.length,
      pass: 0,
      fail: 0,
      unsure: 0,
      pending: 0,
      flagged: 0,
      spotChecks: 0,
      manualTotal: 0,
      manualReviewed: 0,
      manualPending: 0,
      autoPassed: 0,
      reviewRemaining: 0,
    };
    for (const entry of manifest.entries) {
      const verdict = state.verdicts[entry.id]?.verdict;
      if (entry.flags?.length) result.flagged += 1;
      if (entry.spotCheck) result.spotChecks += 1;
      if (entry.needsReview) {
        result.manualTotal += 1;
        if (verdict) result.manualReviewed += 1;
        else result.manualPending += 1;
        if (!verdict) result.reviewRemaining += 1;
      } else {
        result.autoPassed += 1;
      }
      if (!verdict) result.pending += 1;
      if (verdict === "pass") result.pass += 1;
      else if (verdict === "fail") result.fail += 1;
      else if (verdict === "unsure") result.unsure += 1;
    }
    return result;
  }

  function buildSummary() {
    const c = counts();
    const lines = [];
    lines.push(`# Visual review — ${manifest.runId}`);
    lines.push("");
    lines.push(`- Updated: ${new Date().toISOString()}`);
    lines.push(
      `- Manual review: ${c.manualReviewed}/${c.manualTotal} reviewed (${c.pass} pass, ${c.fail} fail, ${c.unsure} unsure, ${c.manualPending} pending) · ${c.autoPassed} auto-passed`,
    );
    lines.push(
      `- Queue: ${c.manualTotal} queued (${c.flagged} flagged, ${c.spotChecks} spot checks; overlap possible) · ${c.total} total captures`,
    );
    if (manifest.baselineRunId) lines.push(`- Baseline: ${manifest.baselineRunId}`);
    if (manifest.issues?.length) lines.push(`- Run issues: ${manifest.issues.length}`);
    lines.push("");

    const buckets = [
      ["Failed", (entry) => state.verdicts[entry.id]?.verdict === "fail"],
      ["Unsure", (entry) => state.verdicts[entry.id]?.verdict === "unsure"],
      ["Passed", (entry) => state.verdicts[entry.id]?.verdict === "pass"],
      ["Pending manual review", (entry) => entry.needsReview && !state.verdicts[entry.id]?.verdict],
    ];
    for (const [title, predicate] of buckets) {
      const list = manifest.entries.filter(predicate);
      if (!list.length) continue;
      lines.push(`## ${title} (${list.length})`);
      lines.push("");
      for (const entry of list) {
        const rec = state.verdicts[entry.id];
        const flags = entry.flagMessages?.length ? ` — ${entry.flagMessages.join("; ")}` : "";
        const reason = entry.spotCheck && !entry.flagged ? " — spot check" : "";
        const note = rec?.note ? ` — note: ${escapeInline(rec.note)}` : "";
        lines.push(`- \`${escapeInline(entry.id)}\`${reason}${flags}${note}`);
      }
      lines.push("");
    }
    if (manifest.issues?.length) {
      lines.push("## Run issues");
      lines.push("");
      for (const issue of manifest.issues) {
        lines.push(`- **${escapeInline(issue.profileId ?? "run")}** (${escapeInline(issue.kind)}): ${escapeInline(issue.message)}`);
      }
      lines.push("");
    }
    return lines.join("\n");
  }

  function persistState() {
    writeAtomic(statePath, JSON.stringify(state, null, 2));
    writeAtomic(summaryPath, buildSummary());
  }

  function publicEntry(entry) {
    const resolved = path.resolve(runDir, entry.file);
    const hasImage = resolved.startsWith(runDir + path.sep) && fs.existsSync(resolved);
    const { fingerprint, ...rest } = entry;
    return {
      ...rest,
      verdict: state.verdicts[entry.id]?.verdict ?? null,
      note: state.verdicts[entry.id]?.note ?? "",
      hasImage,
      imageUrl: `/api/image?id=${encodeURIComponent(entry.id)}`,
    };
  }

  // Write initial summary so the file is present even before the first verdict.
  if (!fs.existsSync(summaryPath) || fs.statSync(summaryPath).mtimeMs < fs.statSync(manifestPath).mtimeMs) {
    writeAtomic(summaryPath, buildSummary());
  }

  return { opts, runDir, manifest, statePath, summaryPath, state, entryIds, counts, persistState, publicEntry };
}

function sendJson(res, status, payload) {
  const body = JSON.stringify(payload);
  res.writeHead(status, {
    "Content-Type": "application/json; charset=utf-8",
    "Cache-Control": "no-store",
    "Content-Length": Buffer.byteLength(body),
  });
  res.end(body);
}

function sendText(res, status, contentType, body) {
  res.writeHead(status, {
    "Content-Type": contentType,
    "Cache-Control": "no-store",
    "Content-Length": Buffer.byteLength(body),
  });
  res.end(body);
}

function readBody(req, limit = 32 * 1024) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let size = 0;
    req.on("data", (chunk) => {
      size += chunk.length;
      if (size > limit) {
        reject(new Error("Request body too large"));
        req.destroy();
        return;
      }
      chunks.push(chunk);
    });
    req.on("end", () => resolve(Buffer.concat(chunks).toString("utf8")));
    req.on("error", reject);
  });
}

function openBrowser(url) {
  try {
    if (IS_WIN) {
      spawn("cmd", ["/c", "start", "", url], { detached: true, stdio: "ignore", windowsHide: true }).unref();
    } else if (process.platform === "darwin") {
      spawn("open", [url], { detached: true, stdio: "ignore" }).unref();
    } else {
      spawn("xdg-open", [url], { detached: true, stdio: "ignore" }).unref();
    }
  } catch {
    // Caller already prints the URL.
  }
}

function startServer(ctx) {
  const { opts, runDir, manifest, state, entryIds, counts, persistState, publicEntry } = ctx;

  const server = http.createServer(async (req, res) => {
    try {
      const requestUrl = new URL(req.url, "http://127.0.0.1");
      if (req.method === "GET" && requestUrl.pathname === "/") {
        sendText(res, 200, "text/html; charset=utf-8", fs.readFileSync(UI_FILE, "utf8"));
        return;
      }
      if (req.method === "GET" && requestUrl.pathname === "/favicon.ico") {
        res.writeHead(204);
        res.end();
        return;
      }
      if (req.method === "GET" && requestUrl.pathname === "/api/run") {
        const publicManifest = JSON.parse(JSON.stringify(manifest));
        publicManifest.entries = publicManifest.entries.map(publicEntry);
        sendJson(res, 200, {
          run: {
            id: manifest.runId,
            dir: runDir,
            createdAt: manifest.createdAt,
            baselineRunId: manifest.baselineRunId,
            appVersionName: manifest.appVersionName,
            appVersionCode: manifest.appVersionCode,
            summaryPath: ctx.summaryPath,
            statePath: ctx.statePath,
          },
          manifest: publicManifest,
          entries: publicManifest.entries,
          verdicts: state.verdicts,
        });
        return;
      }
      if (req.method === "GET" && requestUrl.pathname === "/api/image") {
        const id = requestUrl.searchParams.get("id") ?? "";
        const entry = manifest.entries.find((item) => item.id === id);
        if (!entry) {
          sendJson(res, 404, { error: "Unknown screenshot id" });
          return;
        }
        const filePath = path.resolve(runDir, entry.file);
        if (!filePath.startsWith(runDir + path.sep) || !fs.existsSync(filePath)) {
          sendJson(res, 404, { error: "Screenshot file missing" });
          return;
        }
        const data = fs.readFileSync(filePath);
        res.writeHead(200, {
          "Content-Type": "image/png",
          "Cache-Control": "no-store",
          "Content-Length": data.length,
        });
        res.end(data);
        return;
      }
      if (req.method === "GET" && requestUrl.pathname === "/api/summary") {
        sendText(res, 200, "text/markdown; charset=utf-8", buildSummaryText(ctx));
        return;
      }
      if (req.method === "GET" && requestUrl.pathname === "/review-summary.md") {
        sendText(res, 200, "text/markdown; charset=utf-8", buildSummaryText(ctx));
        return;
      }
      if (req.method === "POST" && requestUrl.pathname === "/api/verdict") {
        const raw = await readBody(req);
        let body;
        try {
          body = JSON.parse(raw);
        } catch {
          sendJson(res, 400, { error: "Invalid JSON" });
          return;
        }
        const { id, verdict, note } = body ?? {};
        if (!entryIds.has(id)) {
          sendJson(res, 404, { error: "Unknown screenshot id" });
          return;
        }
        const normalizedVerdict = verdict === null || verdict === undefined || verdict === "" ? null : verdict;
        if (normalizedVerdict !== null && !VALID_VERDICTS.has(normalizedVerdict)) {
          sendJson(res, 400, { error: "verdict must be pass, fail, unsure, or null" });
          return;
        }
        const normalizedNote = typeof note === "string" ? note.slice(0, 4000) : "";
        if (!normalizedVerdict && !normalizedNote.trim()) {
          delete state.verdicts[id];
        } else {
          state.verdicts[id] = {
            verdict: normalizedVerdict,
            note: normalizedNote,
            updatedAt: new Date().toISOString(),
          };
        }
        persistState();
        sendJson(res, 200, { ok: true, verdicts: state.verdicts, counts: counts() });
        return;
      }
      sendJson(res, 404, { error: "Not found" });
    } catch (error) {
      sendJson(res, 500, { error: error.message });
    }
  });

  function buildSummaryText() {
    if (!fs.existsSync(ctx.summaryPath)) persistState();
    return fs.readFileSync(ctx.summaryPath, "utf8");
  }

  server.listen(opts.port, "127.0.0.1", () => {
    const address = server.address();
    const url = `http://127.0.0.1:${address.port}/`;
    console.log(`Visual review server for ${manifest.runId}`);
    console.log(`Run directory: ${runDir}`);
    console.log(`URL: ${url}`);
    console.log(`Verdicts: ${ctx.statePath}`);
    console.log(`Summary:  ${ctx.summaryPath}`);
    console.log("Press Ctrl+C to stop the server (verdicts are saved continuously).");
    if (opts.open) openBrowser(url);
  });
  server.on("error", (error) => {
    console.error(`Review server error: ${error.message}`);
    process.exitCode = 1;
  });
}

try {
  const ctx = setup();
  startServer(ctx);
} catch (error) {
  console.error(`error: ${error.message}`);
  process.exitCode = 2;
}
