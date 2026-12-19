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

### [x] P2-05c Crop handles
- Done: "Crop on picture" in the Adjust panel opens the clip's frame at the playhead with a box to drag by
  corners and edges or move from inside (`Crop.dragged`, `CropHandle.at`, tested), rule-of-thirds grid, one
  undo step on Apply.

### [x] P2-05d Blend modes
- Multiply, screen, overlay, add, darken, lighten for overlay layers.
- Done: Screen and Multiply for overlay layers (Adjust panel). Media3 1.11 has no way to plug in a compositor
  (`MultipleInputVideoGraph` builds a final `DefaultVideoCompositor` with a package-private alpha-over program;
  checked with javap in CI), so `BlendEffect` turns each mode into layer color + alpha (`BlendMath`, tested):
  exact for grey layers and over black (screen) or white (multiply). Overlay, add, darken and lighten need a real
  two-input compositor: revisit when Media3 exposes one.

### [x] P2-09 Text titles
- Text layers on their own track: font (from the font library), size, color, outline, shadow, background box,
  alignment; position/scale/rotation on the preview with keyframes; in/out/loop animations (fade, pop, slide,
  typewriter). Rendered by one bitmap overlay path shared with burned-in captions.

### [x] P2-10 Video effects
- Effect clips or per-clip effects with intensity: blur, glitch, shake, RGB split, zoom pulse, flash, film
  grain, mirror. GLSL, keyframe-aware, preview = export.

### [x] P2-10b Effect and look thumbnails (requested by Ismail 2026-12-10)
- Effects and Color looks (bundled and imported LUTs) pick from tiles showing a sample of each, rendered on the
  CPU (`FxPreview`, same math as `FxEffects`) from the clip's middle frame, or a built-in sample picture.
  Cached in memory (`FxThumbnails`). Transitions are not included (they need motion to read).

### [x] P2-11 Transitions
- Between adjacent main-track clips: fade/dissolve, dip to black/white, slide, push, zoom, wipe, blur.
  Implemented without overlap: the outgoing clip plays the first half on its tail, the incoming clip the second
  half on its head (`TransitionEffects`). True cross-dissolve (A/B overlap through the layer compositor) is a
  follow-up.

Order after P2-05: P2-09, P2-10, P2-11, P2-05b, then P2-06, P2-07, P2-08.

### [x] P2-06 Proxies for smooth 4K scrubbing
- Background proxy generation (540p H.264) per heavy source; preview uses proxies, export uses originals.
- Done: `Proxies.needsProxy` (above 1080p, or 720p+ above 60 fps), `ProxyGenerator` (Transformer, short side 540,
  SDR, 30 fps cap for high frame rate), `ProxyService` foreground queue in `files/proxies`, interrupted by export
  and redone after it. The preview falls back to originals after any proxy error. Follow-up: clean up proxies of
  deleted projects; a manual "make proxy" toggle per clip.

### [x] P2-07 Audio: volume envelopes, fades, ducking, EQ
- Keyframed volume (from P2-01) drawn on audio lanes, fade in/out handles, 3-band EQ, auto-ducking under voice.
- Done: `AudioFx` per clip (fade chips 0.5-3 s, EQ presets + bass/mid/treble ±12 dB, duck switch), one
  `ClipAudioProcessor` for preview and export (`AudioMath` RBJ biquads, S-curve fades, -12 dB duck with 250 ms
  ramps under main-track video sound), yellow gain envelope on audio lanes. Follow-up: drag handles for fades
  and duck under detected speech rather than all main-track sound.

### [x] P2-08 FFmpeg module
- `core:ffmpeg` behind an interface: GIF, WebM/VP9, MP3/WAV audio-only export, ASS subtitles, odd imports.
- Done: Export sheet Format row (MP4, WebM, GIF, MP3, WAV). Media3 renders the MP4, then `Ffmpeg.convert` runs
  `FfmpegArgs` (tested): VP9 + Opus, one-pass palette GIF capped at 480 px / 15 fps, LAME V2, PCM 16-bit.
  Follow-ups: ASS subtitle export, transcoding imports Media3 can't decode (AVI, WMV, FLV).

