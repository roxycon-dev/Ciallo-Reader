package com.example.god

import com.example.ui.theme.AppFonts

import com.example.ui.components.pullOutClickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.key
import com.example.ui.components.LocalRenderQuality
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuMorphText
import com.example.ui.wenku.rememberWenkuAccessibility
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/**
 * 三种陈列共用数据和交互，但每种都用独立、清晰的空间结构：
 * 编排式榜单 / 中央唱片陈列 / 双列相纸收藏墙。
 */

@Composable
internal fun GodPodiumStyle(
    items: List<GodMomentItem>,
    compact: Boolean,
    tilt: GodTilt,
    reduceMotion: Boolean,
    interactions: GodRankingInteractions,
    onItemClick: (GodMomentEntity) -> Unit,
) {
    if (items.isEmpty()) return
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (maxWidth >= 640.dp) 2 else 1
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            GodPodiumTopThree(items, compact, tilt, reduceMotion, interactions, onItemClick)
            items.drop(3).chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { item ->
                        GodItemCard(
                            moment = item.entity,
                            reduceMotion = reduceMotion,
                            interactions = interactions,
                            onItemClick = onItemClick,
                            modifier = Modifier.weight(1f),
                        ) { _ ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(PaperCrystal.Control)
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.30f))
                                    .border(
                                        0.5.dp,
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f),
                                        PaperCrystal.Control,
                                    )
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text(
                                    "${item.rank.toString().padStart(2, '0')}",
                                    color = GodGold.LightEnd,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(item.entity.effectiveTitle(), fontFamily = AppFonts.Serif, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        item.entity.bookTitle,
                                        fontFamily = AppFonts.Serif,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                    )
                                    if (item.entity.note.isNotBlank()) {
                                        Text(
                                            item.entity.note,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontSize = 10.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.pullOutClickable { interactions.noteFor = item.entity },
                                        )
                                    }
                                }
                                Text("${item.entity.rating} ★", color = GodGold.LightEnd, fontSize = 12.sp)
                            }
                        }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** 真正的高低台座：第二名 / 第一名 / 第三名，封面与名次跟随台座高度。 */
@Composable
private fun GodPodiumTopThree(
    items: List<GodMomentItem>,
    compact: Boolean,
    tilt: GodTilt,
    reduceMotion: Boolean,
    interactions: GodRankingInteractions,
    onItemClick: (GodMomentEntity) -> Unit,
) {
    val dark = godIsDark()
    val tablet = com.example.ui.adaptive.rememberWindowPosture().isTablet
    val order = if (items.size >= 3) listOf(1, 0, 2) else items.indices.toList()
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            order.forEach { index ->
                val item = items[index]
                val winner = item.rank == 1
                val accent = when (item.rank) {
                    1 -> Color(0xFFD6AC62)
                    2 -> Color(0xFFADB6C0)
                    else -> Color(0xFFC49A7A)
                }
                val stone = when (item.rank) {
                    1 -> if (dark) Color(0xFF4A3E2D) else Color(0xFFECE1C9)
                    2 -> if (dark) Color(0xFF3E3D3A) else Color(0xFFE5E4DF)
                    else -> if (dark) Color(0xFF493C34) else Color(0xFFE8DAD0)
                }
                GodItemCard(
                    moment = item.entity,
                    reduceMotion = reduceMotion,
                    interactions = interactions,
                    onItemClick = onItemClick,
                    modifier = Modifier.weight(if (winner) 1.12f else 1f),
                ) { _ ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier
                                .width(if (tablet) { if (winner) 128.dp else 108.dp } else if (winner) 105.dp else 88.dp)
                                .aspectRatio(GodCoverEngine.COVER_RATIO)
                                .graphicsLayer {
                                    translationX = if (reduceMotion) 0f else tilt.x * (if (winner) .34.dp else .17.dp).toPx()
                                }
                                .shadow(6.dp, PaperCrystal.BookShape)
                                .clip(PaperCrystal.BookShape)
                                .then(if (winner) Modifier.godFoil(tilt, FoilSurface.Jacket, reduceMotion) else Modifier),
                        ) {
                            GodCoverImage(item.entity, Modifier.fillMaxSize())
                        }
                        Spacer(Modifier.height(7.dp))
                        Text(
                            item.entity.effectiveTitle(),
                            fontFamily = AppFonts.Serif,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = if (winner) 11.sp else 10.sp,
                            fontWeight = if (winner) FontWeight.SemiBold else FontWeight.Medium,
                            minLines = 2, maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            lineHeight = 14.sp,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 30.dp),
                        )
                        Text(
                            "${item.entity.rating} ★",
                            color = accent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(8.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(
                                    min = when (item.rank) {
                                        1 -> if (compact) 76.dp else 98.dp
                                        2 -> if (compact) 50.dp else 66.dp
                                        else -> if (compact) 38.dp else 52.dp
                                    },
                                )
                                .clip(RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp))
                                .background(
                                    Brush.verticalGradient(
                                        listOf(stone, stone.copy(alpha = 0.78f)),
                                    ),
                                )
                                .border(
                                    0.5.dp,
                                    accent.copy(alpha = if (dark) 0.45f else 0.58f),
                                    RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp),
                                )
                                .then(if (winner) Modifier.godFoil(tilt, FoilSurface.Pedestal, reduceMotion) else Modifier)
                                // Let the number grow with font scale without flattening the podium.
                                .padding(vertical = when (item.rank) {
                                    1 -> 16.dp
                                    2 -> 8.dp
                                    else -> 2.dp
                                }),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                "${item.rank}",
                                color = if (dark) accent else Color(0xFF594936),
                                fontSize = if (winner) 30.sp else 24.sp,
                                fontWeight = FontWeight.Light,
                            )
                        }
                    }
                }
            }
        }
        items.firstOrNull()?.entity?.takeIf { it.note.isNotBlank() }?.let { leader ->
            Spacer(Modifier.height(8.dp))
            Text(
                leader.note,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.28f), PaperCrystal.Control)
                    .border(
                        0.5.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                        PaperCrystal.Control,
                    )
                    .pullOutClickable { interactions.noteFor = leader }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
    }
}

