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
import dev.itedit.core.ai.AddedEngine
import dev.itedit.core.ai.AddedEngines
import dev.itedit.core.ai.Instructions
import dev.itedit.core.ai.SpeechEngine
import dev.itedit.core.ai.SpeechToText
import dev.itedit.core.ai.UrlConnectionTransport
import dev.itedit.core.project.Fillers
import dev.itedit.core.project.ScriptAlign
import dev.itedit.core.project.SongPrep
import dev.itedit.core.project.Transcripts
import dev.itedit.core.whisper.AudioDecoder
import dev.itedit.core.whisper.Diarizer
import dev.itedit.core.whisper.SpeakerModels
import dev.itedit.core.whisper.TinyAsrEngine
import dev.itedit.core.whisper.TinyAsrModels
import dev.itedit.core.whisper.WhisperEngine
import dev.itedit.core.whisper.WhisperModels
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Offline auto-captions job (P3-01), shared by [CaptionService] and the editor. Runs whisper.cpp on the device:
 * downloads the chosen model first if needed (the only network use), then transcribes each clip's sound.
 */
object AutoCaptions {

    /** One clip to transcribe: its playable source and source range. */
    data class Item(val clipId: String, val uri: String, val sourceStartUs: Long, val sourceEndUs: Long)

    data class Request(
        val docId: String,
        val items: List<Item>,
        val model: WhisperModels.Model,
        val language: String,
        val translate: Boolean,
        val engine: SpeechEngine = SpeechEngine.WHISPER_LOCAL,
        /** Prime the engine to write "um"/"uh", so filler cuts can find them; captions leave them out. */
        val keepFillers: Boolean = false,
        /** The video switches language: detect it per short piece (cut at pauses) instead of once per window. */
        val mixedLanguages: Boolean = false,
        /** Label who speaks ("Speaker 1", "Speaker 2"): Gemini hears it, other engines use on-device detection. */
        val speakers: Boolean = false,
        /** How many people talk, for on-device detection; 0 = let it decide. */
        val speakerCount: Int = 0,
        /** An engine added from a GitHub link (P3-01f); used instead of [engine] and [model] when set. */
        val added: AddedEngine? = null,
        /** Glossary terms from the user's saved instructions, as a Whisper vocabulary hint. */
        val vocabulary: String? = null,
        /** The user's saved notes for speech engines that follow instructions (Gemini). */
        val instructions: String? = null,
        /** Write formal Modern Standard Arabic (language is already set to "ar"); uses the matching saved prompt. */
        val formalArabic: Boolean = false,
        /** A script to time against the audio (one clip): captions use its wording with the heard words' times. */
        val script: String? = null,
        /** Singing over music: filter the sound to the voice band and prime the model with the lyrics. */
        val songMode: Boolean = false,
    ) {
        val engineLabel: String get() = added?.name ?: engine.label

        val prompt: String? get() =
            listOfNotNull(
                if (keepFillers) Fillers.KEEP_FILLERS_PROMPT else null,
                vocabulary,
                if (songMode && script != null) SongPrep.lyricsPrompt(script) else null,
            ).joinToString(" ").ifEmpty { null }
    }

    sealed interface Status {
        data object Idle : Status
        data class Running(val stage: String, val percent: Int) : Status
        /** Segments per clip id, timed from each clip's source start. */
        data class Done(val docId: String, val segments: Map<String, List<Transcripts.Segment>>, val keptFillers: Boolean = false) : Status
        data class Failed(val reason: String) : Status
    }

    /** Languages offered (ISO code to name); "auto" lets Whisper detect it. */
    val LANGUAGES = listOf(
        "auto" to "Auto detect", "en" to "English", "ar" to "Arabic", "fr" to "French", "es" to "Spanish",
        "de" to "German", "tr" to "Turkish", "ur" to "Urdu", "hi" to "Hindi", "id" to "Indonesian",
        "pt" to "Portuguese", "ru" to "Russian", "it" to "Italian", "ja" to "Japanese", "zh" to "Chinese",
    )

    private val _status = MutableStateFlow<Status>(Status.Idle)
    val status: StateFlow<Status> = _status.asStateFlow()

    @Volatile internal var pending: Request? = null
        private set

    val isRunning: Boolean get() = _status.value is Status.Running

    fun start(context: Context, request: Request) {
        if (isRunning) return
        pending = request
        _status.value = Status.Running("Starting", 0)
        try {
            ContextCompat.startForegroundService(context, Intent(context, CaptionService::class.java))
        } catch (e: IllegalStateException) {
            pending = null
            _status.value = Status.Failed(e.message ?: "Auto captions could not start")
        }
    }