### [x] P2-F1 Font library (requested by Ismail)
- Fonts tab (home screen, editor rail, caption "Font…"): My fonts, Google Fonts, Arabic fonts. Every row shows
  two words in the font's own script (Arabic, Hebrew, Indic, Thai, CJK, Cyrillic, Greek, Latin...).
- Import from the phone: TTF, OTF, TTC/OTC (split into faces), WOFF, WOFF2 (pure-Kotlin decoder, `org.brotli:dec`).
  Files are converted to plain .ttf/.otf in app storage (`files/fonts`, index `library.json`). A banner confirms
  what was saved. Type 1 and bitmap fonts are rejected with a reason.
- Google Fonts: catalog from `fonts.google.com/metadata/fonts` (cached a week), files and tiny preview subsets
  from the CSS2 API. No API key. The Arabic fonts tab (OpenArabicFonts) lists free OFL fonts as direct GitHub raw TTFs; Adobe Fonts has no public download API so it was dropped.


## Master list: competitor flaws to beat (Ismail, 2026-12-09)
| Competitor flaw | ITEdit answer | Where |
|---|---|---|
| CapCut: paywalls, bloated laggy UI | Local-first engine, no paywalled tool ever, Quick/Pro dual-mode UI, no forced AI clutter | hard rule 1, P2-15, P2-06 |
| InVideo: credit-burning AI, destructive edits | Offline Whisper + BYOK free-tier AI; every AI result lands as a normal editable layer | Phase 3 (`docs/PHASE-3.md`) |
| KineMaster: corruption on updates, watermark, no masks/Bezier | Versioned schema + migrations + `project.json.bak` (done in Phase 1), never a watermark, masking suite, Bezier graphs | P2-12, P2-13 |
| LumaFusion: no auto-captions, steep curve, lost Drive sync | Offline Whisper to SRT, portrait Quick mode, any SAF location (local, SD/USB SSD, Drive) | Phase 3, P2-15, P2-16 |
| VN: basic VFX, limited keyframing | Stackable reorderable per-clip effects, preset library, Bezier keyframes on every parameter | P2-13, P2-14 |

Ismail's NLE spec (2026-12-09) adds the rows below; it is requirements, not a process (auto-merge still applies).

| Spec requirement | Status / task |
|---|---|
| Versioned JSON schema, migrations, backup on save | done (Phase 1); portable archive in P2-16 |
| SRT import/export, frame-accurate cues, custom TTF/OTF incl. Arabic | done (P1-08, P1-07, P2-F1) |
| Chroma key with spill, `.cube` LUT import, stackable effects | done (P2-05b, P2-04, P2-10); LUT export + stack order in P2-14 |
| Auto-duck, EQ, volume envelope | done (P2-07); mixer, meters, noise reduction in P2-19 |
| Proxies for smooth 4K scrubbing | P2-06 |
| Insert/Overwrite, anchor toggle, auto-ripple/linkage/snapping toggles, 6+6 tracks, color tags, markers | P2-17 |
| Reverse, freeze frame, optical-flow speed, stabilization | P2-18 |
| Multi-layer titler, style presets, caption "Apply to All" with exact size, karaoke words | P2-20 |
| Blend modes, scopes (waveform/vectorscope), external monitor | P2-05c, P2-21 |
| AI cutout, tracking, voice isolation, script-to-rough-cut as editable layers | Phase 3 |

Priority after P2-07: P2-12 masks, P2-13 Bezier keys, P2-14 stack+presets, P2-17 timeline modes, P2-17b anchors, P2-18 reverse/
freeze/stabilize, P2-20 titler+captions, P2-15 Quick/Pro, P2-06 proxies, P2-19 mixer, P2-05c, P2-05d, P2-21, P2-16, P2-08.

### [x] P2-12 Masking suite
- Per-clip masks: linear, mirror (band), circle/ellipse, rectangle (rounded), heart, star, and a freehand
  Bezier path. Each with position, size, rotation, feather and invert, all keyframable. Mask math pure JVM
  (signed distance per shape, tested), one GLSL shader for preview = export. On-preview handles to move,
  resize, rotate and feather.
