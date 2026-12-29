package com.example.data

import com.example.data.listening.*
import android.media.MediaMetadataRetriever
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.util.concurrent.ConcurrentHashMap
import android.os.SystemClock
import java.io.IOException
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import androidx.core.content.ContextCompat
import java.util.Locale
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class TtsManager(context: Context) {
    private val app = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private val audio = app.getSystemService(AudioManager::class.java)
    private val storage = app.getSharedPreferences("reader_listening", Context.MODE_PRIVATE)
    private val serviceIntent get() = Intent(app, TtsPlaybackService::class.java)
    private val _state = MutableStateFlow(ListeningState())
    val state = _state.asStateFlow()
    private val _checkpointRevision = MutableStateFlow(0L)
    val checkpointRevision = _checkpointRevision.asStateFlow()
    var onProgressSync: ((ListeningCheckpoint) -> Unit)? = null
    var persistHistory: () -> Boolean = { true }
    var redactMedia: () -> Boolean = { false }
    private val _mediaRevision = MutableStateFlow(0L)
    internal val mediaRevision = _mediaRevision.asStateFlow()
    internal fun refreshMediaPrivacy() { _mediaRevision.value++ }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val clock = SystemClock::elapsedRealtime
    private val throttle = ProgressSyncThrottle(clock)
    private val checkpointWriter = CheckpointWriter<CursorWrite>(CoroutineScope(Dispatchers.IO)) { write ->
        storage.edit().putInt(write.cursorKey, write.paragraph)
            .putString(checkpointKey(write.bookKey), write.payload).commit()
    }
    private data class CursorWrite(val bookKey: String, val cursorKey: String, val paragraph: Int, val payload: String)
    private var checkpointLocation: Pair<String, Int>? = null
    private val recentCheckpoints = ConcurrentHashMap<String, ListeningCheckpoint>()
    private val checkpointDeletes = ConcurrentHashMap<String, Any>()

    private var tts: TextToSpeech? = null
    private var engineInit: CompletableDeferred<Boolean>? = null
    private var released = false
    private var foreground = false
    private var session = 0L
    private var delayedFocus = false
    private var ownsFocus = false
    private var focusAvailable = false
    private var pausedAtElapsed = 0L
    private val noisyRoute = NoisyRouteGuard(app) {
        handler.post {
            cancelPreview()
            if (_state.value.playing || _state.value.preparing) {
                pausePlayback(false, ListeningPauseReason.Noisy)
            }
        }
    }
    private val ramp = VolumeRamp(handler, clock)
    private val sleepTimer = SleepTimerMachine(clock)
    private val pace = ListeningPaceEstimator()
    private var audioActive = false
    private var pausingFade = false
    private var endedDuringPause: Planned? = null

    private data class Planned(val chapter: ListeningChapter, val segment: SpeechSegment, val key: SegmentKey)
    private class Prepared(val plan: Planned, val audio: CachedAudio, val player: MediaPlayer, var ready: Boolean = false) {
        val timeline get() = audio.timeline
    }

    private var current: Prepared? = null
    private var nextMedia: Prepared? = null
    private var linkedPlayer: MediaPlayer? = null
    private var wanted: Planned? = null
    private var retriedMediaKey: SegmentKey? = null
    private var mediaPosition = 0
    private var pendingSkip = 0
    private var resumeOffset = 0
    private var resumeClause: Int? = null
    private var settle: Runnable? = null
    private var navigationHeld = false
    private var rampGain = 1f
    private var fallbackParagraph: Int? = null
    private var lastPrimaryProbeAt: Long? = null
    private var recoverTimeout: Runnable? = null
    private val focusTimeout = Runnable { expireFocusPause() }
    private var recoverNetwork: ConnectivityManager.NetworkCallback? = null
    private val _previewAudible = MutableStateFlow(false)
    internal val previewAudible = _previewAudible.asStateFlow()
    private var previewJob: Job? = null
    private var previewShouldResume = false
    private var previewPlayer: MediaPlayer? = null
    private var previewCacheFile: File? = null
    private var previewOwnsFocus = false
    private val stopUndo = StopUndo(clock)
    internal fun stoppedChapter(): ListeningChapter? = stopUndo.chapter()
    private val _stoppedAt = MutableStateFlow<Long?>(null)
    internal val stoppedAt = _stoppedAt.asStateFlow()

    private val network = NetworkSpeech()
    private val systemSpeech = SystemSpeechSynthesizer(handler) { engine ->
        if (engine === tts) update { copy(engineReady = false) }
    }
    private val queue = SpeechQueue(::discardFile)
    private val builds = linkedMapOf<SegmentKey, Job>()
    private val failedLookahead = mutableSetOf<SegmentKey>()
    private var ahead = emptyList<Planned>()
    private val recentPlans = ArrayDeque<Planned>()
    private val audioFolder = File(app.cacheDir, "reader-speech")
    @Volatile private var disk: DiskSpeechCache? = null
    private val diskCache = scope.async(Dispatchers.IO) {
        DiskSpeechCache(audioFolder).also { disk = it }
    }

    private fun discardFile(file: File) {
        Dispatchers.IO.dispatch(kotlin.coroutines.EmptyCoroutineContext) { file.delete() }
    }

    internal var fallbackSystem: Boolean
        get() = storage.getBoolean("fallbackSystem", true)
        set(value) { storage.edit().putBoolean("fallbackSystem", value).apply() }

    internal var source: SpeechSource
        get() = runCatching { SpeechSource.valueOf(storage.getString("source", "System").orEmpty()) }
            .getOrDefault(SpeechSource.System)
        private set(value) { storage.edit().putString("source", value.name).apply() }
    internal var edgeVoice: String
        get() = storage.getString("edgeVoice", "").orEmpty()
        private set(value) { storage.edit().putString("edgeVoice", value).apply() }
    internal var customService: CustomVoiceService
        get() = CustomVoiceService(storage.getString("customUrl", "").orEmpty(),
            storage.getString("customToken", "").orEmpty(), storage.getString("customModel", "tts-1").orEmpty(),
            storage.getString("customVoice", "alloy").orEmpty())
        private set(value) {
            storage.edit().putString("customUrl", value.url).putString("customToken", value.token)
                .putString("customModel", value.model).putString("customVoice", value.voice).apply()
        }
    private var edgeVoices = emptyList<EdgeVoice>()

    private var gap: Runnable? = null
    private var rate = 1f
    private var pitch = 1f
    private var nextChapter: (suspend (ListeningChapter) -> ListeningChapter?)? = null
    private var nextChapterJob: Job? = null
    private var prefetchedChapter: Deferred<Result<ListeningChapter?>>? = null
    private var waitingForChapter = false
    private var advanceWhenReady = false
    private val chapterTimeout = Runnable { fail("下一章加载超时") }

    var voiceName: String
        get() = storage.getString("voice", "").orEmpty()
        private set(value) { storage.edit().putString("voice", value).apply() }
    var followText: Boolean
        get() = storage.getBoolean("follow", true)
        set(value) { storage.edit().putBoolean("follow", value).apply() }
    var gapMillis: Int
        get() = storage.getInt("gap", 0)
        set(value) {
            val interval = value.coerceIn(0, 2000)
            storage.edit().putInt("gap", interval).apply()
            gap?.let { scheduled ->
                handler.removeCallbacks(scheduled)
                if (interval == 0) scheduled.run()
                else handler.postDelayed(scheduled, interval.toLong())
            }
            linkNextPlayer()
        }

    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        handler.post {
            val snapshot = _state.value
            if (change == AudioManager.AUDIOFOCUS_GAIN && delayedFocus && snapshot.preparing) {
                delayedFocus = false
                ownsFocus = true
                focusAvailable = true
                startWhenReady()
                return@post
            }
            when (val action = focusAction(change, FocusContext(
                snapshot.playing || snapshot.preparing, snapshot.pauseReason, pausedAtElapsed, clock(),
            ))) {
                is FocusAction.Pause -> pausePlayback(false, action.reason, action.keepFocus)
                is FocusAction.Resume -> {
                    delayedFocus = false
                    ownsFocus = true
                    focusAvailable = true
                    resumePlayback(action.rewindToClause)
                }
                FocusAction.None -> if (ownsFocus && (change == AudioManager.AUDIOFOCUS_LOSS ||
                    change == AudioManager.AUDIOFOCUS_GAIN && !snapshot.playing && !snapshot.preparing)) {
                    abandonFocus()
                    expireFocusPause()
                }
            }
        }
    }

    private val previewFocusListener = AudioManager.OnAudioFocusChangeListener { change ->
        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            handler.post { cancelPreview() }
        }
    }

    private val previewFocusRequest by lazy {
        if (Build.VERSION.SDK_INT >= 26) AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attributes).setOnAudioFocusChangeListener(previewFocusListener, handler).build() else null
    }

    private val focusRequest by lazy {
        if (Build.VERSION.SDK_INT >= 26) AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attributes).setWillPauseWhenDucked(true).setAcceptsDelayedFocusGain(true)
            .setOnAudioFocusChangeListener(focusListener, handler).build() else null
    }

    fun prepare() {
        if (source == SpeechSource.System) beginSystemEngine()
    }

    private fun beginSystemEngine(): CompletableDeferred<Boolean> {
        engineInit?.takeUnless { it.isCompleted && !_state.value.engineReady }?.let { return it }
        val result = CompletableDeferred<Boolean>()
        engineInit = result
        if (released) {
            result.complete(false)
            return result
        }
        voiceInventory = null
        tts?.shutdown()
        tts = null
        try {
            tts = TextToSpeech(app) { status ->
                handler.post {
                    val engine = tts
                    if (released || engineInit !== result) {
                        result.complete(false)
                        return@post
                    }
                    val ready = status == TextToSpeech.SUCCESS && engine != null && runCatching {
                        engine.setAudioAttributes(attributes)
                        systemSpeech.install(engine)
                    }.isSuccess
                    update { copy(engineReady = ready) }
                    result.complete(ready)
                }
            }
        } catch (failure: Exception) {
            result.complete(false)
            StartupDiagnostics.record(app, "tts-initialization", failure)
        }
        return result
    }

    fun savedParagraph(chapter: ListeningChapter): Int? {
        savedCheckpoint(chapter.bookKey)?.takeIf { it.chapterKey == chapter.chapterKey }?.let {
            return it.paragraphIndex.takeIf { idx -> idx in chapter.paragraphs.indices }
        }
        if (chapter.bookKey in checkpointDeletes.keys) return null
        return storage.getInt(cursorKey(chapter), -1).takeIf { it in chapter.paragraphs.indices }
    }

    fun savedCheckpoint(bookKey: String): ListeningCheckpoint? {
        recentCheckpoints[bookKey]?.let { return it }
        if (bookKey in checkpointDeletes.keys) return null
        val raw = storage.getString(checkpointKey(bookKey), null) ?: return null
        return runCatching {
            val json = org.json.JSONObject(raw)
            val chapterKey = json.optString("chapterKey")
            if (chapterKey.isEmpty()) return null
            ListeningCheckpoint(
                bookKey = bookKey,
                chapterKey = chapterKey,
                chapterTitle = json.optString("chapterTitle"),
                paragraphIndex = json.optInt("paragraphIndex", 0).coerceAtLeast(0),
                charStart = json.optInt("charStart", 0).coerceAtLeast(0),
                charEnd = json.optInt("charEnd", 0).coerceAtLeast(0),
                excerpt = json.optString("excerpt"),
                updatedAt = json.optLong("updatedAt", 0L),
            )
        }.getOrNull()
    }

    fun clearCheckpoint(bookKey: String) {
        val deletion = Any()
        checkpointDeletes[bookKey] = deletion
        recentCheckpoints.remove(bookKey)
        checkpointWriter.remove(bookKey) {
            val edit = storage.edit().remove(checkpointKey(bookKey))
            storage.all.keys.filter { it.startsWith("cursor:$bookKey:") }.forEach(edit::remove)
            if (edit.commit()) checkpointDeletes.remove(bookKey, deletion)
        }
        checkpointLocation = null
        _checkpointRevision.value += 1L
    }

    fun play(
        chapter: ListeningChapter,
        from: Int?,
        speed: Float,
        voicePitch: Float,
        continuation: (suspend (ListeningChapter) -> ListeningChapter?)? = null,
        fromCharOffset: Int? = null,
    ) {
        if (chapter.paragraphs.isEmpty() || released) return
        finishPendingPauseFade(capturePosition = false)
        endedDuringPause = null
        val previous = _state.value
        val sameChapter = previous.chapter?.let { it.bookKey == chapter.bookKey && it.chapterKey == chapter.chapterKey } == true
        if (!sameChapter && previous.chapter != null) rememberCursor(force = true)
        if (!sameChapter || from != null) advanceWhenReady = false
        if (!sameChapter || continuation != null) nextChapter = continuation
        clearStopUndo()
        cancelNetworkRecovery()
        cancelPreview()
        invalidateAudio()
        closeCurrent()
        cancelContinuation()
        fallbackParagraph = null
        lastPrimaryProbeAt = null
        sleepTimer.consumeNextChapter()
        rate = speed.validSpeechValue()
        pitch = voicePitch.validSpeechValue()
        pace.bind(chapter, rate)
        val checkpoint = savedCheckpoint(chapter.bookKey)?.takeIf { it.chapterKey == chapter.chapterKey }
        val paragraph = (from ?: if (sameChapter && !previous.finished) previous.paragraph
            else checkpoint?.paragraphIndex ?: savedParagraph(chapter) ?: 0).coerceIn(chapter.paragraphs.indices)
        val text = chapter.paragraphs[paragraph].text
        val offset = fromCharOffset ?: if (from != null) 0
            else if (sameChapter && !previous.finished) previous.chunkStart
            else checkpoint?.takeIf { it.paragraphIndex == paragraph }?.charStart ?: 0
        resumeOffset = if (fromCharOffset == null) spokenSentenceRange(text, offset, clipLimit).first
        else offset.coerceIn(0, text.lastIndex.coerceAtLeast(0)).let { index ->
            if (index > 0 && text[index].isLowSurrogate() && text[index - 1].isHighSurrogate()) index - 1 else index
        }
        resumeClause = null
        mediaPosition = 0
        pendingSkip = 0
        ensureServiceSession()
        update { atSentence(chapter, paragraph, resumeOffset).copy(
            playing = false, preparing = true, pauseReason = null, error = null, finished = false, notice = null,
            buffering = null,
        ) }
        rememberCursor(force = !sameChapter)
        bringToForeground()
    }

    private fun bringToForeground() {
        if (!_state.value.preparing) return
        if (foreground) {
            startWhenReady()
            return
        }
        try {
            ContextCompat.startForegroundService(app, serviceIntent.putExtra("session", session).putExtra("fg", true))
        } catch (_: Exception) {
            fail("无法启动后台朗读服务")
        }
    }

    private fun startWhenReady() {
        if (!foreground || !_state.value.preparing || delayedFocus) return
        when (if (focusAvailable) FocusGrant.Granted else requestFocus()) {
            FocusGrant.Delayed -> {
                delayedFocus = true
                ownsFocus = true
                update { copy(buffering = "等待音频焦点") }
                return
            }
            FocusGrant.Failed -> return fail("音频暂不可用，请重试")
            FocusGrant.Granted -> {
                ownsFocus = true
                focusAvailable = true
            }
        }
        update { copy(playing = true, preparing = false, buffering = null, pauseReason = null) }
        val ended = endedDuringPause
        endedDuringPause = null
        if (ended != null) {
            advanceFrom(ended)
        } else if (advanceWhenReady) {
            advanceWhenReady = false
            loadFollowingChapter()
        } else if (!waitingForChapter) {
            val prepared = current?.takeIf { it.ready }
            if (prepared == null) speak(cold = true) else startPlayer(prepared, mediaPosition)
        }
    }

    internal fun serviceStarted(id: Long): Boolean {
        if (!hasServiceSession(id)) return false
        foreground = true
        startWhenReady()
        return ownsService(id)
    }

    private fun ensureServiceSession() {
        if (session == 0L) session = ++nextSession
        TtsPlaybackService.manager = this
    }

    internal fun ownsService(id: Long): Boolean = hasServiceSession(id) &&
        (_state.value.playing || _state.value.preparing || retainsForeground)

    internal val retainsForeground: Boolean
        get() = when (_state.value.pauseReason) {
            ListeningPauseReason.FocusTransient -> clock() - pausedAtElapsed < FOCUS_WINDOW_MS
            ListeningPauseReason.Network -> recoverNetwork != null
            else -> false
        }

    internal fun hasServiceSession(id: Long): Boolean = id > 0 && id == session && _state.value.chapter != null

    internal fun serviceDetached(id: Long) {
        if (id == session) foreground = false
    }

    internal fun foregroundPromotionFailed(id: Long) {
        if (id != session) return
        foreground = false
        fail("无法启动后台朗读服务")
    }

    internal fun serviceEnded(id: Long) {
        if (id != session) return
        val interrupted = ownsService(id)
        session = 0
        foreground = false
        if (interrupted) fail("后台朗读服务已停止")
    }

    private fun expireFocusPause() {
        if (_state.value.pauseReason != ListeningPauseReason.FocusTransient) return
        abandonFocus()
        update { copy(pauseReason = ListeningPauseReason.FocusLost) }
    }

    private val clipLimit: Int get() = minOf(TextToSpeech.getMaxSpeechInputLength(), 480)

    private fun ListeningState.atSentence(chapter: ListeningChapter, index: Int, start: Int): ListeningState {
        val text = chapter.paragraphs[index].text
        val end = spokenSentenceEnd(text, start, clipLimit).coerceAtMost(text.length)
        return withSentence(index, start, end, spokenClauses(text, start, end)).copy(chapter = chapter)
            .atClock(start, pace.positionMs(index, start))
    }

    private fun ListeningState.atClock(offset: Int, position: Long): ListeningState = copy(
        chapterProgress = pace.progress(paragraph, offset), chapterDurationMs = pace.durationMs,
        chapterPositionMs = position, chapterRemainingMs = (pace.durationMs - position).coerceAtLeast(0),
    )

    private fun sourceFor(chapter: ListeningChapter, paragraph: Int): SpeechSource {
        val networkFallback = fallbackParagraph?.let { failed ->
            chapter === _state.value.chapter && (paragraph <= failed || recentPrimaryProbe())
        } == true
        return if (networkFallback) SpeechSource.System else source
    }

    private fun plan(chapter: ListeningChapter, paragraph: Int, offset: Int, cold: Boolean): Planned {
        val text = chapter.paragraphs[paragraph].text
        val selected = sourceFor(chapter, paragraph)
        val (target, limit) = when (selected) {
            SpeechSource.System -> 160 to clipLimit
            SpeechSource.Edge -> 220 to 600
            SpeechSource.Custom -> 320 to 600
        }
        val segment = planSegment(text, paragraph, offset, target, limit, cold)
        return Planned(chapter, segment, segmentKey(chapter, segment, selected))
    }

    private fun segmentKey(chapter: ListeningChapter, segment: SpeechSegment, selected: SpeechSource): SegmentKey {
        val preferred = when (selected) {
            SpeechSource.System -> voiceName
            SpeechSource.Custom -> customService.voice
            SpeechSource.Edge -> edgeVoice.ifBlank { automaticEdgeVoice(chapter.locale).name }
        }
        val content = chapter.paragraphs[segment.paragraph].text.substring(segment.start, segment.end)
        return SegmentKey(content, segmentLocale(content, chapter.locale), selected, preferred, rate, pitch,
            fingerprintFor(selected))
    }

    private fun fingerprintFor(selected: SpeechSource): String =
        if (selected == SpeechSource.Custom) customService.let { providerFingerprint(it.url, it.model) } else ""

    private fun cachedPlan(chapter: ListeningChapter, paragraph: Int, offset: Int): Planned? {
        val selected = sourceFor(chapter, paragraph)
        return recentPlans.lastOrNull { plan ->
            plan.chapter === chapter && plan.segment.paragraph == paragraph &&
                plan.segment.sentences.any { it.first == offset } && plan.key.source == selected &&
                plan.key == segmentKey(chapter, plan.segment, selected) && queue[plan.key] != null
        }
    }

    private fun recentPrimaryProbe() = lastPrimaryProbeAt?.let { clock() - it < 60_000 } == true

    private fun speak(cold: Boolean, promoted: Planned? = null) {
        val snapshot = _state.value
        val chapter = snapshot.chapter ?: return
        if (!snapshot.playing || waitingForChapter || navigationHeld) return
        val plan = promoted ?: plan(chapter, snapshot.paragraph, resumeOffset, cold)
        wanted = plan
        if (countSpeakable(plan.key.text) == 0) {
            closeNextMedia()
            closeCurrent()
            gap = Runnable {
                gap = null
                if (_state.value.playing) advanceFrom(plan)
            }.also { handler.postDelayed(it, 260L) }
            return
        }
        if (plan.segment.start < resumeOffset) resumeClause = resumeOffset
        if (plan.key.source != SpeechSource.System && fallbackParagraph != null && chapter === snapshot.chapter) {
            lastPrimaryProbeAt = clock()
            fallbackParagraph = null
        }
        val audio = queue[plan.key]
        if (audio != null) playSegment(plan, audio)
        else {
            closeCurrent()
            update { copy(buffering = "正在准备语音") }
            pumpQueue()
        }
    }

    private fun nextPlan(plan: Planned): Planned? {
        val segment = plan.segment
        val chapter = plan.chapter
        return when {
            segment.end < chapter.paragraphs[segment.paragraph].text.length ->
                plan(chapter, segment.paragraph, segment.end, cold = false)
            segment.paragraph < chapter.paragraphs.lastIndex ->
                plan(chapter, segment.paragraph + 1, 0, cold = false)
            else -> null
        }
    }

    private var nextChapterPlan: Planned? = null

    private fun fillLookahead() {
        val head = wanted ?: return
        val candidates = mutableListOf<Planned>()
        var tail = head
        while (candidates.size < source.queueLimits().ahead) {
            val next = nextPlan(tail)
            if (next == null) {
                if (tail.chapter === _state.value.chapter) {
                    prefetchChapter()
                    nextChapterPlan?.let(candidates::add)
                }
                break
            }
            if (countSpeakable(next.key.text) == 0) break
            candidates += next
            tail = next
        }
        if (tail.chapter === _state.value.chapter && nextPlan(tail) == null) prefetchChapter()
        ahead = candidates
        val first = ahead.firstOrNull()
        if (first != null && first.chapter === head.chapter) queue[first.key]?.let { prepareNextPlayer(first, it) }
        pumpQueue()
    }

    private fun prefetchChapter() {
        val chapter = _state.value.chapter ?: return
        val loader = nextChapter ?: return
        if (_state.value.timer == -1 || prefetchedChapter != null || waitingForChapter) return
        prefetchedChapter = scope.async(start = CoroutineStart.LAZY) {
            val result = loadNextChapter(chapter, loader)
            if (_state.value.chapter === chapter && _state.value.timer != -1) {
                nextChapterPlan = result.getOrNull()?.takeIf { it.paragraphs.isNotEmpty() }?.let { plan(it, 0, 0, cold = true) }
                if (_state.value.playing && !waitingForChapter) fillLookahead()
            }
            result
        }.also { it.start() }
    }

    private suspend fun loadNextChapter(
        chapter: ListeningChapter, loader: suspend (ListeningChapter) -> ListeningChapter?,
    ): Result<ListeningChapter?> = try {
        Result.success(withTimeout(15_000) { loader(chapter) })
    } catch (timeout: kotlinx.coroutines.TimeoutCancellationException) {
        Result.failure(timeout)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        Result.failure(failure)
    }

    private fun pumpQueue() {
        val head = wanted ?: return
        if (!_state.value.playing || navigationHeld) return
        val slots = source.queueLimits().concurrency - builds.size
        val activeKey = current?.plan?.key
        val candidates = (listOf(head) + ahead).distinctBy { it.key }.filter {
            it.key != activeKey && it.key !in builds && queue[it.key] == null &&
                (it == head || it.key !in failedLookahead)
        }
        candidates.take(slots.coerceAtLeast(0)).forEach(::launchBuild)
    }

    private fun launchBuild(plan: Planned) {
        val key = plan.key
        val token = queue.generation
        val job = scope.launch(start = CoroutineStart.LAZY) {
            var completed = false
            var fallbackAudio: CachedAudio? = null
            try {
                val audio = buildWithRetry(plan)
                if (audio.actualSource != key.source) {
                    fallbackAudio = audio
                } else {
                    val protected = (ahead.map { it.key } + listOfNotNull(wanted?.key, current?.plan?.key, nextMedia?.plan?.key)).toSet()
                    completed = queue.put(key, audio, token, protected)
                }
            } catch (failure: Exception) {
                if (failure is CancellationException && failure !is kotlinx.coroutines.TimeoutCancellationException) throw failure
                if (queue.generation == token && wanted?.key == key) failSynthesis(key, failure)
                else if (queue.generation == token) failedLookahead += key
            } finally {
                if (queue.generation == token) builds.remove(key)
            }
            fallbackAudio?.let { audio ->
                if (queue.generation == token && wanted == plan && _state.value.playing) playSegment(plan, audio)
                else discardFile(audio.file)
                return@launch
            }
            if (queue.generation != token) return@launch
            if (completed) {
                recentPlans.remove(plan)
                recentPlans.addLast(plan)
                if (recentPlans.size > 32) recentPlans.removeFirst()
                wanted?.takeIf { it.key == key && current?.plan != it }?.let { head ->
                    queue[key]?.let { playSegment(head, it) }
                }
                val next = ahead.firstOrNull()?.takeIf { it.key == key && it.chapter === wanted?.chapter }
                if (next != null) queue[key]?.let { prepareNextPlayer(next, it) }
            }
            pumpQueue()
        }
        builds[key] = job
        job.start()
    }

    private suspend fun buildWithRetry(plan: Planned): CachedAudio {
        val key = plan.key
        var attempt = 0
        while (true) {
            try {
                return synthesize(key, plan.segment, plan.chapter.locale,
                    ephemeral = key.source == SpeechSource.System && source != SpeechSource.System)
            } catch (failure: Exception) {
                if (failure is CancellationException && failure !is kotlinx.coroutines.TimeoutCancellationException) throw failure
                if (key.source == SpeechSource.System) throw failure
                val delayMs = retryDelayMs(failure, attempt++, Random.nextDouble())
                if (delayMs != null) {
                    if (wanted?.key == key) update { copy(buffering = "网络不稳，正在重试 ($attempt/3)") }
                    delay(delayMs)
                    continue
                }
                if (!fallbackSystem || wanted?.key != key) throw failure
                lastPrimaryProbeAt = clock()
                fallbackParagraph = plan.segment.paragraph
                builds.keys.filter { it != key && it.source != SpeechSource.System }
                    .forEach { builds.remove(it)?.cancel() }
                closeNextMedia()
                ahead = emptyList()
                val fallback = key.copy(source = SpeechSource.System, voice = voiceName, providerFingerprint = "")
                val audio = try {
                    synthesize(fallback, plan.segment, plan.chapter.locale, ephemeral = true)
                } catch (fallbackFailure: Exception) {
                    if (fallbackFailure is CancellationException && fallbackFailure !is kotlinx.coroutines.TimeoutCancellationException) throw fallbackFailure
                    throw failure
                }
                update { copy(notice = if (key.source == SpeechSource.Edge)
                    "Edge 语音暂不可用，已临时切换系统语音" else "自定义语音暂不可用，已临时切换系统语音") }
                return audio
            }
        }
    }

    private suspend fun synthesize(
        key: SegmentKey, segment: SpeechSegment, chapterLocale: Locale = key.locale, ephemeral: Boolean = false,
    ): CachedAudio = withTimeout(32_000) {
        val custom = if (key.source == SpeechSource.Custom) customService else null
        if (custom != null && providerFingerprint(custom.url, custom.model) != key.providerFingerprint) {
            throw CancellationException("Custom speech provider changed")
        }
        val cache = diskCache.await()
        if (!ephemeral) withContext(Dispatchers.IO) { cache.get(key) }?.let { return@withTimeout it }
        var created: File? = null
        try {
            val file = withContext(Dispatchers.IO) {
                File.createTempFile("segment-", ".tmp", audioFolder)
                    .also { created = it }
            }
            var edge: EdgeResult? = null
            var system: SystemTiming? = null
            if (key.source == SpeechSource.System) {
                if (!beginSystemEngine().await()) throw IOException("朗读引擎初始化失败")
                val engine = tts ?: throw IOException("朗读引擎初始化失败")
                val voice = key.voice.takeIf(String::isNotBlank)?.let { name ->
                    availableVoices().firstOrNull { it.name == name }
                }
                system = systemSpeech.synthesize(engine, key, file) {
                    selectSystemVoice(engine, voice, key.locale, chapterLocale)
                }
                if (system.sampleRate == 0 && system.ranges.size >= 2) {
                    val sampleRate = withContext(Dispatchers.IO) { wavSampleRate(file) }
                    system = system.copy(sampleRate = sampleRate)
                }
            } else {
                val bytes = if (key.source == SpeechSource.Edge) {
                    val voice = edgeVoices.firstOrNull { it.name == key.voice }
                        ?: EdgeVoice(key.voice, key.voice.substringBeforeLast('-'), key.voice)
                    network.edge(key.text, voice, key.pace, key.pitch).also { edge = it }.bytes
                } else network.custom(key.text, requireNotNull(custom).copy(voice = key.voice), key.pace)
                withContext(Dispatchers.IO) { file.writeBytes(bytes) }
            }
            val (duration, bytes) = withContext(Dispatchers.IO) {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(file.path)
                    val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toIntOrNull()
                        ?.takeIf { it > 0 } ?: throw BadAudioException()
                    duration to file.length()
                } catch (_: RuntimeException) {
                    throw BadAudioException()
                } finally {
                    retriever.release()
                }
            }
            val relative = segment.copy(start = 0, end = key.text.length, sentences = segment.sentences.map {
                (it.first - segment.start)..(it.last - segment.start)
            })
            val clauses = relative.sentences.flatMap { spokenClauses(key.text, it.first, it.last + 1) }
            val timeline = when {
                edge != null -> ClauseTimeline.fromEdge(relative, key.text, clauses, edge.boundaries, duration)
                system != null -> ClauseTimeline.fromSystemRanges(relative, key.text, clauses, system.ranges, system.sampleRate, duration)
                else -> ClauseTimeline.fromHeuristic(key.text, clauses, duration, key.source)
            }
            val audio = CachedAudio(file, bytes, timeline, duration, key.source, ephemeral = ephemeral)
            val persisted = if (ephemeral) null else withContext(Dispatchers.IO) { cache.put(key, audio) }
            persisted ?: audio.also { created = null }
        } finally {
            created?.let(::discardFile)
        }
    }

    private fun selectSystemVoice(engine: TextToSpeech, voice: Voice?, locale: Locale, chapterLocale: Locale) {
        if (voice != null && engine.setVoice(voice) == TextToSpeech.SUCCESS) return
        val regional = when (locale.language) {
            "zh" -> Locale.SIMPLIFIED_CHINESE
            "en" -> Locale.US
            "ja" -> Locale.JAPAN
            "ko" -> Locale.KOREA
            else -> null
        }
        if (listOfNotNull(locale, regional, chapterLocale, Locale.getDefault()).distinct().any {
            engine.setLanguage(it) >= TextToSpeech.LANG_AVAILABLE
        }) return
        val defaultVoice = engine.defaultVoice
        if (defaultVoice != null && engine.setVoice(defaultVoice) == TextToSpeech.SUCCESS) return
        throw IOException("请先安装系统朗读语音")
    }

    private fun makePlayer(plan: Planned, audio: CachedAudio): Prepared? {
        if (audio.persistent && disk?.pin(audio.file) != true) return null
        val player = MediaPlayer()
        val prepared = Prepared(plan, audio, player)
        try {
            player.setAudioAttributes(attributes)
            player.setDataSource(audio.file.path)
            player.setVolume(0f, 0f)
            player.setOnPreparedListener {
                prepared.ready = true
                when (prepared) {
                    current -> if (_state.value.playing) startPlayer(prepared, positionFor(prepared))
                    nextMedia -> linkNextPlayer()
                }
            }
            player.setOnCompletionListener {
                if (current === prepared) {
                    if (_state.value.playing) finishSegment(prepared)
                    else if (pausingFade) completePausedSegment(prepared)
                }
            }
            player.setOnErrorListener { _, _, _ ->
                if (current === prepared) {
                    recoverMediaError(plan, audio)
                } else if (nextMedia === prepared) {
                    discardBadAudio(plan.key, audio)
                    closeNextMedia()
                }
                true
            }
            player.prepareAsync()
            return prepared
        } catch (_: Exception) {
            if (audio.persistent) disk?.unpin(audio.file)
            player.release()
            return null
        }
    }

    private fun discardBadAudio(key: SegmentKey, audio: CachedAudio) {
        queue.remove(key)
        if (audio.persistent) {
            val cache = disk ?: return
            cache.markInvalid(audio.file)
            Dispatchers.IO.dispatch(kotlin.coroutines.EmptyCoroutineContext) { cache.trim() }
        }
    }

    private fun recoverMediaError(plan: Planned, audio: CachedAudio) {
        discardBadAudio(plan.key, audio)
        closeCurrent()
        if (_state.value.playing && wanted == plan && retriedMediaKey != plan.key) {
            // The replacement needs the synthesis slot even when lookahead is still building.
            invalidateAudio()
            wanted = plan
            retriedMediaKey = plan.key
            update { copy(buffering = "正在准备语音") }
            pumpQueue()
        } else fail("无法播放语音音频")
    }

    private fun positionFor(prepared: Prepared): Int = resumeClause?.let {
        prepared.timeline?.startMsOf(it - prepared.plan.segment.start)
    } ?: mediaPosition

    private fun playSegment(plan: Planned, audio: CachedAudio) {
        if (wanted != plan || !_state.value.playing) return
        val matched = nextMedia?.takeIf { it.plan == plan }
        val transferred = matched != null && linkedPlayer === matched.player &&
            runCatching { matched.player.isPlaying }.getOrDefault(false)
        if (matched != null) nextMedia = null else closeNextMedia()
        closeCurrent(endAudio = false, transferred = transferred)
        val prepared = matched ?: makePlayer(plan, audio)
        if (prepared == null) {
            recoverMediaError(plan, audio)
            if (audio.ephemeral) discardFile(audio.file)
            return
        }
        queue.takeEphemeral(plan.key)
        current = prepared
        refreshMediaPrivacy()
        if (prepared.ready) {
            if (transferred) {
                rampGain = 1f
                segmentStarted()
            } else startPlayer(prepared, positionFor(prepared))
        }
    }

    private fun startPlayer(prepared: Prepared, position: Int) {
        wanted = prepared.plan
        val destination = position.coerceIn(0, prepared.audio.durationMs - 1)
        val previous = runCatching { prepared.player.currentPosition }.getOrElse {
            discardBadAudio(prepared.plan.key, prepared.audio)
            fail("无法播放语音音频")
            return
        }
        if (destination == previous) beginAudio(prepared)
        else {
            prepared.player.setOnSeekCompleteListener { player ->
                player.setOnSeekCompleteListener(null)
                if (current === prepared && _state.value.playing) beginAudio(prepared)
            }
            trySeek(prepared, destination)
        }
    }

    private fun beginAudio(prepared: Prepared) {
        wanted = prepared.plan
        rampGain = 0f
        applyVolume()
        try {
            prepared.player.start()
        } catch (_: IllegalStateException) {
            discardBadAudio(prepared.plan.key, prepared.audio)
            fail("无法播放语音音频")
            return
        }
        resumeClause = null
        segmentStarted()
        ramp.run(120, rising = true, apply = { gain -> rampGain = gain; applyVolume() })
    }

    private fun segmentStarted() {
        retriedMediaKey = null
        audioActive = true
        noisyRoute.start()
        sleepTimer.onPlay()
        publishTimer()
        update { copy(buffering = null, segmentStarted = segmentStarted + 1) }
        trackClause.run()
        fillLookahead()
        val skip = pendingSkip
        pendingSkip = 0
        if (skip != 0) skipSeconds(skip)
    }

    private fun prepareNextPlayer(plan: Planned, audio: CachedAudio) {
        if (nextMedia?.plan == plan || current?.plan == plan) return
        closeNextMedia()
        // Ephemeral lookahead belongs to the queue until it actually starts.
        if (!audio.ephemeral) nextMedia = makePlayer(plan, audio)
    }

    private fun linkNextPlayer() {
        val prepared = current?.takeIf { it.ready } ?: return
        val next = nextMedia?.takeIf {
            it.ready && (it.plan.segment.paragraph == prepared.plan.segment.paragraph || gapMillis == 0)
        }?.player
        if (linkedPlayer === next) return
        if (next != null) {
            val volume = sleepTimer.fadeVolume()
            next.setVolume(volume, volume)
        }
        runCatching { prepared.player.setNextMediaPlayer(next) }.onSuccess { linkedPlayer = next }
    }

    private fun closeNextMedia() {
        unlinkNext()
        nextMedia?.let(::releasePlayer)
        nextMedia = null
    }

    private fun unlinkNext() {
        if (linkedPlayer != null) runCatching { current?.player?.setNextMediaPlayer(null) }
        linkedPlayer = null
    }

    private fun releasePlayer(prepared: Prepared) {
        runCatching { prepared.player.release() }
        val audio = prepared.audio
        if (audio.persistent) releaseDiskPin(audio.file)
        else if (audio.ephemeral) discardFile(audio.file)
    }

    private fun releaseDiskPin(file: File) {
        val cache = disk ?: return
        cache.unpin(file)
        Dispatchers.IO.dispatch(kotlin.coroutines.EmptyCoroutineContext) { cache.trim() }
    }

    private fun closeCurrent(endAudio: Boolean = true, transferred: Boolean = false) {
        finishPendingPauseFade(capturePosition = false)
        handler.removeCallbacks(trackClause)
        ramp.cancel()
        if (!transferred) runCatching { current?.player?.setNextMediaPlayer(null) }
        linkedPlayer = null
        current?.let(::releasePlayer)
        current = null
        if (endAudio) {
            audioActive = false
            if (previewPlayer == null) noisyRoute.stop()
        }
    }

    private val trackClause = object : Runnable {
        override fun run() {
            handler.removeCallbacks(this)
            val prepared = current?.takeIf { it.ready } ?: return
            if (!_state.value.playing || navigationHeld) return
            val timeline = prepared.timeline ?: return
            val position = runCatching { prepared.player.currentPosition }.getOrNull() ?: return
            val segment = prepared.plan.segment
            val span = timeline.at(position) ?: return
            val start = span.start + segment.start
            val end = span.end + segment.start
            val sentence = segment.sentences.firstOrNull { start in it } ?: return
            val snapshot = _state.value
            val chapterMs = pace.positionMs(segment.paragraph, segment.start, position)
            update {
                copy(chunkStart = sentence.first, chunkEnd = sentence.last + 1, highlightStart = start, highlightEnd = end)
                    .atClock(sentence.first, chapterMs)
            }
            if (snapshot.chunkStart != sentence.first) rememberCursor()
            val boundary = timeline.nextBoundaryAfter(position + HIGHLIGHT_LEAD_MS)
            handler.postDelayed(this, (boundary?.minus(HIGHLIGHT_LEAD_MS)?.minus(position) ?: 400).coerceIn(16, 400).toLong())
        }
    }

    private fun finishSegment(prepared: Prepared) {
        pace.finish(countSpeakable(prepared.plan.key.text), prepared.audio.durationMs)
        advanceFrom(prepared.plan)
    }

    private fun advanceFrom(plan: Planned) {
        val segment = plan.segment
        mediaPosition = 0
        resumeClause = null
        if (segment.end < plan.chapter.paragraphs[segment.paragraph].text.length) {
            val next = nextPlan(plan)
            resumeOffset = next?.segment?.start ?: segment.end
            update { atSentence(plan.chapter, segment.paragraph, resumeOffset) }
            speak(cold = false, promoted = ahead.firstOrNull()?.takeIf { it == next } ?: next)
        } else advance()
    }

    private fun seekPlayer(player: MediaPlayer, position: Int) {
        if (Build.VERSION.SDK_INT >= 26) player.seekTo(position.toLong(), MediaPlayer.SEEK_CLOSEST)
        else @Suppress("DEPRECATION") player.seekTo(position)
    }

    private fun trySeek(prepared: Prepared, position: Int): Boolean =
        runCatching { seekPlayer(prepared.player, position) }.onFailure {
            if (current === prepared) {
                discardBadAudio(prepared.plan.key, prepared.audio)
                fail("无法播放语音音频")
            }
        }.isSuccess

    fun skipSeconds(seconds: Int) {
        finishPendingPauseFade(capturePosition = true)
        val delta = seconds * 1_000L
        val prepared = current?.takeIf { it.ready }
        if (prepared == null) {
            if (_state.value.playing || _state.value.preparing) {
                pendingSkip = (pendingSkip.toLong() + seconds).coerceIn(-120, 120).toInt()
            } else seekChapterTime((_state.value.chapterPositionMs + delta).coerceIn(0, pace.durationMs))
            return
        }
        val position = if (_state.value.playing) runCatching { prepared.player.currentPosition }.getOrElse {
            discardBadAudio(prepared.plan.key, prepared.audio)
            fail("无法播放语音音频")
            return
        } else mediaPosition
        endedDuringPause = null
        resumeClause = null
        val target = position + delta
        val segment = prepared.plan.segment
        if (target in 0 until prepared.audio.durationMs.toLong()) {
            seekWithinSegment(prepared, target.toInt())
        } else {
            val currentChapterMs = pace.positionMs(segment.paragraph, segment.start, position)
            seekChapterTime((currentChapterMs + delta).coerceIn(0, pace.durationMs))
        }
    }

    private fun seekWithinSegment(prepared: Prepared, position: Int) {
        cancelScheduledSpeech()
        handler.removeCallbacks(trackClause)
        wanted = prepared.plan
        mediaPosition = position
        prepared.player.setOnSeekCompleteListener { player ->
            player.setOnSeekCompleteListener(null)
            if (current === prepared && _state.value.playing && !navigationHeld) {
                if (audioActive) trackClause.run() else beginAudio(prepared)
            }
        }
        if (!trySeek(prepared, position)) return
        val segment = prepared.plan.segment
        val start = prepared.timeline?.at(position)?.start?.plus(segment.start)
        val sentence = start?.let { offset -> segment.sentences.firstOrNull { offset in it } }
        val chapterMs = pace.positionMs(segment.paragraph, segment.start, position)
        if (start != null && sentence != null) {
            val spanEnd = prepared.timeline?.at(position)?.end?.plus(segment.start) ?: sentence.last + 1
            update {
                copy(chunkStart = sentence.first, chunkEnd = sentence.last + 1,
                    highlightStart = start, highlightEnd = spanEnd)
                    .atClock(sentence.first, chapterMs)
            }
            rememberCursor()
        } else update { atClock(chunkStart, chapterMs) }
        refreshMediaPrivacy()
    }

    internal fun seekChapterTime(ms: Long) { pace.target(ms)?.let { seek(it.paragraph, it.offset) } }
    internal val usingNetworkAudio: Boolean
        get() = (current?.audio?.actualSource ?: source) != SpeechSource.System

    internal fun selectSource(value: SpeechSource) {
        if (source == value) return
        source = value
        fallbackParagraph = null
        lastPrimaryProbeAt = null
        cancelNetworkRecovery()
        update { copy(error = null, notice = when (value) {
            SpeechSource.System -> "已切换到系统语音"
            SpeechSource.Edge -> "已切换到 Edge 语音"
            SpeechSource.Custom -> "已切换到自定义语音"
        }) }
        restartSpeech()
        refreshMediaPrivacy()
        prepare()
    }

    internal fun selectEdgeVoice(value: String) {
        edgeVoice = value
        rememberVoice(SpeechSource.Edge, value)
        restartSpeech()
    }

    internal suspend fun availableEdgeVoices(): List<EdgeVoice> {
        if (edgeVoices.isEmpty()) edgeVoices = network.voices()
        return edgeVoices
    }

    internal fun configureCustomVoice(value: CustomVoiceService) {
        require(value.valid())
        customService = value
        queue.clearSource(SpeechSource.Custom)
        rememberVoice(SpeechSource.Custom, value.voice)
        update { copy(error = null) }
        if (source == SpeechSource.Custom) restartSpeech()
    }

    private var voiceInventory: List<Voice>? = null
    private val inventoryLock = Mutex()

    // getVoices is a service call, not a cheap property read. Never execute
    // it while composing the picker; bind the result to the requesting engine.
    suspend fun availableVoices(refresh: Boolean = false): List<Voice> = inventoryLock.withLock {
        val engine = tts ?: return@withLock emptyList()
        if (released || !_state.value.engineReady) return@withLock emptyList()
        if (!refresh) voiceInventory?.let { return@withLock it }
        val voices = withContext(Dispatchers.IO) {
            try {
                engine.voices.orEmpty().sortedWith(
                    compareBy({ it.locale.displayName }, { it.isNetworkConnectionRequired }, { it.name })
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            }
        }
        if (engine !== tts || released) return@withLock emptyList()
        // A transient empty response must not poison the retry or audio cache.
        if (voices.isNotEmpty()) voiceInventory = voices
        voices
    }

    fun selectVoice(name: String) {
        voiceName = name
        rememberVoice(SpeechSource.System, name)
        restartSpeech()
    }

    fun setSpeech(speed: Float, voicePitch: Float) {
        val newRate = speed.validSpeechValue()
        val newPitch = voicePitch.validSpeechValue()
        if (newRate == rate && newPitch == pitch) return
        rate = newRate
        pitch = newPitch
        _state.value.chapter?.let { pace.bind(it, rate) }
        restartSpeech()
    }

    private fun currentClauseOffset(): Int? {
        val prepared = current?.takeIf { it.ready } ?: return null
        val position = runCatching { prepared.player.currentPosition }.getOrNull() ?: return null
        return prepared.timeline?.at(position, leadMs = 0)?.start?.plus(prepared.plan.segment.start)
    }

    private fun restartSpeech() {
        finishPendingPauseFade(capturePosition = true)
        val snapshot = _state.value
        val chapter = snapshot.chapter ?: return
        if (waitingForChapter || snapshot.finished || endedDuringPause != null) return
        val text = chapter.paragraphs[snapshot.paragraph].text
        val target = restartTarget(text, currentClauseOffset() ?: snapshot.highlightStart, clipLimit)
        resumeOffset = target.sentence
        resumeClause = target.clause
        mediaPosition = 0
        invalidateAudio()
        closeCurrent()
        update { atClock(chunkStart, pace.positionMs(paragraph, chunkStart)) }
        if (snapshot.playing) speak(cold = true)
    }

    private fun advance() {
        val snapshot = _state.value
        val chapter = snapshot.chapter ?: return
        resumeOffset = 0
        resumeClause = null
        mediaPosition = 0
        if (snapshot.paragraph == chapter.paragraphs.lastIndex) {
            closeCurrent()
            rememberCursor(force = true)
            update { copy(finished = true, chapterProgress = 1f, chapterRemainingMs = 0, chapterPositionMs = chapterDurationMs) }
            if (sleepTimer.onChapterEnd()) {
                publishTimer(compat = 0)
                pausePlayback(false, ListeningPauseReason.SleepTimer)
            } else loadFollowingChapter()
            return
        }
        val nextParagraph = snapshot.paragraph + 1
        val promoted = ahead.firstOrNull()?.takeIf {
            it.segment.paragraph == nextParagraph && it.key.source == plan(chapter, nextParagraph, 0, cold = false).key.source
        }
        update { atSentence(chapter, nextParagraph, 0) }
        rememberCursor()
        if (gapMillis == 0) speak(cold = false, promoted = promoted)
        else {
            closeNextMedia()
            closeCurrent()
            gap = Runnable {
                gap = null
                if (_state.value.playing) speak(cold = false, promoted = promoted)
            }.also { handler.postDelayed(it, gapMillis.toLong()) }
        }
    }

    private fun loadFollowingChapter() {
        val chapter = _state.value.chapter ?: return
        waitingForChapter = true
        val loader = nextChapter
        if (loader == null) {
            handler.postDelayed(chapterTimeout, 15_000)
            update { copy(completion = completion + 1, buffering = "正在加载下一章") }
            return
        }
        update { copy(buffering = "正在加载下一章") }
        val preload = prefetchedChapter
        nextChapterJob = scope.launch {
            val result = preload?.await()?.takeIf { it.isSuccess } ?: loadNextChapter(chapter, loader)
            if (!awaitingChapter(chapter)) return@launch
            prefetchedChapter = null
            nextChapterJob = null
            if (result.isFailure) {
                fail("下一章加载失败")
                return@launch
            }
            val next = result.getOrNull()?.takeIf { it.paragraphs.isNotEmpty() } ?: return@launch finishBook()
            val promoted = nextChapterPlan?.takeIf { it.chapter === next }
            nextChapterPlan = null
            waitingForChapter = false
            fallbackParagraph = null
            lastPrimaryProbeAt = null
            pace.bind(next, rate)
            resumeOffset = 0
            mediaPosition = 0
            resumeClause = null
            update { atSentence(next, 0, 0).copy(finished = false) }
            rememberCursor(force = true)
            speak(cold = true, promoted = promoted)
        }
    }

    internal fun awaitingChapter(chapter: ListeningChapter) =
        waitingForChapter && _state.value.chapter === chapter

    internal fun awaitReaderChapter(bookKey: String) {
        val snapshot = _state.value
        if (snapshot.chapter?.bookKey != bookKey) return
        cancelNetworkRecovery()
        rememberCursor(force = true)
        invalidateAudio()
        closeCurrent()
        endedDuringPause = null
        cancelContinuation()
        waitingForChapter = true
        advanceWhenReady = false
        handler.postDelayed(chapterTimeout, 30_000)
        update { copy(buffering = "正在加载章节") }
    }

    internal fun continueWith(chapter: ListeningChapter, speed: Float, pitch: Float) {
        val snapshot = _state.value
        if (!waitingForChapter || snapshot.chapter?.bookKey != chapter.bookKey) return
        if (chapter.paragraphs.isEmpty()) return finishBook()
        if (snapshot.playing || snapshot.preparing) {
            play(chapter, 0, speed, pitch, nextChapter)
            return
        }
        cancelContinuation()
        sleepTimer.consumeNextChapter()
        fallbackParagraph = null
        lastPrimaryProbeAt = null
        rate = speed.validSpeechValue()
        this.pitch = pitch.validSpeechValue()
        pace.bind(chapter, rate)
        resumeOffset = 0
        resumeClause = null
        mediaPosition = 0
        pendingSkip = 0
        update { atSentence(chapter, 0, 0).copy(finished = false, buffering = null, error = null, notice = null) }
        rememberCursor(force = true)
    }

    fun finishBook() {
        if (!waitingForChapter) return
        waitingForChapter = false
        setTimer(0)
        pausePlayback(false, ListeningPauseReason.User)
    }

    fun moveParagraph(delta: Int) = seek(_state.value.paragraph + delta)

    fun moveSentence(delta: Int) {
        val snapshot = _state.value
        if (delta == 0 || snapshot.chapter == null || (delta > 0 && !snapshot.canMoveNextSentence)) return
        val target = snapshot.adjacentSentence(delta, clipLimit)
        if (target != null) seek(target.paragraph, target.offset)
        else if (delta > 0 && !navigationHeld) {
            if (snapshot.playing) advance()
            else {
                advanceWhenReady = true
                if (!snapshot.preparing) resume()
            }
        }
    }

    internal fun holdSentenceNavigation(held: Boolean) {
        if (navigationHeld == held) return
        navigationHeld = held
        if (held) {
            settle?.let(handler::removeCallbacks)
            settle = null
        } else if (_state.value.playing && current == null) scheduleNavigation(immediate = true)
        else if (_state.value.playing) {
            trackClause.run()
            fillLookahead()
        }
    }

    fun seek(paragraph: Int, charOffset: Int = 0) {
        val snapshot = _state.value
        val chapter = snapshot.chapter ?: return
        val text = chapter.paragraphs.getOrNull(paragraph)?.text ?: return
        retriedMediaKey = null
        finishPendingPauseFade(capturePosition = false)
        endedDuringPause = null
        if (!snapshot.playing && !snapshot.preparing) pausedAtElapsed = clock()
        cancelNetworkRecovery()
        sleepTimer.consumeNextChapter()
        advanceWhenReady = false
        val start = spokenSentenceRange(text, charOffset, clipLimit).first
        resumeOffset = start
        resumeClause = null
        update { atSentence(chapter, paragraph, start).copy(error = null, finished = false, buffering = null) }
        rememberCursor()
        val prepared = current?.takeIf { it.ready && it.plan.chapter === chapter }
        val segment = prepared?.plan?.segment
        val seek = segment?.let { active ->
            val relative = active.copy(start = 0, end = active.end - active.start,
                sentences = active.sentences.map { (it.first - active.start)..(it.last - active.start) })
            inSegmentSeek(relative, prepared.timeline, paragraph, start - active.start)
        }
        if (prepared != null && seek != null) {
            seekWithinSegment(prepared, seek)
            return
        }
        cancelContinuation()
        mediaPosition = 0
        invalidateAudio()
        closeCurrent()
        if (snapshot.playing && !navigationHeld) scheduleNavigation(immediate = false)
    }

    private fun scheduleNavigation(immediate: Boolean) {
        settle?.let(handler::removeCallbacks)
        val snapshot = _state.value
        val chapter = snapshot.chapter ?: return
        val cached = cachedPlan(chapter, snapshot.paragraph, resumeOffset)
        val planned = cached ?: plan(chapter, snapshot.paragraph, resumeOffset, cold = true)
        if (immediate || queue[planned.key] != null) {
            settle = null
            speak(cold = true, promoted = planned)
        } else {
            settle = Runnable { settle = null; speak(cold = true) }.also { handler.postDelayed(it, 220) }
        }
    }

    private val timerTask = object : Runnable {
        override fun run() {
            if (sleepTimer.tick()) {
                publishTimer(compat = 0)
                pausePlayback(false, ListeningPauseReason.SleepTimer)
                applyVolume()
            } else {
                applyVolume()
                publishTimer()
            }
        }
    }

    fun setTimer(minutes: Int) {
        sleepTimer.start(minutes)
        if (minutes == -1 && !waitingForChapter) {
            prefetchedChapter?.cancel()
            prefetchedChapter = null
            nextChapterPlan = null
        }
        publishTimer(compat = minutes.coerceAtLeast(-1))
        applyVolume()
        if (minutes == -1 && waitingForChapter && sleepTimer.onChapterEnd()) {
            publishTimer(compat = 0)
            pausePlayback(false, ListeningPauseReason.SleepTimer)
        } else if (_state.value.playing) fillLookahead()
    }

    internal fun extendTimer() {
        sleepTimer.extend(5 * 60_000)
        val minutes = (sleepTimer.state.totalMs / 60_000L).toInt()
        publishTimer(compat = if (sleepTimer.state.mode == SleepMode.Minutes) minutes else _state.value.timer)
        applyVolume()
    }

    private fun publishTimer(compat: Int = _state.value.timer) {
        val sleep = sleepTimer.state
        update { copy(sleep = sleep, timer = compat) }
        handler.removeCallbacks(timerTask)
        if (sleep.runningSince != null) {
            val remaining = sleepTimer.remaining()
            handler.postDelayed(timerTask, if (remaining > 10_000) remaining - 10_000 else minOf(100, remaining))
        }
    }

    private fun applyVolume() {
        val fade = sleepTimer.fadeVolume()
        val volume = rampGain * fade
        runCatching { current?.player?.setVolume(volume, volume) }
        runCatching { nextMedia?.player?.setVolume(fade, fade) }
    }

    internal fun toggleFromMiniPlayer(bookKey: String) {
        val snapshot = _state.value
        if (snapshot.chapter?.bookKey != bookKey) return
        if (snapshot.playing || snapshot.preparing) pause()
        else resume()
    }

    internal fun resume() = resumePlayback(clock() - pausedAtElapsed > CLAUSE_REWIND_MS)

    private fun resumePlayback(rewind: Boolean) {
        val snapshot = _state.value
        val chapter = snapshot.chapter ?: return
        if (snapshot.playing || snapshot.preparing || released) return
        finishPendingPauseFade(capturePosition = true)
        handler.removeCallbacks(focusTimeout)
        delayedFocus = false
        if (snapshot.pauseReason == ListeningPauseReason.FocusTransient && !focusAvailable) abandonFocus()
        cancelNetworkRecovery()
        cancelPreview()
        val next = sleepTimer.consumeNextChapter()
        if (next || advanceWhenReady) {
            advanceWhenReady = true
        } else if (snapshot.finished && endedDuringPause == null) {
            play(chapter, snapshot.paragraph, rate, pitch, nextChapter, snapshot.chunkStart)
            return
        } else {
            val prepared = current?.takeIf { it.ready }
            if (rewind && prepared != null) {
                mediaPosition = prepared.timeline?.startMsOf((currentClauseOffset() ?: snapshot.highlightStart) - prepared.plan.segment.start) ?: mediaPosition
            } else if (prepared == null) {
                resumeOffset = restartTarget(chapter.paragraphs[snapshot.paragraph].text, snapshot.highlightStart, clipLimit).sentence
                if (resumeClause == null) resumeClause = snapshot.highlightStart
            }
        }
        ensureServiceSession()
        update { copy(preparing = true, pauseReason = null, error = null, buffering = null) }
        bringToForeground()
    }

    fun pause() {
        cancelPreview()
        pausePlayback(false, ListeningPauseReason.User)
    }

    private fun finishPendingPauseFade(capturePosition: Boolean) {
        if (!pausingFade) return
        val prepared = current
        if (capturePosition && prepared != null && !runCatching { prepared.player.isPlaying }.getOrDefault(false)) {
            completePausedSegment(prepared)
            return
        }
        pausingFade = false
        ramp.cancel()
        current?.player?.let { player ->
            runCatching { player.pause() }
            if (capturePosition) mediaPosition = runCatching { player.currentPosition }.getOrDefault(mediaPosition)
        }
        if (previewPlayer == null) noisyRoute.stop()
    }

    private fun completePausedSegment(prepared: Prepared) {
        if (!pausingFade || current !== prepared || _state.value.playing || _state.value.preparing) return
        pausingFade = false
        pace.finish(countSpeakable(prepared.plan.key.text), prepared.audio.durationMs)
        endedDuringPause = prepared.plan
        mediaPosition = 0
        closeCurrent()
    }

    private fun pausePlayback(stopping: Boolean, reason: ListeningPauseReason, keepFocus: Boolean = false) {
        val snapshot = _state.value
        finishPendingPauseFade(capturePosition = true)
        handler.removeCallbacks(trackClause)
        handler.removeCallbacks(focusTimeout)
        if (reason == ListeningPauseReason.FocusTransient) delayedFocus = false
        if (reason != ListeningPauseReason.Network) cancelNetworkRecovery()
        if (snapshot.playing || snapshot.preparing) pausedAtElapsed = clock()
        advanceWhenReady = waitingForChapter && snapshot.finished && reason != ListeningPauseReason.User
        val playing = current?.takeIf { it.ready && audioActive }
        val canResumePrepared = current?.ready == true && !stopping && reason != ListeningPauseReason.Error
        if (playing != null) mediaPosition = runCatching { playing.player.currentPosition }.getOrDefault(mediaPosition)
        sleepTimer.onPause()
        audioActive = false
        cancelContinuation()
        invalidateAudio()
        rememberCursor(force = true, revise = true)
        ramp.cancel()
        if (reason == ListeningPauseReason.User && playing != null && !stopping) {
            pausingFade = true
            val gain = rampGain * sleepTimer.fadeVolume()
            ramp.run(70, rising = false, apply = { level ->
                runCatching { playing.player.setVolume(gain * level, gain * level) }
            }, done = {
                if (!pausingFade || current !== playing || _state.value.playing || _state.value.preparing) return@run
                if (runCatching { playing.player.isPlaying }.getOrDefault(false)) {
                    finishPendingPauseFade(capturePosition = true)
                } else completePausedSegment(playing)
            })
        } else {
            if (!canResumePrepared) {
                closeCurrent()
                mediaPosition = 0
                endedDuringPause = null
            } else if (playing != null) runCatching { playing.player.pause() }
            if (previewPlayer == null) noisyRoute.stop()
        }
        if (!keepFocus) abandonFocus() else {
            focusAvailable = false
            handler.postDelayed(focusTimeout, FOCUS_WINDOW_MS)
        }
        if (stopping) {
            foreground = false
            session = 0
            closeCurrent()
            sleepTimer.consumeNextChapter()
            sleepTimer.start(0)
            nextChapter = null
            resumeOffset = 0
            resumeClause = null
            mediaPosition = 0
            update { stopped() }
            publishTimer(compat = 0)
            app.stopService(serviceIntent)
        } else {
            update { copy(playing = false, preparing = false, buffering = null, pauseReason = reason) }
            publishTimer()
        }
    }

    internal fun flushCheckpointSync() {
        rememberCursor(force = true)
        checkpointWriter.flush()
    }

    internal fun onAppBackgrounded() { rememberCursor(force = true) }

    fun stop() {
        finishPendingPauseFade(capturePosition = true)
        val state = _state.value
        state.chapter?.let {
            val now = clock()
            stopUndo.record(StoppedSnapshot(it, state.paragraph, state.chunkStart, nextChapter,
                state.sleep.copy(remainingMs = state.sleep.remaining(now), runningSince = null), now))
            _stoppedAt.value = now
            handler.postDelayed({ if (_stoppedAt.value == now) clearStopUndo() }, 10_001)
        }
        cancelPreview()
        pausePlayback(true, ListeningPauseReason.User)
    }

    internal fun undoStop() {
        val snapshot = stopUndo.consume() ?: return
        _stoppedAt.value = null
        play(snapshot.chapter, snapshot.paragraph, rate, pitch, snapshot.continuation, snapshot.chunkStart)
        val sleep = snapshot.sleep.takeUnless { it.mode == SleepMode.Minutes && it.remainingMs <= 0L }
            ?: SleepTimerState()
        sleepTimer.restore(sleep)
        publishTimer(compat = when (sleep.mode) {
            SleepMode.Off -> 0
            SleepMode.EndOfChapter -> -1
            SleepMode.Minutes -> (snapshot.sleep.totalMs / 60_000).toInt()
        })
    }

    private fun clearStopUndo() {
        stopUndo.clear()
        _stoppedAt.value = null
    }

    fun release() {
        released = true
        clearStopUndo()
        cancelNetworkRecovery()
        cancelPreview()
        pausePlayback(true, ListeningPauseReason.User)
        handler.removeCallbacksAndMessages(null)
        checkpointWriter.close()
        scope.cancel()
        queue.clear()
        recentPlans.clear()
        voiceInventory = null
        edgeVoices = emptyList()
        tts?.shutdown()
        tts = null
        if (TtsPlaybackService.manager === this) TtsPlaybackService.manager = null
    }

    private fun fail(message: String) {
        pausePlayback(false, ListeningPauseReason.Error)
        update { copy(error = message) }
    }

    private fun failSynthesis(key: SegmentKey, failure: Exception) {
        val kind = classify(failure)
        if (key.source == SpeechSource.System) {
            return fail(failure.message?.takeIf { it.any { char -> char in '\u3400'..'\u9fff' } }
                ?: "朗读失败，请检查系统语音引擎")
        }
        val message = when {
            kind == FailureKind.BadAudio -> "接口返回的不是音频（请检查模型/音色）"
            kind == FailureKind.Timeout -> "在线语音连接超时"
            key.source == SpeechSource.Edge -> "Edge 语音连接失败"
            else -> "自定义语音请求失败"
        }
        if (!kind.isRetryable) return fail(message)
        watchForNetwork()
        pausePlayback(false, ListeningPauseReason.Network)
        update { copy(error = message) }
    }

    private val connectivity get() = app.getSystemService(ConnectivityManager::class.java)

    private fun watchForNetwork() {
        cancelNetworkRecovery()
        val manager = connectivity ?: return
        val deadline = clock() + NETWORK_WINDOW_MS
        val existingNetwork = manager.activeNetwork
        val wasValidated = manager.getNetworkCapabilities(existingNetwork)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        val callback = object : ConnectivityManager.NetworkCallback() {
            private var sawLost = false

            override fun onLost(network: Network) { sawLost = true }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
                    !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ||
                    (network == existingNetwork && wasValidated && !sawLost)) return
                handler.post {
                    if (recoverNetwork !== this || _state.value.pauseReason != ListeningPauseReason.Network) return@post
                    if (clock() < deadline) {
                        update { copy(notice = "网络已恢复，继续朗读") }
                        resume()
                    } else expireNetworkRecovery()
                }
            }
        }
        recoverNetwork = callback
        runCatching { manager.registerDefaultNetworkCallback(callback) }.onFailure {
            recoverNetwork = null
        }
        if (recoverNetwork != null) {
            recoverTimeout = Runnable { expireNetworkRecovery() }.also { handler.postDelayed(it, NETWORK_WINDOW_MS) }
        }
    }

    private fun expireNetworkRecovery() {
        cancelNetworkRecovery()
        refreshMediaPrivacy()
    }

    private fun cancelNetworkRecovery() {
        recoverTimeout?.let(handler::removeCallbacks)
        recoverTimeout = null
        recoverNetwork?.let { callback -> runCatching { connectivity?.unregisterNetworkCallback(callback) } }
        recoverNetwork = null
    }

    private fun invalidateAudio() {
        retriedMediaKey = null
        queue.invalidate()
        queue.clearEphemeral()
        val jobs = builds.values.toList()
        builds.clear()
        jobs.forEach(Job::cancel)
        failedLookahead.clear()
        closeNextMedia()
        wanted = null
        ahead = emptyList()
        nextChapterPlan = null
        cancelScheduledSpeech()
    }

    private fun cancelScheduledSpeech() {
        settle?.let(handler::removeCallbacks)
        settle = null
        gap?.let(handler::removeCallbacks)
        gap = null
    }

    private fun cancelContinuation() {
        waitingForChapter = false
        handler.removeCallbacks(chapterTimeout)
        nextChapterJob?.cancel()
        nextChapterJob = null
        prefetchedChapter?.cancel()
        prefetchedChapter = null
        nextChapterPlan = null
    }

    internal fun recentVoices(source: SpeechSource): List<String> =
        storage.getString("recentVoices:${source.name}", "").orEmpty().split('\n').filter(String::isNotBlank)

    private fun rememberVoice(source: SpeechSource, id: String) {
        if (id.isBlank()) return
        val recent = (listOf(id) + recentVoices(source)).distinct().take(3)
        storage.edit().putString("recentVoices:${source.name}", recent.joinToString("\n")).apply()
    }

    internal fun previewVoice(source: SpeechSource, id: String): Job {
        val resumeAfter = _state.value.playing || previewShouldResume
        cancelPreview()
        if (_state.value.playing || _state.value.preparing) pausePlayback(false, ListeningPauseReason.User)
        previewShouldResume = resumeAfter
        return scope.launch(start = CoroutineStart.LAZY) {
            val job = coroutineContext[Job]
            try {
                delay(80)
                val locale = when (source) {
                    SpeechSource.System -> if (beginSystemEngine().await())
                        availableVoices().firstOrNull { it.name == id }?.locale ?: Locale.getDefault()
                        else Locale.getDefault()
                    SpeechSource.Edge -> if (id.isBlank()) _state.value.chapter?.locale ?: Locale.getDefault()
                        else Locale.forLanguageTag(id.substringBeforeLast('-'))
                    SpeechSource.Custom -> _state.value.chapter?.locale ?: Locale.getDefault()
                }
                val sample = when (locale.language) {
                    "ja" -> "こんにちは。ご視聴ありがとうございます。今夜は月がきれいですね。"
                    "en" -> "Hello, and welcome. The moon is beautiful tonight."
                    "ko" -> "안녕하세요. 들어 주셔서 감사합니다. 오늘 밤 달이 참 아름답네요."
                    else -> "你好，欢迎收听。今晚月色真美。"
                }
                val voice = if (source == SpeechSource.Edge) id.ifBlank { automaticEdgeVoice(locale).name }
                    else if (source == SpeechSource.Custom) id.ifBlank { customService.voice } else id
                val key = SegmentKey(sample, locale, source, voice, 1f, 1f, fingerprintFor(source))
                val token = queue.generation
                val segment = SpeechSegment(-1, 0, sample.length, listOf(sample.indices))
                val audio = queue[key] ?: synthesize(key, segment).also {
                    if (!queue.put(key, it, token, emptySet())) return@launch
                }
                if (!requestPreviewFocus()) throw IOException("音频暂不可用，请重试")
                if (audio.persistent) {
                    if (disk?.pin(audio.file) != true) throw IOException("无法预览音色")
                    previewCacheFile = audio.file
                }
                val player = MediaPlayer()
                previewPlayer = player
                withTimeout(20_000) {
                    suspendCancellableCoroutine { continuation ->
                        player.setAudioAttributes(attributes)
                        player.setDataSource(audio.file.path)
                        player.setOnPreparedListener {
                            if (continuation.isActive) {
                                finishPendingPauseFade(capturePosition = true)
                                noisyRoute.start()
                                runCatching { it.start() }.onSuccess { _previewAudible.value = true }.onFailure { failure ->
                                    continuation.resumeWith(Result.failure(failure))
                                }
                            }
                        }
                        player.setOnCompletionListener { if (continuation.isActive) continuation.resume(Unit) }
                        player.setOnErrorListener { _, _, _ ->
                            discardBadAudio(key, audio)
                            if (continuation.isActive) continuation.resumeWith(Result.failure(IOException("无法预览音色")))
                            true
                        }
                        player.prepareAsync()
                    }
                }
            } catch (failure: Exception) {
                if (failure is CancellationException && failure !is kotlinx.coroutines.TimeoutCancellationException) throw failure
                if (previewJob === job) update { copy(notice = "无法预览音色") }
            } finally {
                if (previewJob === job) {
                    val shouldResume = previewShouldResume
                    cancelPreview(cancelJob = false)
                    if (shouldResume && _state.value.pauseReason == ListeningPauseReason.User) resume()
                }
            }
        }.also { previewJob = it; it.start() }
    }

    private fun cancelPreview(cancelJob: Boolean = true) {
        val job = previewJob
        previewJob = null
        previewShouldResume = false
        if (cancelJob) job?.cancel()
        previewPlayer?.let {
            if (!audioActive && !pausingFade) noisyRoute.stop()
            it.release()
        }
        previewPlayer = null
        _previewAudible.value = false
        previewCacheFile?.let(::releaseDiskPin)
        previewCacheFile = null
        abandonPreviewFocus()
    }

    @Suppress("DEPRECATION")
    private fun requestPreviewFocus(): Boolean {
        val result = if (Build.VERSION.SDK_INT >= 26) audio.requestAudioFocus(requireNotNull(previewFocusRequest))
        else audio.requestAudioFocus(previewFocusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        previewOwnsFocus = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        return previewOwnsFocus
    }

    @Suppress("DEPRECATION")
    private fun abandonPreviewFocus() {
        if (!previewOwnsFocus) return
        previewOwnsFocus = false
        if (Build.VERSION.SDK_INT >= 26) audio.abandonAudioFocusRequest(requireNotNull(previewFocusRequest))
        else audio.abandonAudioFocus(previewFocusListener)
    }

    private fun rememberCursor(force: Boolean = false, revise: Boolean = false) {
        if (!persistHistory()) return
        val snapshot = _state.value
        val chapter = snapshot.chapter ?: return
        val index = snapshot.paragraph
        val text = chapter.paragraphs.getOrNull(index)?.text ?: return
        val start = snapshot.chunkStart.coerceIn(0, text.length)
        val end = snapshot.chunkEnd.coerceIn(start, text.length)
        val excerpt = text.substring(start, end).trim().take(80)
        val now = System.currentTimeMillis()
        val checkpoint = ListeningCheckpoint(chapter.bookKey, chapter.chapterKey, chapter.title, index, start, end, excerpt, now)
        val payload = org.json.JSONObject().apply {
            put("chapterKey", checkpoint.chapterKey)
            put("chapterTitle", checkpoint.chapterTitle)
            put("paragraphIndex", checkpoint.paragraphIndex)
            put("charStart", checkpoint.charStart)
            put("charEnd", checkpoint.charEnd)
            put("excerpt", checkpoint.excerpt)
            put("updatedAt", checkpoint.updatedAt)
        }.toString()
        recentCheckpoints[chapter.bookKey] = checkpoint
        checkpointWriter.submit(chapter.bookKey, CursorWrite(chapter.bookKey, cursorKey(chapter), index, payload))
        val location = cursorKey(chapter) to index
        if (checkpointLocation != location || revise) _checkpointRevision.value++
        checkpointLocation = location
        if (throttle.allow(force)) onProgressSync?.invoke(checkpoint)
    }

    private fun cursorKey(chapter: ListeningChapter) = "cursor:${chapter.bookKey}:${chapter.chapterKey}"
    private fun checkpointKey(bookKey: String) = "checkpoint:$bookKey"

    private inline fun update(transform: ListeningState.() -> ListeningState) {
        _state.value = transform(_state.value)
    }

    @Suppress("DEPRECATION")
    private fun requestFocus(): FocusGrant {
        val result = if (Build.VERSION.SDK_INT >= 26) audio.requestAudioFocus(requireNotNull(focusRequest))
            else audio.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        return when (result) {
            AudioManager.AUDIOFOCUS_REQUEST_GRANTED -> FocusGrant.Granted
            AudioManager.AUDIOFOCUS_REQUEST_DELAYED -> FocusGrant.Delayed
            else -> FocusGrant.Failed
        }
    }

    @Suppress("DEPRECATION")
    private fun abandonFocus() {
        if (!ownsFocus && !delayedFocus) return
        ownsFocus = false
        focusAvailable = false
        delayedFocus = false
        if (Build.VERSION.SDK_INT >= 26) audio.abandonAudioFocusRequest(requireNotNull(focusRequest))
        else audio.abandonAudioFocus(focusListener)
    }

    private fun Float.validSpeechValue() = if (isFinite()) coerceIn(.25f, 4f) else 1f

    private companion object {
        const val FOCUS_WINDOW_MS = 600_000L
        const val NETWORK_WINDOW_MS = 300_000L
        var nextSession = 0L
    }
}
