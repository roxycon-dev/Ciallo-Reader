@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.example.ui.wenku

import android.content.res.Configuration
import android.os.Build
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationSource
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.core.view.WindowInsetsAnimationCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.flow.first

internal val LocalSheetIme = staticCompositionLocalOf<SheetImeMotion?> { null }

internal fun imeLift(ime: Int, navigation: Int) = (ime - navigation.coerceAtLeast(0)).coerceAtLeast(0)

/** A dedicated dialog owns this callback. Never replace the activity's Compose insets listener. */
internal class SheetImeMotion : WindowInsetsAnimationCompat.Callback(DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
    private var animation: WindowInsetsAnimationCompat? = null
    private val ime = WindowInsetsCompat.Type.ime()
    private val navigation = WindowInsetsCompat.Type.navigationBars()

    // Only endpoint changes can constrain a tall/scrollable sheet. Intermediate frames are paint-only.
    var targetPx by mutableIntStateOf(0)
        private set
    var offsetPx by mutableFloatStateOf(0f)
        private set

    private fun lift(insets: WindowInsetsCompat): Int =
        imeLift(insets.getInsets(ime).bottom, insets.getInsets(navigation).bottom)

    fun apply(insets: WindowInsetsCompat) {
        targetPx = lift(insets)
        if (animation == null) offsetPx = targetPx.toFloat()
    }

    override fun onPrepare(animation: WindowInsetsAnimationCompat) {
        if ((animation.typeMask and ime) != 0) this.animation = animation
    }

    override fun onProgress(
        insets: WindowInsetsCompat,
        runningAnimations: MutableList<WindowInsetsAnimationCompat>
    ): WindowInsetsCompat {
        if (animation != null) offsetPx = lift(insets).toFloat()
        return insets
    }

    override fun onEnd(animation: WindowInsetsAnimationCompat) {
        if (this.animation !== animation) return
        this.animation = null
        offsetPx = targetPx.toFloat()
    }
}

/**
 * The editor already occupies 92% of the screen. Translating the entire tall editor would lose
 * its title above the display. Resize the scroll viewport once at the endpoint; keep the title
 * and surface pinned and compensate the bottom actions in the layer until the keyboard catches up.
 */
@Composable
internal fun Modifier.editorImeViewport(): Modifier =
    if (Build.VERSION.SDK_INT < 30) imePadding() else windowInsetsPadding(WindowInsets.imeAnimationTarget)

@Composable
internal fun Modifier.editorImeActions(): Modifier {
    if (Build.VERSION.SDK_INT < 30) return this
    val actual = WindowInsets.ime
    val target = WindowInsets.imeAnimationTarget
    val navigation = WindowInsets.navigationBars
    return graphicsLayer {
        val nav = navigation.getBottom(this)
        translationY = (imeLift(target.getBottom(this), nav) - imeLift(actual.getBottom(this), nav)).toFloat()
    }
}

internal fun imeAnimationProgress(current: Int, start: Int, end: Int, navigation: Int): Float {
    val now = imeLift(current, navigation)
    val travel = maxOf(imeLift(start, navigation), imeLift(end, navigation), now)
    return if (travel == 0) 0f else now.toFloat() / travel
}

/** Follow only the search keyboard, including its closing frames after the field loses focus. */
@Composable
internal fun rememberSearchImeProgress(focused: Boolean): () -> Float {
    val config = LocalConfiguration.current
    val physical = config.keyboard != Configuration.KEYBOARD_NOKEYS &&
        config.hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_NO
    if (Build.VERSION.SDK_INT < 30 || physical) return remember(focused) { { if (focused) 1f else 0f } }
    val actual = WindowInsets.ime
    val start = WindowInsets.imeAnimationSource
    val end = WindowInsets.imeAnimationTarget
    val navigation = WindowInsets.navigationBars
    val density = LocalDensity.current
    var following by remember { mutableStateOf(focused) }
    LaunchedEffect(focused, density, actual, navigation) {
        if (focused) following = true else if (following) {
            snapshotFlow { imeLift(actual.getBottom(density), navigation.getBottom(density)) == 0 }.first { it }
            following = false
        }
    }
    return remember(actual, start, end, navigation, density, focused) {
        {
            if (!focused && !following) 0f else imeAnimationProgress(
                actual.getBottom(density), start.getBottom(density),
                end.getBottom(density), navigation.getBottom(density)
            )
        }
    }
}
