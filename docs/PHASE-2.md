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

### [x] P2-07 Audio: volume envelopes, fades, ducking, EQ
- Keyframed volume (from P2-01) drawn on audio lanes, fade in/out handles, 3-band EQ, auto-ducking under voice.
- Done: `AudioFx` per clip (fade chips 0.5-3 s, EQ presets + bass/mid/treble ±12 dB, duck switch), one
  `ClipAudioProcessor` for preview and export (`AudioMath` RBJ biquads, S-curve fades, -12 dB duck with 250 ms
  ramps under main-track video sound), yellow gain envelope on audio lanes. Follow-up: drag handles for fades
  and duck under detected speech rather than all main-track sound.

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

