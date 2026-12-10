# Gap list: ITEdit vs top Android editors (2026-12-10)

Requested by Ismail. Compares `main` (plus PR 82 brand kit, merged P3-07 parallax/Ken Burns, and the pending
watermark remover) against Adobe Premiere mobile, YouCut, Video.Guru, VN, YouTube Create, Edits, HeyGen, and the
earlier benchmarks CapCut, KineMaster, InShot, LumaFusion and InVideo, including paid tiers. Research only;
nothing here is scheduled yet. Priority: **H** = most apps have it and users expect it, **M** = strong
differentiator, **L** = niche, cloud-cost heavy, or conflicts with the $0/offline rules.

App keys: PR Premiere, YC YouCut, VG Video.Guru, VN, YT YouTube Create, ED Edits, HG HeyGen, CC CapCut,
KM KineMaster, IS InShot, LF LumaFusion, IV InVideo.

## Video
| Missing | Who has it | Pri |
|---|---|---|
| Background canvas for aspect mismatch: blurred copy, colour, gradient or image fill (we only letterbox/crop) | IS, YC, VG, VN, CC, KM | H |
| Background removal / auto cutout (planned P3-04, not built) | CC, KM, IS, PR, IV | H |
| Motion tracking: text, sticker or mask follows an object (P3-04, not built) | CC Pro, KM, LF | H |
| Collage / split-screen layouts and grids | YC, IS, CC, KM, VG | M |
| AI video enhance: upscale, denoise, sharpen, frame-rate boost | CC Pro, KM, YC | M |
| Object / generative remove beyond watermarks (fill a region in moving video) | PR (Generative Fill), KM | M |
| Face/region blur or pixelate that follows a face | YC, IS, CC | M |
| HDR / 10-bit export (sources are tone-mapped to SDR today) | CC Pro, LF, KM | M |
| Photo slideshow / auto music video from a batch of photos | YC, VG, IS, CC | L |
| Body and face retouch (smooth skin, reshape) | CC, IS | L |
| Multicam sync and angle switching | LF | L |
| Image-to-video and AI video generation | PR (Firefly), CC, IV | L |

## Audio
| Missing | Who has it | Pri |
|---|---|---|
| Voiceover recording onto a lane, with countdown and punch-in | YT, VN, IS, KM, CC, VG, LF | H |
| Noise reduction / "enhance speech" (in P2-19 notes, no code found) | YT, PR, CC Pro, KM, LF | H |
| Beat detection: beat marks on music lanes, snap and auto-cut to beats | YT, ED, VN, CC, PR (soon), KM | H |
| Free music and sound-effect library (in-app browse, offline cache) | YT, CC, YC, IS, KM, VG, PR, ED | H |
| Text-to-speech voiceover (Android TTS offline, Piper as option) | CC, KM, IV, HG | H |
| Voice changer / voice effects (robot, chipmunk, echo, radio) | CC, KM, IS, VG | M |
| Loudness target per platform (e.g. -14 LUFS) at export | LF, CC Pro | M |
| AI sound-effect generation from a prompt | PR (Firefly) | L |

## Text and captions
| Missing | Who has it | Pri |
|---|---|---|
| Word-by-word effects on title layers (P3-06d open) | VN, CC | M |
| Separate In / Out / Loop text animations (we have one `TitleAnim`) | CC, VN, IS, KM | M |
| Text templates: animated lower thirds, subscribe/follow buttons, call-outs | CC, KM, VN, IS, IV | M |
| Bilingual captions on screen at once (only the top caption track renders now) | ED, CC | M |
| Edit video by editing the transcript (delete words = cut) | CC, IV, PR desktop | M |
| Auto emoji / keyword highlight in captions | CC, ED | L |
| Curved / arc text | CC | L |

## Elements and stickers
| Missing | Who has it | Pri |
|---|---|---|
| Animated stickers and GIF search (GIPHY/Tenor free API keys, plus Lottie playback) | YT, IS, CC, KM, YC, VG | H |
| Overlay packs: light leaks, dust, particles, film burns as blend-mode layers | CC, KM, VN, PR (Stock) | M |
| Animated emoji (Noto animated emoji, free) | CC, IS | L |

## Effects and transitions
| Missing | Who has it | Pri |
|---|---|---|
| True overlapping cross-dissolve (A/B overlap; current transitions split head/tail) | all | M |
| Bigger transition set: 3D cube/flip, glitch, light flash, spin, whip pan with motion blur | CC, KM, VN, IS | M |
| Camera-move presets (handheld, dolly, zoom punch) as one-tap effects | ED, CC | M |
| Retro/VHS/lens flare/light rays/AI style effects | CC, KM, IS | L |

## AI tools
| Missing | Who has it | Pri |
|---|---|---|
| Long video to short clips: find best moments, reframe, caption in one go | CC, IV, VG | M |
| AI auto-edit: footage + music to a beat-synced draft | CC, ED, VN | M |
| AI dubbing: translate with voice clone and lip sync | HG, CC Pro | L |
| AI avatars / talking heads from a script | HG, CC, IV | L |
| Script-to-video with stock footage | IV, CC | L |
| Content-idea assistant / trend insights | ED, YT | L |

## Export and workflow
| Missing | Who has it | Pri |
|---|---|---|
| Project templates: save a project as a reusable template with replaceable slots | CC, VN, PR, ED, IS, KM | M |
| Share sheet after export (YouTube, Instagram, TikTok via Android share; no upload APIs) | YT, ED, CC, all | M |
| In-app camera capture (with teleprompter) | ED, YT, CC, IV | L |
| Target file size / compressor export | YC | L |
| Desktop handoff: FCPXML/Premiere XML export | LF, PR | L |
| Cloud sync across devices (Drive SAF already covers storage) | CC, PR | L |

## Suggested next batch (highest value, all offline and $0)
1. Voiceover recording + noise reduction (RNNoise `arnndn` via FFmpeg, or a small on-device model).
2. Beat detection with beat marks and snap (onset detection on the waveform, pure JVM).
3. Background canvas (blur/colour/image) in the compositor.
4. Text-to-speech voiceover via Android TTS.
5. Free music/SFX library and GIF/animated sticker search (both need a free API key, network on user action).
6. Background removal and motion tracking (P3-04).

Sources: Adobe blog (Premiere on Android, 2026-09-22), Hypebeast (Edits update, 2026-06), YouTube blog
(YouTube Create), vidpros.com (CapCut Free vs Pro 2026), plus app store listings and prior benchmark notes.
