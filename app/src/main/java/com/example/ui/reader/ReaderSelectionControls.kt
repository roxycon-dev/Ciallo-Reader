package com.example.ui.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.PreferencesManager
import com.example.i18n.readerStringResource
import com.example.ui.components.AppSwitch
import com.example.ui.components.CialloCrystalSlider
import com.example.ui.components.PullOutTextButton
import kotlin.math.roundToInt

internal data class SelectionPolicy(val enabled: Boolean, val delayMs: Int)

@Composable
internal fun rememberSelectionPolicy(prefs: PreferencesManager): SelectionPolicy {
    fun read() = SelectionPolicy(prefs.readerSelectionEnabled, prefs.readerSelectionHoldMs)
    var policy by remember(prefs) { mutableStateOf(read()) }
    DisposableEffect(prefs) {
        val unregister = prefs.observeReaderSelection { policy = read() }
        policy = read()
        onDispose { unregister() }
    }
    return policy
}

@Composable
internal fun ReaderSelectionControls(
    prefs: PreferencesManager,
    modifier: Modifier = Modifier,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    val policy = rememberSelectionPolicy(prefs)
    val system = LocalViewConfiguration.current.longPressTimeoutMillis.toInt()
    val title = readerStringResource(R.string.reader_select_enabled)
    val label = readerStringResource(R.string.reader_select_duration)
    val toggle: (Boolean) -> Unit = { prefs.readerSelectionEnabled = it }
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .toggleable(policy.enabled, role = Role.Switch, onValueChange = toggle),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(title, Modifier.weight(1f), color = contentColor, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(12.dp))
            AppSwitch(policy.enabled, toggle, Modifier.clearAndSetSemantics {})
        }
        AnimatedVisibility(
            visible = policy.enabled,
            enter = expandVertically(spring(dampingRatio = 0.86f, stiffness = 560f)) + fadeIn(tween(150)),
            exit = shrinkVertically(spring(dampingRatio = 0.90f, stiffness = 620f)) + fadeOut(tween(120)),
        ) {
            Column(Modifier.fillMaxWidth()) {
                val stored = policy.delayMs.takeIf { it > 0 } ?: system
                var draft by remember(stored, policy.delayMs) { mutableIntStateOf(stored) }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.weight(1f), color = contentColor, style = MaterialTheme.typography.bodyMedium)
                    Text(readerStringResource(R.string.reader_select_ms, draft), color = contentColor)
                }
                CialloCrystalSlider(
                    value = draft.coerceIn(250, 2000).toFloat(),
                    onValueChange = { draft = (it / 50).roundToInt().coerceIn(5, 40) * 50 },
                    modifier = Modifier.fillMaxWidth(), contentDescription = label,
                    valueRange = 250f..2000f, steps = 34,
                    onValueChangeFinished = { prefs.readerSelectionHoldMs = draft },
                    formatLabel = { it.roundToInt().toString() + " ms" }
                )
                PullOutTextButton(
                    onClick = { prefs.readerSelectionHoldMs = 0 },
                    enabled = policy.delayMs != 0,
                    modifier = Modifier.align(Alignment.End)
                ) { Text(readerStringResource(R.string.reader_select_system)) }
            }
        }
    }
}
