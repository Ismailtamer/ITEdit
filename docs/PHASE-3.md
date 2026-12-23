# Phase 3: offline AI, non-destructive

Rule: AI never edits destructively. Every AI result is a normal timeline item (caption cues, cut list, title,
audio layer, mask) the user can edit, move, undo or delete. No credits: on-device models, or the user's own
free-tier keys (BYOK) stored with Tink + DataStore.

### [x] P3-01 `core:whisper` offline captions
- whisper.cpp JNI (arm64-v8a), model download on explicit tap (tiny/base/small), foreground-service
  transcription, word timestamps to a caption track, SRT/VTT export. Works in airplane mode.
- Done: engine PR 53, Auto captions sheet + CaptionService (P3-01b). Follow-up: karaoke word styles from
  word timestamps.

### [x] P3-02 `core:ai` BYOK router
- Gemini free tier, OpenRouter `:free`, Ollama on LAN, Claude Pro clipboard bridge. Keys entered by the user.
  Text edits pass `SubtitleValidator.validateTextOnlyEdit` and show a diff before applying.
- Done: router falls through providers in order (Gemini `gemini-flash-latest`, OpenRouter `openrouter/free` or
  `:free` only, Ollama with plain http limited to private hosts, then the Claude app bridge). Keys: Tink AEAD +
  Keystore + DataStore. Editor rail AI: fix caption text, translate captions, per-line diff review.

### [x] P3-01c More caption engines (requested by Ismail 2026-12-09)
- Same Auto captions sheet, engine picker: offline Whisper (default), Gemini audio transcription (free tier,
  BYOK), Groq `whisper-large-v3-turbo` (free tier, BYOK). Audio sent only after an explicit tap, in short
  chunks; results become normal caption cues with word timings where the engine gives them. Keys share the
  P3-02 encrypted store.
- Done: `SpeechToText` (tested): Groq `whisper-large-v3-turbo` verbose_json with word times (translate uses
  `whisper-large-v3`), Gemini audio with a JSON reply (phrase times only), 4-minute 16 kHz WAV windows. Groq is
  also a text provider in the AI router.

### [x] P3-01e Cohere Transcribe 2.0 Nano online (requested by Ismail 2026-12-10)
- Engine "Transcribe 2.0 Nano · online": Cohere `/v2/audio/transcriptions` (free trial key, speech-only provider
  `COHERE`, model editable, e.g. `cohere-transcribe-2.0`), `language=auto`, word times. Engines now read as
  Whisper on this phone / Whisper online (Groq) / Nano online (Cohere) / Gemini online. Groq words now keep a
  leading space (captions were joining them without spaces). On-device Nano (Apache-2.0, 0.45B, ~270 MB Q4 GGUF)
  needs a new native runtime (CrispASR / llama-voice.cpp): not done.

### [x] P3-01f Engines from a GitHub link (requested by Ismail 2026-12-10)
- AI tools > Added engines: paste a repo link; ITEdit reads its `itedit-engine.json` (online OpenAI-compatible speech
  or translation API, or a whisper.cpp model for the phone) or the `ggml*.bin` models in its latest release. Speech
  engines appear in Auto captions, translation engines go first in "Translate captions". Remove deletes model and
  key. No code from the repo ever runs. Format: `docs/ENGINES.md`. Later: sherpa-onnx models as a runtime.

### [x] P3-05a Caption style library with word sync (requested by Ismail 2026-12-10)
- 31 caption styles in 4 groups (Word sync, Animated, Classic, Arabic) from CapCut, VN, KineMaster, InShot,
  Captions and Submagic looks, each with a live looping thumbnail (`CaptionPresets`, `CaptionStyleLibrary`).
- 17 word effects (`WordFx`): highlight, karaoke wipe, box, pop, bounce, reveal, cloud dissolve, blur in, slide up,
  typewriter, zoom, wave, glow, shake, lyrics, kashida stretch. Words per screen (all, 1 to 4).
- Word timings from auto captions' stored words (`CaptionWords`), matched to edited text; spread by length otherwise.
- Arabic-safe: words split only at spaces and drawn whole with their run direction; wipes go right to left; kashida
  never breaks lam-alef or diacritics (`ArabicText`). One renderer (`CaptionRenderer`) for preview, thumbnails, export.

