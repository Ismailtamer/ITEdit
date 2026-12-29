# Roadmap next: spec + Image Studio cross-check (2026-12-10)

Ismail's full NLE spec and Image and Thumbnail Studio list, checked against `main` (Phases 1-3, PRs up to 84) and
the competitor gap list (`docs/GAP-LIST.md`, PR 85). Status: **done**, **partial** (what is missing in brackets),
**missing**. The spec's "wait for sign-off" is replaced by the standing auto-merge rule; only real architecture
changes (schema breaks, Vulkan) go back to Ismail. Watermark removal and logo/brand kit live in another thread.

Already settled architecture (not redone): module graph in `docs/ARCHITECTURE.md` (app, core:timeline, core:project,
core:subtitle, core:media, core:storage, core:ffmpeg, core:whisper, core:ai, feature:editor); versioned JSON
project schema with migrations and `project.json.bak`; Media3 Transformer + GL effects + FFmpeg (LGPL) pipeline;
background proxies (P2-06). Vulkan is out of scope: OpenGL ES 3 covers every listed effect.

## Status of the spec
| Area | Item | Status |
|---|---|---|
| Core | GPU local engine, no cloud rendering | done |
| Core | Auto background proxies | done (P2-06) |
| Core | Versioned JSON, migrations, auto-save, undo/redo, backups | done (Phase 1) |
| Core | Portable archive | partial (fonts/LUTs not bundled) |
| Core | Storage anywhere (SAF, USB, Drive) | done (P2-16) |
| Core | No watermark/ads/paywall | done |
| UI | Quick / Pro modes, aspect switch | done (P2-15, P2-21b) |
| UI | Video + photo collage layouts | missing |
| UI | External monitor | done |
| UI | Ripple, linkage, snapping toggles | done (P2-17) |
| UI | Color tags, markers, named lanes | done |
| UI | Compound clips (nested timelines) | missing |
| UI | Template clip-locking (replaceable slots) | partial (lane lock; no templates) |
| UI | Pinch zoom, long-press scrub, lane reorder | pinch done; scrub preview and lane reorder missing |
| Timeline | 6+6 lanes, Insert/Overwrite, anchors | done (P2-17, P2-17b) |
| Timeline | -1f/+1f, split, ripple delete, freeze, reverse, duplicate | done |
| Timeline | Slip / slide trim | missing |
| Timeline | MultiCam audio sync | missing |
| Timeline | Find beats / beat sync | done (N-03) |
| Timeline | Auto-reframe | done (P3-03d) |
| Motion | Bezier keyframes on all params, graph editor | partial (effect intensity, chroma, crop, title, EQ keys) |
| Motion | Speed 0.1-100x, pitch keep, ramps, optical flow | partial (max 10x) |
| Motion | Masks (shapes, linear, mirror, invert, feather, keys) | partial (freehand path) |
| Motion | Object / camera tracking | missing |
| Motion | Stabilization | done (deshake) |
| Motion | Cutout-to-sticker | missing |
| Text | SRT import/export, Apply to All, exact size | done |
| Text | Multi-layer titler, lower thirds | done; intro/outro templates partial |
| Text | TTF/OTF import, Arabic/RTL | done |
| Text | Karaoke words, kinetic presets | done (P3-05a); word FX on titles missing (P3-06d) |
| Text | Bilingual captions on screen at once | partial (only top track renders) |
| Text | Style presets | done |
| Text | Handwriting / annotation layer with reveal | missing |
| Audio | Mixer, meters, mute/solo | done; pan + master limiter missing |
| Audio | Volume envelopes | done |
| Audio | 1-tap noise cleanup, voice isolation | done (N-02) |
| Audio | Auto-ducking | done |
| Audio | EQ, LUFS normalization, constant-power crossfades | partial (EQ done; LUFS, crossfade missing) |
| Audio | Voiceover with countdown, voice effects | voiceover done (N-01); voice effects missing; extraction done (P2-22) |
| Color | Grading, HSL, scopes | partial (brightness, contrast, saturation, temperature, vignette, scopes; exposure, highlights/shadows, whites/blacks, tint, vibrance, HSL, tone curves missing) |
| Color | `.cube` import, intensity; export; HDR/10-bit | partial (LUT export, HDR export missing) |
| Color | Effect stack, chroma key | done |
| Color | Blend modes | partial (Normal, Screen, Multiply; Overlay, Soft Light, Add, Difference missing) |
| Color | Transitions + saved presets | partial (more transitions, true overlap) |
| AI | Offline Whisper captions, BYOK translation | done |
| AI | Non-destructive cutout matte + sticker | missing |
| AI | Text-based rough cut | partial (script-to-cut done; delete words in transcript missing) |
| AI | BYOK generative plugin hooks | missing |
| Export | 720p-4K, 24-60 fps, H.264/H.265, bitrate, size estimate | done (50 fps missing) |
| Export | Compressor / converter to target size | missing |
| Export | Audio-only, SRT-only | done |
| Export | Preset/LUT/style sharing as files, QR | partial (preset files; QR missing) |
| Export | XML/EDL export | missing |

