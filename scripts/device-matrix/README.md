# Device matrix & manual visual review

Repeatable, low-resource way for an agent (or human) to test Media Club across
several Android device classes and hand questionable screenshots to a human for
one-at-a-time review.

The runner starts **one emulator at a time**, runs tests, captures screenshots,
shuts the emulator down and deletes its temporary AVD before starting the next
profile. It uses only the existing debug/test APKs, `adb`, the Android SDK
`emulator`/`avdmanager`, and Node.js. No new Gradle modules or dependencies are
needed, and the screenshots stay in the git-ignored `screenshots/` directory.

## What lives here

| File | Purpose |
| --- | --- |
| `matrix.mjs` | Sequential emulator/connected-device runner: builds APKs once, boots each profile, runs tests + screenshot tour, pulls PNGs, applies automated heuristics, compares with a prior run, writes `manifest.json` and `run-report.md` |
| `profiles.json` | Device matrix profiles, `reviewSpotChecks` selection, and optional API 37 profile. Add profiles here |
| `lib/png.mjs` | Dependency-free PNG reader used for screenshot statistics and 32×32 visual fingerprints |
| `review.mjs` | Local-only review web server; stores verdicts in the run directory and keeps `review-summary.md` updated |
| `review-ui.html` | Single-at-a-time screenshot review browser UI (Pass/Fail/Unsure, notes, filters, zoom) |
| `README.md` | This runbook |

The visual tour itself is the instrumented test
`app/src/androidTest/java/com/flo/mediaclub/ui/DeviceMatrixVisualTest.kt`.
It renders deterministic in-memory fixtures (no backend, no network/Coil cover
downloads, fixed visible dates) and is skipped during normal
`connectedDebugAndroidTest` runs unless the matrix runner passes
`-e deviceMatrix true`. The existing Compose/JSON contract instrumentation tests
still run normally on every profile.

## Strategy

“All devices” is not finite; cover equivalence classes and escalate to real
devices for what emulators cannot reproduce.

1. **Visual tour + Compose accessibility audit on every profile** — 21 screen/state captures per theme:
   sign-in signed-out/error, username, My Clubs populated/empty, Notifications,
   Notification preferences, Public club preview, Ongoing, Club Archive, Charts,
   Item detail, Item detail progress/Questions/rating dialogs, Add media dialog,
   Club settings, Meetings calendar, My Library populated/empty, and Home
   settings — each in the light and dark Editorial/Carbon themes. Every capture
   also runs the shared Compose audit in `AccessibilityAudit.kt`: clickable
   controls must expose a spoken label (text, content description, or editable
   text) and a 48dp effective touch target clipped only when a scrolled node is
   outside the viewport.
2. **Normal instrumentation suite on every profile** — the existing Compose,
   JSON contract and cache tests catch functional/API-level regressions, and
   `AccessibilityTest.kt` guards labeled Switch rows, toggle behavior, and
   accessibility-audit-clean library/settings screens. `PaletteContrastTest` in
   the JVM unit suite guards WCAG text (4.5:1) and UI-control (3:1) contrast for
   both palettes.
3. **Automated screenshot triage** — flag blank/near-uniform renders, extreme
   brightness, tiny images, missing/failed captures, and changes versus the
   previous run.
4. **Small human review queue** — by default the browser review app presents
   only **automated flags plus two configured spot-check screenshots per
   profile** (`reviewSpotChecks` in `profiles.json`: currently
   `library_ongoing/light` and `library_charts/dark`). All other captures are
   auto-passed/not queued and remain available in the **All** tab. Change the
   list in `profiles.json` to pick different spot checks (or `[]` to queue only
   automated flags).
5. **Real-device/manual pass for Things Emulators Cannot Prove** — Chrome Custom
   Tabs Cognito sign-in, FCM/push and notification permission, OEM skin/insets/
   gesture navigation, TalkBack/accessibility, real tablet/foldable windowing,
   and performance/jank. Use `--connected` for an attached real device running
   the same instrumentation/screenshot tour, plus a deployed-path manual check
   with the `mediaclub-test` account (never print its password; see
   `AGENTS.md` and `.env`).

Current equivalence profiles in `profiles.json` (run by default):

- `compact_api34` — 360dp-wide compact phone (720×1280 @320dpi), API 34
- `compact320_api34` — narrow 320dp-wide phone (`wm size 640x1136`, density 320), API 34
- `tablet_api34` — large-screen Pixel Tablet, API 34
- `foldable_api34` — 6.7in foldable profile, API 34
- `phone_landscape_api34` — Pixel 6 forced landscape, API 34
- `phone_largefont_api34` — Pixel 6, API 34, 1.5× system font scale
- `phone_maxfont_api34` — Pixel 6, API 34, 2.0× maximum system font scale
- `legacy_api26` — Pixel 2 profile, Android 8.0 / API 26
- `phone_api33` — Pixel 6 profile, Android 13 / API 33
- `phone_api35` — Pixel 6 profile, Android 15 / API 35