### [ ] P3-06 VN/CapCut-level text editing and clip quick actions (requested by Ismail 2026-12-10)
- [x] P3-06a Docked text panel: replaces the timeline so the video stays in view; tabs Styles (20 live looks +
  templates), Font (samples in each font), Size, Color (text, stroke, shadow, background, glow, gradient; opacity,
  stroke width, shadow blur/offset, background radius and X/Y padding, custom hue), Format (align, bold, italic,
  underline, caps, letter and line spacing), Animation (12 in/out with looping thumbnails, duration), Layers, Saved.
  Sliders preview live and land as one undo step. New `TitleStyle` fields default to the old look.
- [x] P3-06b Quick actions: a bubble over the timeline while a clip is selected (Edit, Keyframe, Split, Duplicate,
  Delete, More) and the full grid on long-press or More: delete left/right of playhead, replace file, copy/paste
  style, one-tap transform keyframe, lane up/down, lock lane, nudge, link, tag, plus the clip's tools.
- [x] P3-06c Elements and lane look: "Elements" tool (emoji, stickers, shapes, callout badges as title clips,
  `Elements`), text lane = "Text & elements", per-kind lane colors (gold text, blue subtitles, purple layers, green
  audio), tinted lanes with "Tap + to add" hints, shape-only titles.
- [x] P3-06e Element and template libraries (requested by Ismail 2026-12-11): online catalog (`ElementCatalog`,
  hand-edited `catalog/curated.json` with `#hex` colours, shipped as `assets/catalog/builtin.json` via
  `tools/catalog/build_catalog.py --builtin`; `.github/workflows/catalog.yml` rebuilds the full catalog weekly from
  Animated Noto Emoji (Lottie, CC BY 4.0), Fluent 3D Emoji, Tabler and Phosphor icons (MIT) onto the
  `catalog-data` branch). Own CC0 shapes and Arabic ornaments in `catalog/shapes`, `catalog/ornaments`. Text
  templates (16 English, 27 Arabic with Arabic Google fonts; `ElementCatalog.arabicProblems` enforces no letter
  spacing, no uppercase, no typewriter). Stickers are title clips with `TitleStyle.sticker` drawn by
  `StickerFrames` (Lottie via lottie-android) in preview and export. GIPHY skipped (key + attribution + unclear
  footage rights); Tenor API shut down June 2026. New templates or items added to `catalog/curated.json` reach
  phones without an app update.
- [ ] P3-06d Word-by-word effects (`WordFx`) on title layers, like VN's text animations.

### [ ] P3-08 Brand kit, logos and text/watermark removal (requested by Ismail 2026-12-10)
- [x] P3-08a Brand kit: logos (PNG/JPG/WebP, SVG via AndroidSVG) kept in app storage for every project; a logo lands
  as a logo layer (a title with `TitleStyle.logo`) at a 3 x 3 spot with margin, size, opacity, plate (background
  color, opacity, corner radius, padding) and in/out animation; "Whole video" spans the timeline. A logo at its
  spot follows it when size or plate change (`Branding.restyle`). Brand colors as #hex or R, G, B, from the logo's
  main colors or an eyedropper; they come first in every color picker (text, plate, captions, custom #hex field).
- [x] P3-08b Remove text and watermarks ("Remove text" on a selected video/photo): boxes, ovals or brush strokes on
  the clip's frame (`Clip.erase`), or auto-detect (`Erasing.detectStatic`: edges present in all of six frames
  while the picture moves; a text-line finder for photos and still shots). Filled live on every frame by
  `EraseEffect` (each marked pixel rebuilt from the nearest clean pixels along 16 rays, soft edge), the same
  math as the editor's still preview (`Erasing.fill`, tested). Non-destructive; the source file is untouched.
- [ ] P3-08c AI fill: on-device LaMa (ONNX, optional download) for photos and still frames, for textured
  backgrounds the ray fill smears.

### [ ] P3-01d Auto detect, mixed languages, speaker tags (requested by Ismail 2026-12-10)
- "Auto detect" language chip; toast names the languages heard. "Video switches between languages": Whisper and
  Groq get pieces of at most 28 s cut at pauses (`Transcripts.chunks`), each detected on its own; Gemini is told
  to keep each phrase in its spoken language.
- Speaker tags: `ProjectDocument.captionSpeakers` (by caption media id, kept through split/merge/edit), shown as
  "Name: text" on preview, burn-in and SRT/VTT unless the style hides them; set per caption or selection, rename
  everywhere. Tagging source: Gemini hears speakers itself (PR 67); Whisper and Groq use on-device sherpa-onnx
  diarization (`Diarizer`, pyannote segmentation + WeSpeaker ResNet34, ~32 MB downloaded once, prebuilt arm64
  libs fetched by `core:whisper` `fetchSherpaLibs`), turns matched to words by `Transcripts.assignSpeakers`.
  Speaker numbers restart per clip and per 3-minute window (on-phone audio is read 3 minutes at a time, mono, to stay within memory).