## Added by the updated spec (2026-12-10, second list)
| Item | Status |
|---|---|
| 10-bit / FP16 pipeline, HDR/Log tonemap with override | missing (SDR tone-map only); decided 2026-12-10: Media3 HDR mode opt-in (N-41), no Vulkan or custom renderer |
| Preview quality vs stability toggle | missing (proxies automatic only) |
| 21:9 aspect | done (2.35:1 chip) |
| Reversible left/right panels, collapsible headers, full-screen timeline | missing |
| Find clip in library / in timeline | missing |
| Marker notes; track hide | partial (names; no notes, no hide) |
| Replace edit mode | done (quick action Replace, P3-06b) |
| Roll trim | missing |
| Multicam Studio (6 angles, primary audio, source audio map, tap-to-switch) | missing |
| Head and tail transitions, batch transition apply | missing |
| Numerical input for keyframes and speed nodes | missing |
| Stackable multi-masks with add/subtract/intersect, expansion | missing (one mask per clip) |
| Breath/pause removal with threshold | partial (silence removal P3-03a; breath detection missing) |
| Stem separation (vocals/drums/bass/other) | missing |
| Compressor, stackable audio FX | missing |
| MCP / JSON-RPC agent interface | missing |
| APV codec, libx264 master toggle, CRF | missing (APV: hardware dependent; libx264 is GPL, not allowed, so openh264/x265-free path) |
| Subtitle model manager, word timing, diarization, BYOK ASR | done (P3-01 to P3-01f) |
| VAD before Whisper | partial (sherpa-onnx present; Silero VAD not wired) |
| Translation glossary, tone, system prompt | missing |
| Unlimited bilingual tracks rendered at once, top/bottom placement | partial (only top track renders) |
| Smart line wrap by script, max CPL / lines | missing |
| SRT/VTT/ASS/SSA/SBV import and export | done (subtitle codecs); ASS style round-trip partial |
| Set In/Out at playhead, split/merge cues | partial (split; merge, set in/out missing) |
| Offset shift, two-point resync, FPS conversion | missing |
| Find and replace (diacritic/case-insensitive), QA scanner (overlaps, CPS, durations, gaps) | missing |
| Soft-subtitle muxing (mov_text), per-track subtitle export | partial (SRT export; muxing missing) |

## Image and Thumbnail Studio
| Item | Status |
|---|---|
| Shared engine (GL effects, fonts, LUTs) | ready to reuse |
| Frame to Image Studio, cutout, stroke/shadow, aspect presets | partial (frame grab only) |
| Layer stack, blend modes, shapes, text, adjustments, LUTs | missing as a studio (engine pieces exist) |
| Healing brush, radial/linear/brush masks, crop/straighten, RAW/DNG | missing |
| Background removal, bg blur/colour/image, save as sticker | missing |
| Collage grids, carousel splitter | missing |
| Ken Burns, depth parallax | done (P3-07); beat-synced slideshow missing |
| Upscale/denoise, BYOK gen fill, batch presets, PNG/JPG/WebP, target size | missing |

## Milestones (build order, one PR each, highest impact first)
**M1 Audio essentials**
- [x] N-01 Voiceover recording onto an audio lane (countdown, live level, punch-in at playhead).
- [x] N-02 1-tap noise cleanup: FFmpeg `afftdn` spectral denoiser (LGPL) rendered to a cleaned copy, strength
      chips; voice isolation preset (denoise + band-pass).
