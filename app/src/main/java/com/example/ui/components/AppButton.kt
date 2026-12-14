package com.example.ui.components

import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.rememberCrystalSurface
import com.example.ui.theme.onColor
import com.example.i18n.tr

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import me.trishiraj.shadowglow.consistentShadow
import com.example.ui.wenku.LocalWenkuIconContact
import com.example.ui.wenku.WenkuButtonGlyph
import com.example.ui.wenku.WenkuIconContact
import com.example.ui.wenku.rememberWenkuAccessibility

/**
 * 全局统一按钮模块（真液态玻璃版）。
 *
 * 四个变体用“结构”区分层级，而不是同一色调的不同透明度：
 * - Primary：主题实色 + 单向水晶细边 + gel-press，唯一主操作。
 * - Secondary：accent 固定 14% 色调填充 + 25% 描边，常规操作。
 * - Tertiary：纯描边幽灵按钮，低频/外部跳转。
 * - Destructive：独立语义色，危险操作。
 *
 * 所有颜色取自 [LocalAppButtonColors] 主题 token；未提供时自动跟随
 * MaterialTheme（primary / secondary / error），组件内部零硬编码主题色。
 * disabled 统一 alpha 0.4；内置 loading 态（图标位置替换为转圈）。
 */

enum class AppButtonVariant {
    Primary,
    Secondary,
    Tertiary,
    Destructive
}

enum class AppButtonSize(
    val height: Dp,
    val horizontalPadding: Dp,
    val fontSize: TextUnit,
    val iconSize: Dp
) {
    Small(height = 36.dp, horizontalPadding = 16.dp, fontSize = 13.sp, iconSize = 14.dp),
    Medium(height = 44.dp, horizontalPadding = 20.dp, fontSize = 14.sp, iconSize = 16.dp),
    Large(height = 52.dp, horizontalPadding = 24.dp, fontSize = 15.sp, iconSize = 18.dp)
}

data class AppButtonColors(
    val primary: Color,
    val primaryVariant: Color,
    val accent: Color,
    val destructive: Color
)

/** 主题 token；不提供时 [AppButton] 内自动从 MaterialTheme 派生。 */
val LocalAppButtonColors = staticCompositionLocalOf<AppButtonColors?> { null }

/** 从主题派生按钮配色（主色/主色浅变体/强调色/语义错误色）。 */
@Composable
fun rememberAppButtonColors(): AppButtonColors {
    val themePrimary = MaterialTheme.colorScheme.primary
    val themeAccent = MaterialTheme.colorScheme.secondary
    val themeDestructive = MaterialTheme.colorScheme.error
    val fallbackColors = remember(themePrimary, themeAccent, themeDestructive) {
        AppButtonColors(
            primary = themePrimary,
            primaryVariant = lerp(themePrimary, Color.White, 0.35f),
            accent = themeAccent,
            destructive = themeDestructive
        )
    }
    return LocalAppButtonColors.current ?: fallbackColors
}