- Done: linear, mirror, circle, rectangle (rounded), heart, star with position, size, rotation, feather and
  invert (`MaskMath`, tested; `MaskEffect` GLSL). Layers get alpha, the main track fades to black. Follow-ups:
  keyframes (P2-13), freehand Bezier path and on-preview handles.

### [x] P2-13 Universal Bezier keyframes and graph editor
- Every numeric parameter is `Animated` (color, effect intensity, chroma key, crop, mask, title style, audio
  EQ/gain), not only transform/opacity/volume. Custom cubic Bezier per keyframe segment (two handles), plus
  the existing presets. Graph editor sheet: value curve between keyframes with draggable handles.
  Schema bump with a migration that wraps old plain values.
- Done: keyframes for transform, opacity, volume, brightness/contrast/saturation/temperature and every mask
  setting (`Prop` groups; color/mask keys in `ClipProps.more`, static values stay in `ColorAdjust`/`Mask`, so no
  schema bump). New presets overshoot, anticipate, snap; per-keyframe custom `Bezier` from a graph editor with two
  draggable handles. Color matrix and mask uniforms follow source time in preview and export. Follow-ups:
  effect intensity, chroma, crop, title style and EQ keys; whole-clip value graph.

### [x] P2-14 Effect stack and preset library
- Effects become an ordered stack (same effect allowed twice, drag to reorder, per-item on/off).
- "Save as preset" stores a clip's look (color, LUT, effects, transitions, audio fx, speed ramp, title style) as
  JSON in `files/presets`; apply to one clip or all selected; import/export preset files.
- Done: stack with add (duplicates ok), move up/down, on/off, strength, remove (`Edits.addEffect`/`updateEffect`/
  `moveEffect`/`removeEffect`). `ClipPreset` (core:project, tested) carries color + LUT, effects, mask, green screen,
  audio, speed and outgoing transition; apply to a clip or its whole track in one undo step; import/export
  `.itpreset.json`. Follow-ups: title style presets (P2-20), LUT file export.

### [x] P2-15 Dual-mode UI: Quick and Pro
- Quick mode: portrait, one track plus music and text, big buttons for trim, split, speed, filter, text,
  captions, export. Pro mode: the full multi-track editor. Switch any time; same project file. No AI panels
  unless the user opens them.
- Done: Quick/Pro toggle in the top bar (remembered). Quick keeps Split, Speed, Filters, Effects, Transition,
  Audio, Duplicate, Delete and "More (Pro)"; Pro adds Mask, Green screen, Freeze, Tag, Nudge, the Ripple toggle
  and the marker/snap/edit-mode row. Frame shape chips (16:9, 9:16, 1:1, 4:5, 2.35:1) set preview and export
  together, so a 9:16 edit previews as 9:16. Landscape multi-panel workspace stays in P2-21.

### [x] P2-16 Storage anywhere and portable archives
- Open/save projects and import media from any SAF provider (internal, SD card, USB-C SSD, Google Drive,
  Dropbox) without copying. One-tap `.itedit.zip` archive export/import (project.json + bundled media);
  clear message when a cloud file is offline.
- Done: SAF folders/pickers already reach any provider. `ProjectArchive` (tested, zip-slip safe, new project id
  on import) behind the editor's "📦 Archive" rail item and Home "Import archive"; missing media are left out
  and counted. Follow-up: run big archives in a foreground service; bundle downloaded fonts.

### [x] P2-17 Smart timeline
- Insert and Overwrite edit modes; toggles for auto-ripple and snapping; clip color tags; timeline markers
  (add, name, jump).
- Done: "Add: Append/Insert/Overwrite" toggle drives `ImportPlanner.place` (`Edits.insertGap` splits crossing clips
  and pushes unlocked tracks; `Edits.clearRange` cuts the range on the main track only). Snap on/off (markers are
  snap targets). Markers on the ruler with prev/next jump. 8 tag colors as a stripe on the clip.

