package com.example.ui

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

    LaunchedEffect(customPoster, isPureMode) {
        if (!isPureMode && !customPoster.isNullOrEmpty()) {
            customBitmap = withContext(Dispatchers.IO) {
                decodeSplashBitmap(context, customPoster)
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
                Image(
                    bitmap = poster, contentDescription = tr("开屏海报"),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        scaleX = scale.value
                        scaleY = scale.value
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

private fun decodeSplashBitmap(context: android.content.Context, model: String): ImageBitmap? {
    return try {
        val options = BitmapFactory.Options().apply {
            inSampleSize = 2 // Downsample 2x for fast decoding and low memory
            inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
        }
        when {
            model.startsWith("content://") -> {
                context.contentResolver.openInputStream(Uri.parse(model))?.use { input ->
                    BitmapFactory.decodeStream(input, null, options)?.asImageBitmap()
                }
            }
            model.startsWith("file://") -> {
                val path = Uri.parse(model).path
                if (path != null) {
                    val file = File(path)
                    if (file.exists()) {
                        BitmapFactory.decodeFile(file.absolutePath, options)?.asImageBitmap()
                    } else null
                } else null
            }
            else -> {
                val file = File(model)
                if (file.exists()) {
                    BitmapFactory.decodeFile(file.absolutePath, options)?.asImageBitmap()
                } else null
            }
        }
    } catch (e: Exception) {
        Log.e(TAG, "Failed to decode splash bitmap: $model", e)
        null
    }
}
