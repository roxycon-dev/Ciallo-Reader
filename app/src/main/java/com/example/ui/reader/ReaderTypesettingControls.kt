package com.example.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.PreferencesManager
import com.example.i18n.tr
import com.example.ui.ReaderPageModeChip
import com.example.ui.components.AppSwitch
import com.example.ui.components.CialloCrystalSlider
import com.example.ui.components.CrystalSliderVariant
import com.example.ui.design.DesignTokens
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

/** There is only one publication to the page, even when a preset changes six fields. */
@Immutable
internal data class ReaderTypesetting(
    val size: Float = 18f,
    val family: Int = 0,
    val leading: Float = 1.75f,
    val paragraph: Float = 8f,
    val horizontal: Int = 22,
    val vertical: Int = 16,
    val weight: Int = 400,
    val tracking: Float = .02f,
    val justify: Boolean = true,
    val autoSpace: Boolean = true,
    val ruby: Boolean = true,
    val conversion: Int = 0,
) {
    companion object {
        fun read(prefs: PreferencesManager) = ReaderTypesetting(
            size = prefs.fontSize.takeIf(Float::isFinite)?.coerceIn(12f, 36f) ?: 18f,
            family = prefs.fontFamilyIndex.coerceIn(0, 4),
            leading = prefs.lineHeightMultiplier,
            paragraph = prefs.paragraphSpacingDp,
            horizontal = prefs.marginHorizontal,
            vertical = prefs.marginVertical,
            weight = prefs.fontWeightValue,
            tracking = prefs.letterSpacingEm,
            justify = prefs.textAlignJustify,
            autoSpace = prefs.cjkLatinAutoSpace,
            ruby = prefs.showRuby,
            conversion = prefs.chineseConversion,
        )
    }

    fun saveChanges(old: ReaderTypesetting, prefs: PreferencesManager) {
        if (leading != old.leading) prefs.lineHeightMultiplier = leading
        if (size != old.size) prefs.fontSize = size
        if (family != old.family) prefs.fontFamilyIndex = family
        if (paragraph != old.paragraph) prefs.paragraphSpacingDp = paragraph
        if (horizontal != old.horizontal) prefs.marginHorizontal = horizontal
        if (vertical != old.vertical) prefs.marginVertical = vertical
        if (weight != old.weight) prefs.fontWeightValue = weight
        if (tracking != old.tracking) prefs.letterSpacingEm = tracking
        if (justify != old.justify) prefs.textAlignJustify = justify
        if (autoSpace != old.autoSpace) prefs.cjkLatinAutoSpace = autoSpace
        if (ruby != old.ruby) prefs.showRuby = ruby
        if (conversion != old.conversion) prefs.chineseConversion = conversion
    }
}

internal enum class ReadingPreset(val title: String) {
    Paper("雅致纸书"), Compact("紧凑连读"), Large("大字护眼");

    // Never discard the preferred writing system or a downloaded font just to change spacing.
    fun applyTo(base: ReaderTypesetting): ReaderTypesetting = when (this) {
        Paper -> base.copy(size = 18.5f, leading = 1.75f, paragraph = 8f, horizontal = 22, family = 1, weight = 400)
        Compact -> base.copy(size = 17f, leading = 1.55f, paragraph = 4f, horizontal = 18, weight = 400)
        Large -> base.copy(size = 22f, leading = 1.85f, paragraph = 10f, horizontal = 20, weight = 450)
    }
}

@Stable
internal class ReaderTypeEditor(
    initial: ReaderTypesetting,
    private val scope: CoroutineScope,
    private val write: (ReaderTypesetting, ReaderTypesetting) -> Unit,
) {
    var applied by mutableStateOf(initial)
        private set
    var draft by mutableStateOf(initial)
        private set
    private var pending: Job? = null

    /** Only the control panel observes draft; moving the thumb never invalidates the chapter. */
    fun edit(deferred: Boolean = false, update: ReaderTypesetting.() -> ReaderTypesetting) {
        draft = draft.update()
        pending?.cancel()
        pending = null
        if (draft == applied) return
        if (deferred) {
            pending = scope.launch {
                delay(110)
                pending = null
                flush()
            }
        } else flush()
    }

    fun flush() {
        pending?.cancel()
        pending = null
        if (applied == draft) return
        write(applied, draft)
        applied = draft
    }
}

@Composable
internal fun rememberReaderTypeEditor(prefs: PreferencesManager): ReaderTypeEditor {
    val scope = rememberCoroutineScope()
    val editor = remember(prefs, scope) {
        ReaderTypeEditor(ReaderTypesetting.read(prefs), scope) { old, next -> next.saveChanges(old, prefs) }
    }
    DisposableEffect(editor) { onDispose { editor.flush() } }
    return editor
}

