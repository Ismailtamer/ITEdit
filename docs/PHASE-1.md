# Phase 1: MVP

Goal: a signed APK on the phone that can import clips, arrange them on a multi-track timeline, trim and split
them, add SRT subtitles in a custom font, and export an MP4. Each task is one branch and one PR, sized for a
single agent session. Do them in order unless marked parallel.

Status: `[x]` done, `[ ]` open.

### [x] P1-00 Scaffold and CI
Gradle Kotlin DSL, version catalog, `core:timeline` + `core:subtitle` with tests, debug/signed-release workflow.

### [ ] P1-01 First signed release
Add signing secrets (docs/RELEASES.md), merge to `main`, install via Obtainium.
- Accept: release `v0.1.N` exists with one APK; Obtainium installs it and picks up the next release.

### [x] P1-02 `core:project`: bundle model (JVM)
- `ProjectDocument` (kotlinx.serialization) wrapping `Timeline` + media table + subtitle cues + `schemaVersion`.
- `ProjectCodec` with forward migrations, rejects newer schemas; `ProjectBundle` atomic save (tmp, .bak, rename)
  with corrupt-file recovery; `MediaResolver` (bundle, then URI, then relink by size/duration/name).

### [x] P1-02b `core:storage`: Android persistence
- SAF `DocumentFile` implementation of `BundleFiles`; create/open `.itedit` folders via `OpenDocumentTree`.
- Room 3 DB (`androidx.room3`, KSP, `sqlite-bundled`): recent projects index + undo journal.
- Accept: CI builds. UI wiring (home screen with recents, create/open) lands with P1-05/P1-06.

### [x] P1-03 Media import
- `core:project` `MediaTypes` (MIME, then extension) and `ImportPlanner` (video/images append to the magnetic
  main track, audio to the first free audio lane at the playhead, new lane if needed; images default 3 s).
- `core:media` `MediaImporter` + `MediaProber`: persist URI grants, probe duration, size, fps, rotation, HDR,
  sample rate; reject files with no on-device decoder with a clear message. SRT/VTT parsed, fonts collected.
- GIF imports as a still image until the FFmpeg module (Phase 2). Picker buttons arrive with the editor UI (P1-05).

### [x] P1-04 `core:media`: preview playback
- `RenderPlan` (JVM, tested): main video track + unmuted audio lanes, explicit gaps, muted tracks dropped.
- `CompositionFactory` maps it to a Media3 `Composition` (clipping, image stills, gaps); shared with export.
- `PreviewController` wraps `CompositionPlayer` (rebuild on edit, keep playhead, position updates).
- Limit: CompositionPlayer previews one video + one audio sequence in Media3 1.11; only the first audio lane is
  heard in preview, export mixes all. Revisit when Media3 adds multi-sequence preview.

### [x] P1-05 `feature:editor`: timeline UI
- Home (new/open `.itedit`, recents) and editor screen per `docs/UX.md`: top bar with undo/redo, tap-to-play
  preview (`PlayerSurface`), transport with frame step and ripple toggle, two-level tool rail.
- Canvas timeline: fixed center playhead, ruler, thumbnails on the main track, pinch zoom, drag to scrub,
  tap select, edge trims, lane clip moves, long-press reorder on the magnetic main track, snapping with haptics,
  track lock/mute headers. In-memory undo/redo (`History`, 100 steps), debounced autosave to the bundle.
- Follow-ups: live drag ghost, landscape layout.

### [x] P1-05b Audio waveforms
- Decode audio peaks in the background (MediaExtractor + MediaCodec to PCM), cache per media in the bundle's
  `proxies/`, draw on audio lanes.
- Done: peaks (100/s, 1 byte each) via `PeakAccumulator`/`Waveform` (JVM, tested); cached in app cache
  `waveforms/<mediaId>-<size>.wf` rather than the bundle (rebuildable, keeps SAF writes down). 16-bit and float PCM.

### [x] P1-06 Edit commands and undo/redo
- Split at playhead, delete, duplicate (ripples), frame nudge, trim, move, reorder, lock, mute, ripple toggle,
  all through `Edits` (tested). Undo/redo via `History` (100 steps).
- Every change is journaled to Room before the debounced bundle save; save also runs when the app goes to the
  background. Reopening a project restores a journal state newer than the saved file.
- Follow-up: long-press undo to show the history list.

### [x] P1-07 Custom font loader
- User picks an "ITEdit Assets" folder once (`OpenDocumentTree`); index `fonts/*.ttf|*.otf` in the background.
- `Typeface` cache keyed by document URI; font picker with live preview.
- Accept: 50 fonts index in under 2 s; a font dropped into the folder appears after pull-to-refresh.
- Done: `FontIndex` (JVM) names families/styles from file names; `FontLibrary` (core:storage) lists with one
  DocumentsContract query per folder; fonts directly in the assets folder also count. Picker: "Fonts" in the rail.

