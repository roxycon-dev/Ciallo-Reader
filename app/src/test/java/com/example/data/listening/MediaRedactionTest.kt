package com.example.data.listening

import org.junit.Assert.*
import org.junit.Test

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.media.AudioManager
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.example.data.ListeningChapter
import com.example.data.TtsManager
import com.example.data.TtsPlaybackService
import com.example.data.TtsPlaybackActionReceiver
import com.example.data.spokenParagraphs
import java.time.Duration
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

class MediaRedactionTest {
    @Test fun privacyReturnsOnlyTheGenericTitle() {
        val chapter = ListeningChapter("book", "ch", "Book", "Chapter", emptyList(), cover = "art", author = "Author")
        assertEquals(ListeningMedia("Chapter", "Book", "Author", "art"), listeningMedia(chapter, redact = false))
        assertEquals(ListeningMedia("听书", null, null, null), listeningMedia(chapter, redact = true))
        assertEquals(ListeningMedia("听书", null, null, null), listeningMedia(null, redact = false))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class TtsPlaybackServiceTest {
    @Test fun stopAndDeleteUseTheSameBroadcastAndDoNotStartAForegroundService() = withService { app, manager, service, _ ->
        val notification = requireNotNull(shadowOf(service).lastForegroundNotification)
        val dismiss = shadowOf(notification.deleteIntent)
        assertTrue(dismiss.isBroadcast)
        assertEquals(TtsPlaybackActionReceiver::class.java.name, dismiss.savedIntent.component?.className)
        assertEquals(notification.deleteIntent, notification.actions[3].actionIntent)
        for (index in 0..2) {
            val transport = shadowOf(notification.actions[index].actionIntent)
            assertTrue(transport.isForegroundService)
            assertTrue(transport.savedIntent.getBooleanExtra("fg", false))
            assertEquals("ciallo-tts://playback", transport.savedIntent.data.toString().substringBeforeLast('/'))
        }

        notification.deleteIntent.send()
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(manager.state.value.chapter)
        assertNull(shadowOf(app).nextStartedService)
        val notifications = app.getSystemService(NotificationManager::class.java)
        assertFalse(notifications.activeNotifications.any { it.id == TtsPlaybackService.NOTIFICATION_ID })
    }

    @Test fun transientFocusRetainsForegroundAndMediaSessionUntilRecoveryWindowExpires() =
        withService { app, manager, service, start ->
            val listener = ReflectionHelpers.getField<AudioManager.OnAudioFocusChangeListener>(manager, "focusListener")
            val media = ReflectionHelpers.getField<MediaSession>(service, "mediaSession")
            val main = shadowOf(Looper.getMainLooper())
            listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
            main.idle()
            assertTrue(manager.retainsForeground)
            assertFalse(shadowOf(service).isForegroundStopped)
            assertTrue(media.isActive)
            assertTrue(manager.hasServiceSession(start.getLongExtra("session", -1L)))
            listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
            main.idle()
            assertTrue(manager.state.value.playing)
            assertTrue(media.isActive)
            assertNull(shadowOf(app).nextStartedService)

            listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
            main.idleFor(Duration.ofMillis(600_001))
            assertEquals(ListeningPauseReason.FocusLost, manager.state.value.pauseReason)
            assertTrue(shadowOf(service).isForegroundStopped)
        }

    @Test fun publishesRedactedMetadataAndExtendCustomActionOnlyForRunningMinutes() =
        withService(redact = true) { _, manager, service, start ->
            val media = ReflectionHelpers.getField<MediaSession>(service, "mediaSession")
            val original = requireNotNull(shadowOf(service).lastForegroundNotification)
            assertEquals(Notification.VISIBILITY_SECRET, original.visibility)
            assertNotEquals("Private chapter", original.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
            assertNull(original.extras.getCharSequence(Notification.EXTRA_TEXT))
            // Robolectric's controller shadow does not forward binder state from MediaSession.
            fun playback() = ReflectionHelpers.getField<PlaybackState>(media, "mPlaybackState")
            assertTrue(playback().customActions.isEmpty())

            val timer = ReflectionHelpers.getField<SleepTimerMachine>(manager, "sleepTimer")
            timer.start(15)
            timer.onPlay()
            ReflectionHelpers.callInstanceMethod<Unit>(manager, "publishTimer", ReflectionHelpers.ClassParameter.from(Int::class.java, 15))
            shadowOf(Looper.getMainLooper()).idle()
            val extend = playback().customActions.single()
            assertEquals("extend", extend.action)
            assertEquals(com.example.R.drawable.ic_listen_timer_plus, extend.icon)
            val handler = ReflectionHelpers.getField<Any>(media, "mCallback")
            val callback = ReflectionHelpers.getField<MediaSession.Callback>(handler, "mCallback")
            callback.onCustomAction(extend.action, null)
            assertEquals(20, manager.state.value.timer)
            val stale = Intent(start).setAction("extend").putExtra("session", -9L)
            service.onStartCommand(stale, 0, 2)
            val promoted = shadowOf(service).lastForegroundNotification
            assertEquals(Notification.VISIBILITY_SECRET, promoted.visibility)
            assertEquals(original.extras.getCharSequence(Notification.EXTRA_TITLE), promoted.extras.getCharSequence(Notification.EXTRA_TITLE))
        }

    private fun withService(
        redact: Boolean = false,
        test: (Application, TtsManager, TtsPlaybackService, Intent) -> Unit,
    ) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val manager = TtsManager(app)
        manager.persistHistory = { false }
        manager.redactMedia = { redact }
        // Start through the real service but leave synthesis outside the fixture.
        val chapter = ListeningChapter("private-book", "one", "Private book", "Private chapter",
            spokenParagraphs("Private text."), author = "Private author")
        manager.play(chapter, 0, 1f, 1f)
        manager.holdSentenceNavigation(true)
        val start = requireNotNull(shadowOf(app).nextStartedService)
        val controller = Robolectric.buildService(TtsPlaybackService::class.java).create()
        val service = controller.get()
        try {
            service.onStartCommand(start, 0, 1)
            shadowOf(Looper.getMainLooper()).idle()
            test(app, manager, service, start)
        } finally {
            manager.release()
            controller.destroy()
        }
    }
}
