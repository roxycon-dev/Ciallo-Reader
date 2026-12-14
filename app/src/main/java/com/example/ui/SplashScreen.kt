package com.example.ui

import androidx.compose.ui.draw.blur
import androidx.compose.ui.platform.LocalConfiguration

import com.example.i18n.tr

import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.PreferencesManager
import com.example.ui.theme.AppFonts
import com.example.ui.theme.clickableWithFeedback
import com.example.ui.wenku.wenkuColors
import com.example.ui.wenku.rememberWenkuAccessibility
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

private const val TAG = "SplashScreen"

@Composable
fun SplashScreen(
    prefs: PreferencesManager,
    onSplashFinished: () -> Unit
) {
    val context = LocalContext.current
    val viewport = LocalConfiguration.current
    val density = LocalDensity.current
    val targetWidth = with(density) { viewport.screenWidthDp.dp.roundToPx() }.coerceAtLeast(1)
    val targetHeight = with(density) { viewport.screenHeightDp.dp.roundToPx() }.coerceAtLeast(1)
    val reduceMotion = rememberWenkuAccessibility().reduceMotion
    val scale = remember { Animatable(if (reduceMotion) 1f else 1.05f) }
    val alpha = remember { Animatable(if (reduceMotion) 1f else 0f) }
    val splashQuotes = remember(context) {
        val array = context.resources.getStringArray(R.array.splash_quotes)
        if (array.isNotEmpty()) array else arrayOf("如果不战斗，就无法获胜！ ——《进击的巨人》")
    }
    val randomQuote = remember(splashQuotes) { splashQuotes.random() }

    val customPoster = prefs.customSplashPosterUri
    val isPureMode = prefs.splashPureMode

    // 自定义海报：等解码真正完成后再判断成功/失败，避免“还没解码完就被当成失败”
    var customBitmap by remember(customPoster) { mutableStateOf<ImageBitmap?>(null) }
    var customDecodeFinished by remember(customPoster) { mutableStateOf(false) }

    LaunchedEffect(customPoster, isPureMode, targetWidth, targetHeight) {
        if (!isPureMode && !customPoster.isNullOrEmpty()) {
            customBitmap = withContext(Dispatchers.IO) {
                decodeSplashBitmap(context, customPoster, targetWidth, targetHeight)
            }
            if (customBitmap == null) {
                Log.w(TAG, "Custom splash poster failed to decode, falling back to default.")
            }
        }
        customDecodeFinished = true
    }

    var isFinishedCalled by remember { mutableStateOf(false) }
    val latestOnSplashFinished by rememberUpdatedState(onSplashFinished)
    val safeOnSplashFinished = remember {
        {
            if (!isFinishedCalled) {
                isFinishedCalled = true
                Log.d(TAG, "Navigating away from splash screen")
                latestOnSplashFinished()
            }
        }
    }

    LaunchedEffect(isPureMode, reduceMotion) {
        if (isPureMode || reduceMotion) {
            scale.snapTo(1f)
            return@LaunchedEffect
        }
        try {
            scale.animateTo(
                targetValue = 1.0f,
                animationSpec = tween(durationMillis = 500)
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Scale animation interrupted or failed", e)
        }
    }

    LaunchedEffect(isPureMode, reduceMotion) {
        if (isPureMode) {
            // 纯净模式：不显示任何开屏海报，直接进入软件
            safeOnSplashFinished()
            return@LaunchedEffect
        }
        if (reduceMotion) {
            alpha.snapTo(1f)
            delay(400)
            safeOnSplashFinished()
            return@LaunchedEffect
        }
        try {
            alpha.animateTo(
                targetValue = 1.0f,
                animationSpec = tween(durationMillis = 220)
            )
            // 开屏海报停留 400ms（可点击随时跳过），降低冷启动感知等待
            delay(400)
            alpha.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = 180)
            )
        } catch (e: CancellationException) {
            // Leaving the route must not navigate from a disposed back-stack entry.
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Alpha animation interrupted or failed", e)
        }
        safeOnSplashFinished()
    }

    if (isPureMode) return
    val colors = wenkuColors()
    Box(
        modifier = Modifier.fillMaxSize()
            .background(colors.paper)
            .clickableWithFeedback { safeOnSplashFinished() },
    ) {
        Box(Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha.value }) {
            val poster = customBitmap
            if (poster != null) {
                val preservePortrait = targetWidth > targetHeight && poster.height > poster.width
                if (preservePortrait) {
                    Image(
                        bitmap = poster, contentDescription = null, contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().blur(24.dp),
                    )
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .28f)))
                }
                Image(
                    bitmap = poster, contentDescription = tr("开屏海报"),
                    contentScale = if (preservePortrait) ContentScale.Fit else ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        scaleX = if (preservePortrait) 1f else scale.value
                        scaleY = if (preservePortrait) 1f else scale.value
                    },
                )
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            .56f to Color.Black.copy(alpha = .25f),
                            1f to Color.Black.copy(alpha = .86f),
                        )
                    )
                )
            }
            Column(
                Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                BoxWithConstraints(
                    Modifier.weight(1f).widthIn(max = 424.dp).fillMaxWidth(),
                    contentAlignment = if (poster != null) Alignment.BottomCenter else Alignment.Center,
                ) {
                    val compact = maxHeight < 440.dp || LocalDensity.current.fontScale > 1.35f
                    // Never flash the stock plate while opening a user's own poster.
                    if (poster != null || customPoster.isNullOrEmpty() || customDecodeFinished) {
                        ExLibrisPlate(randomQuote, poster != null, compact, scale)
                    }
                }
                Text(
                    tr("点击跳过"), style = MaterialTheme.typography.labelMedium,
                    color = if (poster == null) colors.inkSecondary else Color.White,
                    modifier = Modifier.padding(vertical = 14.dp),
                )
            }
        }
    }
}

