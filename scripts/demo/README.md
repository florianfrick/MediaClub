# Demo video script

`scripts/demo-video.mjs` drives the Android app with `adb` and records the screen
with `screenrecord`, then normalizes the clip with `ffmpeg` (constant 30 fps,
yuv420p, faststart, and an auto-computed pad for the final static hold).

## Run

From the repository root:

```powershell
node scripts/demo-video.mjs
```

Defaults use `scripts/demo/mediaclub-demo.json` and write
`screenshots/mediaclub-demo-v1.10.mp4`. Useful options:

```powershell
node scripts/demo-video.mjs --no-record   # dry-run the clicks/timing without recording
node scripts/demo-video.mjs --verbose     # log coordinates and postprocess details
node scripts/demo-video.mjs --output screenshots/other.mp4
```

Before recording, the script navigates the app back to the home screen. The
emulator must already be signed in (it fails with a clear message if the app is
on the Sign in screen) and the home screen must show the club named by
`waitForHomeText` in the config (`Mcwee's Frisbee Team` for the current demo). Recording
starts after the home screen has loaded.

## Tuning the demo

Edit `scripts/demo/mediaclub-demo.json`:

- Each step has `comment`, an optional action (`tapAt`, `swipe`, `back`, ...),
  and timing in milliseconds (`hold`, `wait`). Increase `hold` to linger longer
  on a screen; increase `wait` to let a transition settle.
- `tapAt` coordinates are in the emulator's native pixels (`1440x3120` here).
  The club Charts scatter-plot point currently used is The Last Airbender at
  `[920, 1693]`; the personal Charts point is Abraham Lincoln: Vampire Hunter
  at `[873, 1625]`. Both charts sit below their filters and description, so
  re-check their bounds if the filter layout changes. Add more
  `{ "tapAt": [x, y], "wait": 700 }` + `{ "hold": ... }` pairs to click more
  points. Duplicate `uiautomator dump` bounds if the emulator resolution
  changes.
- `postprocess.padEndMs: "auto"` extends the last frame so the final static
  outro matches the recorded wall time; set a number in ms if you need a manual
  pad, or `postprocess.enabled: false` to keep the raw `screenrecord` file.
- Selector-based actions (`tapText`, `tapDesc`, `tapTextContains`, etc.) are also
  supported for one-off flows or dry runs, but each UI dump takes ~2 seconds, so
  the default fast demo uses `tapAt`.