@Composable
internal fun ReaderPresetStrip(editor: ReaderTypeEditor) {
    val draft = editor.draft
    TypeChoices(ReadingPreset.entries.map { tr(it.title) }, ReadingPreset.entries.indexOfFirst {
        it.applyTo(draft) == draft
    }) { index -> editor.edit { ReadingPreset.entries[index].applyTo(this) } }
}

/** Keep the hit target even on the compact phone panel and with accessibility text scaling. */
@Composable
private fun TypeChoices(labels: List<String>, selection: Int, choose: (Int) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stacked = maxWidth < (labels.size * 79 * LocalDensity.current.fontScale).dp
        if (stacked) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                labels.forEachIndexed { i, label ->
                    ReaderPageModeChip(label, i == selection, { choose(i) }, Modifier.fillMaxWidth())
                }
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                labels.forEachIndexed { i, label ->
                    ReaderPageModeChip(label, i == selection, { choose(i) }, Modifier.weight(1f))
                }
            }
        }
    }
}

private fun hundredths(value: Float) = String.format(Locale.ROOT, "%.2f", value)
internal fun readerSizeLabel(size: Float): String =
    if (size == size.roundToInt().toFloat()) size.roundToInt().toString()
    else String.format(Locale.ROOT, "%.1f", size)

@Composable
internal fun ReaderTypesettingControls(editor: ReaderTypeEditor, accent: Color) {
    val draft = editor.draft
    val dpLabel: (Float) -> String = { "${it.roundToInt()} dp" }
    TypeSlider(tr("行间距"), draft.leading, 1.35f..2.40f, 20, accent, { hundredths(it) + "×" }) {
        editor.edit(deferred = true) { copy(leading = (it * 20).roundToInt() / 20f) }
    }
    TypeSlider(tr("段间距"), draft.paragraph, 0f..24f, 23, accent, dpLabel) {
        editor.edit(deferred = true) { copy(paragraph = it.roundToInt().toFloat()) }
    }
    TypeSlider(tr("左右边距"), draft.horizontal.toFloat(), 8f..48f, 39, accent, dpLabel) {
        editor.edit(deferred = true) { copy(horizontal = it.roundToInt()) }
    }
    TypeSlider(tr("上下边距"), draft.vertical.toFloat(), 8f..40f, 31, accent, dpLabel) {
        editor.edit(deferred = true) { copy(vertical = it.roundToInt()) }
    }
    TypeSlider(tr("字间距"), draft.tracking, -0.02f..0.15f, 16, accent, { hundredths(it) + " em" }) {
        editor.edit(deferred = true) { copy(tracking = (it * 100).roundToInt() / 100f) }
    }
    TypeSlider(tr("字重"), draft.weight.toFloat(), 300f..600f, 11, accent, { it.roundToInt().toString() }) {
        editor.edit(deferred = true) { copy(weight = it.roundToInt()) }
    }
    TypeChoices(listOf(tr("两端对齐"), tr("左对齐")), if (draft.justify) 0 else 1) {
        editor.edit { copy(justify = it == 0) }
    }
    Spacer(Modifier.height(4.dp))
    TypeSwitch(tr("中西文自动间距"), draft.autoSpace) { editor.edit { copy(autoSpace = it) } }
    TypeSwitch(tr("显示注音"), draft.ruby) { editor.edit { copy(ruby = it) } }
    Text(tr("简繁转换"), fontSize = DesignTokens.TypeBodySmall, fontWeight = FontWeight.Medium)
    Spacer(Modifier.height(8.dp))
    TypeChoices(listOf(tr("原样"), tr("转简体"), tr("转繁体")), draft.conversion) {
        editor.edit { copy(conversion = it) }
    }
}

@Composable
private fun TypeSwitch(label: String, value: Boolean, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value, role = Role.Switch, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), fontSize = DesignTokens.TypeBodySmall, fontWeight = FontWeight.Medium)
        Spacer(Modifier.width(12.dp))
        AppSwitch(value, change, Modifier.clearAndSetSemantics {})
    }
}

@Composable
private fun TypeSlider(
    label: String, value: Float, range: ClosedFloatingPointRange<Float>, steps: Int,
    accent: Color, format: (Float) -> String, change: (Float) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontSize = DesignTokens.TypeBodySmall, fontWeight = FontWeight.Medium)
        Text(format(value), fontSize = DesignTokens.TypeLabel, fontWeight = FontWeight.SemiBold, color = accent,
            modifier = Modifier.background(accent.copy(alpha = .08f), RoundedCornerShape(DesignTokens.RadiusXs))
                .padding(horizontal = DesignTokens.SpaceSm, vertical = DesignTokens.SpaceXs))
    }
    CialloCrystalSlider(
        variant = CrystalSliderVariant.Compact, value = value, valueRange = range, steps = steps,
        onValueChange = change, contentDescription = label, tint = accent, formatLabel = format,
    )
}
