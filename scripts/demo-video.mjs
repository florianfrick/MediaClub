#!/usr/bin/env node
/**
 * Record a scripted Android demo video with adb + screenrecord.
 *
 * Usage:
 *   node scripts/demo-video.mjs [config.json] [--device emulator-5554]
 *     [--output path.mp4] [--no-record] [--verbose]
 *
 * The config is a JSON timeline of simple actions (tapText, tapDesc, tapAt,
 * swipe, back, hold, ...).  Holds and waits are in milliseconds, so durations
 * can be tuned without touching this runner.  See scripts/demo/README.md.
 */
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { execFileSync, spawn } from "node:child_process";

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const REMOTE_XML = "/sdcard/mediaclub-demo-window.xml";

function usage() {
  console.log(`Usage: node scripts/demo-video.mjs [config.json] [options]

Options:
  --device <id>     adb device serial (default: config.device or emulator-5554)
  --output <file>   output mp4 path (default: config.output)
  --no-record       run prelude + actions without screenrecord (dry run)
  --verbose         log UI dumps and adb noise
  --help            show this help`);
}

function parseArgs(argv) {
  let configPath = null;
  const opts = { noRecord: false, verbose: false };
  for (let i = 0; i < argv.length; i += 1) {
    const arg = argv[i];
    if (arg === "--help" || arg === "-h") {
      usage();
      process.exit(0);
    } else if (arg === "--device") {
      opts.device = argv[++i];
    } else if (arg === "--output") {
      opts.output = argv[++i];
    } else if (arg === "--no-record") {
      opts.noRecord = true;
    } else if (arg === "--verbose") {
      opts.verbose = true;
    } else if (arg.startsWith("--")) {
      throw new Error(`Unknown option: ${arg}`);
    } else if (!configPath) {
      configPath = arg;
    } else {
      throw new Error(`Unexpected argument: ${arg}`);
    }
  }
  return { configPath, opts };
}

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
const stamp = () => new Date().toISOString().slice(11, 23);
const log = (message) => console.log(`[${stamp()}] ${message}`);

function decodeXml(value) {
  return value
    .replace(/&#x([0-9a-fA-F]+);/g, (_, hex) => String.fromCodePoint(parseInt(hex, 16)))
    .replace(/&#([0-9]+);/g, (_, dec) => String.fromCodePoint(parseInt(dec, 10)))
    .replace(/&quot;/g, '"')
    .replace(/&apos;/g, "'")
    .replace(/&lt;/g, "<")
    .replace(/&gt;/g, ">")
    .replace(/&amp;/g, "&");
}

function parseNodes(xml) {
  const nodes = [];
  const nodeRe = /<node\b([^>]*?)\/?>/g;
  let match;
  while ((match = nodeRe.exec(xml)) !== null) {
    const attrs = {};
    const attrRe = /([\w:-]+)="([^"]*)"/g;
    let attrMatch;
    while ((attrMatch = attrRe.exec(match[1])) !== null) {
      attrs[attrMatch[1]] = attrMatch[2];
    }
    const bounds = attrs.bounds?.match(/\[(\d+),(\d+)\]\[(\d+),(\d+)\]/);
    nodes.push({
      text: decodeXml(attrs.text ?? ""),
      desc: decodeXml(attrs["content-desc"] ?? ""),
      clickable: attrs.clickable === "true",
      bounds: bounds
        ? {
            x1: Number(bounds[1]),
            y1: Number(bounds[2]),
            x2: Number(bounds[3]),
            y2: Number(bounds[4]),
          }
        : null,
    });
  }
  return nodes;
}

function adb(device, args, options = {}) {
  const { encoding = "utf8", input, maxBuffer = 32 * 1024 * 1024 } = options;
  return execFileSync("adb", ["-s", device, ...args], {
    encoding,
    input,
    maxBuffer,
    stdio: ["pipe", "pipe", "pipe"],
    windowsHide: true,
  });
}

function dumpNodes(device, verbose) {
  let lastError = null;
  for (let attempt = 1; attempt <= 3; attempt += 1) {
    try {
      const dumpOut = adb(device, ["shell", "uiautomator", "dump", REMOTE_XML], { encoding: "utf8" });
      if (verbose) log(`uiautomator dump attempt ${attempt}: ${dumpOut.trim()}`);
      const xml = adb(device, ["exec-out", "cat", REMOTE_XML], { encoding: "utf8" });
      if (!xml.includes("<hierarchy")) {
        throw new Error("UI dump did not contain a hierarchy");
      }
      return parseNodes(xml);
    } catch (error) {
      lastError = error;
      Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, 150);
    }
  }
  throw lastError ?? new Error("uiautomator dump failed");
}

