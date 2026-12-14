package com.example.ui

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import com.example.ui.components.CardTweaks
import com.example.ui.components.DENT_AMBIENT
import com.example.ui.components.DENT_LIGHT_AGLS
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.RenderQuality
import com.example.ui.components.buildIndentUnitPath
import com.example.ui.components.createCardDentEffect
import com.example.ui.components.scaledCardCorners
import com.example.ui.wenku.PaperCrystal
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** One owner per actual thumb. A late cancellation must not stop a newer gesture. */
internal enum class CardControl { Tilt, Perspective, Strength, Radius }

internal class CardPreviewContact {
    var active by mutableStateOf<CardControl?>(null)
        private set

    fun drag(control: CardControl, down: Boolean) {
        if (down) active = control else if (active == control) active = null
    }
}

internal data class CardPose(val x: Float = 0f, val y: Float = 0f, val depth: Float = 0f) {
    fun blend(to: CardPose, t: Float) = CardPose(
        x + (to.x - x) * t, y + (to.y - y) * t, depth + (to.depth - depth) * t
    )
}

/** Signed 2:3 Lissajous drive and a separate fixed-radius pressure cycle. */
internal fun cardPose(control: CardControl, millis: Long): CardPose {
    val t = (millis % 6000L) * (2.0 * PI / 6000.0)
    return when (control) {
        CardControl.Tilt, CardControl.Perspective ->
            CardPose(.84f * sin(t * 2 + PI / 4).toFloat(), .90f * cos(t * 3).toFloat())
        CardControl.Strength, CardControl.Radius ->
            CardPose(depth = .61f + .36f * sin(t * 4).toFloat())
    }
}

internal fun previewCamera(width: Float, height: Float, distance: Float): Float {
    val shortSide = minOf(width, height).coerceAtLeast(1f)
    val fraction = ((distance - 3f) / 9f).coerceIn(0f, 1f)
    // The near corner of a very wide card must not cross the eye plane at 15°.
    // Move the near plane, not the thumb: the final part of the track stays live.
    val near = maxOf(shortSide * .42f, (width + height) * .18f)
    return near + shortSide * 3.8f * fraction
}

@Composable
internal fun Modifier.cardOpticsPreview(tweaks: CardTweaks, contact: CardPreviewContact, enabled: Boolean): Modifier {
    if (!enabled) return this
    val active = contact.active
    val neutral = remember { CardPose() }
    var pose by remember { mutableStateOf(neutral) }
    LaunchedEffect(active) {
        val from = pose
        if (active == null) {
            if (from != neutral) {
                animate(0f, 1f, animationSpec = spring(dampingRatio = .72f, stiffness = 240f)) { t, _ ->
                    pose = from.blend(neutral, t)
                }
                pose = neutral
            }
        } else {
            val start = withFrameNanos { it }
            while (true) {
                val ms = withFrameNanos { (it - start) / 1_000_000L }
                val k = (ms / 180f).coerceIn(0f, 1f)
                pose = from.blend(cardPose(active, ms), k * k * (3f - 2f * k))
            }
        }
    }

    val max = LocalRenderQuality.current == RenderQuality.MAX
    val shader = remember(max) {
        if (max) createCardDentEffect(
            DENT_LIGHT_AGLS, PaperCrystal.LightX, PaperCrystal.LightY, DENT_AMBIENT
        ) else null
    }
    val outline = remember { buildIndentUnitPath(0xCA11L) }
    val silhouette = remember(tweaks.cornerRadiusDp) {
        PaperCrystal.Panel.scaledCardCorners(tweaks.cornerRadiusDp)
    }
    // Read the frame only from layer/draw. The actual glass surface and preview
    // typography keep their identity while a thumb is held or springs home.
    return graphicsLayer {
        val frame = pose
        rotationX = frame.x * tweaks.tiltMaxDeg
        rotationY = frame.y * tweaks.tiltMaxDeg
        cameraDistance = previewCamera(size.width, size.height, tweaks.cameraDistMult)
        shape = silhouette
        clip = true
        val strength = (frame.depth * tweaks.pressStrength).coerceIn(0f, 1f)
        renderEffect = if (shader?.available == true && strength > .004f && size.minDimension > 0f)
            shader.effect(
                size.width / 2f, size.height / 2f, size.minDimension * .52f * tweaks.pressRadius,
                strength, rotationX * (PI / 180).toFloat(), rotationY * (PI / 180).toFloat()
            ) else null
    }.drawWithCache {
        val contactInk = Brush.radialGradient(
            0f to PaperCrystal.WarmShadow, .42f to PaperCrystal.WarmShadow.copy(alpha = .36f),
            .72f to PaperCrystal.WarmShadow.copy(alpha = .12f), 1f to Color.Transparent,
            center = Offset(-PaperCrystal.LightX, -PaperCrystal.LightY) * .10f, radius = 1.06f
        )
        val radius = size.minDimension * .52f * tweaks.pressRadius
        onDrawWithContent {
            drawContent()
            val frame = pose
            val strength = (frame.depth * tweaks.pressStrength).coerceIn(0f, 2f)
            if (strength > .004f && radius > 0f) {
                val origin = center
                withTransform({
                    translate(origin.x, origin.y)
                    scale(radius, radius, pivot = Offset.Zero)
                }) {
                    drawPath(outline, contactInk, alpha = .21f * strength)
                }
            }
            val gain = (frame.y * PaperCrystal.LightX - frame.x * PaperCrystal.LightY) * tweaks.tiltMaxDeg / 15f
            if (abs(gain) > .01f) drawRect(
                if (gain > 0f) PaperCrystal.WarmWhite else PaperCrystal.WarmShadow,
                alpha = abs(gain) * .08f
            )
        }
    }
}
