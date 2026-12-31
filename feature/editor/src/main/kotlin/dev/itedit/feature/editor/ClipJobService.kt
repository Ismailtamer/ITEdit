package dev.itedit.feature.editor

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.itedit.core.ffmpeg.Ffmpeg
import dev.itedit.core.media.MediaProber
import dev.itedit.core.project.ClipProcess
import dev.itedit.core.project.ClipProcessing
import dev.itedit.core.project.MediaKind
import dev.itedit.core.project.MediaRef
import dev.itedit.core.project.UpscaleTarget
import dev.itedit.core.project.Upscaling
import dev.itedit.core.media.Upscaler
import com.rikorose.deepfilternet.NativeDeepFilterNet
import java.nio.ByteBuffer
import java.nio.ByteOrder
import dev.itedit.core.whisper.WhisperModels
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import kotlinx.coroutines.ensureActive
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** Reverse, stabilize and smooth slow-mo renders (P2-18). One at a time, after any export or captions job. */
object ClipJobs {

    data class Request(
        val docId: String,
        val clipId: String,
        val process: ClipProcess,
        val media: MediaRef,
        /** Readable URI of the source. */
        val uri: String,
        val sourceStartUs: Long,
        val sourceEndUs: Long,
        /** Timeline speed factor, for smooth slow-mo. */
        val speed: Double,
        /** Output size of an upscale (N-27). */
        val target: UpscaleTarget = UpscaleTarget.HD,
    )

    sealed interface Status {
        data object Idle : Status
        data class Running(val process: ClipProcess, val percent: Int) : Status
        data class Done(val request: Request, val media: MediaRef) : Status
        data class Failed(val reason: String) : Status
    }

    private val _status = MutableStateFlow<Status>(Status.Idle)
    val status: StateFlow<Status> = _status.asStateFlow()

    @Volatile internal var pending: Request? = null
        private set

    val isRunning: Boolean get() = _status.value is Status.Running

    fun start(context: Context, request: Request) {
        if (isRunning) return
        pending = request
        _status.value = Status.Running(request.process, 0)
        try {
            ContextCompat.startForegroundService(context, Intent(context, ClipJobService::class.java))
        } catch (e: IllegalStateException) {
            pending = null
            _status.value = Status.Failed(e.message ?: "Could not start")
        }
    }

    fun cancel(context: Context) {
        context.startService(Intent(context, ClipJobService::class.java).setAction(ClipJobService.ACTION_CANCEL))
    }

    fun clear() {
        if (!isRunning) _status.value = Status.Idle
    }

    internal fun take(): Request? = pending.also { pending = null }
    internal fun update(status: Status) {
        _status.value = status
    }
}

