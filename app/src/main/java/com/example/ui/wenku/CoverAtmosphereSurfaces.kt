package com.example.ui.wenku

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.example.ui.components.LocalRenderQuality
import java.lang.ref.WeakReference
import kotlin.math.PI
import kotlin.math.sin

/** Pass an already decoded detail image to its matching audio panel. Never pin a page. */
internal object ListeningCoverLink {
    private var key: String? = null
    private var cover: WeakReference<Bitmap>? = null

    @Synchronized fun publish(bookKey: String, bitmap: Bitmap?) {
        key = bookKey
        cover = bitmap?.let { WeakReference(it) }
    }

    @Synchronized fun get(bookKey: String): Bitmap? =
        if (bookKey == key) cover?.get()?.takeUnless { it.isRecycled } else null
}

@Composable
internal fun CatalogAtmosphere(art: CoverArtwork, reduceMotion: Boolean, scrollPx: () -> Int) {
    val base = MaterialTheme.colorScheme.background
    val bitmap = art.bitmap
    val blur = Build.VERSION.SDK_INT >= 31 && LocalRenderQuality.current.realtimeGlass && bitmap != null
    // This sits *behind* the transparent Scaffold and its system-bar insets, not inside
    // the bounded cover card. Keep only a faded color field on low-quality / legacy devices.
    Box(
        Modifier.fillMaxWidth().height(396.dp).graphicsLayer {
            val scroll = scrollPx().toFloat().coerceIn(0f, size.height)
            translationY = if (reduceMotion) 0f else -scroll * .32f
            alpha = if (size.height > 0f) 1f - scroll / size.height else 0f
        }
    ) {
        if (blur) {
            Image(
                remember(bitmap) { bitmap.asImageBitmap() }, null,
                Modifier.fillMaxSize().blur(26.dp), contentScale = ContentScale.Crop,
            )
        }
        val peak = .24f
        val color = art.color
        val gradient = remember(base, color, blur) {
            if (blur) Brush.verticalGradient(
                0f to base.copy(alpha = .86f),
                .46f to base.copy(alpha = .72f),
                1f to base
            ) else Brush.verticalGradient(
                0f to color.copy(alpha = peak * .56f),
                .40f to color.copy(alpha = peak),
                1f to color.copy(alpha = 0f)
            )
        }
        Box(Modifier.fillMaxSize().background(gradient))
    }
}

/** Exponential spin-up and coast-down, integrated analytically. Interrupted
 * starts use the actual speed at that instant, never a restarted phase. */
internal class ListeningRotor {
    var degrees = 0f
        private set
    var speed = 0f
        private set

    fun brake() { speed = 0f }

    fun advance(seconds: Float, playing: Boolean) {
        if (seconds <= 0f || !seconds.isFinite()) return
        val target = if (playing) 60f else 0f
        val tau = if (playing) .19f else .14f
        val loss = 1f - kotlin.math.exp(-seconds / tau)
        val delta = target * seconds + (speed - target) * tau * loss
        degrees = (degrees + delta.coerceAtLeast(0f)) % 360f
        speed += (target - speed) * loss
        if (!playing && speed < .08f) brake()
    }
}

// Shelf/detail snapshots predate publication checks. They are useful in an
// open reader but never an authority for a global mini-player cover.
internal fun linkedListeningArtwork(bookKey: String, readerSnapshot: Boolean): Bitmap? = when {
    !readerSnapshot -> null
    bookKey.startsWith("local:") -> WenkuCoverSnapshots.get(bookKey.removePrefix("local:"))
        ?.asAndroidBitmap()?.takeUnless { it.isRecycled }
    // Additional separators make the flattened source/work pair ambiguous.
    bookKey.startsWith("online:") && bookKey.count { it == ':' } == 2 -> ListeningCoverLink.get(bookKey)
    else -> null
}