### [x] P2-17b Anchors and more lanes
- Magnetic main track with per-clip Anchor/Un-anchor for linked layers and audio (move/ripple with their main
  clip); track linkage toggle; at least 6 video + 6 audio lanes with collapse; rename markers in a sheet.
- Done: "⚓ Link/Unlink" (Pro) ties a layer or audio clip to the main clip under its start; `Edits.followAnchors`
  moves linked clips when their main clip is moved, reordered or nudged (skips overlaps, unlinks when the anchor
  is gone); ⚓ drawn on linked clips. Lanes: overlay and audio tracks are already added as needed, no cap.
  Follow-ups: lane collapse, marker rename sheet.

### [x] P2-18 Reverse, freeze frame, smooth slow-mo, stabilization
- Reverse (pre-rendered reversed proxy), freeze frame at playhead (still clip from the frame), frame blending
  for slow speeds (optical flow via FFmpeg `minterpolate` in P2-08 for export), stabilization (FFmpeg vidstab).
- Done: freeze frame ("❄ Freeze": exact frame to PNG via `FrameGrabber`, inserted as a 3 s still at the playhead,
  copied into the project). Reverse, frame blending and stabilization wait for the FFmpeg module (P2-08).
- Done (FFmpeg): Pro rail Reverse (2 s chunks reversed then joined, video + sound), Stabilize (`deshake`; vid.stab
  is GPL), Smooth slow-mo (`minterpolate` to fps / speed, max 240) for clips below 1x. `ClipJobService` renders a
  new file (short side max 1080, openh264), the clip points at it in one undo step and it is copied into the project.

### [x] P2-19 Audio mixer
- Mixer sheet with live per-lane dB meters, lane volume/mute/solo, parametric EQ view, noise reduction
  (RNNoise, free/BSD) and voice isolation option.
- Done: `Track.gainDb/solo/audioMuted` + `Edits.setTrackMix`, `Mixer.laneGain` applied in `ClipAudioProcessor`
  for preview and export (no ducking under a silenced main lane), Pro rail "Mixer" sheet with waveform-based dB
  meters at the playhead, per-clip "Clean voice" (80 Hz high-pass + soft 2:1 gate). Follow-up: RNNoise JNI and
  AI voice isolation move to Phase 3 (P3-03); an EQ curve view.

### [x] P2-20 Multi-layer titler and caption styling
- A title clip holds several text blocks, shapes and icons; save/apply title and caption style presets;
  captions "Apply to All" with exact numeric size; word-level karaoke highlight styles (from Whisper word times).
- Done: `TitleBlock` layers (text, emoji/icons, bar, box, circle) with color, size and offset, drawn behind the main
  text by `TitleRenderer` (preview = export); new looks "Lower third" and "Badge"; title styles saved as presets
  (words kept on apply); caption style applies to all captions with an exact px size slider. Karaoke moves to
  Phase 3 with Whisper word times (P3-01).

### [x] P2-21 Color scopes
- Done: Pro rail "Scopes" sheet with luma waveform, Cb/Cr vectorscope and RGB+luma histogram for the
  main-track frame at the playhead, color grade applied (`Scopes.analyze`, tested). LUTs and effects are not
  included yet.

### [x] P2-21b Pro workspace
- Landscape multi-panel workspace (part of P2-15) and external display preview via Android Presentation API.
- Done: in landscape the editor splits into preview + transport (left) and tools + timeline (right). With an
  HDMI/USB-C monitor or cast display connected, the preview moves full screen to it (letterboxed to the frame
  shape) and a "📺" toggle in the transport row brings it back to the phone.

### [x] P2-22 Split audio (requested by Ismail 2026-12-09)
- "Split audio" on a video clip: its sound becomes a linked clip on an audio track at the same time and source
  range; the video clip is muted. Undo restores both. The pair moves together until unlinked (P2-17b anchors).
  Pure edit in `Edits` with tests. Audio-only export (M4A, MP3, WAV) landed with P2-08.
- Done: `Edits.splitAudio` (SplitAudioTest) and a "Split audio" rail button on video and overlay clips that
  have sound, in Quick and Pro mode.

