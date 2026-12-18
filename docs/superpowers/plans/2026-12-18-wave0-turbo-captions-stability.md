# Wave 0: Turbo Captions, Bilingual Rendering & P0 Stability Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Eliminate P0 native/FFmpeg/service/CI hazards and deliver 3–6× faster compressed-audio cloud captioning, one-tap multi-language wizard commit, and simultaneous stacked bilingual caption rendering in preview and export.

**Architecture:** Fix low-level native/FFmpeg/service safety first (`WhisperEngine`, `FfmpegArgs`, `HeavyJobGate`), then upgrade the cloud ASR transport (`SpeechToText` + `AudioPayloadEncoder` + `CaptionService`) to encode compressed mono AAC/M4A with silence skipping, pipelined decode, and adaptive concurrency. Finally, add multi-track bilingual layout math in `:core:project` wired identically into preview (`CaptionRenderer`/`CaptionHandles`) and export (`CaptionBurnIn`), connect the one-tap `AutoCaptionSheet` wizard on top of PR #148's parallel translation chunks, and harden CI/native downloads.

**Tech Stack:** Kotlin 2.4.21, AGP 9.5.3 (built-in Kotlin), Gradle 9.8.2, Jetpack Compose BOM 2026.12.00, Media3 1.11.1, `ffmpeg-kit-full` 8.1.9 (LGPL), `whisper.cpp`, ML Kit Translate, Tink AEAD, JUnit 4 + `kotlin-test` + `kotlinx-coroutines-test`.