@Composable
fun AppActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: AppButtonVariant = AppButtonVariant.Primary,
    buttonSize: AppButtonSize = AppButtonSize.Medium,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    loading: Boolean = false,
    fullWidth: Boolean = false
) {
    val paperSource = rememberPaperTrigger()
    val paperAction = paperClick(onClick, paperSource)
    val actionable = enabled && !loading
    val busyLabel = tr("处理中…")
    val access = rememberWenkuAccessibility()
    val reduceMotion = access.reduceMotion
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    var activation by remember { mutableIntStateOf(0) }
    val activate: () -> Unit = {
        if (actionable) {
            activation++
            paperAction()
        }
    }
    val target = modifier.buttonContract(
        busyName = if (loading) text else null,
        busyState = if (loading) busyLabel else null,
    ).spaceActivation(actionable, activate)
    if (!LocalRenderQuality.current.enhancedMotion) {
        val cs = MaterialTheme.colorScheme
        val bg = when (variant) {
            AppButtonVariant.Primary -> cs.primary
            AppButtonVariant.Destructive -> cs.error
            AppButtonVariant.Secondary -> cs.secondaryContainer
            AppButtonVariant.Tertiary -> Color.Transparent
        }
        val ink = when (variant) {
            AppButtonVariant.Primary -> cs.onPrimary
            AppButtonVariant.Destructive -> cs.onError
            AppButtonVariant.Secondary -> cs.onSecondaryContainer
            AppButtonVariant.Tertiary -> cs.primary
        }
        Row(target.pullOutAnchor(paperSource).then(if (fullWidth) Modifier.fillMaxWidth() else Modifier)
            .heightIn(min = maxOf(buttonSize.height, 48.dp)).clip(PaperCrystal.Pill)
            .background(bg).clickable(
                interactionSource = interactionSource, indication = androidx.compose.foundation.LocalIndication.current,
                enabled = actionable, role = Role.Button, onClick = activate,
            )
            .padding(horizontal = buttonSize.horizontalPadding),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            if (icon != null && !loading) {
                CompositionLocalProvider(LocalWenkuIconContact provides WenkuIconContact(pressed && actionable, activation)) {
                    WenkuButtonGlyph(icon, buttonSize.iconSize, ink.copy(alpha = if (enabled) 1f else .4f))
                }
                Spacer(Modifier.width(6.dp))
            }
            Text(if (loading) busyLabel else text, color = ink.copy(alpha = if (enabled) 1f else .4f), fontSize = buttonSize.fontSize)
        }
        return
    }
    val colors = rememberAppButtonColors()
    val shape = PaperCrystal.Pill
    val scale = animateFloatAsState(
        targetValue = if (pressed && actionable && !reduceMotion) 0.96f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessHigh
        ),
        label = "appButtonScale"
    )
    // Only Primary draws this shadow. Other variants previously ran an unread spring.
    val shadowElevation = if (variant == AppButtonVariant.Primary) animateDpAsState(
        targetValue = if (pressed && actionable && !reduceMotion) 2.dp else 6.dp,
        label = "appButtonShadow"
    ) else remember { mutableStateOf(0.dp) }

    val disabledAlpha = 0.4f

    val pressModifier = target.pullOutAnchor(paperSource)
        .graphicsLayer {
            scaleX = scale.value
            scaleY = scale.value
            alpha = if (enabled) 1f else disabledAlpha
        }
        .heightIn(min = maxOf(buttonSize.height, 48.dp))
        .let { if (fullWidth) it.fillMaxWidth() else it }

    Box(
        modifier = when (variant) {
            AppButtonVariant.Primary -> pressModifier
                .consistentShadow(
                    elevation = { shadowElevation.value },
                    shape = shape,
                    ambientColor = PaperCrystal.WarmShadow.copy(alpha = .10f),
                    spotColor = PaperCrystal.WarmShadow.copy(alpha = .16f)
                )
                .then(
                    if (access.highContrast) Modifier.clip(shape).background(colors.primary)
                    else rememberCrystalSurface(
                        shape = shape, source = LocalGlassBackdrop.current,
                        tint = colors.primary.copy(alpha = .95f), fallback = colors.primary,
                        blur = 20.dp, elevation = 0.dp, lensHeight = 14.dp, lensAmount = 22.dp
                    )
                )

            AppButtonVariant.Secondary -> pressModifier
                .clip(shape)
                .background(colors.accent.copy(alpha = .14f))
                .border(1.dp, colors.accent.copy(alpha = .30f), shape)

            AppButtonVariant.Tertiary -> pressModifier
                .clip(shape)
                .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = .12f), shape)

            AppButtonVariant.Destructive -> pressModifier
                .clip(shape)
                .background(colors.destructive.copy(alpha = .12f))
                .border(1.dp, colors.destructive.copy(alpha = .35f), shape)
        }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = actionable,
                role = Role.Button,
                onClick = activate
            )
            .padding(horizontal = buttonSize.horizontalPadding),
        contentAlignment = Alignment.Center
    ) {
        val contentColor = when (variant) {
            AppButtonVariant.Primary -> colors.primary.onColor()
            AppButtonVariant.Secondary -> colors.accent
            AppButtonVariant.Tertiary -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
            AppButtonVariant.Destructive -> colors.destructive
        }

        val buttonContent: @Composable (Boolean) -> Unit = { isLoading ->
            if (isLoading && reduceMotion) {
                Text(busyLabel, color = contentColor, fontSize = buttonSize.fontSize)
            } else if (isLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(buttonSize.iconSize),
                    color = contentColor,
                    strokeWidth = 2.dp
                )
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    icon?.let {
                        CompositionLocalProvider(LocalWenkuIconContact provides WenkuIconContact(pressed && actionable, activation)) {
                            WenkuButtonGlyph(it, buttonSize.iconSize, contentColor)
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    Text(
                        text = text,
                        color = contentColor,
                        fontSize = buttonSize.fontSize,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
        if (reduceMotion) {
            buttonContent(loading)
        } else {
            AnimatedContent(targetState = loading, label = "appButtonContent") { buttonContent(it) }
        }
    }
}