    fun cancel(context: Context) {
        context.startService(Intent(context, CaptionService::class.java).setAction(CaptionService.ACTION_CANCEL))
    }

    /** The editor took the result (or dismissed a failure). */
    fun clear() {
        if (!isRunning) _status.value = Status.Idle
    }

    internal fun take(): Request? = pending.also { pending = null }
    internal fun update(status: Status) {
        _status.value = status
    }
}

/** Foreground service for [AutoCaptions]: one heavy job at a time, waits for a running export. */
class CaptionService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    @Volatile private var engine: WhisperEngine? = null
    @Volatile private var tinyEngine: TinyAsrEngine? = null
    private var diarizer: Diarizer? = null

    // Overall progress across every clip and window, for the percent and the time left.
    private var totalUs = 0L
    private var doneUs = 0L
    private var currentWindowUs = 0L
    private var startedMs = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            engine?.abort()
            tinyEngine?.abort()
            val running = job
            if (running != null) running.cancel() else stopSelf()
            return START_NOT_STICKY
        }
        try {
            goForeground("Starting", 0)
        } catch (e: RuntimeException) {
            // The system can refuse a foreground start (limits, permissions): report it instead of crashing.
            AutoCaptions.take()
            AutoCaptions.update(AutoCaptions.Status.Failed(e.message ?: "Auto captions could not start"))
            stopSelf()
            return START_NOT_STICKY
        }
        if (job?.isActive == true) return START_NOT_STICKY
        val request = AutoCaptions.take() ?: run { stopSelf(); return START_NOT_STICKY }
        job = scope.launch { run(request) }
        return START_NOT_STICKY
    }

    private fun report(stage: String, percent: Int) {
        AutoCaptions.update(AutoCaptions.Status.Running(stage, percent))
        goForeground(stage, percent)
    }

    private suspend fun run(asked: AutoCaptions.Request) {
        // The user's active saved instructions: glossary as a vocabulary hint, notes for Gemini.
        val saved = runCatching { AiSettingsStore(this).instructions.first() }.getOrNull()
        val notes = if (asked.formalArabic) saved?.let { Instructions.formalArabicPreset(it.presets, it.active) } else saved?.active
        val request = asked.copy(
            vocabulary = Instructions.forWhisper(notes),
            instructions = if (asked.formalArabic) Instructions.forFormalArabic(notes) else Instructions.forSpeechAi(notes),
        )
        val wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ITEdit:captions")
            .apply { acquire(WAKE_LOCK_TIMEOUT_MS) }
        try {
            while (ExportManager.isRunning) {
                report("Waiting for export to finish", 0)
                delay(2_000)
            }
            diarizer = speakerDetector(request)
            val results = when {
                request.added?.onPhone == true -> local(request) {
                    EngineFinder.ensureModel(this, request.added) { p -> report("Downloading ${request.added.name}", p.coerceAtLeast(0)) }
                }
                request.added == null && request.engine == SpeechEngine.GOOGLE_LOCAL ->
                    windows(request, WINDOW_US) { label, pcm -> GoogleSpeech.transcribe(request.language, pcm) { s -> report("$label: $s", 0) } }
                request.added == null && request.engine == SpeechEngine.TINYASR -> tinyAsr(request)
                request.added != null || request.engine != SpeechEngine.WHISPER_LOCAL -> cloud(request)
                else -> local(request) {
                    if (request.model !in WhisperModels.installed(this)) {
                        WhisperModels.download(this, request.model) { p -> report("Downloading speech model", p.coerceAtLeast(0)) }
                    }
                    WhisperModels.file(this, request.model)
                }
            }
            AutoCaptions.update(AutoCaptions.Status.Done(
                request.docId,
                request.script?.let { script -> results.mapValues { (_, heard) -> ScriptAlign.align(script, heard, onlySung = true) } } ?: results,
                request.keepFillers,
            ))
            AiJobs.notifyReady(this, "Captions are ready", "Open ITEdit to add them to your project.")
        } catch (e: CancellationException) {
            AutoCaptions.update(AutoCaptions.Status.Idle)
        } catch (e: Throwable) {
            // Errors too (out of memory, a missing native library): show them instead of closing the app.
            AutoCaptions.update(AutoCaptions.Status.Failed(e.message ?: e.javaClass.simpleName))
        } finally {
            diarizer?.close()
            diarizer = null
            engine = null
            tinyEngine = null
            if (wakeLock.isHeld) wakeLock.release()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    /** whisper.cpp on the phone, with the model file [model] gets (downloading it first if needed). */
    private suspend fun local(request: AutoCaptions.Request, model: suspend () -> File): Map<String, List<Transcripts.Segment>> {
        val modelFile = model()
        report("Loading speech model", 0)
        val loaded = withContext(Dispatchers.IO) {
            try {
                WhisperEngine.load(modelFile)
            } catch (e: UnsatisfiedLinkError) {
                throw IllegalStateException("Auto captions need a 64-bit ARM phone")
            }
        }
        engine = loaded
        return loaded.use { whisper ->
            windows(request, WINDOW_US) { label, pcm ->
                // Pauses, intros and gaps cost Whisper as much as speech: leave them out, then map times back.
                val speech = withContext(Dispatchers.Default) {
                    Transcripts.skipSilence(if (request.songMode) SongPrep.voiceBand(pcm) else pcm)
                }
                if (speech.pcm.size < Transcripts.WHISPER_RATE / 2) return@windows emptyList()
                speech.restore(
                    pieces(request, speech.pcm) { part, piece, index, count ->
                        withContext(Dispatchers.Default) {
                            whisper.transcribe(
                                piece, request.language, request.translate,
                                { p -> listening("$label: listening$part", (index + p / 100.0) / count) }, request.prompt,
                            )
                        } ?: throw CancellationException()
                    },
                )
            }
        }
    }

    /** TinyASR on the phone: one chosen language, its model (and the VAD) downloaded the first time. */
    private suspend fun tinyAsr(request: AutoCaptions.Request): Map<String, List<Transcripts.Segment>> {
        val language = request.language
        if (language == "auto") error("TinyASR can't detect the language. Pick the spoken language.")
        val model = TinyAsrModels.modelFor(language) ?: error("TinyASR has no model for \"$language\". Pick another language or engine.")
        if (!TinyAsrModels.installed(this, model)) {
            TinyAsrModels.ensure(this, model) { p -> report("Downloading TinyASR model", p.coerceAtLeast(0)) }
        }
        report("Loading speech model", 0)
        val loaded = withContext(Dispatchers.IO) {
            try {
                TinyAsrEngine.load(TinyAsrModels.modelFile(this@CaptionService, model), TinyAsrModels.vadFile(this@CaptionService))
            } catch (e: UnsatisfiedLinkError) {
                throw IllegalStateException("TinyASR needs a 64-bit ARM phone")
            }
        }
        tinyEngine = loaded
        return loaded.use { tiny ->
            windows(request, WINDOW_US) { label, pcm ->
                withContext(Dispatchers.Default) {
                    tiny.transcribe(pcm, language) { p -> listening("$label: listening", p / 100.0) }
                } ?: throw CancellationException()
            }
        }
    }

    /** On-device speaker detection, when asked for and the engine can't tell speakers apart itself. */
    private suspend fun speakerDetector(request: AutoCaptions.Request): Diarizer? {
        if (!request.speakers || (request.added == null && request.engine == SpeechEngine.GEMINI)) return null
        if (!SpeakerModels.installed(this)) SpeakerModels.download(this) { p -> report("Downloading speaker models", p.coerceAtLeast(0)) }
        report("Loading speaker models", 0)
        return withContext(Dispatchers.IO) { Diarizer.load(this@CaptionService, request.speakerCount) }
    }

    /** Free-tier cloud engines (P3-01c): short WAV windows, sent only because the user picked the engine. */
    private suspend fun cloud(request: AutoCaptions.Request): Map<String, List<Transcripts.Segment>> {
        val store = AiSettingsStore(this)
        val added = request.added
        val addedKey = added?.let { store.engineKey(it.id) }.orEmpty()
        val config = if (added != null) null else store.configs().first { it.provider == (request.engine.provider ?: error("No provider")) }
        val http = UrlConnectionTransport()
        val windowUs = SpeechToText.CLOUD_WINDOW_S * 1_000_000L
        // Gemini follows language switches inside one request; Groq and Cohere pick one language per request, so
        // they get pieces.
        val split = added != null || request.engine != SpeechEngine.GEMINI
        var lastSent = 0L
        return windows(request, windowUs) { label, pcm ->
            pieces(request.takeIf { split } ?: request.copy(mixedLanguages = false), pcm) { part, piece, _, _ ->
                // Many short requests: stay under the free tier's 20 a minute.
                delay(lastSent + CLOUD_GAP_MS - System.currentTimeMillis())
                lastSent = System.currentTimeMillis()
                report("$label: sending to ${request.engineLabel}$part", 0)
                withContext(Dispatchers.IO) {
                    if (added != null) {
                        AddedEngines.transcribe(http, added, addedKey, piece, request.language, request.translate, request.prompt)
                    } else {
                        SpeechToText.transcribe(
                            http, request.engine, config!!, piece, request.language, request.translate, request.prompt, request.speakers,
                            instructions = request.instructions,
                        )
                    }
                }
            }
        }
    }

    /**
     * With [AutoCaptions.Request.mixedLanguages] (and language "auto"), runs [recognize] on pieces of [pcm] cut at
     * pauses, so each piece gets its own language, and shifts the results to [pcm]'s start. Otherwise one call.
     */
    private suspend fun pieces(
        request: AutoCaptions.Request,
        pcm: FloatArray,
        recognize: suspend (part: String, piece: FloatArray, index: Int, count: Int) -> List<Transcripts.Segment>,
    ): List<Transcripts.Segment> {
        if (!request.mixedLanguages || request.language != "auto") return recognize("", pcm, 0, 1)
        val ranges = Transcripts.chunks(pcm)
        return ranges.flatMapIndexed { i, r ->
            if (r.count() < Transcripts.WHISPER_RATE / 2) return@flatMapIndexed emptyList()
            val found = recognize(" (part ${i + 1} of ${ranges.size})", pcm.copyOfRange(r.first, r.last + 1), i, ranges.size)
            shift(found, r.first * 1_000L / Transcripts.WHISPER_RATE)
        }
    }

    private fun shift(segments: List<Transcripts.Segment>, ms: Long) = segments.map { s ->
        s.copy(
            startMs = s.startMs + ms, endMs = s.endMs + ms,
            words = s.words.map { w -> w.copy(startMs = w.startMs + ms, endMs = w.endMs + ms) },
        )
    }

    /** Decodes each clip in windows of [windowUs], runs [recognize] and shifts times to the clip's source start. */
    private suspend fun windows(
        request: AutoCaptions.Request,
        windowUs: Long,
        recognize: suspend (label: String, pcm: FloatArray) -> List<Transcripts.Segment>,
    ): Map<String, List<Transcripts.Segment>> {
        val results = HashMap<String, List<Transcripts.Segment>>()
        totalUs = request.items.sumOf { it.sourceEndUs - it.sourceStartUs }.coerceAtLeast(1)
        doneUs = 0
        startedMs = System.currentTimeMillis()
        request.items.forEachIndexed { index, item ->
            val label = "Clip ${index + 1} of ${request.items.size}"
            val segments = mutableListOf<Transcripts.Segment>()
            var from = item.sourceStartUs
            while (from < item.sourceEndUs) {
                val to = minOf(item.sourceEndUs, from + windowUs)
                currentWindowUs = to - from
                listening("$label: reading sound", 0.0)
                val pcm = AudioDecoder.mono16k(this, Uri.parse(item.uri), from, to)
                if (pcm.size >= Transcripts.WHISPER_RATE / 2) {
                    val heard = recognize(label, pcm)
                    val found = diarizer?.let { d ->
                        listening("$label: telling speakers apart", 1.0)
                        Transcripts.assignSpeakers(heard, withContext(Dispatchers.Default) { d.turns(pcm) })
                    } ?: heard
                    // Window times are relative to the window: shift them to the clip's source start.
                    segments += shift(found, (from - item.sourceStartUs) / 1_000)
                }
                doneUs += to - from
                from = to
            }
            results[item.clipId] = segments
        }
        return results
    }

    /** Reports [stage] with the overall percent and time left, [windowShare] (0..1) being how far into this window. */
    private fun listening(stage: String, windowShare: Double) {
        val done = ((doneUs + currentWindowUs * windowShare) / totalUs).coerceIn(0.0, 1.0)
        val left = Transcripts.timeLeft(System.currentTimeMillis() - startedMs, done)
        report(if (left != null) "$stage, $left" else stage, (done * 100).toInt())
    }

    private fun goForeground(stage: String, percent: Int) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Auto captions", NotificationManager.IMPORTANCE_LOW))
        val cancel = PendingIntent.getService(
            this, 0, Intent(this, CaptionService::class.java).setAction(ACTION_CANCEL), PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Making captions")
            .setContentText(if (percent > 0) "$stage, $percent%" else stage)
            .setProgress(100, percent, percent <= 0)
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
        engine?.abort()
        tinyEngine?.abort()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_CANCEL = "dev.itedit.captions.CANCEL"
        private const val CHANNEL_ID = "captions"
        private const val NOTIFICATION_ID = 11
        private const val WINDOW_US = 3 * 60 * 1_000_000L
        private const val CLOUD_GAP_MS = 3_100L
        private const val WAKE_LOCK_TIMEOUT_MS = 3 * 60 * 60 * 1000L
    }
}