function matchesSelector(node, selector) {
  if (selector.text !== undefined && node.text !== selector.text) return false;
  if (selector.textContains !== undefined && !node.text.includes(selector.textContains)) {
    return false;
  }
  if (selector.textStartsWith !== undefined && !node.text.startsWith(selector.textStartsWith)) {
    return false;
  }
  if (selector.desc !== undefined && node.desc !== selector.desc) return false;
  if (selector.descContains !== undefined && !node.desc.includes(selector.descContains)) {
    return false;
  }
  if (selector.descStartsWith !== undefined && !node.desc.startsWith(selector.descStartsWith)) {
    return false;
  }
  return true;
}

function findBySelector(nodes, selector) {
  const matches = nodes.filter((node) => matchesSelector(node, selector) && node.bounds);
  const index = selector.index ?? 0;
  return matches[index] ?? null;
}

function describeSelector(selector) {
  if (selector.text !== undefined) {
    const suffix = selector.index ? `[${selector.index}]` : "";
    return `text="${selector.text}"${suffix}`;
  }
  if (selector.textContains !== undefined) {
    const suffix = selector.index ? `[${selector.index}]` : "";
    return `text contains "${selector.textContains}"${suffix}`;
  }
  if (selector.textStartsWith !== undefined) {
    return `text starts with "${selector.textStartsWith}"`;
  }
  if (selector.desc !== undefined) {
    const suffix = selector.index ? `[${selector.index}]` : "";
    return `desc="${selector.desc}"${suffix}`;
  }
  if (selector.descContains !== undefined) {
    const suffix = selector.index ? `[${selector.index}]` : "";
    return `desc contains "${selector.descContains}"${suffix}`;
  }
  if (selector.descStartsWith !== undefined) {
    return `desc starts with "${selector.descStartsWith}"`;
  }
  return JSON.stringify(selector);
}

function visibleSummary(nodes) {
  const texts = nodes
    .map((node) => node.text || (node.desc ? `[desc:${node.desc}]` : ""))
    .filter(Boolean)
    .slice(0, 30);
  return texts.join(" | ");
}

async function waitForSelector(device, selector, timeoutMs, verbose) {
  const deadline = Date.now() + timeoutMs;
  let lastNodes = [];
  do {
    lastNodes = dumpNodes(device, verbose);
    const match = findBySelector(lastNodes, selector);
    if (match) return match;
    await sleep(150);
  } while (Date.now() < deadline);
  throw new Error(
    `Timed out waiting for ${describeSelector(selector)} after ${timeoutMs}ms.\nVisible: ${visibleSummary(lastNodes)}`,
  );
}

function tapNode(device, node) {
  const x = Math.round((node.bounds.x1 + node.bounds.x2) / 2);
  const y = Math.round((node.bounds.y1 + node.bounds.y2) / 2);
  adb(device, ["shell", "input", "tap", String(x), String(y)]);
  return { x, y };
}

function selectorFromStep(step) {
  if (step.tapText !== undefined) return { text: step.tapText, index: step.index };
  if (step.tapTextContains !== undefined) {
    return { textContains: step.tapTextContains, index: step.index };
  }
  if (step.tapTextStartsWith !== undefined) {
    return { textStartsWith: step.tapTextStartsWith, index: step.index };
  }
  if (step.tapDesc !== undefined) return { desc: step.tapDesc, index: step.index };
  if (step.tapDescContains !== undefined) {
    return { descContains: step.tapDescContains, index: step.index };
  }
  if (step.tapDescStartsWith !== undefined) {
    return { descStartsWith: step.tapDescStartsWith, index: step.index };
  }
  return null;
}

function expectSelectorsFromStep(step) {
  const expectations = [];
  if (step.expectText !== undefined) expectations.push({ label: "expectText", selector: { text: step.expectText } });
  if (step.expectTextContains !== undefined) {
    expectations.push({
      label: "expectTextContains",
      selector: { textContains: step.expectTextContains },
    });
  }
  if (step.expectDesc !== undefined) expectations.push({ label: "expectDesc", selector: { desc: step.expectDesc } });
  if (step.expectDescContains !== undefined) {
    expectations.push({
      label: "expectDescContains",
      selector: { descContains: step.expectDescContains },
    });
  }
  return expectations;
}

