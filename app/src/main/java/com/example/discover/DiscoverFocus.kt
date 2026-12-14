package com.example.discover

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.example.ui.components.LocalRenderQuality
import com.example.ui.glasskit.setSquircle
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuMotion
import com.example.ui.wenku.rememberWenkuAccessibility
import kotlin.math.cos
import kotlin.math.sin

@Composable
internal fun discoverEffectsEnabled(): Boolean {
    val access = rememberWenkuAccessibility()
    return access.decorativeMotion && !access.highContrast && LocalRenderQuality.current.decorativeEffects
}

/** The transparent WenkuMenuHost barrier still owns all dismissal gestures. */
@Composable
internal fun Modifier.discoverSpotlight(active: Boolean, windowBounds: Rect, origin: Offset): Modifier {
    val motion = discoverEffectsEnabled()
    val shade = animateFloatAsState(if (active) 1f else 0f,
        if (motion) tween(145) else snap(), label = "discoverSpotlight")
    if (windowBounds.isEmpty || !windowBounds.isFinite) return this
    return drawWithCache {
        val cutout = windowBounds.translate(-origin).inflate(4.dp.toPx() + maxOf(windowBounds.width, windowBounds.height) * .01f)
        val mask = Path().apply {
            setSquircle(cutout.size, 18.dp.toPx())
            translate(cutout.topLeft)
        }
        onDrawWithContent {
            drawContent()
            val alpha = shade.value * .22f
            if (alpha > 0f) clipPath(mask, ClipOp.Difference) {
                drawRect(PaperCrystal.Cinema, alpha = alpha)
            }
        }
    }
}

internal fun discoverMenuCorner(bounds: Rect, edge: Float, rtl: Boolean): Rect {
    val side = minOf(edge, bounds.width, bounds.height).coerceAtLeast(0f)
    val left = if (rtl) bounds.left else bounds.right - side
    return Rect(left, bounds.bottom - side, left + side, bounds.bottom)
}

@Composable
internal fun Modifier.discoverFocus(active: Boolean, surface: Shape, tone: Color): Modifier {
    val motion = discoverEffectsEnabled()
    val lift = animateFloatAsState(if (motion && active) 1f else 0f,
        if (motion) WenkuMotion.spring() else snap(), label = "discoverLift")
    return graphicsLayer {
        val f = lift.value.coerceIn(0f, 1f)
        scaleX = 1f + f * .02f
        scaleY = scaleX
        translationY = -2.dp.toPx() * f
        shape = surface
        shadowElevation = 16.dp.toPx() * f
        ambientShadowColor = tone.copy(alpha = .44f)
        spotShadowColor = tone.copy(alpha = .65f)
    }
}

/** One deterministic six-point imprint for each tap, including repeated taps on a pending favourite. */
@Composable
internal fun Modifier.discoverStarburst(pulse: Int, tint: Color): Modifier {
    val progress = remember { Animatable(1f) }
    val enabled = discoverEffectsEnabled()
    LaunchedEffect(pulse) {
        if (pulse == 0 || !enabled) return@LaunchedEffect
        progress.snapTo(0f)
        progress.animateTo(1f, tween(430, easing = LinearEasing))
    }
    if (!enabled) return this
    return drawWithCache {
        val vectors = List(6) { i ->
            val angle = (i.toDouble() / 3.0 - .5) * Math.PI
            Offset(cos(angle).toFloat(), sin(angle).toFloat())
        }
        val die = Path()
        val line = Stroke(1.dp.toPx())
        val rayWidth = 1.5.dp.toPx()
        val extent = size.minDimension * .495f
        onDrawWithContent {
            drawContent()
            val p = progress.value
            if (p >= 1f) return@onDrawWithContent
            val t = 1f - (1f - p) * (1f - p)
            val ink = (1f - p) * (.5f + .5f * (4f * p).coerceAtMost(1f))
            val radius = extent * (.36f + .49f * t)
            val start = extent * (.53f + .45f * t)
            val end = extent * (.54f + .46f * (t * 2f).coerceAtMost(1f))
            die.rewind()
            vectors.forEachIndexed { index, unit ->
                val v = center + unit * radius
                if (index == 0) die.moveTo(v.x, v.y) else die.lineTo(v.x, v.y)
                drawLine(tint, center + unit * start, center + unit * end, rayWidth, StrokeCap.Round, alpha = ink)
            }
            die.close()
            drawPath(die, tint, alpha = ink * .15f)
            drawPath(die, tint, alpha = ink * .82f, style = line)
        }
    }
}
