# Architecture

## Modules
| Module | Type | Owns | Phase |
|---|---|---|---|
| `app` | Android app | Activity, navigation, DI wiring, foreground services | 1 |
| `core:timeline` | JVM | Timeline model, frame/sample time math, pure edit ops, ripple, locks | 1 (exists) |
| `core:subtitle` | JVM | SRT/VTT codecs, cue validation for AI/clipboard edits | 1 (exists) |
| `core:project` | JVM | `ProjectDocument` JSON, schema migration, crash-safe bundle save, media resolve/relink | 1 (exists) |
| `core:storage` | Android lib | SAF `BundleFiles`, Room 3 recents + undo journal, asset-folder indexer (fonts, LUTs, SFX) | 1 |
| `core:media` | Android lib | Import + probing (exists), Timeline to Media3 `Composition`, preview player, export service, proxies | 1 |
| `feature:editor` | Android lib | Compose editor: Canvas timeline, preview, inspector | 1 |
| `core:effects` | Android lib | GLSL `GlEffect`s: LUT, 24 blend modes, chroma key, keyframes | 2 |
| `core:ffmpeg` | Android lib | FFmpeg wrapper behind an interface (GIF/VP9/MP3 export, ASS, odd formats) | 2 |
| `core:whisper` | Android lib + NDK | whisper.cpp JNI, word timestamps to subtitle track | 3 |
| `core:ai` | Android lib | AI router (Gemini free tier, OpenRouter free, Ollama), Claude clipboard bridge | 3 |

Dependency direction: `app` -> `feature:*` -> `core:media|storage` -> `core:project` -> `core:timeline|subtitle`. JVM modules depend on nothing Android.

## Data flow
`Timeline` (immutable, `core:timeline`) is the single source of truth. Every edit returns a new `Timeline`;
undo/redo is a stack of snapshots, persisted as a journal in Room for crash recovery. `core:media` maps the
same `Timeline` to a Media3 `Composition`, used both for preview (`CompositionPlayer`) and export
(`Transformer`), so what you preview is what you render.

## Project bundle (`.itedit`)
A folder (zipped for sharing) chosen by the user through SAF:
```
MyProject.itedit/
  project.json        # kotlinx.serialization: schemaVersion, timeline, media table, subtitle cues
  project.json.bak    # previous save, used if project.json is corrupt
  media/              # optional copies of source media ("Collect media")
  proxies/            # 540p/720p proxies for 4K/HDR sources
```
On open, each media reference is resolved: bundled copy, then persisted URI, then a relink prompt that
matches by file name + duration + size. Projects never fail to open because of missing media.

## How the brief's pain points are handled
| Pain point | Mechanism |
|---|---|
| Export freezes at 99% / OOM | One export at a time in a foreground service (`mediaProcessing` type), hardware encoder first, progress watchdog that cancels and retries with lower resolution or software encode on stall. Segmented export with resume is a Phase 2 option, not a built-in Media3 feature. |
| Audio drift | Exact rational time math (`TimeBase.kt`), cuts snapped to frames, audio mixed at 48 kHz by Media3's audio pipeline. |
| Missing media | Bundles + relink prompt (above). |
| Scrambled timeline | Track lock + ripple toggle enforced in `Edits`, covered by unit tests. |
| 4K scrubbing lag | Background proxy generation with Transformer; preview uses proxies, export uses originals. |
| Asset stores | User picks an "ITEdit Assets" folder; `fonts/`, `luts/`, `sfx/` are indexed locally. |
| Fonts | `FontLibrary`: imported and Google Fonts files live in app storage as plain .ttf/.otf (WOFF/WOFF2/TTC converted by `core:project` `font/`); assets-folder fonts are read in place. Script detection from `cmap` picks the preview sample. |

## Risky decisions (decided or pending)
1. **FFmpeg (decided 2026-12-09 by Ismail).** `dev.ffmpegkit-maintained:ffmpeg-kit-full` 8.1.x from Maven
   Central: LGPL build (libvpx, opus, lame, libass, openh264; no GPL x264/vid.stab), 16 KB page aligned, same
   `com.arthenica.ffmpegkit` API as the retired FFmpegKit. Trade-off accepted: one unaffiliated maintainer and
   about 31 MB per ABI. It lives only in `core:ffmpeg`, behind `Ffmpeg.run`, so swapping to a CI-built
   FFmpegKitNext later touches one module. Media3 still does import, preview and MP4 export; FFmpeg converts
   the rendered MP4 to WebM, GIF, MP3 and WAV, and will do reverse and stabilize (`deshake`, LGPL).
2. **whisper.cpp (Phase 3).** Build from source (v1.9.x) with CMake/NDK, **arm64-v8a only** to keep the APK
   small (native lib is a few MB). Models (tiny/base, quantized, roughly 30 to 150 MB) are never bundled: the
   user downloads one on demand or drops a `.bin` into `ITEdit Assets/models/`. Adds NDK time to CI; cache it.
3. **API keys.** `EncryptedSharedPreferences` is deprecated in `security-crypto` 1.1.0. Use Tink AEAD with an
   Android Keystore master key and store ciphertext in DataStore.
4. **Room 3.** `androidx.room3` 3.0.x is the current major: KSP only, suspend/Flow DAOs, needs `sqlite-bundled`.
5. **Signing.** One release keystore forever. If it is lost, Obtainium cannot update the installed app (you
   must uninstall and lose app data). Back it up outside GitHub. See RELEASES.md.
6. **`CompositionPlayer`** is still marked experimental in Media3; pin the Media3 version and keep its use
   behind `core:media` so an API change touches one module.
