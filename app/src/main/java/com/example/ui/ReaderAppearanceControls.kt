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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.*
import com.example.ui.components.pullOutClickable
import com.example.ui.design.DesignTokens
import com.example.ui.feedback.AppMotion
import com.example.ui.reader.readingGlass
import com.example.ui.theme.MintGold
import com.example.ui.theme.MintPrimary
import com.example.ui.theme.clickableWithFeedback
import com.example.ui.wenku.LocalWenkuDecorativeMotion
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.rememberWenkuAccessibility
import java.util.*

/** 阅读排版面板：主题预览数据（id 与阅读区 readerTheme 配置一致）。 */
internal data class ReaderThemePreview(
    val id: Int,
    val name: String,
    val bg: Color,
    val fg: Color,
    val textureRes: Int? = null,
)

/**
 * 阅读排版面板：主题预览卡。
 * 直接用该主题的真实底色/纸纹/文字色渲染一小段中文示例，选中态为克制的主色描边 + 角标。
 */
@Composable
internal fun ReaderThemePreviewCard(
    preview: ReaderThemePreview,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    showBleed: Boolean = false,
) {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val textureBrush = remember(context, preview.textureRes, density) {
        val resId = preview.textureRes ?: return@remember null
        val bmp = com.example.ui.reader.PaperTextures.paperBitmap(context, resId) ?: return@remember null
        val scale = (density / 2.6f).coerceIn(0.65f, 1.5f)
        val shader = android.graphics.BitmapShader(
            bmp,
            android.graphics.Shader.TileMode.REPEAT,
            android.graphics.Shader.TileMode.REPEAT,
        ).apply {
            setLocalMatrix(android.graphics.Matrix().apply { setScale(scale, scale) })
        }
        ShaderBrush(shader)
    }
    val bleedBitmap = remember(context, showBleed, preview.textureRes) {
        if (showBleed && preview.textureRes != null) {
            com.example.ui.reader.PaperTextures.bleedBitmap(context)
        } else null
    }
    val borderColor by animateColorAsState(
        if (selected) MintPrimary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
        animationSpec = AppMotion.press(),
        label = "themePreviewBorder",
    )
    Surface(
        onClick = onClick,
        shape = PaperCrystal.Inset,
        color = preview.bg,
        border = BorderStroke(if (selected) 1.5.dp else 0.5.dp, borderColor),
        modifier = modifier.height(66.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    textureBrush?.let { drawRect(it) }
                    bleedBitmap?.let { bmp ->
                        val dark = com.example.ui.reader.isDarkReaderTheme(preview.id, preview.bg)
                        val tint = if (dark) Color.Black else Color(0xFF28221A)
                        val alpha = if (dark) 0.45f else 0.065f
                        drawImage(
                            image = bmp,
                            srcOffset = androidx.compose.ui.unit.IntOffset(30, 80),
                            srcSize = androidx.compose.ui.unit.IntSize(
                                (bmp.width - 60).coerceAtLeast(1),
                                (bmp.height / 4).coerceAtLeast(1),
                            ),
                            dstOffset = androidx.compose.ui.unit.IntOffset.Zero,
                            dstSize = androidx.compose.ui.unit.IntSize(
                                size.width.toInt().coerceAtLeast(1),
                                size.height.toInt().coerceAtLeast(1),
                            ),
                            alpha = alpha,
                            colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(
                                tint,
                                androidx.compose.ui.graphics.BlendMode.SrcIn,
                            ),
                        )
                    }
                }
                .padding(horizontal = 9.dp, vertical = 7.dp)
        ) {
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
    val shape = PaperCrystal.Control
    Surface(
        shape = shape,
        color = Color.Transparent,
        border = if (selected) BorderStroke(0.75.dp, MintPrimary.copy(alpha = 0.72f)) else null,
        modifier = modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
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
    val rowBg by animateColorAsState(
        if (selected) MintPrimary.copy(alpha = 0.10f) else Color.Transparent,
        animationSpec = AppMotion.press(),
        label = "fontOptionBg",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .background(rowBg, PaperCrystal.Control)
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
