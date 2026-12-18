# ITEdit Cutting-Edge Studio UX & AI Engine Design

**Date:** 2026-12-18  
**Repo:** `Ismailtamer/ITEdit` (baseline: `main` @ `016cf64`, `v0.1.365`)  
**Status:** Ready for user approval (builder review complete)

---

## 1. Intent & The Why

The user's primary daily workflow in `ITEdit` is creating visually striking, captioned, multi-language translated videos/audios and animating enhanced high-resolution photos with Ken Burns and 2.5D parallax.

Today `ITEdit` already packs 70+ editor tools, but three structural gaps hold it back from feeling as fast and polished as CapCut or VN:
1. **Captioning & translation are noticeably slower than VN/CapCut** because cloud ASR uploads raw uncompressed 16 kHz WAV (7.7 MB raw / ~10.2 MB Base64 per 4-minute window), skips silence only on local Whisper (not cloud), sleeps `3.1s` between pieces, decodes/uploads sequentially, and forces multi-language translation into serial chunk-by-chunk runs blocked behind manual review gates.
2. **Photos lack true high-resolution upscaling and direct-manipulation motion UX:** Ken Burns and 2.5D parallax (`Depth Anything 3 Small` on LiteRT GPU) exist in `MotionSheet.kt`, but low-res photos look soft when zoomed 2–3× because there is no on-device super-resolution upscaler, and Start/End framing relies on sliders instead of pinching/dragging directly on the live preview.
3. **Text, bilingual captions, and timeline ergonomics feel crowded and fragile:** Translated multi-language subtitle tracks cannot render simultaneously in preview or export (`Captions.primaryTrack` renders only one track); titles lack word-by-word kinetic effects; portrait preview (`420.dp` max) plus dual utility rows (`~80.dp`) crushes the timeline; and several P0/P1 bugs (`editClip` stale closure, `WhisperEngine` native UAF, `TrackEditor` inverted Y, `hqdn3d` GPL filter crash, missing `HeavyJobGate`) undermine reliability.

---

## 2. Goals, Non-Goals & Anti-Goals

### Goals
- **CapCut/VN-class Caption & Translate Speed:** Cut cloud auto-caption + multi-language translation wall-clock time by **3–6×** on 1–10 minute videos while preserving or improving Arabic + multilingual accuracy.
- **One-Tap Bilingual & Styled Subtitles:** Generate source captions + 1–N translated tracks + studio visual style in one streamlined wizard, with **simultaneous bilingual rendering** (e.g., primary bottom + secondary top) in both preview and export.
- **On-Device AI Photo Super-Resolution + Live 2.5D Studio:** Upscale low-res photos 2×/4× offline using `ITEdit`'s existing LiteRT GPU runtime before Ken Burns/2.5D zoom, frame Ken Burns directly on the preview canvas, and offer one-tap "Upscale + 2.5D Pop" presets.
- **Cutting-Edge Text & Subtitle Effects:** Bring kinetic `WordFx`, Smart Auto-Emphasis (highlighting key words per line), curated Arabic/Latin studio templates, and fast Transcript Quick-Edit to captions and titles.
- **Decluttered, Tactile Studio Workspace:** Reclaim portrait timeline height, eliminate overlay occlusion and gesture misfires, replace raw Unicode/emoji fallbacks with Material Symbols, and ship zero P0 regressions while staying conflict-free with Claude's active PRs.