@Composable
private fun ExLibrisPlate(
    quote: String,
    custom: Boolean,
    compact: Boolean,
    scale: Animatable<Float, *>,
) {
    val colors = wenkuColors()
    val accent = MaterialTheme.colorScheme.tertiary
    val ink = if (custom) Color.White else colors.ink
    val body = remember(quote) { splitPlateQuote(quote.substringBeforeLast("——").trim()) }
    val source = remember(quote) { quote.substringAfterLast("——", "").trim() }
    val small = custom || compact
    val frame = if (custom) Modifier else Modifier
        .border(.7.dp, accent.copy(alpha = .55f))
        .padding(5.dp)
        .border(.5.dp, accent.copy(alpha = .25f))
        .testTag("splash_ex_libris")
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .then(frame)
            .padding(horizontal = if (compact) 12.dp else 22.dp, vertical = if (small) 12.dp else 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (!custom) {
            Text(
                "EX LIBRIS · CIALLO", color = accent,
                style = MaterialTheme.typography.labelSmall, letterSpacing = 1.8.sp,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(if (compact) 10.dp else 25.dp))
        }
        // The supplied artwork has a white wordmark over a cream sun. A warm ink
        // ground keeps its original colors legible on light paper without a second logo.
        Box(
            Modifier.size(if (small) 80.dp else 122.dp)
                .then(if (custom) Modifier else Modifier.background(Color(0xFF312A21), CircleShape)),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(R.drawable.splash_ciallo_logo),
                contentDescription = "Ciallo Reader",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(if (custom) 1f else .87f).graphicsLayer {
                    scaleX = scale.value
                    scaleY = scale.value
                },
            )
        }
        Spacer(Modifier.height(if (small) 10.dp else 28.dp))
        Text(
            body, fontFamily = AppFonts.Serif, color = ink,
            fontSize = if (small) 15.sp else 19.sp,
            lineHeight = if (small) 23.sp else 31.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.testTag("splash_quote"),
        )
        if (source.isNotBlank()) {
            Spacer(Modifier.height(if (small) 8.dp else 20.dp))
            if (!custom) {
                Spacer(Modifier.size(28.dp, .75.dp).background(accent.copy(alpha = .62f)))
                Spacer(Modifier.height(if (small) 6.dp else 14.dp))
            }
            Text(
                source, fontFamily = AppFonts.Serif,
                style = MaterialTheme.typography.bodySmall,
                color = if (custom) ink else colors.inkSecondary, textAlign = TextAlign.Center,
            )
        }
    }
}

/** Break at a natural pause near the middle. Leave short/single clauses to shaping. */
internal fun splitPlateQuote(body: String): String {
    if (body.length < 12 || '\n' in body) return body
    val split = body.indices
        .filter { it >= 4 && it < body.length - 4 && body[it] in "，。！？；、" }
        .minByOrNull { kotlin.math.abs(it + 1 - body.length / 2) } ?: return body
    return body.take(split + 1) + "\n" + body.drop(split + 1).trimStart()
}

/** Decode near the rendered size, with a hard pixel budget for very wide or tall artwork. */
internal fun splashPosterSampleSize(width: Int, height: Int, targetWidth: Int, targetHeight: Int): Int {
    if (width <= 0 || height <= 0) return 1
    val fit = targetWidth > targetHeight && height > width
    val x = targetWidth.coerceAtLeast(1).toDouble() / width
    val y = targetHeight.coerceAtLeast(1).toDouble() / height
    val scale = if (fit) minOf(x, y) else maxOf(x, y)
    val renderWidth = (width * scale).coerceAtMost(width.toDouble())
    val renderHeight = (height * scale).coerceAtMost(height.toDouble())
    var sample = 1
    while (width.toDouble() / (sample * 2) >= renderWidth &&
        height.toDouble() / (sample * 2) >= renderHeight) sample *= 2
    while ((width.toLong() / sample) * (height.toLong() / sample) > 8_000_000L) sample *= 2
    return sample
}

private fun decodeSplashBitmap(
    context: android.content.Context, model: String, targetWidth: Int, targetHeight: Int,
): ImageBitmap? {
    fun decode(options: BitmapFactory.Options): android.graphics.Bitmap? {
        if (model.startsWith("content://")) {
            return context.contentResolver.openInputStream(Uri.parse(model))?.use {
                BitmapFactory.decodeStream(it, null, options)
            }
        }
        val path = if (model.startsWith("file://")) Uri.parse(model).path else model
        val file = path?.let(::File)?.takeIf { it.isFile } ?: return null
        return BitmapFactory.decodeFile(file.absolutePath, options)
    }
    return try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        decode(bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        decode(BitmapFactory.Options().apply {
            inSampleSize = splashPosterSampleSize(bounds.outWidth, bounds.outHeight, targetWidth, targetHeight)
        })?.asImageBitmap()
    } catch (e: Exception) {
        Log.w(TAG, "Unable to decode custom splash poster", e)
        null
    }
}
