package com.example.ui.wenku

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.ui.LocalAppBackgroundActive
import com.example.ui.components.*
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import com.kashif_e.backdrop.backdrops.layerBackdrop
import com.kashif_e.backdrop.backdrops.rememberLayerBackdrop
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A uniform wallpaper, or a screenshot taken only after cancellation, cannot catch this drift. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35], qualifiers = "w360dp-h780dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WallpaperPageBackTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var back: OnBackPressedDispatcher
    private lateinit var nav: NavHostController
    private lateinit var pageIdentity: Any
    private var inverted by mutableStateOf(false)
    private var glass by mutableStateOf(true)

    private fun stripes(reverse: Boolean): BitmapPainter {
        val bitmap = Bitmap.createBitmap(360, 780, Bitmap.Config.ARGB_8888)
        val row = IntArray(bitmap.width) {
            if (((it / 76) % 2 == 0) xor reverse) android.graphics.Color.RED else android.graphics.Color.BLUE
        }
        for (y in 0 until bitmap.height) bitmap.setPixels(row, 0, bitmap.width, 0, y, bitmap.width, 1)
        return BitmapPainter(bitmap.asImageBitmap())
    }

    private fun mount() {
        compose.setContent {
            MyApplicationTheme {
                back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
                nav = rememberNavController()
                val painter = remember(inverted) { stripes(inverted) }
                // Same retained wallpaper and blur chain as MainActivity. No file or external image.
                val background = rememberLayerBackdrop()
                val radius = with(LocalDensity.current) { 22.dp.toPx() }
                val effect = remember(radius) { checkNotNull(WenkuGlassFilters.blur(radius)).asComposeRenderEffect() }
                val filtered = rememberLayerBackdrop { drawLayer(background.graphicsLayer) }
                SideEffect { filtered.graphicsLayer.renderEffect = effect }
                val shared = remember { WallpaperGlass(background, filtered, radius) }
                Box(Modifier.fillMaxSize().testTag("scene")) {
                    val capture = if (glass) Modifier.layerBackdrop(filtered).layerBackdrop(background) else Modifier
                    Box(Modifier.fillMaxSize().then(capture).background(Color.White)) {
                        Image(painter, null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    }
                    CompositionLocalProvider(
                        LocalPaperPageWallpaper provides PaperPageWallpaper(painter, 0f),
                        LocalAppBackgroundActive provides true,
                        LocalRenderQuality provides RenderQuality.HIGH,
                        LocalGlassBackdrop provides background.takeIf { glass },
                        LocalWallpaperGlass provides shared.takeIf { glass },
                    ) {
                        NavHost(
                            navController = nav, startDestination = "home",
                            enterTransition = { paperPageEnter(false) }, exitTransition = { paperPageExit(false) },
                            popEnterTransition = { paperPagePopEnter(false) }, popExitTransition = { paperPagePopExit(false) },
                        ) {
                            composable("home") { Box(Modifier.fillMaxSize().background(Color.Green)) }
                            paperComposable("detail", nav, revealContent = true) {
                                val token = remember { Any() }
                                SideEffect { pageIdentity = token }
                                Box(Modifier.fillMaxSize().testTag("page")) {
                                    WenkuGlassSurface(Modifier.offset(y = 112.dp).fillMaxWidth().height(100.dp),
                                        shape = RectangleShape, tint = Color.Transparent) {}
                                    WenkuGlassSurface(Modifier.offset(y = 248.dp).fillMaxWidth().height(100.dp),
                                        shape = RectangleShape) {}
                                    WenkuGlassSurface(Modifier.offset(y = 384.dp).fillMaxWidth().height(100.dp),
                                        shape = RectangleShape, blur = 8.dp, tint = Color.Transparent) {}
                                }
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { nav.navigate("detail") }
        compose.mainClock.advanceTimeBy(1200)
    }

    // y=52 is the wallpaper, y=162 shared blur, y=298 default tinted surface, y=434 custom blur.
    private val rows = listOf(52, 162, 298, 434)
    private data class Frame(val dx: Int, val scanlines: List<IntArray>)

    private fun frame(): Frame {
        compose.waitForIdle()
        val left = compose.onNodeWithTag("page").fetchSemanticsNode().boundsInRoot.left.roundToInt()
        val output = File.createTempFile("wallpaper-page", ".png")
        try {
            compose.onNodeWithTag("scene").captureRoboImage(
                output.absolutePath, roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record)
            )
            val bitmap = checkNotNull(BitmapFactory.decodeFile(output.absolutePath))
            try {
                return Frame(left, rows.map { y -> IntArray(bitmap.width) { x -> bitmap.getPixel(x, y) } })
            } finally { bitmap.recycle() }
        } finally { output.delete() }
    }

    private fun assertAligned(base: Frame, moved: Frame) {
        assertEquals(0, base.dx)
        for ((index, row) in base.scanlines.withIndex()) {
            val visible = 9 until row.size - moved.dx - 9
            assertTrue("Not enough stripes in view", visible.count() >= 100)
            val drift = visible.count { x ->
                val a = row[x]
                val b = moved.scanlines[index][x + moved.dx]
                abs(android.graphics.Color.red(a) - android.graphics.Color.red(b)) +
                    abs(android.graphics.Color.blue(a) - android.graphics.Color.blue(b)) > 20
            }
            assertEquals("Unaligned at y=" + rows[index] + ", page dx=" + moved.dx, 0, drift)
        }
    }

    @Test fun sharedAndCustomGlassMoveWithThePageAndReturnIntactOnCancel() {
        mount()
        val rest = frame()
        // Compare two stripe centres as well as a blurred boundary; no solid-color fallback can pass.
        for (row in rest.scanlines) assertNotEquals(row[20], row[115])
        assertNotEquals(rest.scanlines[0][70], rest.scanlines[1][70])
        compose.runOnIdle {
            back.dispatchOnBackStarted(BackEventCompat(0f, 50f, 0f, BackEventCompat.EDGE_LEFT))
            back.dispatchOnBackProgressed(BackEventCompat(60f, 50f, .09f, BackEventCompat.EDGE_LEFT))
        }
        compose.mainClock.advanceTimeBy(64)
        val partial = frame()
        assertTrue(partial.dx > 0)
        assertAligned(rest, partial)
        compose.runOnIdle { back.dispatchOnBackCancelled(); Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeBy(980)
        val cancelled = frame()
        assertEquals(0, cancelled.dx)
        assertAligned(rest, cancelled)
        compose.runOnIdle {
            assertEquals("detail", nav.currentDestination?.route)
            nav.dismissPaperPage()
        }
        compose.mainClock.advanceTimeBy(48)
        val popped = frame()
        assertTrue(popped.dx > 0)
        assertAligned(rest, popped)
        compose.mainClock.advanceTimeBy(980)
        compose.runOnIdle { assertEquals("home", nav.currentDestination?.route) }
    }

    private fun update(change: () -> Unit) {
        compose.runOnIdle {
            change()
            Snapshot.sendApplyNotifications()
        }
        compose.mainClock.advanceTimeBy(80)
    }

    @Test fun changingWallpaperAndDisablingOrRestoringGlassDoNotResetThePage() {
        mount()
        val rest = frame()
        val original = pageIdentity
        update { inverted = true }
        val swapped = frame()
        for ((i, row) in swapped.scanlines.withIndex()) {
            assertNotEquals("Did not refresh row y=" + rows[i], rest.scanlines[i][20], row[20])
            assertNotEquals(row[20], row[115])
        }
        update { glass = false }
        val fallback = frame()
        assertNotEquals(fallback.scanlines[0][20], fallback.scanlines[0][115])
        assertEquals(fallback.scanlines[2][20], fallback.scanlines[2][115])
        update { glass = true }
        assertAligned(swapped, frame())
        assertSame(original, pageIdentity)
    }
}
