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
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.i18n.tr
import com.example.ui.components.LocalRenderQuality
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.mascot.MascotSpriteSheet
import com.example.ui.mascot.RoxyCelebrationImage
import com.example.ui.theme.AppFonts

/**
 * Minimal, Mihon-inspired chapter transition / end-of-comic page with a subtle Roxy companion.
 *
 * Intentionally carries NO extra buttons or modal chrome so reading flow and muscle memory stay
 * unbroken: taps and swipes are handled identically to every other page via [onTap] (or by the
 * parent `LazyColumn` when [verticalMode] is true).
 */
@Composable
internal fun ComicChapterTransitionPage(
    info: ComicChapterTransitionInfo,
    bgType: ComicBgType,
    verticalMode: Boolean,
    hasNextChapter: Boolean,
    onTap: ((Offset, Size) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val lightBg = bgType == ComicBgType.WHITE || bgType == ComicBgType.PAPER
    val primaryText = if (lightBg) Color(0xFF231F1B) else Color(0xFFF3EFE8)
    val secondaryText = if (lightBg) Color(0xFF6B6258) else Color(0xFFAFA89D)
    val backdropColor = when (bgType) {
        ComicBgType.PAPER -> Color(0xFFEFE6D6)
        ComicBgType.WHITE -> Color(0xFFF6F5F2)
        ComicBgType.GRAY -> Color(0xFF1E1E20)
        else -> Color(0xFF0A0A0D)
    }
    val outlineColor = if (lightBg) Color(0x33231F1B) else Color(0x38F3EFE8)
    val subtleSurface = if (lightBg) Color(0x0A000000) else Color(0x0FFFFFFF)
    val warningBorder = if (lightBg) Color(0x99C06A22) else Color(0x99FFB76B)
    val warningBg = if (lightBg) Color(0x14C06A22) else Color(0x18FFB76B)
    val warningTint = if (lightBg) Color(0xFF9C4E12) else Color(0xFFFFC98A)

    val reduceMotion = LocalReduceMotion.current || LocalRenderQuality.current.minimal
    val bobOffset = if (reduceMotion) 0f else {
        val transition = rememberInfiniteTransition(label = "roxyTransitionBob")
        val value by transition.animateFloat(
            initialValue = -2.5f,
            targetValue = 2.5f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2100, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "roxyBobY",
        )
        value
    }

    val isEnd = !hasNextChapter || info.nextTitle == null
    val hasGap = !isEnd && info.skippedChapters > 0
    val latestOnTap by rememberUpdatedState(onTap)

    val currentLine = if (info.currentPageCount > 0) {
        "${info.currentTitle}（${info.currentPageCount}P）"
    } else {
        info.currentTitle
    }
    val nextLine = info.nextTitle?.let { next ->
        if (info.nextPageCount != null && info.nextPageCount > 0) "$next（${info.nextPageCount}P）" else next
    }

    val tapModifier = if (onTap != null) {
        Modifier.pointerInput(Unit) {
            detectTapGestures { pos ->
                latestOnTap?.invoke(pos, Size(size.width.toFloat(), size.height.toFloat()))
            }
        }
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(backdropColor)
            .then(tapModifier)
            .safeDrawingPadding()
            .padding(horizontal = 28.dp, vertical = 20.dp),
        // Upper-center focal point matches where the reader's gaze expects the next page.
        contentAlignment = if (verticalMode) Alignment.Center else BiasAlignment(0f, -0.14f),
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 312.dp)
                .fillMaxWidth(),
            horizontalAlignment = Alignment.Start,
        ) {
            // Compact Roxy companion row
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(bottom = 14.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(if (isEnd) 60.dp else 52.dp)
                        .graphicsLayer { translationY = bobOffset * density },
                    contentAlignment = Alignment.Center,
                ) {
                    if (isEnd) {
                        RoxyCelebrationImage(
                            modifier = Modifier.fillMaxSize(),
                            contentDescription = tr("Roxy 庆祝读完"),
                        )
                    } else {
                        Image(
                            painter = painterResource(
                                if (hasGap) MascotSpriteSheet.sadDrawable else MascotSpriteSheet.runDrawable,
                            ),
                            contentDescription = if (hasGap) tr("Roxy 提示跳章") else tr("Roxy 准备下一章"),
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                Text(
                    text = when {
                        isEnd -> tr("Roxy · 全部读完")
                        hasGap -> tr("Roxy · 发现跳章")
                        else -> tr("Roxy · 准备下一%s").format(tr(info.chapterNavLabel))
                    },
                    color = if (hasGap) warningTint else secondaryText.copy(alpha = 0.85f),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // Finished chapter
            Text(
                text = tr("已读完："),
                color = secondaryText,
                fontSize = 13.5.sp,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = currentLine,
                color = primaryText,
                fontFamily = AppFonts.Serif,
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 27.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            // Optional skipped-chapter notice
            if (hasGap) {
                Spacer(Modifier.height(16.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = warningBg,
                    border = BorderStroke(0.75.dp, warningBorder),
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
                            tint = warningTint,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = tr("跳过了 %d 章，可能是图源没有这些章节，或被筛选规则排除了")
                                .format(info.skippedChapters),
                            color = primaryText.copy(alpha = 0.92f),
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                        )
                    }
                }
            }

            Spacer(Modifier.height(18.dp))

            if (isEnd || nextLine == null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = subtleSurface,
                    border = BorderStroke(0.75.dp, outlineColor),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            Icons.Outlined.Info,
                            contentDescription = null,
                            tint = secondaryText,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = if (info.isStandaloneBook) tr("本册已全部读完") else tr("后面没有啦"),
                            color = primaryText,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            } else {
                Text(
                    text = tr("下一%s：").format(tr(info.chapterNavLabel)),
                    color = secondaryText,
                    fontSize = 13.5.sp,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = nextLine,
                    color = primaryText,
                    fontFamily = AppFonts.Serif,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 27.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