async function ensureHome(device, config, verbose) {
  const pkg = config.package ?? "com.flo.mediaclub";
  const activity = config.activity ?? ".MainActivity";
  adb(device, ["shell", "am", "start", "-W", "-n", `${pkg}/${activity}`]);
  await sleep(500);

  let reached = false;
  for (let i = 0; i < 12; i += 1) {
    const nodes = dumpNodes(device, verbose);
    const texts = nodes.filter((n) => n.text).map((n) => n.text);
    if (texts.includes("Sign in") || texts.includes("Sign in to see your club library and track your reading.")) {
      throw new Error("Emulator is on the Sign in screen. Sign in on the emulator before recording.");
    }
    const onHome = texts.includes("My Library") && texts.includes("Create club");
    if (onHome) {
      reached = true;
      break;
    }
    const backNode =
      nodes.find((n) => n.desc === "My Clubs" && n.bounds) ??
      nodes.find((n) => n.desc === "Back" && n.bounds);
    if (backNode) {
      const { x, y } = tapNode(device, backNode);
      if (verbose) log(`reset: tapped back (${x},${y})`);
      await sleep(600);
      continue;
    }
    throw new Error(
      `Could not find a way back to the home screen. Visible: ${visibleSummary(nodes)}`,
    );
  }
  if (!reached) {
    throw new Error("Could not navigate to the home screen before recording.");
  }

  const waitText = config.waitForHomeText ?? "My Clubs";
  await waitForSelector(device, { text: waitText }, 15000, verbose);
  await sleep(config.settleBeforeRecordingMs ?? 800);
}

function describeStep(step) {
  if (step.comment) return step.comment;
  if (step.tapText !== undefined) return `tap text "${step.tapText}"`;
  if (step.tapTextContains !== undefined) return `tap text contains "${step.tapTextContains}"`;
  if (step.tapDesc !== undefined) return `tap desc "${step.tapDesc}"`;
  if (step.tapDescContains !== undefined) return `tap desc contains "${step.tapDescContains}"`;
  if (step.tapAt) return `tap at (${step.tapAt.join(",")})`;
  if (step.swipe) return `swipe ${step.swipe.join(",")}`;
  if (step.back) return "back";
  if (step.inputText !== undefined) return `input text "${step.inputText}"`;
  if (step.hold !== undefined) return `hold ${step.hold}ms`;
  if (step.wait !== undefined) return `wait ${step.wait}ms`;
  if (step.waitForText !== undefined) return `wait for text "${step.waitForText}"`;
  if (step.waitForDesc !== undefined) return `wait for desc "${step.waitForDesc}"`;
  return JSON.stringify(step);
}

async function runStep(device, step, index, timing, verbose) {
  const before = Date.now();
  if (verbose || step.comment) {
    log(`step ${String(index + 1).padStart(2, "0")} @ ${((before - timing.start) / 1000).toFixed(2)}s  ${describeStep(step)}`);
  }

  const selector = selectorFromStep(step);
  if (selector) {
    const node = await waitForSelector(device, selector, step.timeoutMs ?? 7000, verbose);
    const { x, y } = tapNode(device, node);
    if (verbose) log(`  tapped (${x},${y}) for ${describeSelector(selector)}`);
  } else if (step.tapAt) {
    if (!Array.isArray(step.tapAt) || step.tapAt.length !== 2) {
      throw new Error(`Step ${index + 1}: tapAt must be [x, y]`);
    }
    adb(device, ["shell", "input", "tap", String(step.tapAt[0]), String(step.tapAt[1])]);
    if (verbose) log(`  tapped at (${step.tapAt[0]},${step.tapAt[1]})`);
  } else if (step.swipe) {
    if (!Array.isArray(step.swipe) || step.swipe.length !== 5) {
      throw new Error(`Step ${index + 1}: swipe must be [x1, y1, x2, y2, durationMs]`);
    }
    adb(device, ["shell", "input", "swipe", ...step.swipe.map(String)]);
  } else if (step.back) {
    adb(device, ["shell", "input", "keyevent", "4"]);
  } else if (step.inputText !== undefined) {
    adb(device, ["shell", "input", "text", step.inputText]);
  } else if (step.waitForText !== undefined) {
    await waitForSelector(device, { text: step.waitForText }, step.timeoutMs ?? 7000, verbose);
  } else if (step.waitForDesc !== undefined) {
    await waitForSelector(device, { desc: step.waitForDesc }, step.timeoutMs ?? 7000, verbose);
  } else if (step.hold === undefined && step.wait === undefined) {
    throw new Error(`Step ${index + 1}: no supported action in ${JSON.stringify(step)}`);
  }

  for (const expectation of expectSelectorsFromStep(step)) {
    await waitForSelector(
      device,
      expectation.selector,
      step.expectTimeoutMs ?? 3000,
      verbose,
    );
  }

  if (step.hold !== undefined) await sleep(step.hold);
  if (step.wait !== undefined) await sleep(step.wait);

  const after = Date.now();
  if (verbose) log(`  done in ${after - before}ms`);
}