### [x] P1-08 Subtitles: SRT/VTT import, edit, export
- Import `.srt`/`.vtt` onto a subtitle track (`SrtCodec`, `VttCodec`), show cues as clips.
- Cue editor: text, start/end with frame nudge; style: font, size, color, outline, position.
- Export standalone `.srt`/`.vtt` via `CreateDocument`.
- Accept: import then export of a 500-cue file is byte-stable after the first normalization.
- Done: schema 2. Caption timing lives in subtitle-track clips (media id `subtitle:<id>`), text in
  `ProjectDocument.captions`, style per track in `subtitleStyles`; so move/trim/ripple/split carry captions.
  Split halves share text until one is edited. Live caption overlay on the preview. `Captions` (JVM) is tested.

### [x] P1-09 Basic export
- Foreground service (`mediaProcessing`), Transformer export of the `Composition`.
- Settings: H.264/H.265, 720p/1080p/1440p/2160p (capped by device encoder caps), 24/25/30/60 fps,
  bitrate slider, aspect 16:9, 9:16, 1:1, 4:5, 2.35:1 (letterbox or crop).
- Burned-in subtitles: moved to P1-08b (needs the P1-07 font loader and P1-08 cues).
- Progress notification, cancel, stall watchdog (no progress for 20 s: cancel, retry once with software
  encoder or lower resolution), output saved via SAF.
- Done: letterbox only (crop arrives with Phase 2 transforms); fallback is the next lower resolution; render goes to
  app cache, then is copied into the SAF document. HDR sources are tone-mapped to SDR.
- Accept: 5-minute 1080p30 export completes without OOM on the test phone; A/V offset under 1 frame at the end.

### [x] P1-08b Burned-in subtitles
- Export option to burn cues in via a Media3 text overlay, using the chosen `Typeface` and style.
- Accept: burned captions match the preview position to the frame.
- Done: a Media3 `BitmapOverlay` after `Presentation` draws the active cue (StaticLayout, outline stroke, chosen
  font) at output resolution; toggle "Burn in captions" in the export sheet (on by default).

### [x] P1-08c Caption list, batch edits and live edit preview
- Caption list (Subtitles → Edit captions) with multi-select: merge up, merge down, split in half, shift ±1 frame /
  ±0.5 s, delete. Editing one caption keeps the video preview visible and shows the draft text and position live.
- Done: `CaptionBatch` (core:project, tested) does merge/split/shift (whole frames)/delete without rippling; merged
  text keeps two lines, longer merges join with spaces; split cuts text at the cursor or nearest word. The caption
  panel replaces the timeline while open; typing is saved as one undo step when leaving the caption.

### [x] P1-10 Missing-media relink
- On open, unresolved media show a relink sheet; match candidates by name, size and duration.
- "Collect media" copies sources into the bundle.
- Accept: moving a source file then reopening offers a one-tap relink.
- Done: `MediaLocator` (core:storage) resolves bundle copy, then original URI; missing clips render as gaps and
  show "Missing media". Relink sheet: scan a folder (size match, or name + duration) or locate one file.
  `Relink` (JVM, tested) never assigns one file twice. Preview/export/timeline use `Relink.playable`.

### [x] P1-11 CI hardening
- Add `lintDebug` to CI, Android lint baseline, Compose UI smoke test on an emulator (optional, free runners).
- Done: `lintDebug` runs on every build and any lint error fails it. The first run found 18 issues; all were fixed
  (opt-ins, KTX, data-extraction rules) or are version nags disabled in config, so no baseline is needed.
  Emulator smoke test skipped for now (about 10 min per PR on free runners).

### [x] P1-12 In-app media picker and wider formats
- Full-screen picker (CapCut/VN style) for "New project" and "Media": Videos, Images, Audio, Files tabs, numbered
  multi-select across tabs, duration badges; shortcuts to Google Photos, other apps (ACTION_GET_CONTENT) and the
  system file browser.
- Done: `MediaStoreGallery` (core:media) lists MediaStore with `READ_MEDIA_*` (partial access on Android 14+,
  `READ_EXTERNAL_STORAGE` up to 32). Files tab lists subtitles and fonts from one folder picked once (`FileShelf`),
  because Android hides non-media files from MediaStore. Links from apps that cannot grant lasting access are
  copied into the bundle at import. New projects go to the remembered projects folder (asked on first use).
- Formats: AVI, FLV, MPEG-TS/MTS/M2TS, MPEG-PS, AMR, AC-3, MKA, AVIF and more by extension. `MediaProber` falls
  back to Media3's `MetadataRetriever` (`media3-inspector`, approved by Ismail 2026-12-09) when the framework
  extractor cannot read a container. Subtitles: ASS/SSA and SBV readers
  (text and timing only). Still needs FFmpeg (Phase 2): codecs the phone has no decoder for, animated GIF, WMV,
  ASS styling.

## Phase 2 preview
Proxies, speed ramps (Bezier presets), keyframes on all properties, LUTs (`.cube`), 24 blend modes, chroma key
with spill suppression, audio volume/EQ envelopes, FFmpeg module (GIF, VP9, audio-only WAV/MP3, ASS).

## Phase 3 preview
whisper.cpp offline captions with word timestamps, AI Caption Studio (prompt library, router across Gemini free
tier, OpenRouter free models, Ollama, strict SRT validation + diff preview), Claude Pro clipboard bridge.