- [x] N-03 Find beats: onset detection on the waveform (pure JVM, tested) -> beat markers on music clips, snap.
- [x] N-04 Text-to-speech voiceover (Android TTS, offline voices) as a normal audio clip. Online Arabic voices: Gemini TTS and Groq Orpheus Arabic (Saudi) via the user's keys (`core:ai CloudTts`, TtsSheet engine chips).
- [x] N-05 Voice effects (robot, chipmunk, deep, echo, radio) via FFmpeg filters.
- [ ] N-06 Loudness normalize to LUFS target at export (-14 / -16 / -23) with true-peak limit (done); constant-power crossfades, pan (open).

**M2 Visual essentials**
- [x] N-07 Background canvas for aspect mismatch: blur, colour, gradient, image.
- [x] N-08 Free music/SFX library (network on user action, offline cache).
- [x] N-09 Background removal (MediaPipe selfie segmenter, bundled 250 KB, LiteRT, on device) as an editable matte
      (`Clip.cutout`: softness/grow/invert; mattes in files/cutout, 8/s for video). People only; cutout to sticker
      library is still open (N-24).
- [x] N-10 Object tracking pinning text/sticker/blur/mask (keyframes written, editable).
- [ ] N-11 Collage / split-screen layouts.

**M2b Pro precision (from the updated spec)**
- [x] N-28 Color grading complete: exposure, highlights/shadows, whites/blacks, tint, vibrance, 8-channel HSL, tone
      curves (one GLSL pass), keyframable.
- [ ] N-29 Blend modes: Overlay, Soft Light, Add, Difference, Darken, Lighten.
- [x] N-30 Multi-masks per clip with add/subtract/intersect and expansion (additive `Clip.extraMasks`, no migration needed; extras not keyframed or in presets yet).
- [x] N-31 Numerical entry for keyframe values, speed nodes, font sizes.
- [x] N-32 Subtitle tools: offset, two-point resync, FPS convert, find/replace, QA scanner, merge, set in/out, smart
      wrap with CPL.