These are emulator/AVD classes, not real hardware; use `--connected` for a
USB-debugging Pixel/Samsung/etc. when one is attached.

There is also an optional `phone_largefont_api37` profile (`enabledByDefault:
false`) for the installed Android 17/API 37 Play Store image. It is **not** in
the default run because on this machine's emulator 37.3.10 that system image
crashes SurfaceFlinger (`Assertion failed:
!rcEnc->featureInfo()->hasReadColorBufferDma`) during boot/install/testing,
with host/software GPUs and with `-GLDirectMem`/`-GLDMA` disabled. Try it with
`--profiles phone_largefont_api37` or `--all-profiles` after updating the
emulator/system image, or cover API 37 on a physical/cloud device (`--connected`).
It uses 4096 MB/4 cores because Android 17 + Play services is heavy.

Add more profiles rather than changing the runner: another API level, different
width/density, foldable, larger font, etc. `device` must be an id from
`avdmanager list device -c` (for example `small_phone`, `pixel_tablet`,
`pixel_6`, `pixel_7_pro`, `6.7in Foldable`). `packageId` must match an
installed `system-images;<api>;<tag>;<abi>` SDK package. `orientation` is
`portrait`, `landscape`, or `auto`; `fontScale` is applied to the ephemeral
emulator only. Optional fields: `wmSize` / `wmDensity` (adb size/density
overrides), `memoryMb`, `cores`, `emulatorArgs` (array appended to the emulator
command), and `enabledByDefault: false` to keep a profile out of the default run
unless requested (`--profiles <id>` or `--all-profiles`). Top-level
`reviewSpotChecks` lists `<screenId>/<theme>` entries shown in the manual queue
per profile. `--list-profiles` shows installed/missing images, optional status,
and the exact `sdkmanager` install command.

## Quick start (agent runbook)

Run from the repository root. PowerShell shown; use `node` the same way on
macOS/Linux.

```powershell
# 0. Optional: see profiles and whether their system images are installed.
node scripts/device-matrix/matrix.mjs --list-profiles

# 1. Validate the plan without booting/downloading anything.
node scripts/device-matrix/matrix.mjs --dry-run

# 2. Fast smoke of one profile first (builds APKs once).
node scripts/device-matrix/matrix.mjs --profiles compact_api34

# 3. Full matrix (sequential; one emulator at a time).
node scripts/device-matrix/matrix.mjs

# Shortcuts for iteration:
#   --no-build                         reuse existing debug + androidTest APKs
#   --profiles compact_api34,tablet_api34
#   --all-profiles                     also include enabledByDefault:false profiles
#   --no-tests                         visual screenshots only
#   --no-screenshots                   instrumentation tests only
#   --baseline <runDir> / --no-baseline
#   --keep-avd                         keep temporary AVDs (uses disk)

# 4. Give the run to the human reviewer.
node scripts/device-matrix/review.mjs --run "screenshots/device-matrix/<runId>" --open
```

The matrix writes:

```
screenshots/device-matrix/<runId>/       (git-ignored; never commit)
  manifest.json                          machine-readable profiles, issues, entries, flags, baseline diffs
  run-report.md                          short summary for agents/humans
  devices/<profileId>/<screen>__<theme>.png
  logs/<profileId>-functional.txt        normal instrumentation output
  logs/<profileId>-visual.txt            screenshot tour instrumentation output
  logs/<profileId>-logcat.txt            last 2000 logcat lines
  logs/<profileId>-emulator.log          emulator process output
  review-state.json                      created by review.mjs; one record per screenshot
  review-summary.md                      created/updated by review.mjs after every verdict
```

The runner prints the run directory and the exact review command. Exit codes:

- `0` — all executed profiles passed instrumentation + visual capture. This does
  **not** mean visual review is done; flagged/changed screenshots still need the
  human review step.
- `1` — build failure, profile/test/capture failure, or no profile completed.
- `2` — usage/config error (unknown option/profile, missing SDK, etc.).

## Manual checks and the review GUI

After the matrix finishes, tell the user the run ID, point them to
`run-report.md`, and start the review app for them (or give them the command).
Do not fill in Pass/Fail verdicts on the user's behalf.

```powershell
node scripts/device-matrix/review.mjs --run "screenshots/device-matrix/<runId>" --open
```

- Binds only to `127.0.0.1` on an available port, serves `review-ui.html` and the
  PNGs, opens the default browser unless `--no-open` is used, and keeps running
  until Ctrl+C.
