package com.example.ui.reader

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import com.example.ui.design.DesignTokens
import com.example.ui.theme.AppFonts
import com.example.i18n.tr
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun folioStyle(ink: Color) = TextStyle(
    color = ink.copy(alpha = .64f), fontSize = DesignTokens.TypeMicro,
    fontFamily = AppFonts.Default, fontFeatureSettings = READER_FIGURES,
)

/** Bind only while this reader is visible. Reopening it must refresh after a suspended minute. */
@Composable
internal fun ReaderMinuteClock(ink: Color, now: () -> Long = System::currentTimeMillis) {
    val context = LocalContext.current
    val currentTime by rememberUpdatedState(now)
    fun formatted() = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(currentTime()))
    var time by remember { mutableStateOf(formatted()) }
    LifecycleStartEffect(context) {
        time = formatted()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) { time = formatted() }
        }
        val filter = IntentFilter(Intent.ACTION_TIME_TICK).apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_LOCALE_CHANGED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        onStopOrDispose { context.unregisterReceiver(receiver) }
    }
    Text(text = time, style = folioStyle(ink), maxLines = 1)
}

/** Equal chapter weighting, with the current chapter contributing only the part reached. */
internal fun bookReadFraction(index: Int, chapters: Int, local: Float): Float {
    if (chapters <= 0) return 0f
    val fraction = if (local.isFinite()) local.coerceIn(0f, 1f) else 0f
    return ((index.coerceIn(0, chapters - 1) + fraction) / chapters).coerceIn(0f, 1f)
}

@Composable
internal fun ReaderFolio(
    label: String,
    ink: Color,
    progress: () -> Float,
    modifier: Modifier = Modifier,
    chapterComments: (@Composable () -> Unit)? = null,
) {
    val current by rememberUpdatedState(progress)
    val percent by remember {
        derivedStateOf(structuralEqualityPolicy()) { (current() * 100f).toInt().coerceIn(0, 100) }
    }
    // Keep the original running-footer padding: the hairline must not steal a line of body text.
    Row(modifier.drawBehind {
        val h = 1.5.dp.toPx().coerceAtMost(size.height)
        val y = size.height - h
        val width = size.width * current()
        val x = if (layoutDirection == LayoutDirection.Rtl) size.width - width else 0f
        drawRect(ink.copy(alpha = .12f), topLeft = Offset(0f, y), size = Size(size.width, h))
        drawRect(ink.copy(alpha = .62f), topLeft = Offset(x, y), size = Size(width, h))
    }.padding(vertical = DesignTokens.SpaceCompact)) {
        Text(label, style = folioStyle(ink), maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(end = 8.dp))
        Text("$percent%", style = folioStyle(ink), maxLines = 1)
        if (chapterComments != null) {
            // The chip owns its full touch target while the folio keeps the text row's height.
            Box(Modifier.align(Alignment.CenterVertically).height(0.dp)
                .wrapContentHeight(Alignment.CenterVertically, unbounded = true)) {
                chapterComments()
            }
        }
    }
}
