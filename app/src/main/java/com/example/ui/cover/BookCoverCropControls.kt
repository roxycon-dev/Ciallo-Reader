package com.example.ui.cover

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.i18n.tr
import com.example.ui.feedback.HapticKind
import com.example.ui.feedback.rememberAppHaptics
import com.example.ui.wenku.LocalWenkuIconContact
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuIcon
import com.example.ui.wenku.WenkuIconContact
import com.example.ui.wenku.WenkuMotion
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.crystalRim
import com.example.ui.wenku.rememberWenkuAccessibility
import kotlin.math.roundToInt

internal val CropRoomInk = Color(0xFF0F1014)
internal val CropRoomGold = Color(0xFFFFD693)

@Composable
internal fun CropModePill(
    surround: Boolean,
    enabled: Boolean,
    onMode: (Boolean) -> Unit,
) {
    val reduce = rememberWenkuAccessibility().reduceMotion
    val phase = animateFloatAsState(
        targetValue = if (surround) 1f else 0f,
        animationSpec = if (reduce) snap() else WenkuMotion.spring(visibilityThreshold = .001f),
        label = "cover-crop-mode",
    )
    val inkOnGold by remember(phase) { derivedStateOf { phase.value >= .5f } }
    val shape = PaperCrystal.Pill
    BoxWithConstraints(
        Modifier.fillMaxWidth().clip(shape).background(Color.White.copy(.09f))
            .crystalRim(shape, strength = .22f).padding(3.dp).selectableGroup()
    ) {
        val cell = maxWidth / 2
        Box(Modifier.matchParentSize()) {
            Box(
                // Relative offset makes the slider follow the same logical start as the labels in RTL.
                Modifier.fillMaxHeight().width(cell)
                    .offset { IntOffset((cell.toPx() * phase.value).roundToInt(), 0) }
                    .clip(shape).background(CropRoomGold.copy(alpha = if (enabled) 1f else .58f))
                    .crystalRim(shape, strength = .68f)
            )
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            for (useSurround in listOf(false, true)) {
                Box(
                    Modifier.weight(1f).heightIn(min = 48.dp)
                        .selectable(
                            selected = surround == useSurround, enabled = enabled,
                            indication = null, interactionSource = null, role = Role.RadioButton,
                            onClick = { onMode(useSurround) },
                        )
                        .testTag(if (useSurround) "cover-surround" else "cover-bleed")
                        .padding(horizontal = 6.dp, vertical = 5.dp),
                    Alignment.Center,
                ) {
                    Text(
                        if (useSurround) tr("氛围留白") else tr("满版裁剪"),
                        color = if (useSurround == inkOnGold) CropRoomInk else Color.White,
                        fontSize = 13.sp, lineHeight = 17.sp, textAlign = TextAlign.Center,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

/** The touch/focus box stays 48 dp; only the paper glyph compresses or rebounds. */
@Composable
internal fun CropToolButton(
    symbol: WenkuSymbol,
    label: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    val feedback = rememberAppHaptics()
    val animate = rememberWenkuAccessibility().decorativeMotion
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val focused by interaction.collectIsFocusedAsState()
    var activation by remember { mutableIntStateOf(0) }
    val impulse = remember { Animatable(0f) }
    val pressure = animateFloatAsState(
        if (enabled && pressed && animate) .92f else 1f,
        animationSpec = when {
            !animate || !enabled -> snap()
            pressed -> WenkuMotion.contactSpec()
            else -> WenkuMotion.settleSpec()
        },
        label = "cover-tool-contact",
    )
    LaunchedEffect(activation, animate, enabled) {
        if (animate && enabled && activation != 0) {
            impulse.snapTo(1f)
            impulse.animateTo(0f, WenkuMotion.settleSpec())
        } else impulse.snapTo(0f)
    }
    Box(
        modifier.size(48.dp).clip(PaperCrystal.Pill)
            .background(if (focused && enabled) Color.White.copy(.12f) else Color.Transparent)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button) {
                feedback.perform(HapticKind.LIGHT)
                if (animate) activation++
                onClick()
            }
            .semantics {
                contentDescription = label
                if (symbol == WenkuSymbol.MirrorHorizontal) selected = active
            },
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalWenkuIconContact provides WenkuIconContact(pressed && enabled, activation)) {
            WenkuIcon(
                symbol,
                modifier = Modifier.graphicsLayer {
                    val kick = if (animate && enabled) impulse.value else 0f
                    val scale = if (animate && enabled) pressure.value else 1f
                    scaleX = scale * (if (symbol == WenkuSymbol.MirrorHorizontal) 1f - .18f * kick else 1f)
                    scaleY = scale
                    rotationZ = when (symbol) {
                        WenkuSymbol.RotateRight -> 15f * kick
                        WenkuSymbol.Refresh -> -10f * kick
                        else -> 0f
                    }
                },
                size = 21.dp,
                tint = (if (active) CropRoomGold else Color.White).copy(alpha = if (enabled) 1f else .38f),
                active = active,
                animated = animate && enabled,
                entrance = false,
            )
        }
    }
}