- Default queue is **Needs review**: automated flags plus the configured
  per-profile spot checks that have no verdict yet. Tabs: Needs review /
  Flagged / All / Failed / Unsure / Passed. Screens with no automated flag and
  no spot-check are **auto-passed** (not queued) but remain in **All**.
  Header progress counts only the manual queue and labels auto-passed captures.
- Shows one screenshot at a time with profile/device/API/orientation/font scale,
  pixel size, screen/theme, review reason, automated flags, and baseline diff.
- Keyboard: **P** = Pass and advance; **F** = Fail (stays on item);
  **U** = Unsure (stays on item); **←/→** or **B/N** = browse; **Z** or click
  image = toggle fit/1:1; **Esc** = leave note field; in note **Ctrl+Enter** =
  save and leave field. Notes auto-save after 700 ms or on blur.
- Every verdict is written to `<runDir>/review-state.json` atomically; the
  browser reload resumes progress. `<runDir>/review-summary.md` is always
  regenerated with manual-queue progress, auto-passed count, and per-verdict
  lists. “Clear verdict” removes the verdict and note for the current screenshot.
- Review rubric: no clipped/ellipsized/overlapping text, buttons and labels fit
  at this width and font scale, dialogs/sheets stay on-screen, light/dark theme
  and accent roles look intentional, alignment/spacing matches the shared
  Editorial Paper / Carbon Forest conventions, images/empty states are not
  broken or blank. Use **Unsure** and a note if something needs a second look.

Automated flags are intentionally conservative and only catch obvious failures
plus regressions:

- `blank_or_near_uniform`, `very_dark`, `very_bright`, `too_small` — failed or
  broken render, bad capture, wrong viewport.
- `analysis_error` — PNG could not be decoded.
- `changed_vs_baseline` — pixel hash/dimensions changed versus the comparison
  run; manifest records the 32×32 fingerprint distance. Use the baseline diff
  to focus review on changes, but still do a full manual pass on a fresh app
  version/brand pass.
- Profile `status: failed` / `issues` — instrumentation or capture failure;
  read `logs/` and `run-report.md` before asking for review.

Baseline selection: by default the runner compares with the most recent earlier
run directory under `screenshots/device-matrix/`; override with
`--baseline "<runDir>"` or disable with `--no-baseline`. First run has no
baseline. Profiles/entries absent from the baseline simply have no comparison.
Date/time-dependent captures (`meetings`) and full-device dialog captures
(which include the status bar/system clock) are marked `dynamic` and skipped
from baseline comparison so they do not flag every minute/day; they still run
automated blank/brightness heuristics and are always viewable under **All**.

## Resource limits and safety

- **One emulator at a time** is enforced by sequential `await` + `finally`
  shutdown; do not start the matrix while another emulator/build is using lots of
  CPU/RAM if the machine is constrained. Close Android Studio emulators first
  when practical. The runner picks a free emulator port, uses `-no-window
  -no-audio -no-boot-anim` plus the profile's `memoryMb`/`cores` (defaults 2048 MB
  and 2; the API 37 Play Store profile uses 4096 MB/4 because Android 17 + Play
  services is heavy), and shuts each emulator down with `adb emu kill` in
  `finally` even if a test/profile fails. If memory is tight, lower/remove the
  API 37 profile or run it alone with `--profiles phone_largefont_api37`.