class ClipJobService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            val running = job
            if (running != null) running.cancel() else stopSelf()
            return START_NOT_STICKY
        }
        goForeground("Preparing", 0)
        if (job?.isActive == true) return START_NOT_STICKY
        val request = ClipJobs.take() ?: run { stopSelf(); return START_NOT_STICKY }
        job = scope.launch { run(request) }
        return START_NOT_STICKY
    }

    private fun report(request: ClipJobs.Request, percent: Int) {
        scope.launch {
            if (!ClipJobs.isRunning) return@launch
            ClipJobs.update(ClipJobs.Status.Running(request.process, percent))
            goForeground(request.process.label, percent)
        }
    }

    private suspend fun run(request: ClipJobs.Request) {
        val wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ITEdit:clipjob")
            .apply { acquire(WAKE_LOCK_TIMEOUT_MS) }
        val work = File(Ffmpeg.workDir(this), "job-${UUID.randomUUID()}").apply { mkdirs() }
        val id = UUID.randomUUID().toString()
        val hasVideo = request.media.kind == MediaKind.VIDEO
        val image = request.media.kind == MediaKind.IMAGE
        val ext = when {
            image -> if (request.process == ClipProcess.UPSCALE_AI && !request.media.displayName.lowercase().let { it.endsWith(".png") || it.endsWith(".webp") || it.endsWith(".gif") }) "jpg" else "png"
            hasVideo -> "mp4"
            else -> "m4a"
        }
        val out = File(File(filesDir, "processed").apply { mkdirs() }, "$id.$ext")
        try {
            while (ExportManager.isRunning || AutoCaptions.isRunning) {
                goForeground("Waiting for the current job", 0)
                delay(2_000)
            }
            // A SAF handle serves one FFmpeg run, so every run asks for a fresh one.
            suspend fun input() = withContext(Dispatchers.IO) { Ffmpeg.input(this@ClipJobService, Uri.parse(request.uri)) }
            val bitrate = 10_000_000
            val from = request.sourceStartUs
            val to = request.sourceEndUs
            val length = to - from
            when (request.process) {
                ClipProcess.REVERSE -> {
                    val chunks = ClipProcessing.reverseChunks(from, to)
                    val files = chunks.mapIndexed { i, (a, b) ->
                        File(work, "c$i.mp4").also { f ->
                            Ffmpeg.run(ClipProcessing.reverseChunkArgs(input(), f.absolutePath, a, b, bitrate), b - a) { p ->
                                report(request, ((i + p) * 90 / chunks.size).toInt())
                            }
                        }
                    }
                    val list = File(work, "list.txt").apply { writeText(ClipProcessing.concatList(files.map { it.absolutePath })) }
                    Ffmpeg.run(ClipProcessing.concatArgs(list.absolutePath, out.absolutePath), length)
                }
                ClipProcess.STABILIZE -> Ffmpeg.run(ClipProcessing.stabilizeArgs(input(), out.absolutePath, from, to, bitrate), length) { p ->
                    report(request, (p * 100).toInt())
                }
                ClipProcess.CLEAN_AUDIO, ClipProcess.POLISH_SOUND, ClipProcess.ISOLATE_VOICE, ClipProcess.NOISE_CANCEL, ClipProcess.REMOVE_WIND, ClipProcess.VOICE_ROBOT, ClipProcess.VOICE_CHIPMUNK,
                ClipProcess.VOICE_DEEP, ClipProcess.VOICE_ECHO, ClipProcess.VOICE_RADIO ->
                    Ffmpeg.run(ClipProcessing.audioArgs(input(), out.absolutePath, request.process, hasVideo), request.media.durationUs.takeIf { it > 0 } ?: length) { p ->
                        report(request, (p * 100).toInt())
                    }
                ClipProcess.AI_NOISE_CANCEL -> aiNoiseCancel(request, out, work, { input() }, hasVideo)
                ClipProcess.SMOOTH_SLOWMO -> {
                    val fps = (request.media.frameRateMilli / 1000f).takeIf { it > 0 } ?: 30f
                    Ffmpeg.run(ClipProcessing.smoothArgs(input(), out.absolutePath, from, to, request.speed, fps, bitrate * 2), length) { p ->
                        report(request, (p * 100).toInt())
                    }
                }
                ClipProcess.UPSCALE_FAST -> {
                    val (w, h) = displaySize(request.media)
                    Ffmpeg.run(ClipProcessing.upscaleFastArgs(input(), out.absolutePath, from, to, w, h, request.target, bitrate * 2, image), length) { p ->
                        report(request, (p * 100).toInt())
                    }
                }
                ClipProcess.UPSCALE_AI -> if (image) upscalePhotoAi(request, out) else upscaleVideoAi(request, out, work, { input() }, bitrate * 2)
            }
            if (!out.isFile || out.length() == 0L) error("No file was written")
            val media = withContext(Dispatchers.IO) {
                MediaProber(this@ClipJobService).probe(
                    Uri.fromFile(out), id, request.media.kind, "${request.process.label} · ${request.media.displayName}", out.length(),
                )
            }
            ClipJobs.update(ClipJobs.Status.Done(request, media))
        } catch (e: CancellationException) {
            out.delete()
            ClipJobs.update(ClipJobs.Status.Idle)
        } catch (e: Exception) {
            out.delete()
            ClipJobs.update(ClipJobs.Status.Failed(e.message ?: e.javaClass.simpleName))
        } finally {
            work.deleteRecursively()
            if (wakeLock.isHeld) wakeLock.release()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    /** DeepFilterNet (bundled, about 8 MB, offline): FFmpeg decodes raw 48 kHz mono PCM, the network cleans it frame by frame, FFmpeg encodes it back. */
    private suspend fun aiNoiseCancel(request: ClipJobs.Request, out: File, work: File, input: suspend () -> String, hasVideo: Boolean) {
        val duration = request.media.durationUs.takeIf { it > 0 } ?: (request.sourceEndUs - request.sourceStartUs)
        val raw = File(work, "in.pcm")
        val clean = File(work, "clean.pcm")
        Ffmpeg.run(ClipProcessing.pcmOutArgs(input(), raw.absolutePath), duration) { p -> report(request, (p * 25).toInt()) }
        if (raw.length() == 0L) error("This clip has no sound")
        withContext(Dispatchers.Default) {
            val net = NativeDeepFilterNet(this@ClipJobService)
            try {
                // The model loads in the background; a frame length of 0 means it is not ready yet.
                var waited = 0
                while (runCatching { net.frameLength }.getOrDefault(0L) <= 0L) {
                    ensureActive()
                    if (++waited > 300) error("The noise model did not start")
                    delay(100)
                }
                val frameBytes = net.frameLength.toInt()
                val buffer = ByteBuffer.allocateDirect(frameBytes).order(ByteOrder.LITTLE_ENDIAN)
                val chunk = ByteArray(frameBytes)
                val total = raw.length()
                var done = 0L
                raw.inputStream().buffered(1 shl 16).use { src ->
                    clean.outputStream().buffered(1 shl 16).use { dst ->
                        while (true) {
                            ensureActive()
                            var n = 0
                            while (n < frameBytes) {
                                val r = src.read(chunk, n, frameBytes - n)
                                if (r < 0) break
                                n += r
                            }
                            if (n <= 0) break
                            if (n < frameBytes) chunk.fill(0, n, frameBytes)
                            buffer.clear()
                            buffer.put(chunk)
                            buffer.flip()
                            net.processFrame(buffer)
                            buffer.rewind()
                            buffer.get(chunk)
                            dst.write(chunk, 0, n)
                            done += n
                            if ((done / frameBytes) % 500L == 0L) report(request, 25 + (done * 65 / total).toInt())
                        }
                    }
                }
            } finally {
                net.release()
            }
        }
        Ffmpeg.run(ClipProcessing.pcmInArgs(clean.absolutePath, input(), out.absolutePath, hasVideo), duration) { p ->
            report(request, 90 + (p * 10).toInt())
        }
    }

    private fun displaySize(m: MediaRef) = if (m.rotationDegrees % 180 != 0) m.height to m.width else m.width to m.height

    /** Downloads the super-resolution model (about 8 MB) the first time AI upscaling runs. */
    private suspend fun ensureUpscaleModel(request: ClipJobs.Request) {
        if (Upscaler.installed(this)) return
        WhisperModels.downloadTo(Upscaler.URL, Upscaler.modelFile(this), 5_000_000L) { p -> report(request, p / 10) }
    }

    private suspend fun upscalePhotoAi(request: ClipJobs.Request, out: File) {
        ensureUpscaleModel(request)
        withContext(Dispatchers.Default) {
            val source = ImageDecoder.createSource(contentResolver, Uri.parse(request.uri))
            val photo = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                var sample = 1
                while (info.size.width.toLong() * info.size.height / (sample * sample) * 16 > 16_000_000L) sample *= 2
                decoder.setTargetSampleSize(sample)
            }
            val (iw, ih) = Upscaling.photoInputSize(photo.width, photo.height)
            val input = if (iw == photo.width) photo else Bitmap.createScaledBitmap(photo, iw, ih, true)
            val big = try {
                Upscaler.open(this@ClipJobService).use { it.upscale(input) { p -> ensureActive(); report(request, 10 + (p * 85).toInt()) } }
            } catch (e: OutOfMemoryError) {
                error("Not enough memory for this photo; use Fast or a smaller photo")
            }
            val (tw, th) = Upscaling.targetSize(photo.width, photo.height, request.target) ?: (big.width to big.height)
            val result = if (tw == big.width) big else Bitmap.createScaledBitmap(big, tw, th, true)
            out.outputStream().use { result.compress(if (out.extension == "png") Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 95, it) }
        }
    }

    /** Frame by frame: FFmpeg writes small PNG frames, the network enlarges each, FFmpeg joins them with the sound. */
    private suspend fun upscaleVideoAi(
        request: ClipJobs.Request,
        out: File,
        work: File,
        input: suspend () -> String,
        bitrate: Int,
    ) {
        val (w, h) = displaySize(request.media)
        val (tw, th) = Upscaling.targetSize(w, h, request.target) ?: error("This clip is already ${request.target.label} or larger")
        val (iw, ih) = Upscaling.videoInputSize(w, h, request.target)
        val fps = ((request.media.frameRateMilli / 1000f).takeIf { it > 0 } ?: 30f).roundToInt().coerceIn(1, Upscaling.MAX_AI_FPS)
        val from = request.sourceStartUs
        val to = request.sourceEndUs
        ensureUpscaleModel(request)
        val frames = File(work, "in").apply { mkdirs() }
        val done = File(work, "out").apply { mkdirs() }
        Ffmpeg.run(ClipProcessing.framesOutArgs(input(), File(frames, "%05d.png").absolutePath, from, to, fps, iw, ih), to - from) { p ->
            report(request, 10 + (p * 5).toInt())
        }
        val files = frames.listFiles { f -> f.name.endsWith(".png") }.orEmpty().sortedBy { it.name }
        if (files.isEmpty()) error("No frames could be read")
        withContext(Dispatchers.Default) {
            Upscaler.open(this@ClipJobService).use { upscaler ->
                files.forEachIndexed { i, f ->
                    ensureActive()
                    val frame = BitmapFactory.decodeFile(f.absolutePath)
                    val big = upscaler.upscale(frame)
                    frame.recycle()
                    File(done, f.nameWithoutExtension + ".jpg").outputStream().use { big.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                    big.recycle()
                    f.delete()
                    report(request, 15 + (i + 1) * 75 / files.size)
                }
            }
        }
        Ffmpeg.run(
            ClipProcessing.framesInArgs(File(done, "%05d.jpg").absolutePath, input(), out.absolutePath, from, to, fps, tw, th, bitrate),
            to - from,
        ) { p -> report(request, 90 + (p * 10).toInt()) }
    }

    private fun goForeground(stage: String, percent: Int) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Clip processing", NotificationManager.IMPORTANCE_LOW))
        val cancel = PendingIntent.getService(
            this, 0, Intent(this, ClipJobService::class.java).setAction(ACTION_CANCEL), PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_rew)
            .setContentTitle(stage)
            .setContentText("$percent%")
            .setProgress(100, percent, percent == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, "Cancel", cancel)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 35) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        }
        // Not ServiceCompat: it masks the type to Android 14 types, so mediaProcessing (Android 15) became "none".
        startForeground(NOTIFICATION_ID, notification, type)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_CANCEL = "dev.itedit.clipjob.CANCEL"
        private const val CHANNEL_ID = "clipjobs"
        private const val NOTIFICATION_ID = 12
        private const val WAKE_LOCK_TIMEOUT_MS = 3 * 60 * 60 * 1000L
    }
}
