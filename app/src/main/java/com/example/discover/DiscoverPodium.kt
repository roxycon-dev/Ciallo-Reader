package com.example.discover

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.request.ImageRequest
import com.example.data.favorite.favoriteKey
import com.example.god.FoilSurface
import com.example.god.GodTilt
import com.example.god.godFoil
import com.example.god.rememberGodTilt
import com.example.source.BookSource
import com.example.ui.components.CatalogAnchor
import com.example.ui.components.pullOutCombinedClickable
import com.example.ui.feedback.HapticKind
import com.example.ui.feedback.rememberAppHaptics
import com.example.ui.theme.AppFonts
import com.example.ui.wenku.*

/** A single sweep on entry, then hand the same cached foil mask to the real motion sensor. */
@Composable
private fun rememberPodiumLight(enabled: Boolean): GodTilt {
    val tilt = rememberGodTilt(enabled)
    if (!enabled) return tilt
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val sweep = remember(lifecycle) { GodTilt().apply { x = -8f } }
    var landed by remember(lifecycle) { mutableStateOf(false) }
    LaunchedEffect(sweep) {
        lifecycle.awaitPaneSelection()
        animate(0f, 1f, animationSpec = tween(780, easing = LinearOutSlowInEasing)) { progress, _ ->
            sweep.x = if (progress < .65f) -8f + 16f * progress / .65f
            else 8f + (tilt.x - 8f) * ((progress - .65f) / .35f)
            sweep.y = tilt.y * progress
        }
        landed = true
    }
    return if (landed) tilt else sweep
}

