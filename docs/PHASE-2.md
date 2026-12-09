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

### [ ] P2-04 Color: adjustments and LUTs
- Brightness, contrast, saturation, temperature, vignette. `.cube` LUT parser (JVM, tested) from the assets
  folder `luts/`, intensity slider. GL effects shared by preview and export.

### [ ] P2-05 Overlay tracks: picture-in-picture, blend modes, chroma key
- Overlay video/image tracks composited over the main track. 24 blend modes (GLSL), chroma key with spill
  suppression and edge softness.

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