/** Signed distance, not just offsetFraction: a pager swaps its current page at
 * ±0.5. The jacket and record must not jump when that integer changes. */
@JvmInline
internal value class VinylPose private constructor(private val f: Float) {
    private val distance get() = kotlin.math.abs(f)
    val exposure get() = .35f * (1f - distance)
    val rotation get() = -108f * f
    val scale get() = 1f - .15f * distance
    val yaw get() = 12f * f

    companion object {
        fun at(current: Int, fraction: Float, page: Int, reduce: Boolean): VinylPose =
            VinylPose(if (reduce || !fraction.isFinite()) 0f
                else ((current - page) + fraction).coerceIn(-1f, 1f))
    }
}

@Composable
internal fun GodVinylStyle(
    items: List<GodMomentItem>,
    compact: Boolean,
    tilt: GodTilt,
    reduceMotion: Boolean,
    interactions: GodRankingInteractions,
    onItemClick: (GodMomentEntity) -> Unit,
) {
    if (items.isEmpty()) return
    val pager = rememberPagerState { items.size }
    val scope = rememberCoroutineScope()
    val selected = items[pager.currentPage.coerceIn(items.indices)]
    val still = reduceMotion || !LocalRenderQuality.current.decorativeEffects ||
        !rememberWenkuAccessibility().decorativeMotion
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
    val exhibitHeight = if (compact) 228.dp else 282.dp

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // Let adjacent sleeves peek even on a 320dp phone. The perspective
            // layer retracts a side assembly to ~62% of a page; overlap only
            // the empty margins, never the artwork or its tap targets.
            val available = if (items.size > 1) maxWidth * .80f else maxWidth
            val pageWidth = minOf(available, if (compact) 220.dp else 260.dp)
            val sleeveWidth = minOf(pageWidth * .73f, if (compact) 152.dp else 190.dp)
            val disc = sleeveWidth * .78f
            val side = (maxWidth - pageWidth) / 2
            HorizontalPager(
                state = pager,
                pageSize = PageSize.Fixed(pageWidth),
                pageSpacing = if (still || items.size == 1) 0.dp else pageWidth * -.16f,
                contentPadding = PaddingValues(horizontal = side),
                modifier = Modifier.fillMaxWidth().height(exhibitHeight).testTag("god_vinyl_pager"),
            ) { page ->
                val item = items[page]
                fun pose() = VinylPose.at(pager.currentPage, pager.currentPageOffsetFraction, page, still)
                // One perspective layer keeps the grooves and jacket coplanar. The
                // full assembly stays centred as the visible part of the disc shrinks.
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Box(
                        modifier = Modifier.width(sleeveWidth + disc * .35f).fillMaxHeight()
                            .graphicsLayer {
                                val frame = pose()
                                scaleX = frame.scale
                                scaleY = frame.scale
                                rotationY = direction * frame.yaw
                                cameraDistance = 10f * size.width
                                translationX = direction * disc.toPx() * (.35f - frame.exposure) / 2f
                            },
                    ) {
                        GodRecordDisc(
                            tilt = tilt, reduceMotion = still,
                            modifier = Modifier.align(Alignment.CenterEnd).size(disc)
                                .graphicsLayer {
                                    val frame = pose()
                                    translationX = direction * size.width * (frame.exposure - .35f)
                                    rotationZ = direction * frame.rotation
                                },
                        )
                        GodItemCard(
                            moment = item.entity,
                            reduceMotion = still,
                            // Dragging the cover belongs to HorizontalPager, not the
                            // card's two-axis tilt recognizer. Keep the tap and menu.
                            allowDragTilt = false,
                            interactions = interactions,
                            onItemClick = onItemClick,
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .testTag("god_vinyl_sleeve_$page")
                                .width(sleeveWidth)
                                .aspectRatio(GodCoverEngine.COVER_RATIO)
                                .shadow(8.dp, PaperCrystal.Control, clip = false),
                            onTap = {
                                if (page == pager.currentPage) onItemClick(item.entity)
                                else scope.launch {
                                    if (still) pager.scrollToPage(page) else pager.animateScrollToPage(page)
                                }
                            },
                        ) { _ ->
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(PaperCrystal.Control)
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                            ) {
                                GodCoverImage(item.entity, Modifier.fillMaxSize())
                                Text(
                                    "${item.rank.toString().padStart(2, '0')}",
                                    modifier = Modifier
                                        .align(Alignment.TopStart)
                                        .padding(9.dp)
                                        .background(Color(0xC11C1B1A), PaperCrystal.Micro)
                                        .padding(horizontal = 7.dp, vertical = 3.dp),
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }
        }
        // 细搁板代替大面积玻璃和倒影。
        Box(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .height(2.dp)
                .background(GodGold.LightMid.copy(alpha = 0.32f)),
        )
        Spacer(Modifier.height(14.dp))
        // Discard previous text immediately on a membership/re-lock change.
        val title = selected.entity.effectiveTitle()
        val canMorph = !still && title.length <= 512 && title.none { it.isSurrogate() }
        key(items, canMorph) {
            WenkuMorphText(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(fontFamily = AppFonts.Serif),
                color = MaterialTheme.colorScheme.onSurface,
                morphOnChange = canMorph,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(5.dp))
        GodStarsReadonly(selected.entity.rating, starSize = 14.dp)
        Spacer(Modifier.height(5.dp))
        Text(
            "${selected.entity.bookTitle}  ·  ${pager.currentPage + 1} / ${items.size}",
            fontFamily = AppFonts.Serif,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 11.sp,
            maxLines = 1,
        )
        if (selected.entity.note.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                selected.entity.note,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.pullOutClickable { interactions.noteFor = selected.entity },
            )
        }
    }
}

@Composable
internal fun GodPolaroidStyle(
    items: List<GodMomentItem>,
    compact: Boolean,
    tilt: GodTilt,
    reduceMotion: Boolean,
    interactions: GodRankingInteractions,
    onItemClick: (GodMomentEntity) -> Unit,
) {
    if (items.isEmpty()) return
    val dark = godIsDark()
    val wall = if (dark) Color(0xFF232321) else Color(0xFFF1EDE6)
    val paper = if (dark) Color(0xFFF2EFEA) else Color.White
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = maxOf(2, (maxWidth / 210.dp).toInt())
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(PaperCrystal.Card)
                .background(wall)
                .border(
                    0.5.dp,
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (dark) 0.25f else 0.35f),
                    PaperCrystal.Card,
                )
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(13.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "MOMENT WALL",
                    color = if (dark) Color(0xFFE5D1AD) else Color(0xFF705F49),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 1.7.sp,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    "${items.size} FRAMES",
                    color = if (dark) Color(0xFFB9AD9C) else Color(0xFF8E8172),
                    fontSize = 10.sp,
                )
            }
            items.chunked(columns).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    pair.forEach { item ->
                        GodItemCard(
                            moment = item.entity,
                            reduceMotion = reduceMotion,
                            interactions = interactions,
                            onItemClick = onItemClick,
                            modifier = Modifier
                                .weight(1f)
                                .graphicsLayer {
                                    translationX = if (reduceMotion) 0f else tilt.x * .2.dp.toPx()
                                }
                                .shadow(4.dp, PaperCrystal.concentric(8.dp, 4.dp), clip = false),
                        ) { _ ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(PaperCrystal.concentric(8.dp, 4.dp))
                                    .background(paper)
                                    .godFoil(tilt, FoilSurface.Photograph, reduceMotion)
                                    .padding(7.dp),
                            ) {
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(GodCoverEngine.COVER_RATIO)
                                        .clip(PaperCrystal.concentric(6.dp, 4.dp)),
                                ) {
                                    GodCoverImage(item.entity, Modifier.fillMaxSize())
                                    Text(
                                        "${item.rank.toString().padStart(2, '0')}",
                                        modifier = Modifier
                                            .align(Alignment.TopStart)
                                            .padding(6.dp)
                                            .background(Color(0xB922201E), PaperCrystal.concentric(8.dp, 4.dp))
                                            .padding(horizontal = 6.dp, vertical = 2.dp),
                                        color = Color.White,
                                        fontSize = 10.sp,
                                    )
                                }
                                Spacer(Modifier.height(9.dp))
                                Text(
                                    item.entity.effectiveTitle(),
                                    fontFamily = AppFonts.Serif,
                                    color = Color(0xFF302C27),
                                    fontSize = if (columns > 2) 13.sp else 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "${item.entity.rating} ★  ·  ${item.entity.bookTitle}",
                                    fontFamily = AppFonts.Serif,
                                    color = Color(0xFF8C7250),
                                    fontSize = if (columns > 2) 11.sp else 9.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (item.entity.note.isNotBlank()) {
                                    Spacer(Modifier.height(3.dp))
                                    Text(
                                        item.entity.note,
                                        color = Color(0xFF786E62),
                                        fontSize = if (columns > 2) 11.sp else 9.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.pullOutClickable { interactions.noteFor = item.entity },
                                    )
                                }
                                Spacer(Modifier.height(5.dp))
                            }
                        }
                    }
                    repeat(columns - pair.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}
