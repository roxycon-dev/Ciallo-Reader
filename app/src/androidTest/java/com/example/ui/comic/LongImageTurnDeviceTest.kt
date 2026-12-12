package com.example.ui.comic

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import android.view.MotionEvent
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil.ImageLoader
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** One actual 1:8 strip with four solid bands. These tests verify displayed pixels, not just the counter. */
@RunWith(AndroidJUnit4::class)
class LongImageTurnDeviceTest {
    @Volatile private var viewport = Rect.Zero
    private lateinit var activity: ComicReaderTestActivity
    private lateinit var scenario: ActivityScenario<ComicReaderTestActivity>
    private val bands = listOf(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW)
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    private fun strip(): ByteArray {
        val image = Bitmap.createBitmap(420, 3360, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        val paint = Paint()
        bands.forEachIndexed { i, color ->
            paint.color = color
            canvas.drawRect(0f, i * 840f, 420f, (i + 1) * 840f, paint)
        }
        return try {
            ByteArrayOutputStream().also { image.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        } finally { image.recycle() }
    }

    private fun assertBand(index: Int) {
        val color = bands[index]
        var actual = 0
        val end = SystemClock.elapsedRealtime() + 15_000
        do {
            SystemClock.sleep(100)
            val screenshot = instrumentation.uiAutomation.takeScreenshot() ?: continue
            actual = screenshot.getPixel(screenshot.width / 2, screenshot.height / 2)
            screenshot.recycle()
            if (abs(Color.red(actual) - Color.red(color)) < 30 &&
                abs(Color.green(actual) - Color.green(color)) < 30 &&
                abs(Color.blue(actual) - Color.blue(color)) < 30) return
        } while (SystemClock.elapsedRealtime() < end)
        fail("Expected band $index, centre pixel 0x${actual.toUInt().toString(16)}")
    }

    private fun pointer(down: Long, action: Int, point: Offset) {
        instrumentation.runOnMainSync {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, point.x, point.y, 0)
            try { activity.dispatchTouchEvent(event) } finally { event.recycle() }
        }
    }

    private fun hideControls(band: Int = 0) {
        val down = SystemClock.uptimeMillis()
        pointer(down, MotionEvent.ACTION_DOWN, viewport.center)
        SystemClock.sleep(40)
        pointer(down, MotionEvent.ACTION_UP, viewport.center)
        // A vertical single tap waits for double-tap arbitration before the exit animation starts.
        // Wait for the actual drag origin to clear instead of swiping into a disappearing button.
        awaitState {
            val shot = instrumentation.uiAutomation.takeScreenshot() ?: return@awaitState false
            val pixel = try {
                shot.getPixel(viewport.center.x.toInt(), (viewport.top + viewport.height * .79f).toInt())
            } finally { shot.recycle() }
            val color = bands[band]
            abs(Color.red(pixel) - Color.red(color)) < 10 && abs(Color.green(pixel) - Color.green(color)) < 10 &&
                abs(Color.blue(pixel) - Color.blue(color)) < 10
        }
        SystemClock.sleep(180)
    }

    private fun awaitMixedFrame(direction: ComicDirection) {
        val end = SystemClock.uptimeMillis() + 2_000
        do {
            SystemClock.sleep(70)
            val shot = instrumentation.uiAutomation.takeScreenshot() ?: continue
            val colors = try {
                (1..19).map { i ->
                    val p = if (direction == ComicDirection.TTB)
                        Offset(viewport.center.x, viewport.top + viewport.height * i / 20)
                    else Offset(viewport.left + viewport.width * i / 20, viewport.center.y)
                    shot.getPixel(p.x.toInt(), p.y.toInt())
                }
            } finally { shot.recycle() }
            if (colors.any { Color.green(it) > 55 } && colors.any { Color.red(it) > 55 }) return
        } while (SystemClock.uptimeMillis() < end)
        fail("Both bands must be on screen during a partial drag")
    }

    // Use the Activity's real frame clock and Android input path, including the native GL surface.
    private fun swipe(direction: ComicDirection, forward: Boolean, checkMovement: Boolean = false) {
        val dir = if ((direction == ComicDirection.RTL) == forward) 1f else -1f
        val delta = if (direction == ComicDirection.TTB) Offset(0f, viewport.height * .58f * dir)
            else Offset(viewport.width * .62f * dir, 0f)
        val start = viewport.center - delta * .50f
        val down = SystemClock.uptimeMillis()
        pointer(down, MotionEvent.ACTION_DOWN, start)
        var point = start
        try {
            for (i in 1..16) {
                SystemClock.sleep(18)
                point = start + delta * (i / 16f)
                pointer(down, MotionEvent.ACTION_MOVE, point)
                if (checkMovement && i == 8) awaitMixedFrame(direction)
            }
        } finally {
            pointer(down, MotionEvent.ACTION_UP, point)
        }
        SystemClock.sleep(560)
    }

    private fun awaitState(predicate: () -> Boolean) {
        val until = SystemClock.uptimeMillis() + 5_000
        while (!predicate() && SystemClock.uptimeMillis() < until) SystemClock.sleep(50)
        assertTrue("Reading position did not settle", predicate())
    }

    private fun exercise(direction: ComicDirection, anim: ComicPageAnim, mode: ComicMode = ComicMode.SINGLE,
        remote: Boolean = false) {
        val key = "band-${System.nanoTime()}"
        val context = instrumentation.targetContext
        val store = ComicSettingsStore(context)
        store.saveBookConfig(key, ComicReaderConfig(mode = mode, direction = direction, fit = ComicFit.FIT_WIDTH,
            pageAnim = anim, gestureEdgeSwipe = false, hideSystemBars = false, pageSpacingDp = 0f))
        val data = strip()
        val path = File(context.cacheDir, "$key.png").apply { writeBytes(data) }
        val requests = AtomicInteger()
        val loader = if (!remote) null else ImageLoader.Builder(context)
            .okHttpClient(OkHttpClient.Builder().addInterceptor { chain ->
                requests.incrementAndGet()
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body(data.toResponseBody("image/png".toMediaType())).build()
            }.build()).build()
        val ref = if (remote) ComicPageRef.Remote(key, "https://strip.invalid/$key.png")
            else ComicPageRef.Local(key, path.absolutePath)
        val next = AtomicInteger()
        val finished = AtomicBoolean(false)
        fun openReader() {
            scenario = ActivityScenario.launch(ComicReaderTestActivity::class.java)
            scenario.onActivity { host ->
                activity = host
                host.setContent {
                    MaterialTheme {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Box(Modifier.fillMaxWidth(.80f).aspectRatio(.50f).onGloballyPositioned { viewport = it.boundsInWindow() }) {
                                ComicReaderCore(listOf(ref), "长图测试", "彩色分屏", key, 0,
                                    onNextChapter = { next.incrementAndGet() },
                                    onPageChanged = { _, done -> finished.set(done) },
                                    remoteImageLoader = loader, onExit = {})
                            }
                        }
                    }
                }
            }
        }
        try {
            openReader()
            assertBand(0)
            SystemClock.sleep(400)
            hideControls()
            assertFalse("First screen is not the end", finished.get())
            swipe(direction, true, mode == ComicMode.SINGLE && anim in listOf(ComicPageAnim.SLIDE, ComicPageAnim.FADE))
            assertBand(1)
            assertEquals(0, next.get())
            if (mode != ComicMode.WEBTOON) {
                awaitState { (store.loadChapterResume(key, key)?.sliceProgress ?: 0f) > .2f }
            }
            if (mode == ComicMode.WEBTOON || mode == ComicMode.SINGLE && direction == ComicDirection.LTR) {
                scenario.close()
                openReader()
                assertBand(1)
                SystemClock.sleep(400)
                hideControls(1)
                assertFalse("Reopening a partial strip must not finish it", finished.get())
            }
            swipe(direction, false)
            assertBand(0)
            swipe(direction, true)
            assertBand(1)
            swipe(direction, true)
            assertBand(2)
            swipe(direction, true)
            assertBand(3)
            assertEquals("One long image must be exhausted before crossing chapters", 0, next.get())
            if (mode == ComicMode.WEBTOON) {
                assertFalse("The final strip still extends below the viewport", finished.get())
                swipe(direction, true)
                assertBand(3)
                assertEquals(0, next.get())
            }
            awaitState { finished.get() }
            if (remote) assertEquals("All screens share the original download", 1, requests.get())
        } finally {
            if (::scenario.isInitialized) scenario.close()
            store.clearBookConfig(key)
            loader?.shutdown()
            path.delete()
        }
    }

    @Test fun horizontalSlide() = exercise(ComicDirection.LTR, ComicPageAnim.SLIDE)
    @Test fun remoteRtlFade() = exercise(ComicDirection.RTL, ComicPageAnim.FADE, remote = true)
    @Test fun verticalSlide() = exercise(ComicDirection.TTB, ComicPageAnim.SLIDE)
    @Test fun rtlCurl() = exercise(ComicDirection.RTL, ComicPageAnim.CURL)
    @Test fun magnetic() = exercise(ComicDirection.LTR, ComicPageAnim.SLIDE, ComicMode.MAGNETIC)
    @Test fun webtoonSnapInsideAnImage() = exercise(ComicDirection.TTB, ComicPageAnim.SLIDE, ComicMode.WEBTOON)
}