/** 02 / 01 / 03 all remain ordinary catalogue entries; the visual order never indexes the query. */
@Composable
internal fun DiscoverRankingPodium(
    rows: List<DiscoverWork>,
    favoriteKeys: Set<String>,
    activeKey: String?,
    source: (String) -> BookSource?,
    requests: LruCache<String, ImageRequest>,
    resumeCount: Int,
    onOpen: (DiscoverWork, CatalogAnchor) -> Unit,
    onFollow: (DiscoverWork, Boolean) -> Unit,
    onMenu: (DiscoverWork, Rect) -> Unit,
    wide: Boolean = false,
) {
    val effects = discoverEffectsEnabled()
    val light = rememberPodiumLight(effects)
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.fillMaxWidth().testTag("discover_podium").clip(PaperCrystal.Floating)
            .background(colors.surface.copy(alpha = .87f)).crystalRim(PaperCrystal.Floating),
        contentAlignment = Alignment.TopCenter,
    ) {
        Row(
            Modifier.widthIn(max = if (wide) 840.dp else 600.dp).fillMaxWidth().padding(horizontal = 9.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (rank in if (wide) listOf(1, 2, 3) else listOf(2, 1, 3)) {
                val work = rows[rank - 1]
                key(work.key) {
                    WenkuReflowItem(
                        key = work.key, order = rank - 1,
                        modifier = Modifier.weight(if (rank == 1) 1.31f else 1f)
                            .padding(top = if (wide) 0.dp else when (rank) { 1 -> 0.dp; 2 -> 23.dp; else -> 35.dp }),
                    ) {
                        DiscoverMedallist(
                            work, rank, light, effects, source(work.book.sourceId), requests, resumeCount,
                            work.variants.any { favoriteKey(it.book.sourceId, it.book.id) in favoriteKeys },
                            activeKey == work.key, onOpen, onFollow, onMenu, wide,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DiscoverMedallist(
    work: DiscoverWork, rank: Int, light: GodTilt, effects: Boolean, source: BookSource?,
    requests: LruCache<String, ImageRequest>, resumeCount: Int, followed: Boolean, active: Boolean,
    onOpen: (DiscoverWork, CatalogAnchor) -> Unit, onFollow: (DiscoverWork, Boolean) -> Unit,
    onMenu: (DiscoverWork, Rect) -> Unit,
    wide: Boolean = false,
) {
    val book = work.book
    val face = remember(book.sourceId, book.id, book.cover) { CatalogAnchor() }
    val anchor = remember { arrayOfNulls<LayoutCoordinates>(1) }
    var pixels by remember(face) { mutableStateOf<Bitmap?>(null) }
    val color = rememberCoverAtmosphere(work.key, pixels, Color(coverCloth(book.title)))
    val medal = DiscoverMedals[rank - 1]
    val haptics = rememberAppHaptics()
    val shape = PaperCrystal.BookShape // GodFoil.Jacket's outer edge
    val metal = remember(medal) {
        Brush.linearGradient(listOf(medal, PaperCrystal.WarmWhite, medal, PaperCrystal.coverShadow(medal)))
    }
    val stamp = remember(medal) {
        Brush.horizontalGradient(listOf(medal, PaperCrystal.WarmWhite, medal))
    }
    Column(
        Modifier.fillMaxWidth().testTag("discover_podium_$rank").semantics { traversalIndex = rank.toFloat() }
            .wenkuReveal(rank - 1).discoverFocus(active, PaperCrystal.Small, color)
            .onGloballyPositioned { anchor[0] = it }
            .pullOutCombinedClickable(
                role = Role.Button, interactionSource = remember { MutableInteractionSource() }, indication = null,
                onClick = { onOpen(work, face) },
                onLongClick = {
                    anchor[0]?.takeIf { it.isAttached }?.let {
                        onMenu(work, it.boundsInWindow())
                        haptics.perform(HapticKind.MEDIUM)
                    }
                },
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.fillMaxWidth().then(if (wide) Modifier.height(if (rank == 1) 144.dp else 116.dp) else Modifier.aspectRatio(.74f))
                .drawWithCache {
                    val radius = maxOf(size.width * .92f, 1f)
                    val center = Offset(size.width * .5f, size.height * .5f)
                    val halo = Brush.radialGradient(
                        listOf(color.copy(alpha = .52f), color.copy(alpha = 0f)), center, radius)
                    onDrawBehind { drawCircle(halo, radius) }
                }
                .godFoil(light, FoilSurface.Jacket, reduceMotion = !effects)
                .clip(shape).background(metal).padding(if (rank == 1) 2.5.dp else 1.8.dp),
        ) {
            // Landscape cells are wide but intentionally short. Size the registered
            // face from the decoded artwork, not from the medal cell, so the same
            // whole face is used for display and for the detail transition.
            val artworkRatio = pixels?.let { it.width.toFloat() / it.height } ?: .74f
            val artwork = if (wide) {
                Modifier.align(Alignment.Center).aspectRatio(artworkRatio, matchHeightConstraintsFirst = true)
            } else Modifier.fillMaxSize()
            Cover(book, artwork.clip(PaperCrystal.concentric(9.dp, 2.dp)), null, false,
                null, null, source, requests, resumeCount, coverAnchor = face, onPixels = { pixels = it },
                contentScale = if (wide) ContentScale.Fit else ContentScale.Crop)
            FollowButton(followed, true, Modifier.align(Alignment.TopEnd)) {
                onFollow(work, !followed)
            }
            Text(
                rank.toString().padStart(2, '0'),
                Modifier.align(Alignment.BottomStart).background(stamp, RoundedCornerShape(topEnd = 7.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                color = Color(0xFF282215), fontSize = 13.sp, fontFamily = FontFamily.Monospace,
                style = TextStyle(fontFeatureSettings = "tnum", shadow = Shadow(
                    PaperCrystal.WarmWhite, Offset(0f, 1f), .6f)),
                maxLines = 1, fontWeight = FontWeight.Bold,
            )
        }
        Text(
            book.title, Modifier.padding(top = 8.dp), fontFamily = AppFonts.Serif,
            fontSize = if (rank == 1) 15.sp else 13.sp, lineHeight = if (rank == 1) 19.sp else 17.sp,
            color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
}
