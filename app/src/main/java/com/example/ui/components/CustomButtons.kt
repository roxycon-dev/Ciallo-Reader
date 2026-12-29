package com.example.ui.components

import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import com.example.ui.theme.MintPrimary
import com.example.ui.theme.clickableWithFeedback
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.Icon
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import com.example.ui.wenku.WenkuButtonGlyph
import com.example.ui.wenku.LocalWenkuIconContact
import com.example.ui.wenku.WenkuIconContact
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.wenkuSymbolOrNull

/**
 * A highly polished icon button component with built-in spring-scale animation
 * and unbounded/borderless Material Ripple.
 */
/** Retain the visual shape and animation of each variant. Only one node owns
 * the action. Busy buttons keep their name and state, not spinner semantics. */
internal fun Modifier.buttonContract(
    selectedState: Boolean? = null,
    busyName: String? = null,
    busyState: String? = null,
): Modifier {
    val target = minimumInteractiveComponentSize()
    return if (busyName != null && busyState != null) {
        target.clearAndSetSemantics {
            role = Role.Button
            contentDescription = busyName
            stateDescription = busyState
            disabled()
        }
    } else target.semantics {
        role = Role.Button
        if (selectedState != null) selected = selectedState
    }
}

@Composable
fun AppIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit
) {
    PullOutIconButton(onClick, modifier, enabled, content = content)
}

/**
 * 图标按钮的 Wenku 版：`icon` 命中 [wenkuSymbolOrNull] 时改画手绘纸片图标，
 * 并带参考仓库的三拍手势（按下 140ms / 抬起 240ms 的 contact 时钟）；
 * 没命中就退回 Material 图标 —— 调用点不需要知道映射表。
 *
 * @param active 状态型图标（书签、听书、播放）传当前状态，图标会走状态 morph。
 */
@Composable
fun AppIconButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    active: Boolean = false,
    tint: Color = LocalContentColor.current,
    glyphSize: Dp = 22.dp,
    wenkuSymbol: WenkuSymbol? = null,
    onLongClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
) {
    val symbol = wenkuSymbol ?: icon.wenkuSymbolOrNull()
    val haptics = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    var activation by remember { mutableIntStateOf(0) }
    val activate = {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        activation++
        onClick()
    }
    val input = if (onLongClick == null) {
        Modifier.pullOutClickable(interaction, null, enabled, role = Role.Button, onClick = activate)
    } else {
        Modifier.spaceActivation(enabled, activate).pullOutCombinedClickable(
            enabled = enabled, role = Role.Button, interactionSource = interaction, indication = null,
            onLongClickLabel = onLongClickLabel, onLongClick = onLongClick, onClick = activate,
        )
    }
    Box(
        modifier = modifier
            .buttonContract(selectedState = active.takeIf { it })
            .size(48.dp)
            .clip(CircleShape)
            .semantics {
                if (contentDescription != null) this.contentDescription = contentDescription
            }
            .then(input),
        contentAlignment = Alignment.Center
    ) {
        val glyphTint = if (enabled) tint else tint.copy(alpha = .35f)
        CompositionLocalProvider(LocalWenkuIconContact provides WenkuIconContact(pressed && enabled, activation)) {
            WenkuButtonGlyph(icon, glyphSize, glyphTint, active, symbol)
        }
    }
}

/**
 * A highly polished button component with built-in spring-scale animation
 * and bounded Material Ripple.
 */
@Composable
fun AppButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    containerColor: Color = MintPrimary,
    contentColor: Color = Color.White,
    shape: Shape = CircleShape,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    content: @Composable RowScope.() -> Unit
) {
    val activate = paperClick(onClick)
    Surface(
        modifier = modifier
            .buttonContract()
            .spaceActivation(enabled, activate)
            .clickableWithFeedback(
                enabled = enabled,
                bounded = true,
                onClick = activate
            ),
        shape = shape,
        color = if (enabled) containerColor else containerColor.copy(alpha = 0.5f),
        contentColor = if (enabled) contentColor else contentColor.copy(alpha = 0.5f)
    ) {
        Row(
            modifier = Modifier.padding(contentPadding),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
            content = content
        )
    }
}