### [x] P3-03 AI helpers as editable layers
- Caption translation (bilingual tracks) and cleanup, silence/filler cut suggestions (proposed cuts accepted per
  item), auto-reframe keyframes, title suggestions, script-to-rough-cut. Each lands as regular clips, keyframes
  or cues and can be regenerated one item at a time without touching the rest.
- Done: translation of mixed-language captions (each line from its own language), engine picker (Auto or one
  provider), OpenAI as an opt-in BYOK provider (billed to the user's key), result as a new caption track above the
  original (`Captions.addTrackAbove`) or in place. Only the top caption track shows on the video for now.

- Done so far (P3-03a): Remove silences, offline from waveforms (`Silences`, tested): per-pause ticks, accepted
  pauses become ripple cuts (`Edits.rippleCut`) in one undo step. Caption fix/translate landed with P3-02.
- P3-03b Filler-word cuts: auto captions (English, Whisper or Groq) can be primed to keep "um"/"uh"; word timings
  are kept per media in source time (`ProjectDocument.words`, `Fillers`, tested), captions leave the fillers out,
  and the AI sheet lists each filler as a ticked ripple cut (optional "like / you know / I mean", unticked).
- P3-03c Title ideas: AI sheet "Suggest titles from captions" sends the caption transcript (capped 12k chars) through
  the BYOK router or the Claude bridge (`TitleAi`, tested); each idea has its own Add, which drops a normal title
  layer at the playhead. "More ideas" asks again.
- P3-03d Auto-reframe: AI sheet, pick a shape (e.g. 9:16) and Steady/Follow camera. On the phone, frames sampled
  every 0.25 s (max 240 per clip) go through Android's built-in face detector, with a motion-centroid fallback;
  `Reframe` (tested) fills gaps, median-filters, applies a dead zone and zero-phase smoothing, then writes a cover
  zoom plus linear position keyframes (simplified) on each clip, and sets the export shape, in one undo step.
  Upgrade path: MediaPipe detectors with P3-04.
- P3-03e Script to rough cut: AI sheet, paste a script; each sentence is matched on the phone to the spoken words
  auto captions keep (`RoughCut`, tested: fuzzy word alignment, hesitations skipped, up to 3 non-overlapping takes
  per line across all video media). Optional "Ask AI to match more" sends numbered script lines and transcript
  phrases through the BYOK router or Claude bridge (`RoughCutAi`, tested) for paraphrased lines. The user ticks
  lines and cycles takes, then the main track is rebuilt (or extended) as normal clips in script order, frame
  snapped, keeping each media's look, in one undo step.

### [ ] P3-04 On-device vision and audio AI
- Background removal / auto-cutout (MediaPipe selfie or image segmentation, free) as a mask layer, object
  tracking driving mask or overlay keyframes, voice isolation. All local, all editable output.

### [x] P3-07 Photo motion: Ken Burns and 2.5D parallax (requested by Ismail 2026-12-10)
- Ken Burns (`Clip.kenBurns`): start and end view windows (center + zoom), easing, 12 presets; zoom moves in log
  space and windows are clamped inside the photo (`PhotoMotionMath`, tested). Rendered as a Media3 matrix before
  crop, mask and letterboxing.
- 3D parallax (`Clip.parallax`, photos only): Depth Anything 3 Small (LiteRT, GPU with CPU fallback, 55 MB,
  downloaded once on request) -> `DepthLayers` (1D k-means depth bands, soft edges, push-pull inpainting of what
  nearer layers hide; tested) -> layer PNGs in `files/parallax/<media>`; `ParallaxEffect` shader composites 2..4
  layers along 10 camera paths (push in, orbit, vertigo, ...) with automatic overscan so no edge shows.
- Motion panel ("Motion" quick action on a photo): preset tiles play each move on the clip's own photo.
- Follow-ups: split keeps the full move on both halves; parallax layers are not in project archives (rebuilt on
  another phone with one tap; until then the photo moves as one layer).

### [x] P3-07b Subject-only zoom (requested by Ismail 2026-12-23)
Photo motion "Subject" tab: tap or box one subject (smart-cutout matte); only it scales about its center over a background filled from its surroundings. No generated detail. Layers cached per matte in `files/subject/<matteId>/`; missing layers play the photo unchanged.