@Composable
internal fun ListeningRecord(
    bookKey: String, title: String, coverUri: String?, playing: Boolean = false,
    diameter: Dp = 56.dp, readerSnapshot: Boolean = false,
) {
    val model = remember(coverUri) {
        when {
            coverUri.isNullOrBlank() -> null
            coverUri.startsWith("content://") -> android.net.Uri.parse(coverUri)
            coverUri.startsWith("file://") || coverUri.startsWith("/") ->
                java.io.File(coverUri.removePrefix("file://"))
            else -> null // Listening must not issue a new network request.
        }
    }
    val snapshot = remember(bookKey, model, readerSnapshot, coverUri) {
        if (model == null) linkedListeningArtwork(bookKey, readerSnapshot) else null
    }
    // A remote cover may be used only if already cached. No new source request.
    val context = androidx.compose.ui.platform.LocalContext.current
    val cached = remember(context, model, snapshot, coverUri) {
        if (model == null && snapshot == null && (coverUri?.startsWith("https://") == true ||
                coverUri?.startsWith("http://") == true)) {
            coil.request.ImageRequest.Builder(context).data(coverUri).size(108, 144)
                .allowHardware(false).networkCachePolicy(coil.request.CachePolicy.DISABLED)
                .crossfade(false).build()
        } else null
    }
    val art = rememberCoverArtwork(bookKey, model ?: snapshot ?: cached, title, targetPx = 120)
    val motion = rememberWenkuAccessibility().decorativeMotion &&
        LocalWenkuPaneVisible.current && LocalRenderQuality.current.decorativeEffects
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val rotor = remember(bookKey) { ListeningRotor() }
    val angle = remember(rotor) { mutableFloatStateOf(0f) }
    LaunchedEffect(rotor, lifecycle, playing, motion) {
        if (!motion) {
            rotor.brake()
            return@LaunchedEffect
        }
        if (!playing && rotor.speed == 0f) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var last = withFrameNanos { it }
            while (playing || rotor.speed > 0f) {
                val now = if (playing) withInfiniteAnimationFrameNanos { it } else withFrameNanos { it }
                rotor.advance((now - last).coerceIn(0L, 100_000_000L) * 1e-9f, playing)
                angle.floatValue = rotor.degrees
                last = now
            }
        }
    }
    Box(Modifier.size(diameter).testTag("listening_record").clearAndSetSemantics { },
        contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(art.color.copy(alpha = .17f))
            drawCircle(Color(0xFF24221F), size.minDimension * .45f)
            for (i in 0..4) drawCircle(
                Color.White.copy(alpha = .11f), size.minDimension * (.30f + i * .03f),
                style = Stroke(.45.dp.toPx())
            )
        }
        // Move the label and the tiny brass registration mark together; the
        // spindle, grooves and reflected ambient light stay in screen space.
        Box(Modifier.fillMaxSize().graphicsLayer { rotationZ = angle.floatValue },
            contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                drawCircle(Color(0xffddb672), .95.dp.toPx(), Offset(center.x, size.height * .14f))
            }
            Box(Modifier.size(diameter * .52f).clip(CircleShape).background(art.color)) {
                art.Face(title, "", "AUDIO", description = null)
            }
        }
        Box(Modifier.size(diameter * .07f).clip(CircleShape).background(Color(0xFFF4F3EF)))
    }
}

internal fun listeningBarHeight(index: Int, phase: Float): Float {
    val base = when (index) { 0, 4 -> .24f; 1, 3 -> .46f; else -> .66f }
    return base + .20f * (.5f + .5f * sin(phase * (2f * PI.toFloat()) + index * 1.2f))
}

/** Decorative clock exists only for active, unbuffered playback with motion enabled. */
@Composable
internal fun ListeningWaveform(playing: Boolean, motion: Boolean) {
    val phase = if (playing && motion) {
        rememberInfiniteTransition(label = "audio bars").animateFloat(
            0f, 1f, infiniteRepeatable(tween(1350, easing = LinearEasing)), label = "sound envelope"
        )
    } else null
    val color = if (playing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(Modifier.size(32.dp, 21.dp)) {
        val step = size.width / 5f
        val time = phase?.value ?: 0f
        for (i in 0..4) {
            val h = (if (playing) listeningBarHeight(i, time) else .2f) * size.height * .5f
            val x = (i + .5f) * step
            drawLine(color, Offset(x, center.y - h), Offset(x, center.y + h), 2.4.dp.toPx(), StrokeCap.Round)
        }
    }
}
