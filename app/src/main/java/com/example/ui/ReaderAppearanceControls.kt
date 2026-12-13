@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.example.ui

import androidx.compose.animation.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.*
import com.example.ui.components.pullOutClickable
import com.example.ui.design.DesignTokens
import com.example.ui.reader.readingGlass
import com.example.ui.theme.MintGold
import com.example.ui.theme.MintPrimary
import com.example.ui.theme.clickableWithFeedback
import com.example.ui.wenku.LocalWenkuDecorativeMotion
import com.example.ui.wenku.rememberWenkuAccessibility
import java.util.*

@Composable

internal fun BookmarkHangingRibbon(
    modifier: Modifier = Modifier

) {
    Canvas(
        modifier = modifier
            .width(DesignTokens.SpaceXl)
            .height(34.dp)
            .graphicsLayer {
                shadowElevation = 6f
            }
    ) {
        val w = size.width
        val h = size.height

        val ribbonPath = Path().apply {
            moveTo(0f, 0f)
            lineTo(w, 0f)
            lineTo(w, h)
            lineTo(w / 2f, h - DesignTokens.SpaceSm.toPx()) // Triangular V-notch
            lineTo(0f, h)
            close()
        }

        drawPath(
            path = ribbonPath,
            brush = Brush.verticalGradient(
                colors = listOf(
                    MintGold,
                    Color(0xFFFFB300),
                    Color(0xFFE65100)
                )
            )
        )

        drawPath(
            path = ribbonPath,
            color = Color.White.copy(alpha = 0.6f),
            style = Stroke(width = 1.dp.toPx())
        )
    }

}

/** 阅读排版面板：主题预览数据（id 与阅读区 readerTheme 配置一致）。 */
internal data class ReaderThemePreview(val id: Int, val name: String, val bg: Color, val fg: Color)

/**
 * 阅读排版面板：主题预览卡。
 * 直接用该主题的真实底色/文字色渲染一小段中文示例，选中态为克制的主色描边 + 角标。
 */
@Composable
internal fun ReaderThemePreviewCard(
    preview: ReaderThemePreview,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(DesignTokens.RadiusControl),
        color = preview.bg,
        border = if (selected) {
            BorderStroke(2.dp, MintPrimary)
        } else {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
        },
        modifier = modifier.height(66.dp)
    ) {
        Box(modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp)) {
            Text(
                "永远相信美好的\n事情正在发生",
                fontSize = DesignTokens.TypeMicro,
                lineHeight = DesignTokens.TypeBodySmall,
                color = preview.fg,
                maxLines = 2,
                modifier = Modifier.align(Alignment.TopStart)
            )
            Text(
                preview.name,
                fontSize = DesignTokens.TypeMicro,
                fontWeight = FontWeight.SemiBold,
                color = preview.fg.copy(alpha = 0.6f),
                modifier = Modifier.align(Alignment.BottomStart)
            )
            if (selected) {
                Icon(
                    Icons.Filled.CheckCircle,
                    contentDescription = com.example.i18n.AppLocale.t("已选择"),
                    tint = MintPrimary,
                    modifier = Modifier
                        .size(DesignTokens.SpaceComfortable)
                        .align(Alignment.TopEnd)
                )
            }
        }
    }
}

/**
 * 阅读排版面板：翻页方式选择卡。
 * 选中态 = 主色淡底 + 主色描边 + 勾选角标，未选中为低对比中性底，整行紧凑。
 */
@Composable
internal fun ReaderPageModeChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accentColor = MintPrimary
    val contentColor = LocalContentColor.current
    val tint = if (selected) accentColor.copy(alpha = 0.12f) else contentColor.copy(alpha = 0.04f)
    val motion = rememberWenkuAccessibility().decorativeMotion && LocalWenkuDecorativeMotion.current
    val selectedTint = if (motion) androidx.compose.animation.animateColorAsState(tint, label = "readerModeTint").value else tint
    val shape = RoundedCornerShape(DesignTokens.RadiusSm)
    Surface(
        shape = shape,
        color = Color.Transparent,
        border = if (selected) BorderStroke(1.dp, MintPrimary.copy(alpha = 0.8f)) else null,
        modifier = modifier
            .heightIn(min = 40.dp)
            .clickableWithFeedback(onClick = onClick)
            .semantics { this.selected = selected }
            .readingGlass(shape)
            .background(selectedTint, shape)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = DesignTokens.SpaceSm, vertical = DesignTokens.SpaceTight),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (selected) {
                Icon(
                    Icons.Filled.Check,
                    contentDescription = null,
                    tint = MintPrimary,
                    modifier = Modifier.size(13.dp)
                )
                Spacer(modifier = Modifier.width(DesignTokens.SpaceXs))
            }
            Text(
                label,
                fontSize = DesignTokens.TypeLabel,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) accentColor else contentColor.copy(alpha = 0.85f)
            )
        }
    }
}

/**
 * 阅读排版面板：字体候选项行。
 * 名称与示例文字都用目标字体渲染，用户选中前即可直览字体效果。
 */
@Composable
internal fun ReaderFontOptionRow(
    name: String,
    sample: String,
    family: FontFamily,
    selected: Boolean,
    onClick: () -> Unit,
    trailing: (@Composable () -> Unit)? = null
) {
    val contentColor = LocalContentColor.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(DesignTokens.RadiusSm))
            .background(if (selected) MintPrimary.copy(alpha = 0.10f) else Color.Transparent)
            .pullOutClickable(onClick = onClick)
            .padding(horizontal = DesignTokens.SpaceSm, vertical = DesignTokens.SpaceCompact),
        verticalAlignment = Alignment.CenterVertically
    ) {
        com.example.ui.components.AnimatedStateIcon(
            if (selected) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
            contentDescription = null,
            tint = if (selected) MintPrimary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
            modifier = Modifier.size(DesignTokens.SpaceLoose)
        )
        Spacer(modifier = Modifier.width(DesignTokens.SpaceTight))
        Column(modifier = Modifier.weight(1f)) {
            Text(name, fontSize = DesignTokens.TypeBodySmall, fontWeight = FontWeight.Medium, fontFamily = family)
            Text(
                sample,
                fontSize = DesignTokens.TypeCaptionSmall,
                color = contentColor.copy(alpha = 0.65f),
                fontFamily = family,
                maxLines = 1
            )
        }
        trailing?.invoke()
    }
}