- Temporary AVDs are named `mediaclub-dm-<profileId>-<pid>`; they are deleted
  after each profile unless `--keep-avd`. It never touches the user's existing
  AVDs (e.g. `Virtual_Pixel_7_Pro`). On a crash, clean leftovers with:
  `adb -s emulator-5554 emu kill` and
  `avdmanager delete avd -n mediaclub-dm-<profileId>-<pid>` (or remove only the
  `mediaclub-dm-*` AVD in Android Studio's Device Manager after checking).
  `matrix.mjs` retries deletion and falls back to removing only its own
  `mediaclub-dm-*` temp AVD files if the emulator held the lock briefly.
- System images are **not downloaded automatically** (hundreds of MB/GB and
  potentially slow on this PC). Missing images are skipped with the exact
  `sdkmanager "system-images;..."` command in `profile.skipReason`; ask the user
  before downloading a new image. Installed images on this machine:
  `system-images;android-26;default;x86_64`,
  `system-images;android-33;default;x86_64`,
  `system-images;android-34;default;x86_64`,
  `system-images;android-35;default;x86_64`, and
  `system-images;android-37.0;google_apis_playstore;x86_64`.
- Check acceleration with `emulator -accel-check` (WHPX works here). If no
  emulator can boot, use `--connected` with a USB-debugging device instead of
  fighting the emulator:
  `node scripts/device-matrix/matrix.mjs --connected --serial <adb-serial>`
  (connected mode installs debug/test APKs and runs the same tests/captures,
  but does not change the device's orientation/font settings).
- No cloud deploy, no secrets, no real user data. Test fixtures are in-memory.
  The screenshots can still contain UI text; keep them in `screenshots/`
  (ignored) and don't commit them.
- Debug APK only: screenshot pulling uses `adb exec-out run-as
  com.flo.mediaclub`, which requires the debuggable debug build.

## What this does not cover (manual follow-up)

- **Real auth (manual for the current matrix — not because credentials are
  missing):** the dedicated `mediaclub-test` Cognito user and
  `MEDIACLUB_TEST_PASSWORD` in the git-ignored `.env` are available for
  deployed-path checks. This matrix still does not automate sign-in because:
  the default `:app:assembleDebug` build uses `AUTH_MODE=dev` / the
  `X-Dev-User-Id` stub and has no sign-in; the screenshot tour renders screens
  with in-memory fixtures in a Compose test activity rather than launching
  `MainActivity`; and real sign-in runs through Cognito **Managed Login in
  Chrome Custom Tabs** using authorization-code + PKCE. The public Android app
  client has `USER_PASSWORD_AUTH` and `ADMIN_USER_PASSWORD_AUTH` disabled, so a
  script cannot exchange the account name/password directly for tokens.
  Automating it later needs a cloud-configured debug APK (`mediaclub.authMode=cognito`
  plus deployed API/Cognito domain/client values), a **Chrome/Custom Tabs
  capable** emulator or physical device (the reliable API 34 matrix image is
  `default` and has no Chrome; the installed API 37 Play Store image currently
  crashes SurfaceFlinger on this emulator), and UI automation that drives the
  Managed Login page. Any such script must read `MEDIACLUB_TEST_PASSWORD` only
  from `.env` at runtime, never print/log/store the password in artifacts, use
  only disposable `smoke-*` data, delete only rows it created, and never delete
  the Cognito user or clear/revoke pre-existing club/member data (see
  `AGENTS.md`). Until then, do one manual email/password Managed Login check
  against the deployed stack on a Chrome-capable emulator or real device with
  the `mediaclub-test` user; Google federation, push/FCM, and the remaining
  device checks stay manual as well.
- **Push/notifications**: FCM token registration, Android 13+ permission
  prompt, foreground/background notification delivery, payload routing.
- **OEM/system UX**: Samsung/Xiaomi/Pixel skins, gesture nav, display cutouts,
  edge-to-edge insets, multi-window/foldable transitions, manual TalkBack/
  Accessibility Scanner walkthroughs (the automated audit covers labels, touch
  bounds, Switch semantics, and 2.0x font layout, not spoken order or real OEM
  accessibility services), performance/jank.
- **Native platform/date dialogs**: the visual tour now covers progress,
  Questions, rating, Add media, club settings, notifications/preferences,
  public preview, empty states, username, and meetings calendar. The shared
  add/edit-meeting date-picker dialog and other platform dialogs are not in the
  tour because they contain live date widgets; add them with deterministic
  handling if needed.

## Troubleshooting

- `--list-profiles` shows `MISSING`: install the image (after user approval):
  `sdkmanager "<packageId>"`; accept licenses if prompted, then rerun.
- Emulator/boot timeout: close other heavy apps; try
  `--gpu swiftshader` (software, slower), `--gpu host`, or `--gpu auto`; check
  `emulator -accel-check`; use `--connected` on a real device. If an Android 17 /
  API 37 Play Store image crashes SurfaceFlinger (`hasReadColorBufferDma`), keep
  that optional profile disabled or cover API 37 with a real/cloud device until
  the emulator/image is fixed.
- `avdmanager`/emulator not found: ensure `ANDROID_HOME` (or `ANDROID_SDK_ROOT`)
  points at the Android SDK with `emulator`, `cmdline-tools/latest`, and
  `platform-tools`.
- `adb install` fails with `INSTALL_FAILED_UPDATE_INCOMPATIBLE`: uninstall the
  debug app from that ephemeral emulator (`adb -s <serial> uninstall
  com.flo.mediaclub` and `com.flo.mediaclub.test`) or let the temp AVD be
  recreated; never uninstall apps from the user's personal device without
  permission.
- Visual test fails / missing screenshots: read
  `logs/<profileId>-visual.txt` and `logs/<profileId>-logcat.txt`. The tour
  catches per-screen errors and writes its manifest before failing, so partial
  screenshots may still be present. If `DeviceMatrixVisualTest` is changed,
  compile with `.\gradlew.bat :app:assembleDebugAndroidTest` before running.
- Review server port/browser: default uses a free port; pass `--port 4173` if
  desired. To restart later, use the same `--run` path; verdicts are on disk.