**Spec:** `docs/superpowers/specs/2026-12-18-cutting-edge-studio-ux-ai-design.md` (baseline synced to `main` @ `4277be8`, after PR #146 `N-09 AI cutout` and PR #148 parallel translation chunks).

> **Scope note:** This spec covers three independent waves. This plan delivers **Wave 0** (working, testable software on its own). Follow-on plans (`wave1-studio-ui-text-timeline.md` and `wave2-photo-upscale-25d-motion.md`) will be authored right after Wave 0 merges.

---

## Global Constraints

- `$0` offline-first stack only; no paid SDKs, no analytics, no ads, no telemetry (`AGENTS.md` Hard Rule #1).
- Reuse existing pinned runtimes in `gradle/libs.versions.toml` (`litert 2.3.0`, `media3 1.11.1`, `ffmpeg-kit-full 8.1.9` LGPL, `whisper.cpp`, `mlkit-translate 17.0.3`, `tink 1.24.0`). No hardcoded versions in module build files.
- LGPL FFmpeg filters only, isolated inside `:core:ffmpeg` (`AGENTS.md` Hard Rule #3).
- AGP 9.5 built-in Kotlin (`minSdk 29`, `targetSdk 36`, `compileSdk 37.1`, `arm64-v8a`, KSP only).
- Pure logic goes in JVM modules (`:core:timeline`, `:core:subtitle`, `:core:project`, `:core:ai`) with JUnit tests; Android modules stay thin.
- Time is `Long` microseconds everywhere; `Timeline` is immutable.
- Every AI subtitle edit passes `SubtitleValidator.validateTextOnlyEdit`. Overwriting an existing track shows a diff review; brand-new translated tracks created by the one-tap wizard commit atomically in one undoable edit (with Undo + immediate "Edit lines" shortcut).
- One heavy foreground job at a time (`HeavyJobGate`).

---

## Review Focus

1. **Silent/empty audio window in compressed cloud ASR** — `CaptionService.cloud` skips windows that reduce to `< 0.5 s` after `Transcripts.skipSilence` without encoding or uploading a 0-byte `.m4a` and returns `emptyList()` (tested in Task 3).
2. **Concurrent `WhisperEngine.abort()` racing `close()`** — invoking `abort()` from another thread while `close()` runs never calls `nativeAbort` on a freed handle and never throws (tested in Task 1).
3. **Existing project with 2 subtitle tracks sharing default `positionY = 0.88f` and one muted track** — `Captions.visibleTracks` filters out muted tracks; in `STACKED_BOTTOM` mode, Track 2 stacks above Track 1's measured box with zero pixel overlap (tested in Task 4).
4. **HTTP 429 burst during parallel cloud transcription or multi-language wizard + malformed LLM cue index** — `CloudThrottle` backs off and retries up to 3× without dropping completed chunks, and `CaptionAi.parse` returns `ok = false` instead of throwing `NumberFormatException` on 12-digit cue numbers (tested in Tasks 3 & 5).
5. **Concurrent Export + ClipJob/AutoCaptions + audio-only export on HDR project** — `HeavyJobGate` serializes `Ffmpeg.run` calls with unique per-run temp dirs, and audio-only (`M4A`/`MP3`/`WAV`) export disables video, HDR, titles, and captions before invoking `Exporter.export` (tested in Task 2).

---

## File Structure

### Created
- `core/ai/src/main/kotlin/dev/itedit/core/ai/CloudThrottle.kt` — Adaptive concurrency limiter + HTTP 429 exponential backoff helper (pure JVM, unit-tested).
- `core/ai/src/test/kotlin/dev/itedit/core/ai/CloudThrottleTest.kt` — Unit tests for concurrency cap, 429 retry/backoff, and non-429 immediate failure.
- `core/media/src/main/kotlin/dev/itedit/core/media/AudioPayloadEncoder.kt` — Encodes 16 kHz mono PCM `FloatArray` to 48 kbps AAC/M4A `ByteArray` using Android `MediaCodec` + `MediaMuxer`.
- `core/project/src/main/kotlin/dev/itedit/core/project/BilingualLayout.kt` — Pure JVM `BilingualMode` enum (`SINGLE`, `STACKED_BOTTOM`, `SPLIT_TOP_BOTTOM`) and collision-free vertical slot math.
- `core/project/src/test/kotlin/dev/itedit/core/project/BilingualLayoutTest.kt` — Unit tests for single, stacked-bottom collision avoidance, split top/bottom, and muted-track filtering.
- `feature/editor/src/main/kotlin/dev/itedit/feature/editor/HeavyJobGate.kt` — Process-wide coroutine `Mutex` + `yieldToHeavyJob()` coordinator shared by all 5 foreground services.
- `feature/editor/src/test/kotlin/dev/itedit/feature/editor/HeavyJobGateTest.kt` — JVM unit tests verifying strict mutual exclusion and cancellation release.

### Modified
- `core/whisper/src/main/kotlin/dev/itedit/core/whisper/WhisperEngine.kt` — `ReentrantReadWriteLock` around native `handle` + injectable test hook.
- `core/whisper/src/main/kotlin/dev/itedit/core/whisper/AudioDecoder.kt` — Move `extractor`/`codec` creation inside `try/finally` + streaming per-buffer downsample to 16 kHz.
- `core/project/src/main/kotlin/dev/itedit/core/project/FfmpegArgs.kt` — Replace GPL `hqdn3d` with LGPL `atadenoise`.
- `core/project/src/test/kotlin/dev/itedit/core/project/SocialExportTest.kt` — Assert LGPL `atadenoise` (and absence of `hqdn3d`).
- `feature/editor/src/main/kotlin/dev/itedit/feature/editor/ExportService.kt`, `CaptionService.kt`, `ClipJobService.kt`, `ProxyService.kt`, `BackupService.kt` — Wire `HeavyJobGate`, per-run temp dirs, `Throwable` OOM guard, throttled main-thread `startForeground`, audio-only strip-video, and bitmap recycling.
- `core/media/src/main/kotlin/dev/itedit/core/media/ThumbnailCache.kt`, `WaveformCache.kt`, `feature/editor/src/main/kotlin/dev/itedit/feature/editor/BrandStore.kt` — `applicationContext`, `release()`, main-thread `onLoaded`, bounded `LruCache`.
- `core/ai/src/main/kotlin/dev/itedit/core/ai/SpeechToText.kt`, `core/ai/src/test/kotlin/dev/itedit/core/ai/SpeechToTextTest.kt` — Add `AudioPayload(bytes, mimeType, filename)` supporting `audio/mp4` + `audio/wav` fallback.
- `core/project/src/main/kotlin/dev/itedit/core/project/ProjectDocument.kt`, `Captions.kt`, `core/project/src/test/kotlin/dev/itedit/core/project/CaptionsTest.kt` — Add `bilingualMode: BilingualMode`, `!track.muted` filter, `visibleTracks(doc)`, and `addTranslatedTracks(...)` (Track 3+ muted by default).
- `core/media/src/main/kotlin/dev/itedit/core/media/CaptionRenderer.kt`, `CaptionBurnIn.kt`, `feature/editor/src/main/kotlin/dev/itedit/feature/editor/CaptionHandles.kt` — Render all `visibleTracks(doc)` simultaneously with stacked bottom layout parity.
- `core/ai/src/main/kotlin/dev/itedit/core/ai/CaptionAi.kt`, `core/ai/src/test/kotlin/dev/itedit/core/ai/CaptionAiTest.kt` — Safe `toIntOrNull()` and clear `changes` when `problems.isNotEmpty()`.
- `feature/editor/src/main/kotlin/dev/itedit/feature/editor/CaptionAiController.kt`, `AutoCaptionSheet.kt`, `AiSettingsStore.kt` — One-tap wizard (`Transcribe → Parallel Translate → Style → Atomic Commit`), ML Kit no-key fallback, `parsed.ok` check in `translateOnDevice`, off-main Tink + Keystore recovery.
- `.github/workflows/android-build.yml`, `.github/dependabot.yml`, `core/whisper/src/main/cpp/CMakeLists.txt`, `core/whisper/build.gradle.kts`, `AGENTS.md` — Release decoupling, single-runner release, tarball + SHA-256 verification, `@CacheableTask`, updated Rule #4 scope.

---

### Task 1: Native Whisper UAF Fix, AudioDecoder Leak Fix & LGPL FFmpeg Denoise

**Files:**
- Modify: `core/project/src/main/kotlin/dev/itedit/core/project/FfmpegArgs.kt:31-44`
- Test: `core/project/src/test/kotlin/dev/itedit/core/project/SocialExportTest.kt`
- Modify: `core/whisper/src/main/kotlin/dev/itedit/core/whisper/WhisperEngine.kt:11-65`
- Modify: `core/whisper/src/main/kotlin/dev/itedit/core/whisper/AudioDecoder.kt:20-105`
- Test: `core/whisper/src/test/kotlin/dev/itedit/core/whisper/WhisperHandleLockTest.kt`

**Interfaces:**
- Consumes: `FfmpegArgs.socialFinish`, `WhisperEngine` native JNI methods.
- Produces:
  - `FfmpegArgs.socialFinish(...)` emitting LGPL `atadenoise=0a=0.02:0b=0.04:1a=0.02:1b=0.04:2a=0.02:2b=0.04` (never `hqdn3d`).
  - `internal class NativeHandleGate(initialHandle: Long, private val onAbort: (Long) -> Unit, private val onFree: (Long) -> Unit)` used by `WhisperEngine` to serialize `abort()` (read lock) vs `close()` (write lock, zeroing handle before `onFree`).

- [ ] **Step 1: Write failing tests for LGPL social denoise and concurrent `NativeHandleGate` abort/close**

In `core/project/src/test/kotlin/dev/itedit/core/project/SocialExportTest.kt`, update/add:
```kotlin
@Test fun socialDenoiseUsesLgplAtadenoiseNotGplHqdn3d() {
    val args = FfmpegArgs.socialFinish("in.mp4", "out.mp4", ExportSettings(social = true, socialDenoise = true))
    assertTrue(args.any { it.contains("atadenoise=") })
    assertFalse(args.any { it.contains("hqdn3d") })
}
```
Create `core/whisper/src/test/kotlin/dev/itedit/core/whisper/WhisperHandleLockTest.kt` (add `testImplementation(libs.junit)` to `core/whisper/build.gradle.kts` if absent):
```kotlin
@Test fun abortNeverSeesFreedHandleUnderConcurrency() {
    val freed = AtomicBoolean(false)
    val sawFreed = AtomicBoolean(false)
    val gate = NativeHandleGate(
        initialHandle = 42L,
        onAbort = { if (freed.get()) sawFreed.set(true) },
        onFree = { freed.set(true) },
    )
    val t = Thread { repeat(200) { gate.abort() } }
    t.start()
    gate.close()
    t.join()
    assertFalse(sawFreed.get())
    gate.abort() // no-op after close
    gate.close() // idempotent
}
```

- [ ] **Step 2: Run tests to verify failure**

Run: `./gradlew :core:project:test --tests 'dev.itedit.core.project.SocialExportTest' :core:whisper:testDebugUnitTest --tests 'dev.itedit.core.whisper.WhisperHandleLockTest' --console=plain -q 2>&1 | tail -40`
Expected: FAIL (`hqdn3d` still present; `NativeHandleGate` unresolved).

- [ ] **Step 3: Implement LGPL `atadenoise`, `NativeHandleGate` in `WhisperEngine.kt`, and `AudioDecoder.kt` resource safety**

1. In `FfmpegArgs.kt:39`, replace `"hqdn3d=1.5:1.5:6:6"` with `"atadenoise=0a=0.02:0b=0.04:1a=0.02:1b=0.04:2a=0.02:2b=0.04"` and update KDoc on line 33 (plus `ExportSettings.kt:49` KDoc).
2. In `WhisperEngine.kt`, add `internal class NativeHandleGate` backed by `ReentrantReadWriteLock`: `withHandle { ... }` and `abort()` acquire `readLock` and no-op when `handle == 0L`; `close()` acquires `writeLock`, captures `h = handle`, sets `handle = 0L`, then invokes `onFree(h)` if `h != 0L`. Delegate `WhisperEngine.transcribe`, `abort`, and `close` to `NativeHandleGate`.
3. In `AudioDecoder.kt:20-105`, declare `var extractor: MediaExtractor? = null` and `var codec: MediaCodec? = null` *outside* `try { ... } finally { runCatching { codec?.stop() }; runCatching { codec?.release() }; runCatching { extractor?.release() } }` so any exception in `setDataSource`/`createDecoderByType`/`configure`/`start` releases native resources. Downsample each decoded PCM buffer directly to 16 kHz mono as it arrives instead of buffering full 48 kHz stereo PCM.

- [ ] **Step 4: Run tests to verify pass**

Run: `./gradlew :core:project:test :core:whisper:testDebugUnitTest --console=plain -q 2>&1 | tail -40`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add core/project/src/main/kotlin/dev/itedit/core/project/FfmpegArgs.kt core/project/src/main/kotlin/dev/itedit/core/project/ExportSettings.kt core/project/src/test/kotlin/dev/itedit/core/project/SocialExportTest.kt core/whisper/build.gradle.kts core/whisper/src/main/kotlin/dev/itedit/core/whisper/WhisperEngine.kt core/whisper/src/main/kotlin/dev/itedit/core/whisper/AudioDecoder.kt core/whisper/src/test/kotlin/dev/itedit/core/whisper/WhisperHandleLockTest.kt
git commit -m "fix: guard WhisperEngine native handle, swap GPL hqdn3d to atadenoise, fix AudioDecoder leaks"
```

---

### Task 2: `HeavyJobGate`, Service Resilience, Audio-Only Fast Export & Cache Leak Fixes

**Files:**
- Create: `feature/editor/src/main/kotlin/dev/itedit/feature/editor/HeavyJobGate.kt`
- Test: `feature/editor/src/test/kotlin/dev/itedit/feature/editor/HeavyJobGateTest.kt`
- Modify: `feature/editor/build.gradle.kts` (add `testImplementation(libs.junit)` + `testImplementation(libs.kotlinx.coroutines.test)`)
- Modify: `feature/editor/src/main/kotlin/dev/itedit/feature/editor/ExportService.kt:79-245`
- Modify: `feature/editor/src/main/kotlin/dev/itedit/feature/editor/CaptionService.kt:152-222,363-391`
- Modify: `feature/editor/src/main/kotlin/dev/itedit/feature/editor/ClipJobService.kt:105-190`
- Modify: `feature/editor/src/main/kotlin/dev/itedit/feature/editor/ProxyService.kt:130-165`
- Modify: `feature/editor/src/main/kotlin/dev/itedit/feature/editor/BackupService.kt:80-135`
- Modify: `core/media/src/main/kotlin/dev/itedit/core/media/ThumbnailCache.kt:23-55`
- Modify: `core/media/src/main/kotlin/dev/itedit/core/media/WaveformCache.kt:20-65`
- Modify: `feature/editor/src/main/kotlin/dev/itedit/feature/editor/BrandStore.kt:85-115`
- Modify: `core/media/src/main/kotlin/dev/itedit/core/media/Exporter.kt:80-115`

**Interfaces:**
- Consumes: `ProxyManager.yieldToExport()`, `Exporter.export(...)`.
- Produces:
  - `internal object HeavyJobGate { suspend fun <T> withExclusive(kind: String, yieldProxy: Boolean = true, block: suspend () -> T): T; val activeKind: StateFlow<String?> }`
  - `ThumbnailCache.release()` (paired with `DisposableEffect` in `EditorScreen.kt` when Wave 1 lands; safe to call immediately).
  - `Exporter.export(..., removeVideo: Boolean = false)` skipping video tracks/GL effects/HDR/titles/captions when `removeVideo == true`.

- [ ] **Step 1: Write failing unit tests for `HeavyJobGate` mutual exclusion and cancellation release**

Create `feature/editor/src/test/kotlin/dev/itedit/feature/editor/HeavyJobGateTest.kt`:
```kotlin
@Test fun serializesConcurrentJobsAndReleasesOnCancel() = runTest {
    val active = AtomicInteger(0)
    val maxActive = AtomicInteger(0)
    val j1 = launch {
        HeavyJobGate.withExclusive("export", yieldProxy = false) {
            maxActive.accumulateAndGet(active.incrementAndGet(), ::maxOf)
            delay(50)
            active.decrementAndGet()
        }
    }
    val j2 = launch {
        HeavyJobGate.withExclusive("clip", yieldProxy = false) {
            maxActive.accumulateAndGet(active.incrementAndGet(), ::maxOf)
            delay(10)
            active.decrementAndGet()
        }
    }
    joinAll(j1, j2)
    assertEquals(1, maxActive.get())
    assertNull(HeavyJobGate.activeKind.value)
}
```
Also add a unit test verifying `ExportService` builds audio-only export params (`removeVideo = !format.video`, `captions = null`, `titles = emptyList()`, `hdr = false`) via a pure helper `internal fun ExportManager.Request.sanitizedForFormat(): ExportManager.Request`.

- [ ] **Step 2: Run tests to verify failure**

Run: `./gradlew :feature:editor:testDebugUnitTest --tests 'dev.itedit.feature.editor.HeavyJobGateTest' --console=plain -q 2>&1 | tail -40`
Expected: FAIL (`HeavyJobGate` unresolved).

- [ ] **Step 3: Implement `HeavyJobGate`, service hardening, audio-only fast export, and cache leak fixes**

1. Create `HeavyJobGate.kt` with a `Mutex`, `MutableStateFlow<String?>(null)`, optional `ProxyManager.yieldToExport()` before lock acquisition, and `try / finally` reset.
2. Wrap heavy work in `ExportService`, `CaptionService`, `ClipJobService`, `ProxyService` (`yieldProxy = false`), and `BackupService` inside `HeavyJobGate.withExclusive(...)`.
3. In `ExportService`: create a unique `File(Ffmpeg.workDir(this), "run-${System.nanoTime()}").apply { mkdirs() }` per export (deleted in `finally`), wrap `goForeground` in `try/catch (RuntimeException)`, catch `Throwable` (not `Exception`), call `sanitizedForFormat()` and pass `removeVideo = !request.settings.format.video` to `Exporter.export` (setting `EditedMediaItem.Builder.setRemoveVideo(true)` in `Exporter.kt`), and `recycle()` temporary bitmaps in `withCover`.
4. In `CaptionService`, `ClipJobService`, `ProxyService`, `BackupService`: wrap `goForeground` in `try/catch (RuntimeException)`; dispatch `CaptionService.report` and `ClipJobService.report` onto Main throttled to `>= 5%` delta or `>= 500ms`; catch `Throwable` in `ClipJobService`; clear `engine = null` in `CaptionService.local()` `finally` before `loaded.use` returns.
5. In `ThumbnailCache` & `WaveformCache`: store `context.applicationContext`, post `onLoaded()` onto `Handler(Looper.getMainLooper())`, and add `fun release()` to `ThumbnailCache` (cancelling its scope and evicting `LruCache`). In `BrandStore`: replace static `HashMap` with `LruCache<String, Bitmap>(24)` and recycle `small` in `palette()`.

- [ ] **Step 4: Run tests and debug compile to verify pass**

Run: `./gradlew :feature:editor:testDebugUnitTest :core:media:compileDebugKotlin :feature:editor:compileDebugKotlin --console=plain -q 2>&1 | tail -40`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add feature/editor/build.gradle.kts feature/editor/src/main/kotlin/dev/itedit/feature/editor/HeavyJobGate.kt feature/editor/src/test/kotlin/dev/itedit/feature/editor/HeavyJobGateTest.kt feature/editor/src/main/kotlin/dev/itedit/feature/editor/ExportService.kt feature/editor/src/main/kotlin/dev/itedit/feature/editor/CaptionService.kt feature/editor/src/main/kotlin/dev/itedit/feature/editor/ClipJobService.kt feature/editor/src/main/kotlin/dev/itedit/feature/editor/ProxyService.kt feature/editor/src/main/kotlin/dev/itedit/feature/editor/BackupService.kt feature/editor/src/main/kotlin/dev/itedit/feature/editor/BrandStore.kt core/media/src/main/kotlin/dev/itedit/core/media/Exporter.kt core/media/src/main/kotlin/dev/itedit/core/media/ThumbnailCache.kt core/media/src/main/kotlin/dev/itedit/core/media/WaveformCache.kt
git commit -m "fix: serialize foreground jobs via HeavyJobGate, harden services, skip video on audio-only export, fix cache leaks"
```

---

### Task 3: Turbo Cloud ASR Pipeline (Compressed AAC/M4A, Cloud Silence-Skip, Pipelined Decode & Adaptive 429 Throttle)

**Files:**
- Create: `core/ai/src/main/kotlin/dev/itedit/core/ai/CloudThrottle.kt`
- Test: `core/ai/src/test/kotlin/dev/itedit/core/ai/CloudThrottleTest.kt`
- Modify: `core/ai/src/main/kotlin/dev/itedit/core/ai/SpeechToText.kt:47-211`
- Test: `core/ai/src/test/kotlin/dev/itedit/core/ai/SpeechToTextTest.kt`
- Create: `core/media/src/main/kotlin/dev/itedit/core/media/AudioPayloadEncoder.kt`
- Modify: `feature/editor/src/main/kotlin/dev/itedit/feature/editor/CaptionService.kt:225-355`

**Interfaces:**
- Consumes: `Transcripts.skipSilence(pcm)`, `AudioDecoder.mono16k(...)`, `SpeechToText.transcribe(...)`.
- Produces:
  - `data class SpeechToText.AudioPayload(val bytes: ByteArray, val mimeType: String, val filename: String)`
  - `SpeechToText.transcribe(..., payload: AudioPayload? = null)` — when `payload` is provided (e.g. `audio/mp4`, `"audio.m4a"`), sends it directly to Gemini (`inline_data.mime_type`) and Groq/Cohere (`filename`/`Content-Type`); falls back to `wav(pcm)` when `payload == null`.
  - `AudioPayloadEncoder.encodeM4a(pcm: FloatArray, sampleRate: Int = 16_000, bitrateBps: Int = 48_000): ByteArray?` (returns `null` if MediaCodec fails so caller cleanly falls back to WAV).
  - `CloudThrottle(maxConcurrent: Int = 2, maxRetries: Int = 3, baseBackoffMs: Long = 1_500L)` with `suspend fun <T> run(isRateLimited: (Throwable) -> Boolean, block: suspend () -> T): T`.

- [ ] **Step 1: Write failing tests for `CloudThrottle` and `SpeechToText` M4A payload encoding**

Create `core/ai/src/test/kotlin/dev/itedit/core/ai/CloudThrottleTest.kt`:
```kotlin
@Test fun retriesHttp429UpToMaxRetriesAndRespectsConcurrencyCap() = runTest {
    val throttle = CloudThrottle(maxConcurrent = 2, maxRetries = 3, baseBackoffMs = 10L)
    var attempts = 0
    val out = throttle.run(isRateLimited = { it.message?.contains("429") == true }) {
        if (++attempts < 3) throw IllegalStateException("HTTP 429 rate limit")
        "ok"
    }
    assertEquals("ok", out)
    assertEquals(3, attempts)
}
```
In `core/ai/src/test/kotlin/dev/itedit/core/ai/SpeechToTextTest.kt`, add tests asserting:
1. `SpeechToText.geminiCall` with `AudioPayload(bytes, "audio/mp4", "audio.m4a")` emits `"mime_type":"audio/mp4"` (not `"audio/wav"`).
2. `SpeechToText.groqCall` with `AudioPayload(bytes, "audio/mp4", "audio.m4a")` emits `filename="audio.m4a"` and `Content-Type: audio/mp4`.
3. Passing `payload = null` preserves `"audio/wav"` backwards compatibility for custom `AddedEngine` endpoints.
4. `SpeechToText.hasEnoughSpeech(FloatArray(16_000 / 4))` returns `false` (ensuring silent/sub-0.5s windows after `Transcripts.skipSilence` are skipped without encoding or uploading a 0-byte `.m4a`).

- [ ] **Step 2: Run tests to verify failure**

Run: `./gradlew :core:ai:test --tests 'dev.itedit.core.ai.CloudThrottleTest' --tests 'dev.itedit.core.ai.SpeechToTextTest' --console=plain -q 2>&1 | tail -40`
Expected: FAIL (`CloudThrottle` and `AudioPayload` unresolved).

- [ ] **Step 3: Implement `CloudThrottle`, `SpeechToText.AudioPayload`, `AudioPayloadEncoder`, and pipelined `CaptionService.cloud`/`local`**

1. Create `CloudThrottle.kt` using `Semaphore(maxConcurrent)` + exponential backoff (`baseBackoffMs * (1L shl attempt)`) when `isRateLimited(e)` is true; rethrow `CancellationException` and non-429 errors immediately.
2. Update `SpeechToText.kt`: add `AudioPayload`, pass `payload.mimeType`/`payload.filename` into `upload(...)`, `groqCall(...)`, `geminiCall(...)`, and `transcribe(...)` (defaulting to `AudioPayload(wav(pcm), "audio/wav", "audio.wav")`).
3. Create `AudioPayloadEncoder.kt` in `core/media` encoding 16 kHz mono `FloatArray` PCM → AAC-LC `48_000` bps muxed to an in-memory/temp `.m4a` via `MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)` + `MediaMuxer(MUXER_OUTPUT_MPEG_4)`, deleting temp file in `finally` and returning `null` on encoder error.
4. Update `CaptionService.kt`:
   - In `cloud()`, run `Transcripts.skipSilence(pcm)` before encoding (skipping windows with `< WHISPER_RATE / 2` speech samples → returns `emptyList()`, never uploading silent/0-byte audio) and restore timestamps via `speech.restore(...)`.
   - Encode each piece with `AudioPayloadEncoder.encodeM4a(piece)` (for built-in Gemini/Groq/Cohere; keep WAV for custom `AddedEngine` or if `encodeM4a` returns `null`).
   - Replace `delay(lastSent + CLOUD_GAP_MS - ...)` with `CloudThrottle(maxConcurrent = 2)` running window/piece uploads concurrently (reordering results deterministically by index), and pipeline `AudioDecoder.mono16k` of window `N+1` via `async(Dispatchers.IO)` while window `N` transcribes (in both `cloud()` and `local()`).

- [ ] **Step 4: Run tests and compile check**

Run: `./gradlew :core:ai:test :core:media:compileDebugKotlin :feature:editor:compileDebugKotlin --console=plain -q 2>&1 | tail -40`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add core/ai/src/main/kotlin/dev/itedit/core/ai/CloudThrottle.kt core/ai/src/test/kotlin/dev/itedit/core/ai/CloudThrottleTest.kt core/ai/src/main/kotlin/dev/itedit/core/ai/SpeechToText.kt core/ai/src/test/kotlin/dev/itedit/core/ai/SpeechToTextTest.kt core/media/src/main/kotlin/dev/itedit/core/media/AudioPayloadEncoder.kt feature/editor/src/main/kotlin/dev/itedit/feature/editor/CaptionService.kt
git commit -m "perf: compress cloud ASR to AAC/M4A, skip silence on cloud, pipeline decode and add adaptive 429 throttle"
```

---

### Task 4: Simultaneous Bilingual Caption Model, Stacked Bottom Renderer & Export Burn-In Parity

**Files:**
- Create: `core/project/src/main/kotlin/dev/itedit/core/project/BilingualLayout.kt`
- Test: `core/project/src/test/kotlin/dev/itedit/core/project/BilingualLayoutTest.kt`
- Modify: `core/project/src/main/kotlin/dev/itedit/core/project/ProjectDocument.kt:15-40`
- Modify: `core/project/src/main/kotlin/dev/itedit/core/project/Captions.kt:140-276`
- Test: `core/project/src/test/kotlin/dev/itedit/core/project/CaptionsTest.kt`
- Modify: `core/media/src/main/kotlin/dev/itedit/core/media/CaptionRenderer.kt`
- Modify: `core/media/src/main/kotlin/dev/itedit/core/media/CaptionBurnIn.kt:15-51`
- Modify: `feature/editor/src/main/kotlin/dev/itedit/feature/editor/CaptionHandles.kt:35-100`
- Modify: `feature/editor/src/main/kotlin/dev/itedit/feature/editor/ExportService.kt:50-65,148-165`
- Modify: `feature/editor/src/main/kotlin/dev/itedit/feature/editor/EditorViewModel.kt:990-1015`

**Interfaces:**
- Consumes: `ProjectDocument`, `SubtitleStyle`, `CaptionWords.Cue`, `CaptionRenderer`.
- Produces:
  - `@Serializable enum class BilingualMode { SINGLE, STACKED_BOTTOM, SPLIT_TOP_BOTTOM }` (added as additive field `val bilingualMode: BilingualMode = BilingualMode.STACKED_BOTTOM` on `ProjectDocument`).
  - `Captions.primaryTrack(doc: ProjectDocument): Track?` — filters `!t.muted` first, falling back only if all subtitle tracks are muted.
  - `Captions.visibleTracks(doc: ProjectDocument): List<Track>` — returns unmuted subtitle tracks with captions in display order: max 1 when `SINGLE`, max 2 when `STACKED_BOTTOM` or `SPLIT_TOP_BOTTOM`.
  - `BilingualLayout.resolveTopY(primaryBoxTopPx: Float, secondaryHeightPx: Float, frameHeightPx: Int, mode: BilingualMode, secondaryDefaultY: Float, gapPx: Float): Float` — computes exact non-overlapping top pixel Y for Track 2 (`STACKED_BOTTOM` places Track 2's bottom at `primaryBoxTopPx - gapPx`, clamped `>= marginPx`; `SPLIT_TOP_BOTTOM` places Track 2 centered at `0.14f * frameHeightPx`).
  - `Captions.addTranslatedTracks(doc: ProjectDocument, sourceTrackId: String, tracks: List<Pair<String, List<SubtitleCue>>>, newId: () -> String): ProjectDocument` — adds 1..N translated tracks above `sourceTrackId`, keeping Track 1 (source) + Track 2 (first translation) unmuted and muting Track 3+ by default.
  - `BurnInCaptions` updated to hold `layers: List<BurnInCaptionLayer>` (one per visible unmuted track) rendered by the exact same `BilingualLayout.resolveTopY` math in `CaptionOverlay` (preview) and `CaptionBurnIn` (export).

- [ ] **Step 1: Write failing unit tests for `BilingualLayout` and `Captions.visibleTracks` / `addTranslatedTracks`**

Create `core/project/src/test/kotlin/dev/itedit/core/project/BilingualLayoutTest.kt`:
```kotlin
@Test fun stackedBottomPlacesSecondaryAbovePrimaryWithNoOverlap() {
    val secondaryTop = BilingualLayout.resolveTopY(
        primaryBoxTopPx = 1520f, secondaryHeightPx = 110f, frameHeightPx = 1920,
        mode = BilingualMode.STACKED_BOTTOM, secondaryDefaultY = 0.88f, gapPx = 16f,
    )
    assertEquals(1394f, secondaryTop, 0.5f)
    assertTrue(secondaryTop + 110f <= 1520f - 16f)
}

@Test fun splitTopBottomPlacesSecondaryNearTop() {
    val top = BilingualLayout.resolveTopY(1520f, 110f, 1920, BilingualMode.SPLIT_TOP_BOTTOM, 0.88f, 16f)
    assertEquals(1920 * 0.14f - 55f, top, 1f)
}
```
In `core/project/src/test/kotlin/dev/itedit/core/project/CaptionsTest.kt`, add tests asserting:
1. `Captions.primaryTrack(doc)` skips a muted top subtitle track and returns the unmuted track below it.
2. `Captions.visibleTracks(doc)` returns 1 track in `SINGLE`, 2 unmuted tracks in `STACKED_BOTTOM`, and excludes muted tracks.
3. `Captions.addTranslatedTracks(...)` with 3 translations keeps the primary + first translation unmuted and marks tracks 3 and 4 as `muted = true`.

- [ ] **Step 2: Run tests to verify failure**

Run: `./gradlew :core:project:test --tests 'dev.itedit.core.project.BilingualLayoutTest' --tests 'dev.itedit.core.project.CaptionsTest' --console=plain -q 2>&1 | tail -40`
Expected: FAIL (`BilingualLayout`, `BilingualMode`, `visibleTracks`, `addTranslatedTracks` unresolved).

- [ ] **Step 3: Implement bilingual model, layout math, and unified preview/export renderer**

1. Create `BilingualLayout.kt` with `BilingualMode` and `resolveTopY(...)`. Add additive `val bilingualMode: BilingualMode = BilingualMode.STACKED_BOTTOM` to `ProjectDocument` (no schema bump, JSON default safe).
2. Update `Captions.kt`: filter `!t.muted` in `primaryTrack(doc)`, implement `visibleTracks(doc)` and `addTranslatedTracks(...)`.
3. Update `CaptionRenderer.kt` to expose `measureBounds(...)` and `drawLayers(canvas, w, h, layers, mode, timeUs)` that draws Track 1 (bottom primary), measures its drawn bounding box top Y, computes Track 2's top Y via `BilingualLayout.resolveTopY`, and draws Track 2 without overlap.
4. Update `CaptionBurnIn.kt` (`BurnInCaptions`), `CaptionHandles.kt` (preview overlay + hit-testing), `EditorViewModel.kt` (export request builder), and `ExportService.kt` to pass all `Captions.visibleTracks(doc)` + `doc.bilingualMode` into `drawLayers(...)`.

- [ ] **Step 4: Run tests and debug compile**

Run: `./gradlew :core:project:test :core:media:compileDebugKotlin :feature:editor:compileDebugKotlin --console=plain -q 2>&1 | tail -40`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add core/project/src/main/kotlin/dev/itedit/core/project/BilingualLayout.kt core/project/src/test/kotlin/dev/itedit/core/project/BilingualLayoutTest.kt core/project/src/main/kotlin/dev/itedit/core/project/ProjectDocument.kt core/project/src/main/kotlin/dev/itedit/core/project/Captions.kt core/project/src/test/kotlin/dev/itedit/core/project/CaptionsTest.kt core/media/src/main/kotlin/dev/itedit/core/media/CaptionRenderer.kt core/media/src/main/kotlin/dev/itedit/core/media/CaptionBurnIn.kt feature/editor/src/main/kotlin/dev/itedit/feature/editor/CaptionHandles.kt feature/editor/src/main/kotlin/dev/itedit/feature/editor/ExportService.kt feature/editor/src/main/kotlin/dev/itedit/feature/editor/EditorViewModel.kt
git commit -m "feat: add simultaneous stacked bilingual caption rendering in preview and export"
```

---

### Task 5: One-Tap "Caption + Translate + Style" Wizard, `SubtitleValidator` Enforcement & `AiSettingsStore` Safety

**Files:**
- Modify: `core/ai/src/main/kotlin/dev/itedit/core/ai/CaptionAi.kt:50-85`
- Test: `core/ai/src/test/kotlin/dev/itedit/core/ai/CaptionAiTest.kt`
- Modify: `feature/editor/src/main/kotlin/dev/itedit/feature/editor/AiSettingsStore.kt:30-190`
- Modify: `feature/editor/src/main/kotlin/dev/itedit/feature/editor/CaptionAiController.kt:80-270`
- Modify: `feature/editor/src/main/kotlin/dev/itedit/feature/editor/AutoCaptionSheet.kt:60-200`
- Modify: `AGENTS.md:44-45`

**Interfaces:**
- Consumes: `Captions.addTranslatedTracks(...)` (Task 4), `BilingualMode` (Task 4), `CloudThrottle` (Task 3), PR #148's parallel chunk translation in `CaptionAiController.kt`.
- Produces:
  - `CaptionAi.parse` returning `Parsed(ok = false, edited = emptyList(), changes = emptyList(), problems = ...)` safely on malformed/oversized indices (never throwing `NumberFormatException`).
  - `CaptionAiController.translateBatchOneTap(languages: List<String>, bilingualMode: BilingualMode, stylePresetId: String?, ids: Set<String>?)` — translates all requested languages in parallel (auto-routing to on-device ML Kit when no cloud LLM key is configured), validates every cue with `SubtitleValidator.validateTextOnlyEdit`, and commits all brand-new tracks + `bilingualMode` + preset in **one atomic undoable edit** (toast with quick-edit callback).
  - Updated `AutoCaptionSheet` UI with multi-language target chips (`Arabic (MSA)`, `Arabic (Egyptian)`, `English`, etc.), `1 Language` / `2 Stacked` toggle, and live style preset strip.

- [ ] **Step 1: Write failing unit tests for `CaptionAi` malformed numbers & invalid-cue gating**

In `core/ai/src/test/kotlin/dev/itedit/core/ai/CaptionAiTest.kt`, add:
```kotlin
@Test fun parseHandlesOversizedIndexWithoutThrowing() {
    val cues = listOf(SubtitleCue(0L, 1_000_000L, "Hello"))
    val parsed = CaptionAi.parse(cues, "999999999999: Hello")
    assertFalse(parsed.ok)
    assertTrue(parsed.changes.isEmpty())
}

@Test fun compareReturnsEmptyChangesWhenValidationFails() {
    val src = listOf(SubtitleCue(0L, 1_000_000L, "Hello"))
    val edited = listOf(SubtitleCue(0L, 1_000_000L, "   "))
    val compared = CaptionAi.compare(src, edited)
    assertFalse(compared.ok)
    assertTrue(compared.changes.isEmpty())
}
```

- [ ] **Step 2: Run tests to verify failure**

Run: `./gradlew :core:ai:test --tests 'dev.itedit.core.ai.CaptionAiTest' --console=plain -q 2>&1 | tail -40`
Expected: FAIL (`NumberFormatException` on `toInt()`, and `compare` still populates `changes`).

- [ ] **Step 3: Implement `CaptionAi` fixes, `AiSettingsStore` off-main + recovery, `CaptionAiController.translateBatchOneTap`, and `AutoCaptionSheet` wizard**

1. In `CaptionAi.kt:60`, replace `.toInt()` with `.toIntOrNull() ?: continue`; in `CaptionAi.compare`, return `changes = emptyList()` whenever `problems.isNotEmpty()`.
2. In `AiSettingsStore.kt`, wrap Tink encryption/decryption in `withContext(Dispatchers.IO)` and catch `GeneralSecurityException` during `aead` init (clearing corrupted keyset prefs and recreating cleanly instead of crashing).
3. In `CaptionAiController.kt`:
   - Enforce `if (!parsed.ok)` inside `review()` (fixes `translateOnDevice` bypass).
   - Wrap `run`/`suggestTitles`/`matchScript`/`test` coroutines in `try/catch` (rethrowing `CancellationException`).
   - Advance `queue` cleanly when `changes.isEmpty()`; report partial failures without silently dropping remaining languages.
   - Implement `translateBatchOneTap(...)`: runs target languages concurrently (using cloud providers via PR #148's parallel `Semaphore(3)` + `CloudThrottle`, or automatically routing to `GoogleTranslate` on-device when no cloud LLM key is configured), validates each language with `CaptionAi.compare`, and commits all valid translated tracks via `Captions.addTranslatedTracks` + `bilingualMode` + optional `CaptionPresets.apply` as one undoable edit.
4. In `AutoCaptionSheet.kt`: add optional "Also translate to" language chips, `1 Language` / `2 Stacked` `FilterChip` toggle, and a compact horizontal preset selector; when auto-captions finish and target languages/preset were chosen, trigger `translateBatchOneTap` automatically.
5. Update `AGENTS.md:44-45` Code Rule #4 wording to document that overwriting existing tracks requires diff review while brand-new wizard tracks still pass `SubtitleValidator.validateTextOnlyEdit` and commit as one undoable edit.

- [ ] **Step 4: Run tests and debug compile**

Run: `./gradlew :core:ai:test :core:project:test :feature:editor:compileDebugKotlin --console=plain -q 2>&1 | tail -40`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add core/ai/src/main/kotlin/dev/itedit/core/ai/CaptionAi.kt core/ai/src/test/kotlin/dev/itedit/core/ai/CaptionAiTest.kt feature/editor/src/main/kotlin/dev/itedit/feature/editor/AiSettingsStore.kt feature/editor/src/main/kotlin/dev/itedit/feature/editor/CaptionAiController.kt feature/editor/src/main/kotlin/dev/itedit/feature/editor/AutoCaptionSheet.kt AGENTS.md
git commit -m "feat: add one-tap caption+translate+style wizard, enforce SubtitleValidator and harden AiSettingsStore"
```

---

### Task 6: CI Release Decoupling, Native Build Caching & Supply-Chain Hardening

**Files:**
- Modify: `.github/workflows/android-build.yml:1-145`
- Modify: `.github/dependabot.yml:1-20`
- Modify: `core/whisper/src/main/cpp/CMakeLists.txt:1-70`
- Modify: `core/whisper/build.gradle.kts:14-60`

**Interfaces:**
- Consumes: `gradle/libs.versions.toml` (`whisperCpp`, `sherpaOnnx`).
- Produces:
  - `.github/workflows/android-build.yml` that runs PR/push verification with `paths-ignore: ["docs/**", "*.md", ".claudeignore"]`, publishes signed GitHub Releases **only** on `workflow_dispatch` or `v*` tag push (eliminating Obtainium spam), and builds release APK on the same warm runner.
  - `CMakeLists.txt` fetching pinned `whisper.cpp` release tarball with `URL_HASH SHA256=...` (instead of `GIT_SHALLOW FALSE`).
  - `FetchSherpaLibs` annotated `@CacheableTask` with SHA-256 verification before extracting.

- [ ] **Step 1: Verify current `whisper.cpp` commit & `sherpa-onnx` release SHA-256 hashes**

Compute the exact SHA-256 checksums of the pinned `whisper.cpp` archive (`96ec4d9823e9d0211944172da35f9f29134af990`) and `sherpa-onnx-v2.0.4-android.tar.bz2` directly from GitHub before editing.

- [ ] **Step 2: Update `CMakeLists.txt` and `core/whisper/build.gradle.kts`**

1. In `core/whisper/src/main/cpp/CMakeLists.txt`, replace `GIT_REPOSITORY`/`GIT_TAG`/`GIT_SHALLOW FALSE` with `URL "https://github.com/ggml-org/whisper.cpp/archive/${WHISPER_COMMIT}.tar.gz"` + `URL_HASH SHA256=<verified-sha256>`.
2. In `core/whisper/build.gradle.kts`, annotate `FetchSherpaLibs` with `@CacheableTask`, add `@Input val sha256: Property<String>`, verify SHA-256 of the downloaded `.tar.bz2` before extraction (deleting and failing on mismatch).

- [ ] **Step 3: Update `.github/workflows/android-build.yml` and `.github/dependabot.yml`**

1. Add `paths-ignore: ["docs/**", "*.md", ".claudeignore"]` to `push` and `pull_request` triggers; keep `workflow_dispatch` and add tag trigger `v*`.
2. Gate release signing + `gh release create` on `github.event_name == 'workflow_dispatch' || startsWith(github.ref, 'refs/tags/v')` inside the **same** runner job (reusing warm Gradle + CMake native cache instead of spinning up a second cold runner).
3. In `.github/dependabot.yml`, group `github-actions` into one PR and align `agp`/`kotlin`/`ksp` in one group so mismatched minor bumps don't stall the 5-PR queue.

- [ ] **Step 4: Validate YAML syntax and Gradle configuration**

Run: `./gradlew :core:whisper:tasks --console=plain -q 2>&1 | tail -40` (or CI dry run on branch PR).
Expected: Valid workflow YAML and Gradle configuration succeeds without errors.

- [ ] **Step 5: Commit**

```bash
git add .github/workflows/android-build.yml .github/dependabot.yml core/whisper/src/main/cpp/CMakeLists.txt core/whisper/build.gradle.kts
git commit -m "ci: decouple GitHub releases from every main push, pin SHA-256 for whisper/sherpa native fetches"
```

---

## Follow-On Plans (Written Next After Wave 0)
- **Wave 1 (`docs/superpowers/plans/2026-12-18-wave1-studio-ui-text-timeline.md`):** P0 `editClip` stale closure + `mainTrackId`, portrait preview cap + consolidated utility row hidden during IME, `TimelineView` bottom clearance + `24.dp` nearest-edge trim handles + live trim feedback, `LayerGestures` `touchSlop`, tiered `BackHandler`, `TrackHeader` `⋮`, 4 bundled OFL fonts (`Cairo`, `IBM Plex Sans Arabic`, `Inter`, `Montserrat`) grouped by **Arabic / English / Bilingual**, kinetic `WordFx` on Titles, `ProjectDocument.captionEmphasis` Smart Auto-Emphasis, Transcript Quick-Edit/Cut, missing `AppIcons` Material Symbols & `clockUs` draw-phase optimization.
- **Wave 2 (`docs/superpowers/plans/2026-12-18-wave2-photo-upscale-25d-motion.md`):** P0 `TrackEditor` fixes (Y-inversion, single `MediaMetadataRetriever`, main-thread progress, drag-to-place, insets), P0 `freezeFrame`/`addCredit`/`EditorViewModel` lifecycle fixes, LiteRT GPU tiled `PhotoUpscaler` (2×/4× up to 3840px, pre-apply Before/After split, low-res zoom nudge, `ParallaxLayers.MAX_SIDE = 1920`), Live-Canvas `PhotoMotionOverlay` (pinch/drag Start & End frames), new `CameraMove` moves (`HANDHELD_DRIFT`, `SUBJECT_POP_OUT` wired to PR #146's `SelfieSegmenter`/`CutoutMattes`, `BEAT_PULSE`), and Spot FX shader order + HDR clamp parity fixes.
