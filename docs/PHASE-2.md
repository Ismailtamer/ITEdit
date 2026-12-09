# Phase 2: pro editing

One task ID per branch/PR (`p2-NN-short-name`), same rules as Phase 1. Pure logic in JVM modules with tests.

### [x] P2-01 Clip properties and keyframes (JVM)
- `ClipProps` on every clip: position x/y, scale, rotation, opacity, volume, fit/fill. Each is `Animated`:
  a base value plus keyframes in *source* time, so trim, split and speed never move them.
- Easing presets (linear, ease in/out/in-out, hold) as cubic Bezier curves; exact interpolation, tested.
- `Edits.setProp` / `toggleKeyframe` respect locks.

### [x] P2-02 Render clip properties
- Per-clip Media3 effects: time-varying matrix (position/scale/rotation), opacity, crop-to-fill; volume as an
  audio processor. Same effects feed preview and export.
- Editor: "Adjust" panel with sliders, keyframe diamond at the playhead, keyframe ticks on the selected clip.
- Done: item effects (Presentation to output aspect fit/fill, MatrixTransformation, RgbMatrix fade) and a
  `VolumeProcessor`. Item-effect timestamps are composition time (Transformer adds each item's sequence offset),
  mapped back to source time by `SourceClock`. Main-track opacity fades to black; true alpha comes with P2-05.

### [x] P2-03 Speed and speed ramps
- Constant speed 0.25x to 4x and Bezier ramp presets (montage, hero, bullet, flash in/out) via Media3 speed
  provider. Clip duration = integral of 1/speed; edits stay frame-snapped. Pitch-preserved audio.

### [x] P2-04 Color: adjustments and LUTs
- Brightness, contrast, saturation, temperature, vignette. `.cube` LUT parser (JVM, tested) from the assets
  folder `luts/`, intensity slider. GL effects shared by preview and export.

### [x] P2-05 Crop and picture-in-picture overlays
- Per-clip crop (ratio presets, per-side sliders). "Overlay" adds photos/videos as layers on overlay tracks at
  the playhead; Media3 multi-input compositor (`LayerCompositorSettings`: overlays top-first, main last, all lanes
  padded to full length). Drag/pinch/rotate the selected clip or layer on the preview (one undo step).

### [x] P2-05b Chroma key
- "Green screen" for layer clips: green/blue key in CbCr (`ChromaMath`, tested; same math in GLSL), edge
  softness and spill removal.

### [ ] P2-05c Blend modes and crop handles
- Blend modes need a custom Media3 `VideoCompositor` (the default one only alpha-blends). Crop handles on the
  preview.

### [x] P2-09 Text titles
- Text layers on their own track: font (from the font library), size, color, outline, shadow, background box,
  alignment; position/scale/rotation on the preview with keyframes; in/out/loop animations (fade, pop, slide,
  typewriter). Rendered by one bitmap overlay path shared with burned-in captions.

### [x] P2-10 Video effects
- Effect clips or per-clip effects with intensity: blur, glitch, shake, RGB split, zoom pulse, flash, film
  grain, mirror. GLSL, keyframe-aware, preview = export.

### [x] P2-11 Transitions
- Between adjacent main-track clips: fade/dissolve, dip to black/white, slide, push, zoom, wipe, blur.
  Implemented without overlap: the outgoing clip plays the first half on its tail, the incoming clip the second
  half on its head (`TransitionEffects`). True cross-dissolve (A/B overlap through the layer compositor) is a
  follow-up.

Order after P2-05: P2-09, P2-10, P2-11, P2-05b, then P2-06, P2-07, P2-08.

### [ ] P2-06 Proxies for smooth 4K scrubbing
- Background proxy generation (540p H.264) per heavy source; preview uses proxies, export uses originals.

### [ ] P2-07 Audio: volume envelopes, fades, ducking, EQ
- Keyframed volume (from P2-01) drawn on audio lanes, fade in/out handles, 3-band EQ, auto-ducking under voice.

### [ ] P2-08 FFmpeg module
- `core:ffmpeg` behind an interface: GIF, WebM/VP9, MP3/WAV audio-only export, ASS subtitles, odd imports.

### [x] P2-F1 Font library (requested by Ismail)
- Fonts tab (home screen, editor rail, caption "Font…"): My fonts, Google Fonts, Adobe Fonts. Every row shows
  two words in the font's own script (Arabic, Hebrew, Indic, Thai, CJK, Cyrillic, Greek, Latin...).
- Import from the phone: TTF, OTF, TTC/OTC (split into faces), WOFF, WOFF2 (pure-Kotlin decoder, `org.brotli:dec`).
  Files are converted to plain .ttf/.otf in app storage (`files/fonts`, index `library.json`). A banner confirms
  what was saved. Type 1 and bitmap fonts are rejected with a reason.
- Google Fonts: catalog from `fonts.google.com/metadata/fonts` (cached a week), files and tiny preview subsets
  from the CSS2 API. No API key. Adobe Fonts has no public download API: the tab explains it and offers import.


## Master list: competitor flaws to beat (Ismail, 2026-12-09)
| Competitor flaw | ITEdit answer | Where |
|---|---|---|
| CapCut: paywalls, bloated laggy UI | Local-first engine, no paywalled tool ever, Quick/Pro dual-mode UI, no forced AI clutter | hard rule 1, P2-15, P2-06 |
| InVideo: credit-burning AI, destructive edits | Offline Whisper + BYOK free-tier AI; every AI result lands as a normal editable layer | Phase 3 (`docs/PHASE-3.md`) |
| KineMaster: corruption on updates, watermark, no masks/Bezier | Versioned schema + migrations + `project.json.bak` (done in Phase 1), never a watermark, masking suite, Bezier graphs | P2-12, P2-13 |
| LumaFusion: no auto-captions, steep curve, lost Drive sync | Offline Whisper to SRT, portrait Quick mode, any SAF location (local, SD/USB SSD, Drive) | Phase 3, P2-15, P2-16 |
| VN: basic VFX, limited keyframing | Stackable reorderable per-clip effects, preset library, Bezier keyframes on every parameter | P2-13, P2-14 |

Priority after P2-07: P2-12, P2-13, P2-14, P2-15, P2-05c, P2-06, P2-16, P2-08.

### [ ] P2-12 Masking suite
- Per-clip masks: linear, mirror (band), circle/ellipse, rectangle (rounded), heart, star, and a freehand
  Bezier path. Each with position, size, rotation, feather and invert, all keyframable. Mask math pure JVM
  (signed distance per shape, tested), one GLSL shader for preview = export. On-preview handles to move,
  resize, rotate and feather.

### [ ] P2-13 Universal Bezier keyframes and graph editor
- Every numeric parameter is `Animated` (color, effect intensity, chroma key, crop, mask, title style, audio
  EQ/gain), not only transform/opacity/volume. Custom cubic Bezier per keyframe segment (two handles), plus
  the existing presets. Graph editor sheet: value curve between keyframes with draggable handles.
  Schema bump with a migration that wraps old plain values.

### [ ] P2-14 Effect stack and preset library
- Effects become an ordered stack (same effect allowed twice, drag to reorder, per-item on/off).
- "Save as preset" stores a clip's look (color, LUT, effects, transitions, audio fx, speed ramp, title style) as
  JSON in `files/presets`; apply to one clip or all selected; import/export preset files.

### [ ] P2-15 Dual-mode UI: Quick and Pro
- Quick mode: portrait, one track plus music and text, big buttons for trim, split, speed, filter, text,
  captions, export. Pro mode: the full multi-track editor. Switch any time; same project file. No AI panels
  unless the user opens them.

### [ ] P2-16 Storage anywhere
- Open/save projects and import media from any SAF provider (internal, SD card, USB-C SSD, Google Drive,
  other cloud apps). "Collect media" before moving a project; clear message when a cloud file is offline.