- [ ] N-33 Translation glossary, tone and custom prompt; all caption tracks rendered with top/bottom placement.
- [x] N-34 Head and tail transitions, apply transition to all/selected clips.
- [ ] N-35 Audio: compressor and pan (done); limiter at export via loudness true peak; stackable audio FX, breath removal (open).
- [ ] N-36 Find clip in library / timeline; marker notes; track hide; preview quality toggle.
- [ ] N-37 Soft-subtitle muxing on export; per-track subtitle export.
- [ ] N-38 Local agent interface (tools and Claude-app route done, socket/intent transport still open): MCP-shaped tools (`AgentTools`, JSON-RPC, every call one undo step) plus Claude-app copy/paste in "Tell ITEdit what to do". No socket yet (needs Ismail's choice).
- [ ] N-39 Stem separation (on-device model, optional download).
- [ ] N-40 Roll trim; Multicam Studio.
- [x] N-42 Clear Social Export: 1080p30 H.264 High VBR (3-8 Mbps), Rec. 709, faststart, optional temporal denoise.
- [x] N-41 HDR / 10-bit opt-in: Media3 KEEP_HDR composition for HDR sources, HDR-aware shaders, 10-bit HEVC export, tone-map override.
- [x] N-43 Multi-select clips and captions: batch auto captions, translate, duplicate, paste style, delete.

**M3 Editing depth**
- [ ] N-12 Slip / slide trim. N-13 Compound clips. N-14 Edit by transcript (delete words = cuts).
- [ ] N-15 Bilingual captions on screen. N-16 Annotation/handwriting layer with reveal. N-17 Speed up to 100x.
- [ ] N-18 Compressor to target size; 50 fps. N-19 XML/EDL export (FCPXML + CMX3600). N-20 LUT export, archive
      bundles fonts/LUTs, QR preset share.
- [ ] N-21 MultiCam audio sync (cross-correlation, pure JVM). N-22 Template slots.

**M4 Image and Thumbnail Studio**
- [ ] N-23 Studio shell: frame -> image, layers (image, text, shape), blend modes, adjustments + LUTs, aspect
      presets, PNG/JPG/WebP export with target size.
- [ ] N-24 Cutout with stroke and shadow, background replace, save as sticker (reuses N-09).
- [ ] N-25 Selective masks, crop/straighten/perspective, healing brush (shares the watermark-removal inpaint).
- [ ] N-26 Collage grids, carousel splitter, batch preset apply, beat-synced slideshow (reuses N-03).
- [x] N-43 Smart audio edit: Cut to beats (snaps main-track cuts to beat marks), Auto highlights (keeps liveliest parts to a target length), voiceover live noise cleanup (voice-recognition mic path).
- [~] N-27 Upscale done (Upscale quick action HD/UHD for photos+video: Fast = FFmpeg Lanczos+unsharp, AI = EDSR x4 LiteRT tiles; export "Sharpen detail"). Open: denoise, RAW/DNG import, BYOK generative fill hook.
- [x] N-41 Scenes & match: sensitive scene-change scan (cut/flash/fade/sudden motion, camera moves), mood from script+footage -> free music search, B-roll spots with picture keywords. Open: stock B-roll download (needs a free Pexels/Pixabay key), face-aware upscale is N-27 (EDSR, faithful, not generative).

Low priority / out of scope for $0 offline: AI avatars, dubbing with voice clone, image-to-video, Vulkan renderer.
- [x] N-45 Colour match: Filters sheet "Match the look of another clip" (per-channel histogram match of a frame to a reference clip frame, baked to an imported-style .cube LUT; `ColorMatch` in core:project).
- [x] N-46 Animated GIF stickers: Elements sheet "Add your own animated GIF" (SAF pick, copied to the sticker cache, own `GifDecoder` in core:project, frames drawn by `StickerFrames` in preview and export). Catalog keys ending in .gif also play, so a user-added GitHub catalog can list GIFs. Open: APNG/animated WebP, optional GIPHY/Tenor key search.
- [x] N-47 Eye contact: Retouch face slider "Eye contact" moves each iris to the middle of its eye opening (shader, FaceMarks gets eye-socket centres; old saved faces need "Find face again"). Static: one face position and one gaze for the whole clip, no per-frame gaze tracking.
- [x] N-48 Clean plate: EraseEditor chip "Clean plate" removes a moving person/object from a locked-off shot (median of 9 frames over the clip saved as the fill picture; `CleanPlate` in core:project). Static camera only; for a moving camera use Follow movement + AI fill per still.
- [x] N-04c My voices: TTS sheet "My voices" saves a 10-30 s sample (own voice or agreed speaker, consent box) and copies it with Habibi-TTS through a Gradio server (public HF Space `chenxie95/Habibi-TTS`, `/basic_tts`, or your own PC/Colab; address editable). `core:ai MyVoices.kt`. Free, shared Space can queue; the Space's API names may change.
- [x] N-04d Lahgtna OmniVoice beside Habibi in My voices: copy a sample (`_clone_fn`, transcript optional) or design a voice from gender, age (incl. Elderly) and pitch (`_design_fn`) on the demo Space `oddadmix-lahgtna-omnivoice-demo.hf.space` or your own server. Code is Apache 2.0; the model page declares no licence, so nothing is bundled.
- [x] N-04e SILMA TTS v1 (formal Arabic, 150M) in My voices via its public Space `silma-ai/silma-tts-v1-demo` (`/do_inference`) or your own `silma-tts-app`. Weights Apache 2.0, code MIT; always the user's own sample (its demo voice is demo-only).
- [x] N-04f Voice engines are plugins: data entries with repo link, licence, server, update check, add from a GitHub repo (`itedit-voice.json`, see docs/ENGINES.md). On-device SILMA is not done (see thread notes).
- [x] N-04g More ready MSA voices without a sample: all 30 Gemini voices (man or woman, tone word), and the "3arab voices (MSA)" engine (Apache 2.0, Arabic-only, `/gradio_inference` on the 3arab VoiceDesign Space) with 11 ready voice descriptions. Empty text + Listen plays a short Arabic test sentence. Offline Piper (ar_JO kareem) not added: single voice, licence unstated, needs sherpa TTS bindings.
