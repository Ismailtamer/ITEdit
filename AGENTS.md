# ITEdit: agent guide

Personal, sideloaded Android video editor (Kotlin + Jetpack Compose). Combines the best of VN, CapCut and
KineMaster with **no paywalls, no watermarks, offline-first editing**, and **$0 running cost**.
Distributed only as signed APKs on GitHub Releases, installed and updated by Obtainium. Never Play Store.

This file is the single source of truth for every coding agent (Claude Code, Claude Code GitHub Action, Jules).
Details live in `docs/`; read only the doc your task needs.

| Need | Read |
|---|---|
| Module map, data flow, risky decisions | `docs/ARCHITECTURE.md` |
| What to build next, task IDs, acceptance criteria | `docs/PHASE-2.md` (Phase 1 done: `docs/PHASE-1.md`) |
| CI, signing, versioning, Obtainium | `docs/RELEASES.md` |
| Editor layout, gestures, interaction rules | `docs/UX.md` |

## Hard rules
1. **$0 stack only.** Free/open-source libraries; free API tiers (Google AI Studio, OpenRouter `:free` models),
   local models (whisper.cpp, Ollama) or the clipboard bridge to the Claude Pro app. No paid SDKs, no analytics,
   no ads, no telemetry.
2. **Offline core.** Import, edit, preview, render, normalize audio: all on-device. Network is allowed only in
   the AI router, Google Fonts (catalog and font downloads), the free Arabic font list (raw GitHub TTFs), the font finder (fetches a web page the user pasted and downloads the fonts they pick), the free music/SFX library (Openverse, plus Jamendo and Freesound with the user's own key, and
   user-added GitHub catalogs; search and downloads), the open-source project template list and downloads (`TemplateCatalog`), the element/template catalog and its sticker downloads (`ElementLibrary`, cached for offline use)
   and optional model downloads and the link downloader (`LinkDownload.kt`: files and Cobalt servers the user chooses), behind explicit user action.
3. **No legacy FFmpegKit** (`com.arthenica:ffmpeg-kit-*`). FFmpeg is the LGPL `dev.ffmpegkit-maintained` build,
   used only inside `core:ffmpeg` (ARCHITECTURE.md). No GPL builds.
4. **No `EncryptedSharedPreferences`** (deprecated). Secrets: Tink AEAD keyed by Android Keystore + DataStore.
5. **Storage via SAF, Photo Picker and read-only MediaStore.** The in-app picker may use `READ_MEDIA_*` (and
   `READ_EXTERNAL_STORAGE` with `maxSdkVersion="32"`). Never `MANAGE_EXTERNAL_STORAGE`, never write permissions.
6. **Never commit signing material** (`*.jks`, passwords). CI reads them from repository secrets.
7. **Every dependency version lives in `gradle/libs.versions.toml`.** Do not hard-code versions in modules.

## Build facts
- AGP 9.5 with **built-in Kotlin**: never apply `org.jetbrains.kotlin.android`; never use kapt (KSP only).
- Kotlin 2.4.21, Gradle 9.8.2 (wrapper), JDK 21 to run Gradle, bytecode target 17.
- compileSdk 37.1, targetSdk 36, minSdk 29. Package `dev.itedit.app`.
- Room 3 (`androidx.room3`, KSP, bundled SQLite driver). Media3 1.11.x. Compose BOM 2026.12.00.

## Code rules
- Time is `Long` microseconds everywhere (Media3 unit). Frame/sample math only via `core:timeline` `TimeBase.kt`.
- Edits are pure functions returning a new immutable `Timeline` (`core:timeline` `Edits`). UI never mutates clips.
- Timeline invariants: cuts snap to frames; locked tracks never change; no overlaps on a track; ripple shifts
  every unlocked track equally.
- Any subtitle text coming from AI or clipboard must pass `SubtitleValidator.validateTextOnlyEdit`. Overwriting an
  existing subtitle track shows a diff before applying; brand-new translated tracks created by the one-tap wizard
  still pass `SubtitleValidator.validateTextOnlyEdit` and commit as one undoable edit.
- Pure logic goes in JVM modules (`core:timeline`, `core:subtitle`, `core:project`) with unit tests. Android modules stay thin.
- Long work (export, proxy generation, transcription) runs in a foreground service, one heavy job at a time.

## Commands
```bash
./gradlew :core:timeline:test :core:subtitle:test :core:project:test   # fast, no Android SDK
./gradlew test assembleDebug                        # what CI runs on every PR
```

## Workflow for agents
- One task ID from `docs/PHASE-1.md` per branch/PR. Branch name `p1-NN-short-name`. PR title starts with the ID.
- A PR must keep CI green and add tests for new pure logic. Do not disable or skip tests.
- Update the task's checkbox in `docs/PHASE-1.md` in the same PR.
- Do not bump dependency versions inside feature PRs; Dependabot PRs handle that.

## UI & 120fps Compose rules (Beta / NLE standard)
- **Hot vs. cold state separation:** Never read high-frequency clocks (`playheadUs`, `clockUs`, drag deltas, zoom scale) in top-level Composition scope. Pass lambda providers (`() -> Long`, `() -> Float`) and read them only in Layout (`Modifier.layout`, `Modifier.offset {}`) or Draw (`Modifier.graphicsLayer {}`, `Canvas`) phases.
- **Lifecycle & main-thread safety:** Use `collectAsStateWithLifecycle()` everywhere; never use `GlobalScope` or run I/O, bitmap decoding, or frame extraction on the Main thread.
- **Gesture exclusion & hit targets:** Apply `systemGestureExclusion()` on horizontal timeline trim/scrub areas so Android back-gestures don't hijack edge drags. Keep visual trim handles slim (`8–12.dp`) while keeping interactive hit targets `>= 48.dp`.
- **Draw-loop allocations & lazy lists:** Never allocate `Paint`, `Path`, `RoundedCornerShape`, `SimpleDateFormat`, or `Bitmap` inside draw loops or recomposing scopes; provide stable `key`s on `LazyRow`/`LazyColumn`. Use detent-only `HapticFeedback` and `Spring.DampingRatioNoBouncy` for toolbar/sheet morphs.
- **Quick device QA checklist on UI edits:** Check pinch-zoom jitter, edge back-gesture collision, rapid scrub stress, small/tall portrait fit, and foldable/landscape fit.
