package com.example.ui.comic

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.i18n.tr
import com.example.ui.components.LocalRenderQuality
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.mascot.MascotSpriteSheet
import com.example.ui.mascot.RoxyCelebrationImage
import com.example.ui.theme.AppFonts
import com.example.ui.wenku.PaperCrystal

/**
 * Roxy-themed transition page rendered between chapters and at the end of a comic.
 * Adapts to the active reader background (dark/gray/paper/white/dynamic) and honours
 * reduce-motion and minimal render quality flags.
 */
@Composable
internal fun ComicChapterTransitionPage(
    info: ComicChapterTransitionInfo,
    bgType: ComicBgType,
    direction: ComicDirection,
    verticalMode: Boolean,
    hasNextChapter: Boolean,
    hasToc: Boolean,
    onNextChapter: (() -> Unit)?,
    onOpenToc: (() -> Unit)?,
    onExit: () -> Unit,
    onToggleControls: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val lightBg = bgType == ComicBgType.WHITE || bgType == ComicBgType.PAPER
    val primaryText = if (lightBg) Color(0xFF231F1B) else Color(0xFFF3EFE8)
    val secondaryText = if (lightBg) Color(0xFF6B6258) else Color(0xFFBDB6AB)
    val cardColor = when (bgType) {
        ComicBgType.PAPER -> Color(0xF5F6EEE0)
        ComicBgType.WHITE -> Color(0xF7FFFFFF)
        ComicBgType.GRAY -> Color(0xEB2A2A2D)
        else -> Color(0xEB1B1B1F)
    }
    val cardBorder = if (lightBg) Color(0x22000000) else Color(0x26FFFFFF)
    val accent = when {
        info.nextTitle == null -> if (lightBg) Color(0xFFC47B2B) else Color(0xFFF2BE6B)
        info.skippedChapters > 0 -> if (lightBg) Color(0xFFC06A22) else Color(0xFFFFB76B)
        else -> if (lightBg) Color(0xFF2B7A72) else Color(0xFF7FD5C7)
    }
    val backdropColor = when (bgType) {
        ComicBgType.PAPER -> Color(0xFFEFE6D6)
        ComicBgType.WHITE -> Color(0xFFF6F5F2)
        ComicBgType.GRAY -> Color(0xFF1E1E20)
        else -> Color(0xFF0A0A0D)
    }
    val warningBg = if (lightBg) Color(0xFFFFF1E2) else Color(0xFF332316)
    val warningBorder = if (lightBg) Color(0xFFE5A462) else Color(0xFFB57232)
    val warningText = if (lightBg) Color(0xFF8A450A) else Color(0xFFFFCF96)

    val reduceMotion = LocalReduceMotion.current || LocalRenderQuality.current.minimal
    val bobOffset = if (reduceMotion) 0f else {
        val transition = rememberInfiniteTransition(label = "roxyTransitionBob")
        val value by transition.animateFloat(
            initialValue = -5f,
            targetValue = 5f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1900, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "roxyBobY",
        )
        value
    }

    val isEnd = !hasNextChapter || info.nextTitle == null
    val hasGap = !isEnd && info.skippedChapters > 0
    val arrowIcon = when {
        verticalMode || direction == ComicDirection.TTB -> Icons.Rounded.ArrowDownward
        direction == ComicDirection.RTL -> Icons.AutoMirrored.Rounded.ArrowBack
        else -> Icons.AutoMirrored.Rounded.ArrowForward
    }
    val swipeHint = when {
        verticalMode || direction == ComicDirection.TTB -> tr("继续上滑或点击按钮进入下一%s").format(tr(info.chapterNavLabel))
        direction == ComicDirection.RTL -> tr("继续向右滑或再次翻页进入下一%s").format(tr(info.chapterNavLabel))
        else -> tr("继续向左滑或再次翻页进入下一%s").format(tr(info.chapterNavLabel))
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(backdropColor)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onToggleControls,
            )
            .safeDrawingPadding()
            .padding(horizontal = 22.dp, vertical = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Roxy mascot hero with soft radial halo
            Box(
                modifier = Modifier
                    .size(136.dp)
                    .graphicsLayer { translationY = bobOffset * density },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(124.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.radialGradient(
                                colors = listOf(accent.copy(alpha = if (lightBg) 0.22f else 0.28f), Color.Transparent),
                            ),
                        ),
                )
                if (isEnd) {
                    RoxyCelebrationImage(
                        modifier = Modifier.size(118.dp),
                        contentDescription = tr("Roxy 庆祝读完"),
                    )
                } else {
                    Image(
                        painter = painterResource(
                            if (hasGap) MascotSpriteSheet.sadDrawable else MascotSpriteSheet.runDrawable,
                        ),
                        contentDescription = if (hasGap) tr("Roxy 提示跳章") else tr("Roxy 准备下一章"),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.size(116.dp),
                    )
                }
            }

            Surface(
                shape = PaperCrystal.Panel,
                color = cardColor,
                border = BorderStroke(0.75.dp, if (hasGap) warningBorder.copy(alpha = 0.65f) else cardBorder),
                shadowElevation = if (lightBg) 4.dp else 0.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    // Finished current chapter block
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                if (isEnd) Icons.Rounded.AutoAwesome else Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = accent,
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                text = tr("已读完"),
                                color = accent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Text(
                            text = info.currentTitle,
                            color = primaryText,
                            fontFamily = AppFonts.Serif,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (info.currentPageCount > 0) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = accent.copy(alpha = 0.14f),
                            ) {
                                Text(
                                    text = "${info.currentPageCount}P",
                                    color = accent,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                                )
                            }
                        }
                    }

                    // Skip warning banner when chapter numbers jump
                    if (hasGap) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = warningBg,
                            border = BorderStroke(0.75.dp, warningBorder.copy(alpha = 0.72f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    Icons.Rounded.WarningAmber,
                                    contentDescription = null,
                                    tint = warningText,
                                    modifier = Modifier.size(22.dp),
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = tr("跳过了 %d 章").format(info.skippedChapters),
                                        color = warningText,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        text = tr("可能是图源缺少这些章节，或被目录规则跳过"),
                                        color = warningText.copy(alpha = 0.88f),
                                        fontSize = 12.sp,
                                        lineHeight = 16.sp,
                                    )
                                }
                            }
                        }
                    }

                    if (isEnd) {
                        // Caught up / finished book feedback
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = accent.copy(alpha = 0.12f),
                            border = BorderStroke(0.5.dp, accent.copy(alpha = 0.34f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = if (info.isStandaloneBook) {
                                    tr("本册已全部读完 ～ Roxy 为你鼓掌")
                                } else {
                                    tr("后面没有啦 ～ 已经追到最新%s").format(tr(info.chapterNavLabel))
                                },
                                color = primaryText,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Medium,
                                textAlign = TextAlign.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                        ) {
                            if (hasToc && onOpenToc != null) {
                                OutlinedButton(
                                    onClick = onOpenToc,
                                    border = BorderStroke(0.75.dp, cardBorder),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = primaryText),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Rounded.FormatListBulleted,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(tr("目录"), maxLines = 1)
                                }
                            }
                            Button(
                                onClick = onExit,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = accent,
                                    contentColor = if (lightBg) Color.White else Color(0xFF1A1610),
                                ),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(tr("返回"), fontWeight = FontWeight.SemiBold, maxLines = 1)
                            }
                        }
                    } else {
                        // Next chapter connector
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(Modifier.weight(1f).height(0.75.dp).background(cardBorder))
                            Surface(
                                shape = CircleShape,
                                color = accent.copy(alpha = 0.16f),
                            ) {
                                Icon(
                                    arrowIcon,
                                    contentDescription = null,
                                    tint = accent,
                                    modifier = Modifier.padding(6.dp).size(16.dp),
                                )
                            }
                            Box(Modifier.weight(1f).height(0.75.dp).background(cardBorder))
                        }

                        // Next chapter block
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Text(
                                text = tr("下一%s").format(tr(info.chapterNavLabel)),
                                color = secondaryText,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = info.nextTitle.orEmpty(),
                                color = primaryText,
                                fontFamily = AppFonts.Serif,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (info.nextPageCount != null && info.nextPageCount > 0) {
                                Text(
                                    text = "${info.nextPageCount}P",
                                    color = secondaryText,
                                    fontSize = 11.sp,
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                        ) {
                            if (hasToc && onOpenToc != null) {
                                OutlinedButton(
                                    onClick = onOpenToc,
                                    border = BorderStroke(0.75.dp, cardBorder),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = primaryText),
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Rounded.FormatListBulleted,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(tr("目录"), maxLines = 1)
                                }
                            }
                            if (onNextChapter != null) {
                                Button(
                                    onClick = onNextChapter,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = accent,
                                        contentColor = if (lightBg) Color.White else Color(0xFF1A1610),
                                    ),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(
                                        tr("继续看下一%s").format(tr(info.chapterNavLabel)),
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }

                        Text(
                            text = swipeHint,
                            color = secondaryText.copy(alpha = 0.85f),
                            fontSize = 11.5.sp,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}