async function stopScreenrecord(device, proc) {
  const exited = new Promise((resolve) => {
    if (proc.exitCode !== null) {
      resolve({ code: proc.exitCode, signal: proc.signalCode });
      return;
    }
    proc.once("exit", (code, signal) => resolve({ code, signal }));
  });
  try {
    adb(device, ["shell", "pkill", "-INT", "screenrecord"]);
  } catch {
    // screenrecord may have already stopped.
  }
  const result = await Promise.race([exited, sleep(6000).then(() => "timeout")]);
  if (result === "timeout") {
    try {
      adb(device, ["shell", "pkill", "-KILL", "screenrecord"]);
    } catch {
      // ignore
    }
    try {
      proc.kill();
    } catch {
      // ignore
    }
    return "killed";
  }
  return result;
}

async function recordVideo(device, config, steps, timing, verbose) {
  const record = config.record ?? {};
  const size = record.size ?? "1080x2340";
  const bitRate = record.bitRate ?? "8M";
  const timeLimitSeconds = record.timeLimitSeconds ?? 180;
  const finalOutput = timing.outputPath;
  const rawOutput = finalOutput.replace(/\.mp4$/i, "") + ".raw.mp4";
  const remotePath = `/sdcard/mediaclub-demo-${Date.now()}.mp4`;
  const args = [
    "-s",
    device,
    "shell",
    "screenrecord",
    "--size",
    size,
    "--bit-rate",
    String(bitRate),
    "--time-limit",
    String(timeLimitSeconds),
    remotePath,
  ];
  if (verbose) log(`starting screenrecord: adb ${args.join(" ")}`);
  const proc = spawn("adb", args, { stdio: ["ignore", "pipe", "pipe"], windowsHide: true });
  let stderr = "";
  proc.stderr.on("data", (chunk) => {
    stderr += chunk.toString();
  });
  proc.on("error", (error) => {
    stderr += `${error.message}\n`;
  });

  const start = Date.now();
  timing.start = start;
  await sleep(record.startupDelayMs ?? 900);

  let failure = null;
  let wallSeconds = 0;
  try {
    for (let i = 0; i < steps.length; i += 1) {
      await runStep(device, steps[i], i, timing, verbose);
    }
    wallSeconds = (Date.now() - start) / 1000;
  } catch (error) {
    failure = error;
  } finally {
    const stopResult = await stopScreenrecord(device, proc);
    if (verbose) log(`screenrecord stopped: ${JSON.stringify(stopResult)}${stderr ? ` stderr=${stderr.trim()}` : ""}`);
  }

  if (failure) {
    throw failure;
  }

  fs.mkdirSync(path.dirname(rawOutput), { recursive: true });
  try {
    adb(device, ["pull", remotePath, rawOutput]);
  } finally {
    try {
      adb(device, ["shell", "rm", remotePath]);
    } catch {
      // ignore cleanup failure
    }
  }
  return { rawPath: rawOutput, finalPath: finalOutput, wallSeconds };
}

function probeDuration(mediaPath) {
  const out = execFileSync(
    "ffprobe",
    [
      "-v",
      "error",
      "-show_entries",
      "format=duration",
      "-of",
      "default=noprint_wrappers=1:nokey=1",
      mediaPath,
    ],
    { encoding: "utf8", stdio: ["ignore", "pipe", "pipe"], windowsHide: true },
  );
  const seconds = Number.parseFloat(out.trim());
  if (!Number.isFinite(seconds)) throw new Error(`Could not read duration of ${mediaPath}`);
  return seconds;
}

