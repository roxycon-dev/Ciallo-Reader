package com.example.ui.reader.listening

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.example.i18n.tr
import com.example.ui.components.LocalRenderQuality
import com.example.ui.feedback.LocalReduceMotion
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

@Composable
internal fun rememberListeningBuffering(buffering: String?): String? {
    var mature by remember { mutableStateOf(false) }
    val active = buffering != null
    LaunchedEffect(active) {
        if (active) delay(350)
        mature = active
    }
    return buffering.takeIf { active && mature }
}

@Composable
internal fun listeningStatus(message: String): String =
    if (message.startsWith("网络不稳，正在重试 ("))
        tr("网络不稳，正在重试 (%s/3)").format(message.substringAfter('(').substringBefore('/'))
    else tr(message)

@Composable
internal fun ListeningVinyl(
    title: String, cover: String?, chrome: ListeningChrome, playing: Boolean,
    buffering: Boolean, progress: Float, error: Boolean, diameter: Dp,
    outerInk: Color = chrome.content,
    outerSurface: Color = chrome.surface,
) {
    val motion = !LocalReduceMotion.current && LocalRenderQuality.current.enhancedMotion
    val speed = remember { Animatable(0f) }
    val angle = remember { mutableFloatStateOf(0f) }
    val entrance = remember { Animatable(if (motion) -90f else 0f) }
    LaunchedEffect(motion) {
        if (motion) entrance.animateTo(0f, spring(.82f, 520f)) else entrance.snapTo(0f)
    }
    val arc = remember { mutableFloatStateOf(0f) }
    val ring = animateFloatAsState(progress.coerceIn(0f, 1f), if (motion) tween(220) else snap(), label = "listening progress")
    val arm = animateFloatAsState(if (playing) 0f else -24f, if (motion) spring(.7f, 300f) else snap(), label = "tonearm")
    LaunchedEffect(playing, buffering, motion) {
        val target = if (buffering) 10f else if (playing) 30f else 0f
        if (motion) speed.animateTo(target, tween(if (target > speed.value) 650 else 1100,
            easing = if (target > speed.value) EaseOutCubic else EaseOutQuad))
        else speed.snapTo(0f)
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, motion, buffering) {
        if (!motion) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                if (!buffering) snapshotFlow { speed.value }.first { it > 0 }
                var last = withFrameNanos { it }
                do {
                    withFrameNanos { now ->
                        val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, .05f)
                        angle.floatValue = (angle.floatValue + speed.value * dt) % 360
                        if (buffering) arc.floatValue = (arc.floatValue + (360f / 1.1f) * dt) % 360
                        last = now
                    }
                } while (buffering || speed.value > 0)
            }
        }
    }
    val context = LocalContext.current
    val diameterPx = with(LocalDensity.current) { diameter.toPx() }
    val artwork = remember(cover, diameterPx, context) {
        cover?.takeIf(String::isNotBlank)?.let {
            val data = if (it.startsWith("/") || it.getOrNull(1) == ':') File(it) else it
            ImageRequest.Builder(context).data(data)
                .size(kotlin.math.ceil(diameterPx * .70f).toInt().coerceAtLeast(1))
                .crossfade(false)
                .apply {
                    if (it.startsWith("http://", true) || it.startsWith("https://", true)) {
                        networkCachePolicy(CachePolicy.DISABLED)
                    }
                }.build()
        }
    }
    Box(Modifier.size(diameter), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxSize(.88f).graphicsLayer { rotationZ = if (motion) angle.floatValue + entrance.value else 0f }
            .clip(CircleShape).background(Color(0xFF1B1A19)), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                for (fraction in VinylGrooves) {
                    drawCircle(chrome.content.copy(alpha = .10f), size.minDimension * fraction, style = Stroke(.5.dp.toPx()))
                }
            }
            Box(Modifier.fillMaxSize(.70f).clip(CircleShape).background(chrome.accent.copy(alpha = .35f)),
                contentAlignment = Alignment.Center) {
                Text(title.take(1), color = chrome.content, fontSize = (diameter.value * .29f).sp)
                if (artwork != null) AsyncImage(artwork, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
        }
        Box(Modifier.fillMaxSize(.88f).clip(CircleShape)) {
            Canvas(Modifier.fillMaxSize()) {
                val specular = Color.White.copy(alpha = .16f)
                drawRect(Brush.sweepGradient(
                    0f to Color.Transparent, .12f to Color.Transparent, .20f to specular,
                    .28f to Color.Transparent, .62f to Color.Transparent, .70f to specular,
                    .78f to Color.Transparent, 1f to Color.Transparent,
                ))
                drawCircle(Color(0xFF252422), 3.dp.toPx())
                drawCircle(chrome.content.copy(alpha = .64f), 2.6.dp.toPx(), style = Stroke(.75.dp.toPx()))
                drawCircle(Color(0xFF0D0C0C), 1.dp.toPx())
            }
        }
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 2.dp.toPx()
            val inset = stroke / 2
            val bounds = Size(size.width - stroke, size.height - stroke)
            val origin = Offset(inset, inset)
            drawCircle(outerInk.copy(alpha = .20f), size.minDimension / 2 - inset, style = Stroke(stroke))
            val sweep = if (buffering) if (motion) 90f else 360f else ring.value * 360f
            val dash = if (buffering && !motion) {
                PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
            } else null
            if (sweep > 0) drawArc(chrome.accent, -90f + if (buffering && motion) arc.floatValue else 0f,
                sweep, false, origin, bounds, style = Stroke(stroke, cap = StrokeCap.Round, pathEffect = dash))
        }
        Canvas(Modifier.fillMaxSize().graphicsLayer {
            transformOrigin = TransformOrigin(.86f, .20f)
            rotationZ = arm.value
        }) {
            val pivot = Offset(size.width * .86f, size.height * .20f)
            drawLine(outerInk.copy(alpha = .78f), pivot,
                Offset(size.width * .71f, size.height * .41f), 1.5.dp.toPx(), StrokeCap.Round)
            drawCircle(outerInk, 2.dp.toPx(), pivot)
            drawCircle(Color(0xFF1B1A19), .9.dp.toPx(), pivot)
        }
        if (error) Box(Modifier.align(Alignment.BottomEnd).size(12.dp)
            .background(Color(0xFFE0A040), CircleShape).border(1.dp, outerSurface, CircleShape),
            contentAlignment = Alignment.Center) {
            Text("!", color = Color(0xFF251A0C), fontWeight = FontWeight.Bold, fontSize = 9.sp, lineHeight = 9.sp,
                style = MaterialTheme.typography.labelSmall.copy(platformStyle = PlatformTextStyle(includeFontPadding = false)))
        }
    }
}

private val VinylGrooves = listOf(.385f, .43f, .475f)
