package com.example.data

import android.app.Application
import android.content.Context
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import org.robolectric.shadows.ShadowNetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.example.data.listening.*
import java.io.File
import java.net.ProtocolException
import java.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.util.DataSource
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import androidx.test.core.app.ApplicationProvider
import com.example.ui.ReaderPlayback
import com.example.ui.bodyPlayback
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ListeningSessionTest {
    private val chapter = ListeningChapter("local:42", "one", "Book", "Chapter",
        spokenParagraphs("我擦，不会尿床了吧？他下意识伸手一摸，湿漉漉的，黏着指缝，像是一滩液体。\n“Wake up,” she said. Then she left."))

    @Test fun activeAndPausedStatesExposeOnlyThisBooksCurrentClause() {
        val text = chapter.paragraphs.first().text
        val start = text.indexOf("他")
        val end = spokenSentenceEnd(text, start, 480)
        val clauses = spokenClauses(text, start, end)
        val active = ListeningState(chapter, playing = true).withSentence(0, start, end, clauses)
        val current = clauses[1]
        val progressed = active.copy(highlightStart = current.start, highlightEnd = current.end)
        assertEquals(current.start to current.end, progressed.bodyPlayback(chapter.bookKey, "one", true).highlightRange)
        val paused = progressed.copy(playing = false)
        assertEquals(current.start to current.end, paused.bodyPlayback(chapter.bookKey, "one", true).highlightRange)
        assertEquals(-1, paused.bodyPlayback(chapter.bookKey, "one", false).paragraph)
        assertEquals(0, paused.bodyPlayback(chapter.bookKey, "one", false).activeParagraph)
        assertEquals(current.start to current.end, paused.bodyPlayback(chapter.bookKey, "one", false).highlightRange)
        assertEquals(-1, paused.bodyPlayback(chapter.bookKey, "two", true).paragraph)
        assertEquals(ReaderPlayback(), paused.bodyPlayback("another-book", "one", true))
        assertEquals(start to end, paused.copy(highlightStart = -1).bodyPlayback(chapter.bookKey, "one", true).highlightRange)
        assertEquals(ReaderPlayback(), paused.stopped().bodyPlayback(chapter.bookKey, "one", true))
    }

    @Test fun managerSeeksBySentenceAcrossParagraphsAndStopKeepsOnlyTheCheckpoint() {
        val manager = TtsManager(ApplicationProvider.getApplicationContext<Application>())
        try {
            val text = chapter.paragraphs.first().text
            val second = text.indexOf("他")
            manager.play(chapter, 0, 1f, 1f)
            manager.pause()
            assertEquals(0, manager.state.value.chunkStart)
            assertEquals(second, manager.state.value.chunkEnd)
            assertFalse(manager.state.value.canMovePreviousSentence)

            manager.moveSentence(1)
            assertEquals(second, manager.state.value.chunkStart)
            assertEquals(text.indexOf('，', second) + 1, manager.state.value.highlightEnd)
            assertTrue(manager.state.value.canMovePreviousSentence)
            assertFalse(manager.state.value.playing)

            manager.moveSentence(1)
            assertEquals(1, manager.state.value.paragraph)
            assertEquals(0, manager.state.value.chunkStart)
            manager.moveSentence(-1)
            assertEquals(0, manager.state.value.paragraph)
            assertEquals(second, manager.state.value.chunkStart)
            manager.seek(0, text.indexOf("黏着"))
            assertEquals(second, manager.state.value.chunkStart)
            assertEquals(second, manager.state.value.highlightStart)

            manager.setTimer(15)
            manager.stop()
            val stopped = manager.state.value
            assertEquals(ListeningState(engineReady = stopped.engineReady, completion = stopped.completion), stopped)
            assertEquals(second, manager.savedCheckpoint(chapter.bookKey)?.charStart)
        } finally {
            manager.release()
        }
    }
    @Test fun mediaErrorSchedulesOneRecoveryThenFailsIfTheReplacementCannotStart() {
        withManager { app, manager ->
            manager.play(chapter, 0, 1f, 1f)
            ReflectionHelpers.setField(manager, "engineInit", CompletableDeferred<Boolean>())
            val cached = cacheClip(app, manager, chapter, 0)
            val id = startedSession(app)
            assertTrue(manager.serviceStarted(id))
            idle(10)
            val failed = requireNotNull(player(manager))
            val plan = ReflectionHelpers.getField<Any>(manager, "wanted")
            shadowOf(failed).invokeErrorListener(MediaPlayer.MEDIA_ERROR_UNKNOWN, 0)
            assertTrue(manager.state.value.playing)
            assertNotNull(manager.state.value.buffering)
            assertNull(player(manager))
            assertFalse(ReflectionHelpers.getField<Boolean>(manager, "audioActive"))
            val route = ReflectionHelpers.getField<NoisyRouteGuard>(manager, "noisyRoute")
            assertFalse(ReflectionHelpers.getField<Boolean>(route, "registered"))
            val builds = ReflectionHelpers.getField<Map<SegmentKey, Job>>(manager, "builds")
            assertTrue(builds[cached.second]?.isActive == true)
            assertNull(cached.first[cached.second])

            val (queue, key) = cacheClip(app, manager, chapter, 0)
            ReflectionHelpers.callInstanceMethod<Unit>(manager, "playSegment",
                ClassParameter.from(plan.javaClass, plan),
                ClassParameter.from(CachedAudio::class.java, requireNotNull(queue[key])))
            val retry = requireNotNull(player(manager))
            assertNotSame(failed, retry)
            shadowOf(retry).invokeErrorListener(MediaPlayer.MEDIA_ERROR_UNKNOWN, 0)
            assertEquals(ListeningPauseReason.Error, manager.state.value.pauseReason)
            assertEquals("无法播放语音音频", manager.state.value.error)
            assertNull(player(manager))
            assertNull(queue[key])
            assertTrue(builds.isEmpty())
            assertFalse(manager.ownsService(id))
        }
    }

    @Test fun previewFocusLossClearsTheRequestToResumeMainPlayback() {
        withManager { app, manager ->
            manager.play(chapter, 0, 1f, 1f)
            cacheClip(app, manager, chapter, 0)
            manager.serviceStarted(startedSession(app))
            idle(10)

            val preview = manager.previewVoice(SpeechSource.System, "")
            assertTrue(ReflectionHelpers.getField<Boolean>(manager, "previewShouldResume"))
            ReflectionHelpers.getField<AudioManager.OnAudioFocusChangeListener>(manager, "previewFocusListener")
                .onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
            idle(0)

            assertTrue(preview.isCancelled)
            assertFalse(ReflectionHelpers.getField<Boolean>(manager, "previewShouldResume"))
            assertEquals(ListeningPauseReason.User, manager.state.value.pauseReason)
            assertFalse(manager.state.value.preparing)
            assertFalse(manager.state.value.playing)
        }
    }

    @Test fun seekingWhilePreviewingKeepsTheNoisyRouteReceiverUntilPreviewEnds() {
        withManager { _, manager ->
            manager.play(chapter, 0, 1f, 1f)
            manager.pause()
            val route = ReflectionHelpers.getField<NoisyRouteGuard>(manager, "noisyRoute")
            ReflectionHelpers.setField(manager, "previewPlayer", MediaPlayer())
            route.start()

            manager.seek(1)
            assertTrue(ReflectionHelpers.getField<Boolean>(route, "registered"))

            manager.pause()
            assertFalse(ReflectionHelpers.getField<Boolean>(route, "registered"))
        }
    }

    @Test fun transientLossWhileFocusIsDelayedCanResumeOnGain() {
        withManager { app, manager ->
            shadowOf(app.getSystemService(AudioManager::class.java))
                .setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_DELAYED)
            manager.play(chapter, 0, 1f, 1f)
            cacheClip(app, manager, chapter, 0)
            val id = startedSession(app)
            assertTrue(manager.serviceStarted(id))
            assertTrue(manager.state.value.preparing)
            assertTrue(ReflectionHelpers.getField<Boolean>(manager, "delayedFocus"))

            focusChange(manager, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
            assertEquals(ListeningPauseReason.FocusTransient, manager.state.value.pauseReason)
            assertFalse(ReflectionHelpers.getField<Boolean>(manager, "delayedFocus"))

            focusChange(manager, AudioManager.AUDIOFOCUS_GAIN)
            idle(10)
            assertTrue(manager.state.value.playing)
            assertTrue(requireNotNull(player(manager)).isPlaying)
            assertFalse(manager.state.value.preparing)
            assertTrue(manager.ownsService(id))
        }
    }

    @Test fun syntheticChaptersSkipSceneDividersWithoutSendingThemToTheEngine() {
        assertEquals(listOf("Before.", "After."),
            spokenParagraphs("Before.\n***\n————\n……\n---\nAfter.").map { it.text })
        withManager { app, manager ->
            val supplied = chapter.copy(paragraphs = listOf(
                SpokenParagraph("***", 0, 3), SpokenParagraph("————", 4, 8), SpokenParagraph("After.", 9, 15),
            ))
            manager.play(supplied, 0, 1f, 1f)
            cacheClip(app, manager, supplied, 2)
            manager.serviceStarted(startedSession(app))
            assertEquals(0, manager.state.value.paragraph)
            idle(259)
            assertEquals(0, manager.state.value.paragraph)
            idle(1)
            assertEquals(1, manager.state.value.paragraph)
            idle(270)
            assertEquals(2, manager.state.value.paragraph)
            assertTrue(manager.state.value.playing)
            assertNull(manager.state.value.error)
        }
    }

    @Test fun pauseFadeCannotPauseResumedOrSoughtAudio() {
        withManager { app, manager ->
            manager.play(chapter, 0, 1f, 1f)
            cacheClip(app, manager, chapter, 0)
            manager.serviceStarted(startedSession(app))
            idle(90)
            val player = requireNotNull(player(manager))
            assertTrue(player.isPlaying)
            manager.pause()
            assertTrue(player.isPlaying)
            manager.resume()
            idle(100)
            assertTrue(player.isPlaying)

            manager.pause()
            manager.skipSeconds(1)
            val destination = ReflectionHelpers.getField<Int>(manager, "mediaPosition")
            assertTrue(destination >= 1_000)
            idle(90)
            assertEquals(destination, ReflectionHelpers.getField<Int>(manager, "mediaPosition"))
            assertFalse(player.isPlaying)
            manager.resume()
            idle(90)
            assertTrue(player.isPlaying)
            assertTrue(player.currentPosition >= destination)
        }
    }

    @Test fun preparingSkipsAccumulateAndAnInSentenceSeekRefreshesMediaState() {
        withManager { app, manager ->
            manager.play(chapter, 0, 1f, 1f)
            manager.skipSeconds(Int.MAX_VALUE)
            assertEquals(120, ReflectionHelpers.getField<Int>(manager, "pendingSkip"))
            manager.skipSeconds(-120)
            manager.skipSeconds(2)
            manager.skipSeconds(3)
            manager.skipSeconds(-1)
            assertEquals(4, ReflectionHelpers.getField<Int>(manager, "pendingSkip"))
            cacheClip(app, manager, chapter, 0)
            manager.serviceStarted(startedSession(app))
            idle(90)
            assertEquals(0, ReflectionHelpers.getField<Int>(manager, "pendingSkip"))
            assertTrue(requireNotNull(player(manager)).currentPosition >= 4_000)

            manager.pause()
            val before = manager.state.value
            val revision = manager.mediaRevision.value
            manager.skipSeconds(1)
            assertEquals(before.chunkStart, manager.state.value.chunkStart)
            assertTrue(manager.state.value.chapterPositionMs > before.chapterPositionMs)
            assertEquals(revision + 1, manager.mediaRevision.value)
        }
    }

    @Test fun skippingAsThePauseFadeFinishesDoesNotSeekTheReleasedPlayer() {
        withManager { app, manager ->
            manager.play(chapter, 0, 1f, 1f)
            cacheClip(app, manager, chapter, 0)
            manager.serviceStarted(startedSession(app))
            idle(90)
            val ended = requireNotNull(player(manager))
            manager.pause()
            assertTrue(ReflectionHelpers.getField<Boolean>(manager, "pausingFade"))
            // Completion is visible through isPlaying before its listener reaches the main queue.
            shadowOf(ended).setState(ShadowMediaPlayer.State.PLAYBACK_COMPLETED)
            manager.skipSeconds(1)

            assertNull(player(manager))
            assertEquals(ShadowMediaPlayer.State.END, shadowOf(ended).state)
            assertNull(manager.state.value.error)
            assertEquals(ListeningPauseReason.User, manager.state.value.pauseReason)
        }
    }

    @Test fun fatalSynthesisFailuresReleaseForegroundOwnershipWithoutWatchingTheNetwork() {
        withManager { app, manager ->
            val connection = app.getSystemService(ConnectivityManager::class.java)
            val callbacks = shadowOf(connection).networkCallbacks
            val baseline = callbacks.size
            for (failure in listOf(SpeechHttpException(401), BadAudioException(), SpeechHttpException(404), ProtocolException())) {
                manager.play(chapter, 0, 1f, 1f)
                cacheClip(app, manager, chapter, 0)
                val id = startedSession(app)
                assertTrue(manager.serviceStarted(id))
                val key = SegmentKey("Test", chapter.locale, SpeechSource.Custom, "", 1f, 1f)
                ReflectionHelpers.callInstanceMethod<Unit>(manager, "failSynthesis",
                    ClassParameter.from(SegmentKey::class.java, key), ClassParameter.from(Exception::class.java, failure))

                assertEquals(ListeningPauseReason.Error, manager.state.value.pauseReason)
                assertFalse(manager.ownsService(id))
                assertFalse(manager.retainsForeground)
                assertEquals(baseline, callbacks.size)
                assertNull(ReflectionHelpers.getField<Runnable?>(manager, "recoverTimeout"))
                manager.serviceDetached(id)
            }
        }
    }

    @Test fun failedPreparationDoesNotStartTheForegroundServiceAgain() {
        withManager { app, manager ->
            manager.play(chapter, 0, 1f, 1f)
            manager.foregroundPromotionFailed(startedSession(app))

            ReflectionHelpers.callInstanceMethod<Unit>(manager, "bringToForeground")
            assertNull(shadowOf(app).nextStartedService)
            assertEquals(ListeningPauseReason.Error, manager.state.value.pauseReason)
        }
    }

    @Test fun clearCheckpointRemovesOnlyTheRequestedBooksCursorsAndIncognitoWritesNothing() {
        withManager { app, manager ->
            val preferences = app.getSharedPreferences("reader_listening", Context.MODE_PRIVATE)
            preferences.edit().putInt("cursor:${chapter.bookKey}:one", 1)
                .putInt("cursor:${chapter.bookKey}:two", 2).putInt("cursor:other:one", 3).commit()
            manager.play(chapter, 0, 1f, 1f)
            manager.stop()
            manager.clearCheckpoint(chapter.bookKey)
            assertNull(manager.savedCheckpoint(chapter.bookKey))
            manager.flushCheckpointSync()
            assertFalse(preferences.all.keys.any { it.startsWith("cursor:${chapter.bookKey}:") })
            assertFalse(preferences.contains("checkpoint:${chapter.bookKey}"))
            assertEquals(3, preferences.getInt("cursor:other:one", -1))

            val before = preferences.all
            var synced = 0
            manager.persistHistory = { false }
            manager.onProgressSync = { synced++ }
            manager.play(chapter, 1, 1f, 1f)
            manager.seek(0)
            manager.pause()
            manager.onAppBackgrounded()
            manager.stop()
            manager.flushCheckpointSync()
            assertEquals(before, preferences.all)
            assertEquals(0, synced)
            assertNull(manager.savedCheckpoint(chapter.bookKey))
        }
    }

    @Test fun visiblePlaySupersedesTransientPauseWithinTheSameForegroundSession() {
        withManager { app, manager ->
            manager.play(chapter, 0, 1f, 1f)
            cacheClip(app, manager, chapter, 0)
            val id = startedSession(app)
            manager.serviceStarted(id)
            idle(10)
            focusChange(manager, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
            assertEquals(ListeningPauseReason.FocusTransient, manager.state.value.pauseReason)
            assertTrue(manager.retainsForeground)
            manager.toggleFromMiniPlayer(chapter.bookKey)
            idle(10)
            assertTrue(manager.state.value.playing)
            assertTrue(manager.hasServiceSession(id))
            assertNull(shadowOf(app).nextStartedService)

            focusChange(manager, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
            idle(600_001)
            assertEquals(ListeningPauseReason.FocusLost, manager.state.value.pauseReason)
            assertFalse(manager.retainsForeground)
        }
    }

    @Test fun aValidatedExistingNetworkResumesOnlyAfterLossAndRevalidation() {
        withManager { app, manager ->
            val connectivity = app.getSystemService(ConnectivityManager::class.java)
            val network = requireNotNull(connectivity.activeNetwork)
            val caps = ShadowNetworkCapabilities.newInstance()
            shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            shadowOf(connectivity).setNetworkCapabilities(network, caps)

            manager.play(chapter, 0, 1f, 1f)
            cacheClip(app, manager, chapter, 0)
            val id = startedSession(app)
            manager.serviceStarted(id)
            ReflectionHelpers.callInstanceMethod<Unit>(manager, "watchForNetwork")
            ReflectionHelpers.callInstanceMethod<Unit>(manager, "pausePlayback",
                ClassParameter.from(Boolean::class.javaPrimitiveType, false),
                ClassParameter.from(ListeningPauseReason::class.java, ListeningPauseReason.Network),
                ClassParameter.from(Boolean::class.javaPrimitiveType, false))
            val callback = requireNotNull(ReflectionHelpers.getField<ConnectivityManager.NetworkCallback?>(manager, "recoverNetwork"))
            assertTrue(manager.retainsForeground)
            callback.onCapabilitiesChanged(network, caps)
            idle(0)
            assertEquals(ListeningPauseReason.Network, manager.state.value.pauseReason)
            callback.onLost(network)
            callback.onCapabilitiesChanged(network, caps)
            idle(10)
            assertTrue(manager.state.value.playing)
            assertTrue(manager.hasServiceSession(id))
            assertNull(ReflectionHelpers.getField<Runnable?>(manager, "recoverTimeout"))
            assertNull(shadowOf(app).nextStartedService)
        }
    }

    @Test fun releaseUnregistersNetworkRecoveryAndClearsUndo() {
        withManager { app, manager ->
            val connectivity = app.getSystemService(ConnectivityManager::class.java)
            val callbacks = shadowOf(connectivity).networkCallbacks
            val baseline = callbacks.size
            ReflectionHelpers.callInstanceMethod<Unit>(manager, "watchForNetwork")
            assertEquals(baseline + 1, callbacks.size)
            ReflectionHelpers.callInstanceMethod<Unit>(manager, "watchForNetwork")
            assertEquals(baseline + 1, callbacks.size)
            assertNotNull(ReflectionHelpers.getField<Runnable?>(manager, "recoverTimeout"))
            manager.play(chapter, 0, 1f, 1f)
            manager.stop()
            assertNotNull(manager.stoppedChapter())
            ReflectionHelpers.callInstanceMethod<Unit>(manager, "watchForNetwork")
            manager.release()
            assertEquals(baseline, callbacks.size)
            assertNull(ReflectionHelpers.getField<Runnable?>(manager, "recoverTimeout"))
            assertNull(manager.stoppedChapter())
            idle(300_001)
            assertNull(manager.state.value.chapter)
        }
    }

    @Test fun pausedChapterTransportMovesTheListeningCursorWithoutStartingAudio() {
        withManager { app, manager ->
            manager.play(chapter, 1, 1f, 1f)
            val id = startedSession(app)
            manager.pause()
            manager.setTimer(15)
            val second = chapter.copy(chapterKey = "two")
            val third = chapter.copy(chapterKey = "three")
            for (next in listOf(second, third)) {
                val previous = requireNotNull(manager.state.value.chapter)
                manager.awaitReaderChapter(chapter.bookKey)
                assertTrue(manager.awaitingChapter(previous))
                manager.continueWith(next, 1f, 1f)
                assertEquals(next, manager.state.value.chapter)
                assertEquals(0, manager.state.value.paragraph)
                assertEquals(15, manager.state.value.timer)
                assertEquals(ListeningPauseReason.User, manager.state.value.pauseReason)
                assertFalse(manager.state.value.playing)
                assertFalse(manager.state.value.preparing)
                assertTrue(manager.hasServiceSession(id))
            }
            assertNull(shadowOf(app).nextStartedService)
        }
    }

    @Test fun undoDoesNotRestoreAnExpiredMinutesTimer() {
        withManager { _, manager ->
            manager.play(chapter, 0, 1f, 1f)
            val state = ReflectionHelpers.getField<MutableStateFlow<ListeningState>>(manager, "_state")
            state.value = state.value.copy(sleep = SleepTimerState(SleepMode.Minutes, 900_000L, 0L))
            manager.stop()
            manager.undoStop()
            assertEquals(SleepMode.Off, manager.state.value.sleep.mode)
            assertEquals(0, manager.state.value.timer)
        }
    }

    @Test fun zeroDurationVolumeRampEmitsOnlyFiniteValuesAndFinishes() {
        val gains = mutableListOf<Float>()
        var finished = false
        VolumeRamp(Handler(Looper.getMainLooper()), SystemClock::elapsedRealtime).run(
            0, rising = true, apply = { gains += it }, done = { finished = true },
        )
        idle(16)
        assertTrue(gains.all(Float::isFinite))
        assertEquals(0f, gains.first(), 0f)
        assertEquals(1f, gains.last(), 0f)
        assertTrue(finished)
    }

    private fun withManager(test: (Application, TtsManager) -> Unit) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val manager = TtsManager(app)
        try { test(app, manager) } finally {
            if (!ReflectionHelpers.getField<Boolean>(manager, "released")) manager.release()
        }
    }

    private fun cacheClip(
        app: Application, manager: TtsManager, chapter: ListeningChapter, paragraph: Int,
    ): Pair<SpeechQueue, SegmentKey> {
        val plan = ReflectionHelpers.callInstanceMethod<Any>(manager, "plan",
            ClassParameter.from(ListeningChapter::class.java, chapter),
            ClassParameter.from(Int::class.javaPrimitiveType, paragraph),
            ClassParameter.from(Int::class.javaPrimitiveType, 0),
            ClassParameter.from(Boolean::class.javaPrimitiveType, true))
        val key = ReflectionHelpers.getField<SegmentKey>(plan, "key")
        val file = File.createTempFile("test-speech", ".wav", app.cacheDir)
        ShadowMediaPlayer.addMediaInfo(DataSource.toDataSource(file.path), ShadowMediaPlayer.MediaInfo(10_000, 0))
        val timeline = ClauseTimeline.fromHeuristic(key.text, spokenClauses(key.text, 0, key.text.length), 10_000, key.source)
        val queue = ReflectionHelpers.getField<SpeechQueue>(manager, "queue")
        queue.put(key, CachedAudio(file, 0, timeline, 10_000, key.source), queue.generation, emptySet())
        return queue to key
    }

    private fun player(manager: TtsManager): MediaPlayer? =
        ReflectionHelpers.getField<Any?>(manager, "current")?.let { ReflectionHelpers.getField(it, "player") }

    private fun startedSession(app: Application): Long =
        requireNotNull(shadowOf(app).nextStartedService).getLongExtra("session", -1L)

    private fun focusChange(manager: TtsManager, change: Int) {
        ReflectionHelpers.getField<AudioManager.OnAudioFocusChangeListener>(manager, "focusListener")
            .onAudioFocusChange(change)
        idle(0)
    }

    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

}