function postprocessVideo(recording, config, verbose) {
  const post = config.postprocess ?? {};
  const { rawPath, finalPath, wallSeconds } = recording;
  if (post.enabled === false) {
    fs.renameSync(rawPath, finalPath);
    log(`postprocess disabled; saved raw recording ${finalPath}`);
    return;
  }

  const fps = post.fps ?? 30;
  const crf = post.crf ?? 20;
  const preset = post.preset ?? "medium";
  const rawDuration = probeDuration(rawPath);
  const padSeconds =
    post.padEndMs === undefined || post.padEndMs === "auto"
      ? Math.max(0, wallSeconds - rawDuration)
      : Math.max(0, Number(post.padEndMs) / 1000);
  const filter = `fps=${fps}` + (padSeconds > 0.04 ? `,tpad=stop_mode=clone:stop_duration=${padSeconds.toFixed(3)}` : "");
  if (verbose) {
    log(
      `postprocess: raw=${rawDuration.toFixed(2)}s wall=${wallSeconds.toFixed(2)}s ` +
        `pad=${padSeconds.toFixed(2)}s fps=${fps} crf=${crf}`,
    );
  }
  execFileSync(
    "ffmpeg",
    [
      "-y",
      "-hide_banner",
      "-loglevel",
      "error",
      "-i",
      rawPath,
      "-vf",
      filter,
      "-c:v",
      "libx264",
      "-preset",
      String(preset),
      "-crf",
      String(crf),
      "-pix_fmt",
      "yuv420p",
      "-movflags",
      "+faststart",
      "-an",
      finalPath,
    ],
    { stdio: ["ignore", "pipe", "pipe"], windowsHide: true },
  );
  if (post.keepRaw !== true) {
    fs.rmSync(rawPath, { force: true });
  }
  const finalDuration = probeDuration(finalPath);
  log(
    `postprocess: ${finalPath} (${finalDuration.toFixed(1)}s, ${fps}fps, padded final hold ${padSeconds.toFixed(1)}s)`,
  );
}

async function main() {
  const { configPath: argConfig, opts } = parseArgs(process.argv.slice(2));
  const configPath = argConfig
    ? path.resolve(process.cwd(), argConfig)
    : path.join(__dirname, "demo", "mediaclub-demo.json");
  const config = JSON.parse(fs.readFileSync(configPath, "utf8"));
  const device = opts.device ?? config.device ?? "emulator-5554";
  const output = path.resolve(process.cwd(), opts.output ?? config.output ?? "screenshots/demo.mp4");
  const pkg = config.package ?? "com.flo.mediaclub";
  const activity = config.activity ?? ".MainActivity";
  const steps = config.steps ?? [];
  if (!Array.isArray(steps) || steps.length === 0) {
    throw new Error("Config must contain a non-empty steps array");
  }

  log(`config: ${configPath}`);
  log(`device: ${device}${opts.noRecord ? " (dry run, no recording)" : ""}`);
  if (config.resetToHome !== false) {
    log("prelude: navigating app to home screen");
    await ensureHome(device, { ...config, package: pkg, activity }, opts.verbose);
  }
  const timing = { start: Date.now(), outputPath: output };

  if (opts.noRecord) {
    for (let i = 0; i < steps.length; i += 1) {
      await runStep(device, steps[i], i, timing, opts.verbose);
    }
    log(`dry run complete in ${((Date.now() - timing.start) / 1000).toFixed(1)}s`);
    return;
  }

  log(`recording -> ${output}`);
  const recording = await recordVideo(device, config, steps, timing, opts.verbose);
  try {
    postprocessVideo(recording, config, opts.verbose);
  } catch (error) {
    if (error && error.code === "ENOENT") {
      fs.renameSync(recording.rawPath, output);
      log(`ffmpeg/ffprobe not found; saved raw recording ${output}`);
    } else {
      log(`postprocess failed (raw recording kept at ${recording.rawPath}): ${error.message}`);
      throw error;
    }
  }
  const recordingWallSeconds = recording.wallSeconds;
  log(`done: ${output} (${recordingWallSeconds.toFixed(1)}s of recorded timeline)`);
}

main().catch((error) => {
  console.error(`demo-video failed: ${error.message}`);
  if (process.env.DEBUG || process.argv.includes("--verbose")) {
    console.error(error.stack);
  }
  process.exit(1);
});