### Non-Goals
- No paid cloud SDKs, no subscriptions, no telemetry, no Play Store distribution (`AGENTS.md` Hard Rule #1).
- No full standalone Photo Gallery / Photoshop clone (`M4` Image Studio remains separate from video-project photo enhancement).
- No rewriting `core:timeline`, `Media3 Transformer`, or `Theme.kt` from scratch—build on existing immutable `Timeline`, `CaptionRenderer`, `LiteRT`, and dark neutral + amber visual identity.

### Anti-Goals (Failure even if technically working)
- **Adding more top-level clutter or extra modal taps** to reach everyday caption/text/photo actions.
- **Preview-vs-Export drift:** Any new bilingual caption layout, upscaled photo, 2.5D parallax move, or kinetic title effect MUST render identically in `PlayerSurface` preview and exported MP4.
- **OOM or ANR on mid-range arm64 phones:** Tiled GPU/CPU super-resolution and multi-language captioning must stay bounded in memory and run heavy work inside `HeavyJobGate`-coordinated foreground services.
- **Breaking Claude's active PRs:** Work must respect file-ownership swimlanes (especially PR #146 `N-09 AI cutout` until merged).

---

## 3. Constraints

- **`$0` offline-first stack (`AGENTS.md`):** On-device downloadable open-license models (LiteRT `.tflite`, `whisper.cpp`, `sherpa-onnx`, ML Kit) + user's own free-tier API keys (Gemini Flash, Groq, OpenRouter `:free`, Cohere, Ollama, Claude clipboard bridge).
- **Existing runtimes only (no new heavy native SDKs):** Reuse `com.google.ai.edge.litert:litert` + `litert-gpu` (`2.3.0`), `sherpa-onnx` (`2.0.4`), `whisper.cpp`, `media3` (`1.11.1`), `ffmpeg-kit-full` (`8.1.9` LGPL), and `lottie` (`6.7.1`) already pinned in `gradle/libs.versions.toml`.
- **LGPL FFmpeg boundary:** All FFmpeg filter graphs must use LGPL filters only (fix `hqdn3d` → `atadenoise`), isolated in `core:ffmpeg`.
- **Subtitle safety (`AGENTS.md` Code Rule #4):** Every AI edit that **overwrites an existing subtitle track** passes `SubtitleValidator.validateTextOnlyEdit` and shows a diff before applying. Brand-new translated tracks created by the one-tap **Caption + Translate + Style** wizard still pass `SubtitleValidator.validateTextOnlyEdit`, then land directly on the timeline as one undoable edit (with an immediate "Edit lines" shortcut) so the workflow matches CapCut/VN speed without touching the original track. Update `AGENTS.md` Code Rule #4 wording to reflect this scope explicitly.
- **Build facts:** AGP 9.5 built-in Kotlin, Kotlin 2.4.21, KSP only, `arm64-v8a`, `minSdk 29` / `targetSdk 36` / `compileSdk 37.1`, pure logic in JVM modules (`core:timeline`, `core:subtitle`, `core:project`, `core:ai`) with unit tests.

---

## 4. Approaches Considered

| Approach | Summary | Tradeoff | Decision |
|---|---|---|---|
| **Option 1: Studio-Grade Core + Out-of-the-Box Workflows** | Overhaul the 3 flagship workflows (Turbo Captions/Translate, AI Photo Upscale + Direct-Canvas 2.5D/Ken Burns, Kinetic Bilingual Text Studio) + decluttered timeline UX in 3 coordinated waves on top of existing architecture. | Multi-wave delivery, but ships usable gains every wave and coordinates cleanly with Claude's active PRs. | **Selected (enriched with Option 3's AI-native features)** |
| **Option 2: Speed & Polish Only (No New AI Models)** | Speed up captions/translate and polish existing UI without adding neural photo super-resolution or new AI workflows. | Fastest turnaround, but low-res photos still blur under 2–3× Ken Burns/2.5D zoom and misses AI-native features the user considers essential. | Rejected (user confirmed AI models/tools are essential) |
| **Option 3: Full Workspace Rewrite First** | Rewrite `EditorScreen` (1,054L) and `EditorViewModel` (1,929L) into a brand-new docked studio shell before adding features. | Highest short-term conflict risk while Claude is actively merging PRs into `EditorScreen`/`EditorViewModel`. | Best ideas (Smart Auto-Emphasis, Transcript Quick-Edit, docked ergonomics) folded into Option 1's Waves 2–3 |

---

## 5. Detailed Design

### Pillar 1: Turbo Auto-Caption & Multi-Language Translation Engine

#### 1A. Fixing the Speed Bottlenecks (Target: 3–6× faster end-to-end)
1. **Compressed Cloud Audio Encoding (8–10× smaller payloads):**
   - Replace raw 16 kHz PCM WAV (`SpeechToText.kt:193`, ~7.7 MB per 4 min) with **mono 16 kHz 32–48 kbps AAC/M4A** (via Android `MediaCodec` AAC encoder or `core:ffmpeg` fast encode — ~0.9 MB per 4 min) for Gemini (`inline_data` `audio/mp4`) and Groq/OpenAI-compatible `audio/transcriptions` (`file.m4a`). Keep WAV fallback only for custom `AddedEngine` servers that reject `.m4a`.
2. **Silence Skipping for Cloud Engines Too:**
   - Apply `Transcripts.skipSilence(pcm)` before cloud upload (currently only in `CaptionService.local()`, line 239) and remap returned timestamps via `speech.restore(...)`. Eliminates uploading and transcribing dead air/music intros.
3. **Pipelined Decode + Adaptive Cloud Concurrency:**
   - Run audio decoding of window `N+1` asynchronously on `Dispatchers.IO` while window `N` is transcribing/uploading.
   - Replace the unconditional `CLOUD_GAP_MS = 3_100L` sleep (`CaptionService.kt:278`) with a **per-provider rate-budget limiter** (e.g., Groq/Gemini burst up to 2 concurrent windows with automatic exponential backoff on HTTP 429, falling back to serial spacing only when throttled).
4. **Parallel Translation & One-Tap Multi-Language Commit:**
   - In `CaptionAiController.kt`, run independent 120-cue chunks with bounded concurrency (`maxConcurrency = 2`, adaptive exponential backoff on HTTP 429) and run multiple target languages in parallel.
   - **One-tap wizard commit (user decision):** Brand-new translated tracks generated by the wizard pass `SubtitleValidator.validateTextOnlyEdit`, then commit directly onto the timeline in one atomic undoable edit (with a toast/chip shortcut to open the Transcript Editor immediately). Overwriting an existing track still opens the diff review screen.
   - **No-cloud-key fallback:** When the user has no cloud LLM key configured, the wizard's `Also translate to` option routes automatically to on-device ML Kit (`GoogleTranslate`, already bundled) so one-tap translation works completely offline. Clipboard-bridge translation remains available in AI Tools rather than blocking the one-tap wizard.
5. **Offline ASR Optimization (Engineering Call):**
   - Keep `whisper.cpp` (with P0 `ReentrantReadWriteLock` UAF fix in `WhisperEngine.kt`) plus pipelined decode-while-transcribing and ML Kit GenAI Speech for offline Arabic + multilingual support. **Do not** add Sherpa-ONNX SenseVoice/Moonshine in Wave 0 because neither supports Arabic in standard `sherpa-onnx 2.0.4` releases; instead focus Wave 0 speed wins on compressed AAC cloud uploads + cloud silence-skip + parallel chunk/multi-language translation, which benefit Arabic and English equally.

#### 1B. One-Tap "Caption + Translate + Style" Wizard (Out-of-the-Box UX)
```text
┌─────────────────────────────────────────────┐
│  Auto Captions Studio                   [✕] │
├─────────────────────────────────────────────┤
│  Engine: [⚡ Gemini Flash (Fast) ▾]  [Keys] │
│  Spoken: [Auto-detect ▾]                    │
│  Also translate to:                         │
│   [+ Arabic (MSA)] [+ Arabic (Egy)] [+ EN]  │
│  ─────────────────────────────────────────  │
│  Display: ( 1 Language )  (● 2 Stacked )    │
│  Style presets [Arabic] [English] [Bilingual]│
│   ┌────────┐ ┌────────┐ ┌────────┐          │
│   │ Arabic │ │ Bilingual│ │ Word  │  →      │
│   │ Bold ★ │ │ Stack  │ │ Pop    │          │
│   └────────┘ └────────┘ └────────┘          │
│  [✓] Auto-emphasize key words  [ ] Speakers │
│                                             │
│  [ ⚡ Generate & Drop on Timeline (~8s) ]   │
└─────────────────────────────────────────────┘
```
- Selecting 1+ target languages + a visual style preset runs **Transcribe → Translate → Auto-Emphasis (optional) → Apply Style** in one atomic pass and **drops the tracks straight onto the timeline** (with 1-tap Undo and an immediate "Quick edit" button), showing live stage + percentage via `ProgressLine`.
- **Simultaneous Bilingual Rendering (Preview + Export Parity — User Decision):**
  - Update `Captions.primaryTrack(doc)` to respect `!track.muted`.
  - Provide an explicit **1-Language vs. 2-Language (Bilingual)** toggle right in the wizard and `CaptionPanel` (plus optional **Stacked bottom** vs. **Split top/bottom** layout choice).
  - **Default Bilingual Layout = Stacked Together at Bottom:** Primary language sits at the bottom (`positionY`), and the secondary translation track stacks directly above it using measured layout height + clean padding so lines never collide in `CaptionOverlay` (preview), `CaptionHandles` (drag hit-testing), or `CaptionBurnIn` (export).
  - When a user generates 2+ translations at once (3+ subtitle tracks total), Track 1 + Track 2 stay unmuted (visible stacked) and Track 3+ default to **muted** so the screen stays clean until the user unmutes/switches tracks.

---

### Pillar 2: AI Photo Studio — On-Device Super-Resolution + Direct-Canvas Ken Burns & 2.5D Parallax

#### 2A. On-Device `$0` AI Photo Super-Resolution (2× / 4×)
- **Inference Engine:** Reuse `com.google.ai.edge.litert:litert` + `litert-gpu` (`2.3.0`) already in `core:media` (same pattern as `DepthEstimator.kt`).
- **Model:** Downloadable on-demand FP16 LiteRT super-resolution model (e.g., **Real-ESRGAN x2/x4 Compact or QuickSRNet-Large FP16 `.tflite`** from `litert-community`, ~5–18 MB, Apache-2.0/BSD, SHA-256 verified on download).
- **Tiled Memory-Safe Pipeline (`PhotoUpscaler.kt` in `core:media`):**
  - Process photos in overlapping `256×256` tiles with `16px` feathered blend overlap so even 12 MP → 4K upscaling runs smoothly on mid-range arm64 phones without OOM, capped at configurable target (`2×`, `4×`, max `3840px` long edge).
  - Run asynchronously in `ClipJobService` (coordinated by `HeavyJobGate`), offering a **pre-apply split Before/After comparison** inside the Enhance tab and committing via standard `ClipProcessing.apply()` (saving to `files/processed/` with normal Undo—zero `Model.kt` schema changes and zero PR #146 conflict).
  - **Resolution budget (Engineering Call):** Ken Burns zoom and normal photo preview/export use the full upscaled 4K (`3840px`) image for razor-sharp zoom; `ParallaxLayers.MAX_SIDE` remains capped at `1920px` so 4 RGBA depth layers stay around ~33 MB instead of ~132 MB (preventing GPU/bitmap OOMs on mid-range phones while still benefiting from cleaner upscaled detail).
- **Smart Out-of-the-Box Trigger:** When a user applies Ken Burns (`zoom > 1.3×`) or 2.5D Parallax to a photo whose resolution is below `1.5×` the project export resolution, show a subtle one-tap banner pill: **`✨ Low-res photo — Upscale 2× for crisp zoom`**.

#### 2B. Live-Canvas Photo Motion Studio (Ken Burns + 2.5D Parallax)
```text
┌─────────────────────────────────────────────┐
│        ┌─────────────────────────┐          │
│        │  ╔═══════════╗  (End)   │  ← Pinch │
│        │  ║  Subject  ║          │    & drag│
│        │  ╚═══════════╝          │    boxes │
│        │ ┌─────────────────┐     │    live! │
│        │ │     (Start)     │     │          │
│        │ └─────────────────┘     │          │
│        └─────────────────────────┘          │
├─────────────────────────────────────────────┤
│ [Ken Burns] [2.5D Parallax] [✨ Enhance/HD] │
│ ─────────────────────────────────────────── │
│ Quick Recipes:                              │
│ [✨ HD + 2.5D Pop] [🎬 Slow Zoom] [🌀 Orbit]│
│                                             │
│ Start / End toggle · [Swap] · [▶ Preview]  │
│ Easing: (Smooth) (Ease In) (Out) (Linear)   │
│ Strength ──●──────  Depth Focus ────●────   │
└─────────────────────────────────────────────┘
```
- **Direct-Canvas Framing for Ken Burns:** Replace blind `cx`/`cy`/`zoom` sliders with interactive **Start (amber) and End (cyan) crop frames** overlaid directly on the live preview (`PhotoMotionOverlay`), draggable & pinchable with center/rule-of-thirds snap guides and a toggleable slider drawer for fine numeric tweaking.
- **Next-Level 2.5D Parallax:**
  - Keep existing `CameraMove.VERTIGO`, `ORBIT`, and `SWAY` math untouched for saved-project compatibility, and add three genuinely new moves: **Gentle Handheld Drift** (`HANDHELD_DRIFT`), **Subject Pop-Out** (`SUBJECT_POP_OUT`), and **Beat-Synced Pulse** (`BEAT_PULSE`, subtle zoom/parallax kick aligned to beat markers).
  - Decouple `SUBJECT_POP_OUT` behind a `SubjectMatteProvider` interface (uses Depth Anything 3 foreground thresholding out of the box and automatically upgrades to `N-09`'s segmentation matte once PR #146 merges—no Wave 2 hard block).
  - Allow **scrubbing the motion progress (`0%..100%`)** directly inside the docked Photo Motion panel without closing it.

---

### Pillar 3: Cutting-Edge Text & Subtitle Studio + Out-of-the-Box Features

1. **Kinetic Word-Sync Animations on Titles (`P3-06d`):**
   - Extend `TitleRenderer` + `TextPanel` to support the same high-impact word animations (`Pop`, `Highlight Pill`, `Karaoke Fill`, `Slide Up`, `Typewriter`, `Bounce`, `Blur Reveal`) with BiDi/Arabic shaping parity via Android `StaticLayout` / HarfBuzz.
2. **Smart Auto-Emphasis (Out-of-the-Box AI Feature):**
   - Optional toggle during captioning or in `CaptionPanel`: asks the active AI engine (or local heuristic for offline) to identify 1–2 emphasis word indices per caption cue.
   - **Storage (Engineering Call):** Store emphasis as separate additive metadata (`captionEmphasis: Map<String, Set<Int>>` in `ProjectDocument`, propagated cleanly across `Captions.setText`/split/prune) so `doc.captions` stays pure plain text—keeping SRT/VTT/ASS exports, Find & Replace, `CaptionWords`, and `SubtitleValidator` 100% clean and backwards-compatible. Users can also tap any word in `CaptionPanel` to toggle emphasis manually. Emphasized words automatically render in the style's accent color, +12% scale, or highlight pill.
3. **Language-Grouped Studio Templates & Bundled Offline Fonts (User Decision + Engineering Call):**
   - Group both **Caption/Title Presets** and **Fonts** by language—prominently **Arabic**, **English**, and **Bilingual (AR + EN)** (plus Other/All).
   - **Bundled offline studio fonts (Engineering Call):** Bundle 4 free OFL fonts (~2.5 MB total) in `assets/fonts/` via a lightweight `asset:` font key loader in `FontLibrary`: **Cairo** + **IBM Plex Sans Arabic** (Arabic) and **Inter** + **Montserrat** (English), so language-grouped studio presets (*Arabic Modern Bold*, *Arabic Cinema*, *Hormozi Pop*, *Glass Pill*, *Neon Glow*, *Bilingual Bottom Stack (AR + EN)*, *Documentary Lower Third*) look studio-grade immediately offline. Applying a language-grouped preset applies its paired font unless the user locks their custom font.
   - Optimize `CaptionStyleLibrary` and `TextPanel.AnimationTab` to read `clockUs` inside Canvas draw phase only (eliminating 60–120 Hz full-tree recompositions).
4. **Transcript Quick-Edit & Rough-Cut Drawer (`N-14` lite):**
   - Upgrade `CaptionPanel`'s list view into a clean **Transcript Editor**:
     - Tap any word/line to jump playhead & edit inline with **live video preview** (`panel.override`).
     - Multi-track switcher chip row at the top of `CaptionPanel` so users can edit any translated language lane (not hardcoded to `primaryTrack`).
     - Optional **"Trim clip with line"** action (deleting a filler/mistake line ripples out that segment on the main track via `Edits`).

---

### Pillar 4: Decluttered Studio Workspace, Gestures & P0 Stability

1. **Reclaim Portrait Workspace (`EditorScreen.kt` + `TimelineView.kt`):**
   - Cap portrait preview height proportionally (`(screenHeightDp * 0.34f).dp.coerceIn(180.dp, 300.dp)` instead of `420.dp`).
   - Consolidate the dual utility pill rows (`AspectRatio` + Smart Timeline) into **one compact utility row** (replacing the 5 ratio pills with a single `Ratio: 9:16 ▾` dropdown `ToolPill`), and **hide it completely** when `CaptionPanel`, `TextPanel`, or `PhotoMotionPanel` is docked open.
   - Add `bottomOverlayPadding` to `TimelineView` so lower lanes and `+ Lane` scroll cleanly above `QuickBubble` / `MultiSelectBar`.
   - Fix `TextPanel` missing `.imePadding()` + Undo/600ms debounce race, and fix 360dp horizontal overflows in `MultiSelectBar`, `CaptionList`, and `CaptionStyleLibrary`.
2. **Precision Timeline & Preview Gestures:**
   - Fix **P0 stale `editClip(doc)` closure** and stale `mainTrackId` closure.
   - Expand trim handle hit radius to `24.dp` with nearest-edge resolution (fixes narrow-clip right-trim), centered grip visuals, live preview frame seek on trim, floating duration badge, amber snap line, and dual-edge move snapping.
   - Guard `Phase.TAP` in multi-select mode; add `touchSlop` to `LayerGestures` so tapping never triggers micro-drag undo steps or double-tap play/pause stutter.
   - Tiered `BackHandler` (`CaptionPanel` → `TextPanel` → `MultiSelect` → `SelectedClip` → `close()`), full-height non-overlapping `24.dp` `TrackHeader` `⋮` button, and Material Symbols replacing all 15+ raw Unicode/emoji fallbacks in `AppIcons.kt` + accessibility `contentDescription`s.
3. **Reliability & Parallel Claude Orchestration:**
   - Fix P0s identified in audit (`WhisperEngine` lock, `FfmpegArgs` LGPL `atadenoise`, `HeavyJobGate` across 5 services, `TrackEditor` Y-inversion + single `MediaMetadataRetriever`, `freezeFrame`/`addCredit` URI bugs, `ThumbnailCache`/`AudioDecoder` leaks, CI release cadence + `whisper.cpp`/Sherpa SHA-256 caching).
   - Execute in **conflict-free swimlanes** with Claude (never touching PR #146's `Cutout*`/`ClipEffects`/`Model`/`Edits` files until PR #146 merges).

---

## 6. Decisions Made vs. Left to the Builder

### Decided by User
- **One-tap wizard commit:** Brand-new translated tracks drop straight onto the timeline in one tap (with normal Undo + quick-edit shortcut), while overwriting an existing track keeps the diff review screen.
- **Bilingual layout:** Default to **stacked together at the bottom** (primary bottom, translation stacked right above it) with a clear option to show **1 or 2 languages** (tracks 3+ default muted until unmuted).
- **Language-first organization:** Group presets and fonts by language—especially **Arabic**, **English**, and **Bilingual (AR + EN)**.
- **AI models & tools are essential:** Include on-device LiteRT super-resolution, 2.5D depth/parallax upgrades, multi-engine fast captions/translation, and smart auto-emphasis.

### Engineering Calls Made (Check While Reading — Easy to Override)
- **No Sherpa-ONNX SenseVoice/Moonshine ASR in Wave 0:** Neither covers Arabic in standard `sherpa-onnx 2.0.4`; speed gains come from compressed AAC/M4A cloud uploads + cloud silence-skip + pipelined decode/upload + parallel translation (benefits Arabic & English equally), while offline Arabic stays on `whisper.cpp` (with UAF fix + pipelined decode).
- **Pre-apply Before/After upscale + `1920px` parallax cap:** Photo upscaler shows a split Before/After in the Enhance tab and applies via standard `ClipProcessing.apply()` + Undo (zero `Model.kt` conflict with PR #146); Ken Burns uses full upscaled 4K (`3840px`), while `ParallaxLayers.MAX_SIDE` stays `1920px` to prevent ~132 MB 4-layer GPU OOMs.
- **Separate `captionEmphasis` metadata:** Emphasis word indices live in `ProjectDocument.captionEmphasis` instead of inline `*word*` markup so SRT/VTT/ASS exports, Find & Replace, and `SubtitleValidator` stay 100% plain text.
- **Bundled OFL fonts (~2.5 MB):** Bundle `Cairo`, `IBM Plex Sans Arabic`, `Inter`, and `Montserrat` in `assets/fonts/` (`asset:` loader in `FontLibrary`) so Arabic/English/Bilingual presets work instantly offline.
- **Preserve existing `CameraMove` curves & decouple PR #146:** Keep `VERTIGO`/`ORBIT`/`SWAY` untouched; add `HANDHELD_DRIFT`, `SUBJECT_POP_OUT`, `BEAT_PULSE` with a `SubjectMatteProvider` interface (Depth fallback today, auto-upgrades to `N-09` cutout once PR #146 merges).
- **Wave order:** Wave 0 (P0 stability + Turbo Caption/Translate backend — zero overlap with PR #146) → Wave 1 (Decluttered Timeline/Text/Bilingual UI + `TrackEditor` fix) → Wave 2 (AI Photo Upscaler + Live-Canvas Ken Burns/2.5D Studio + Smart Auto-Emphasis & Transcript Quick-Cut).

### Left to the Builder (Implementation Plan Phase)
- Exact `litert-community` FP16 super-resolution model URL & SHA-256 verification hash selection (verified during planning).
- Exact tile overlap pixel count (`16px` vs `24px`) and GPU/CPU benchmark tuning for `PhotoUpscaler`.
- Exact Composable decomposition boundaries when splitting `EditorScreen.kt` (1,054L) and `EditorViewModel.kt` (1,929L).
- Exact unit test and Robolectric/Compose `@Preview` test matrices per wave.
