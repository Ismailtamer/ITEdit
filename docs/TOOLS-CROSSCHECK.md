# Editor tools cross-check (2026-12-18)

Ismail's list of CapCut/VN-style tools checked against `main` (code, not docs). **Have** / **Partial** / **Missing**.
Priority for building: T1 = small, offline, pure shader or model work; T2 = needs an on-device model; T3 = cloud or out of scope.

| Tool | Status | Notes |
|---|---|---|
| Filters, LUTs, exposure, contrast, saturation, temperature, vignette, HSL, curves, highlights/shadows | Have | N-28 |
| Sharpen | Have | Effect stack (this PR) |
| Fade (lifted blacks) | Have | Effect stack (this PR) |
| Grain | Have | Film grain effect |
| Speed constant 0.1-100x, ramps (Montage, Hero...) | Partial | Up to 100x; custom curve editor missing (T1) |
| Split, trim, delete, duplicate, replace, delete left/right | Have | |
| Slip trim | Have | Quick actions Slip back/forward (5 frames) |
| Effects: blur, shake, zoom, glitch, RGB split, pixelate, flash... | Have | |
| Volume, fades, extract audio, EQ, pan, compressor, duck | Have | |
| Noise reduction, voice isolation, voice effects, beats, loudness | Have | N-02/03/05/06 |
| Crop and aspect ratios, rotate (any angle) | Have | |
| Flip horizontal / vertical | Have | Effect stack (this PR); rotate any angle via keyframes |
| Fit / Fill | Have | |
| Background (blur, colour, gradient) | Have | Image fill missing |
| Border | Partial | White frame in the effect stack (this PR); colour choice missing |
| Opacity, blend modes | Partial | Normal, Screen, Multiply plus approximate Add, Lighten, Darken, Overlay, Soft Light, Hard Light (alpha-over trick, exact over black/white/grey). True backdrop blending (Difference, Exclusion, exact Overlay) is impossible in export: Media3 hard-codes its compositor and Transformer has no hook |
| In / Out / Loop animation presets for clips | Have | Quick action "Animate": 8 in, 8 out, 4 loop, written as keyframes |
| Masks (linear, mirror, circle, rect, heart, star, feather, stacked) | Have | |
| Chroma key | Have | |
| Cutout / auto background removal | Missing (T2) | N-09 |
| Camera / object tracking | Done: Track quick action (patch tracker, X/Y keyframes; no AI model) | N-10 |
| Stabilize | Have | deshake |
| Motion blur | Partial | Sideways and zoom blur effects; true per-motion blur missing |
| Mosaic (whole clip) | Have | Pixelate effect |
| Regional mosaic / blur, Magnifier | Have | Quick action "Spot blur/zoom": masked copy on a new lane |
| TTS | Have | N-04 |
| Stories / multi-clip layouts, collage | Missing (T1) | N-11 |
| Reverse, freeze | Have | |
| PiP lane up/down | Have | Lane up/down quick actions |
| Keyframes (position, scale, rotation, opacity, volume, colour, mask) | Have | |
| Export resolution, fps, bitrate, HDR | Have | AI upscaling missing (T2) |
| Stickers, elements, GIF/animated | Partial | Catalog and Lottie frames; GIF search missing |
| Generate media with AI | Missing (T3) | Only via BYOK, out of scope |
| Retouch, relight | Missing (T2/T3) | |
| Transcript editing, video translator | Partial | Script-to-cut done; delete-words and dubbing missing (T2) |
| Text: style, stroke, background, shadow, glow, animation, bubbles, curve | Mostly have | Curve text, bubbles missing |
| Batch / multi-select | Have | N-43 |

## Build order (one PR per group)
1. Clip look: sharpen, fade, border, flip (done).
2. Blend modes (N-29) and motion blur.
3. In/Out/Loop clip animations.
4. Regional blur/mosaic and magnifier (mask-driven).
5. Slip trim and speed to 100x (done).
6. T2 items (cutout, tracking) as separate threads.

## Retouch and relight (2026-12-18, approved by Ismail)
- Done (effect stack, live preview in player and tiles): Smooth skin (edge-preserving, skin-tone mask only), Soft glow, Light from left / right / above, Fill light (lifts shadows).
- Open: face landmarks (MediaPipe Face Landmarker) for reshape (slim face, enlarge eyes), makeup (lips, blush), teeth whitening, face-aware relight.
- N-44 Face retouch (quick action "Retouch face"): on-device BlazeFace + 478-point landmarks (LiteRT, bundled 2.8 MB) find the face on the playhead frame; shader does slim face, bigger eyes, lip colour, blush, teeth whitening. One static face position per clip (not tracked per frame); upright faces only; first face only.
