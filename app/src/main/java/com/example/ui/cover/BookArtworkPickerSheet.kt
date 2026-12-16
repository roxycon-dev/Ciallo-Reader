package com.example.ui.cover

import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.Book
import com.example.data.CoverInfo
import com.example.data.CoverTarget
import com.example.god.GodCoverEngine
import com.example.i18n.pageOf
import com.example.i18n.tr
import com.example.source.BookSource
import com.example.source.SourceManager
import com.example.ui.feedback.LocalHapticsEnabled
import com.example.ui.wenku.BookCoverFrame
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuActionSheet
import com.example.ui.wenku.WenkuMotion
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuTextButton
import com.example.ui.wenku.rememberWenkuAccessibility
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

internal data class ArtworkPlanStamp(
    val info: CoverInfo,
    val allowed: List<Book>,
    val online: BookSource?,
    val revision: Int,
)

/** Scoped to one edit request, not the drawer composition that crop temporarily replaces. */
internal class BookArtworkPickerState {
    var selectedKey by mutableStateOf<String?>(null)
    var selecting by mutableStateOf(false)
    var revision by mutableIntStateOf(0)
        private set
    val chapterList = LazyListState()
    private val gridPositions = LinkedHashMap<String, LazyGridState>(12, .75f, true)
    internal var cachedPlan: Pair<ArtworkPlanStamp, ArtworkPlan>? = null
    internal var cachedPages: Triple<ArtworkPlanStamp, String, List<BookArtwork>>? = null

    fun gridFor(section: String): LazyGridState {
        val position = gridPositions.getOrPut(section) { LazyGridState() }
        if (gridPositions.size > 12) gridPositions.remove(gridPositions.keys.first())
        return position
    }

    fun retry() {
        cachedPlan = null
        cachedPages = null
        revision++
    }
}

@Composable
internal fun rememberBookArtworkPickerState() = remember { BookArtworkPickerState() }

private sealed interface PickerLoad<out T> {
    data object Loading : PickerLoad<Nothing>
    data object Failed : PickerLoad<Nothing>
    data class Ready<T>(val value: T) : PickerLoad<T>
}

@Composable
internal fun BookArtworkPickerSheet(
    info: CoverInfo,
    sources: SourceManager,
    state: BookArtworkPickerState,
    onDismiss: () -> Unit,
    onPick: (CoverSource, Book?) -> Unit,
) {
    val context = LocalContext.current
    val editor = LocalBookCoverEditor.current
    if (!editor.canOpen(info.target)) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    val onlineSources by sources.availableSources.collectAsState()
    val onlineId = (info.target as? CoverTarget.Favorite)?.favorite?.sourceId
    val stamp = ArtworkPlanStamp(
        info, allowedCoverArtworkBooks(info, editor::canOpen),
        onlineSources.firstOrNull { it.id == onlineId }, state.revision,
    )
    val galleryTitle = if (coverArtworkIsNovel(info, sources)) tr("从书内插图选取") else tr("从漫画页选取")
    val chooseTitle = tr("选择章节")
    val reduceMotion = rememberWenkuAccessibility().reduceMotion

    WenkuActionSheet(
        title = if (state.selecting) chooseTitle else galleryTitle,
        onDismiss = {
            state.selecting = false
            onDismiss()
        },
        scrollable = false,
    ) {
        key(stamp) {
            val cached = state.cachedPlan?.takeIf { it.first == stamp }?.second
            val plan by produceState<PickerLoad<ArtworkPlan>>(
                cached?.let { PickerLoad.Ready(it) } ?: PickerLoad.Loading,
            ) {
                if (cached != null) return@produceState
                try {
                    val next = coverArtworkPlan(context, info, stamp.allowed, sources, editor::canOpen)
                    currentCoroutineContext().ensureActive()
                    state.cachedPlan = stamp to next
                    value = PickerLoad.Ready(next)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    value = PickerLoad.Failed
                }
            }
            when (val current = plan) {
                PickerLoad.Loading -> ArtworkLoading(reduceMotion)
                PickerLoad.Failed -> ArtworkEmpty(tr("图片加载失败"), state::retry)
                is PickerLoad.Ready -> {
                    val sections = current.value.sections
                    val selectedSection = sections.firstOrNull { it.key == state.selectedKey }
                        ?: sections.firstOrNull { it.key == current.value.initial }
                        ?: sections.firstOrNull()
                    if (selectedSection == null) {
                        ArtworkEmpty(tr("没有可用的图片"), state::retry)
                    } else if (state.selecting && sections.size > 1) {
                        LazyColumn(
                            Modifier.fillMaxWidth().heightIn(max = 460.dp),
                            state = state.chapterList,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(sections, key = { it.key }) { section ->
                                val active = section.key == selectedSection.key
                                WenkuTextButton(
                                    text = section.title,
                                    onClick = {
                                        state.selectedKey = section.key
                                        state.selecting = false
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                        .testTag("cover-artwork-chapter-${section.key}")
                                        .semantics { selected = active },
                                    selected = active,
                                )
                            }
                        }
                    } else {
                        if (sections.size > 1) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    selectedSection.title,
                                    Modifier.weight(1f).padding(end = 8.dp),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                WenkuTextButton(
                                    text = chooseTitle,
                                    onClick = { state.selecting = true },
                                    modifier = Modifier.testTag("cover-artwork-chapters"),
                                    compact = true,
                                )
                            }
                        }
                        key(selectedSection.key) {
                            ArtworkGrid(stamp, selectedSection, state, reduceMotion) { item ->
                                if (editor.canOpen(info.target) &&
                                    (item.sourceBook == null || editor.canOpen(CoverTarget.Shelf(item.sourceBook)))) {
                                    state.selectedKey = selectedSection.key
                                    onPick(item.source, item.sourceBook)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.ArtworkGrid(
    stamp: ArtworkPlanStamp,
    section: ArtworkSection,
    state: BookArtworkPickerState,
    reduceMotion: Boolean,
    onPick: (BookArtwork) -> Unit,
) {
    val cached = state.cachedPages?.takeIf { it.first == stamp && it.second == section.key }?.third
    val art by produceState<PickerLoad<List<BookArtwork>>>(
        cached?.let { PickerLoad.Ready(it) } ?: PickerLoad.Loading,
    ) {
        if (cached != null) return@produceState
        try {
            val next = section.load()
            currentCoroutineContext().ensureActive()
            // Don't cache an empty/error result: a retry may restore the source.
            if (next.isNotEmpty()) state.cachedPages = Triple(stamp, section.key, next)
            value = PickerLoad.Ready(next)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            value = PickerLoad.Failed
        }
    }
    when (val current = art) {
        PickerLoad.Loading -> ArtworkLoading(reduceMotion)
        PickerLoad.Failed -> ArtworkEmpty(tr("图片加载失败"), state::retry)
        is PickerLoad.Ready -> {
            val entries = current.value
            if (entries.isEmpty()) {
                ArtworkEmpty(tr("没有可用的图片"), state::retry)
            } else {
                val grid = remember(state, section.key) { state.gridFor(section.key) }
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(82.dp),
                    state = grid,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp).testTag("cover-artwork-grid"),
                    contentPadding = PaddingValues(horizontal = 2.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(entries.size, key = { entries[it].number }) { index ->
                        val item = entries[index]
                        ArtworkTile(item, reduceMotion) { onPick(item) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.ArtworkLoading(reduceMotion: Boolean) {
    if (reduceMotion) {
        Text(tr("正在加载图片…"), Modifier.align(Alignment.CenterHorizontally).padding(vertical = 16.dp))
    } else {
        CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally).padding(8.dp))
    }
}

@Composable
private fun ColumnScope.ArtworkEmpty(text: String, onRetry: () -> Unit) {
    Text(text, Modifier.align(Alignment.CenterHorizontally).padding(vertical = 16.dp))
    WenkuTextButton(tr("重试"), onRetry, Modifier.align(Alignment.CenterHorizontally),
        wenkuSymbol = WenkuSymbol.Refresh)
}

private val thumbnailSlots = Semaphore(3)

@Composable
private fun ArtworkTile(item: BookArtwork, reduceMotion: Boolean, onPick: () -> Unit) {
    val context = LocalContext.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val haptics = LocalHapticFeedback.current
    val tactile = LocalHapticsEnabled.current
    // A recycled cell must never inherit the prior page's image or enabled state.
    // Publish one result on the sheet frame clock, not two separate writes while
    // sibling tiles are still being subcomposed by LazyVerticalGrid.
    var thumbnail by remember(item) { mutableStateOf<PickerLoad<Bitmap>>(PickerLoad.Loading) }
    LaunchedEffect(item, context) {
        val bitmap = thumbnailSlots.withPermit {
            withContext(Dispatchers.IO) {
                CustomCoverEngine.load(context, item.source, maxEdge = 480)?.let(GodCoverEngine::thumbnailOf)
            }
        }
        withFrameNanos { thumbnail = bitmap?.let { PickerLoad.Ready(it) } ?: PickerLoad.Failed }
    }
    val image = (thumbnail as? PickerLoad.Ready)?.value
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reduceMotion) .95f else 1f,
        animationSpec = when {
            reduceMotion -> snap()
            pressed -> WenkuMotion.contactSpec()
            else -> WenkuMotion.settleSpec()
        },
        label = "coverArtworkPress",
    )
    val fade by animateFloatAsState(
        targetValue = if (image == null) 0f else 1f,
        animationSpec = if (reduceMotion) snap() else tween(180, easing = WenkuMotion.ease),
        label = "coverArtworkFade",
    )
    BookCoverFrame(
        Modifier.fillMaxWidth().aspectRatio(5f / 7f)
            .testTag("cover-artwork-page-${item.number}")
            .clickable(
                interactionSource = interaction, indication = null, enabled = image != null,
                role = Role.Button,
            ) {
                if (tactile) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onPick()
            }.graphicsLayer { scaleX = scale; scaleY = scale },
        elevation = 1.dp,
    ) {
        val bitmap = image
        if (bitmap != null) {
            Image(
                remember(bitmap) { bitmap.asImageBitmap() }, null, Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop, alpha = if (reduceMotion) 1f else fade,
            )
        } else if (thumbnail == PickerLoad.Failed) {
            Text(tr("图片加载失败"), style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(8.dp))
        }
        Box(
            Modifier.align(Alignment.BottomStart).padding(6.dp)
                .background(Color.Black.copy(alpha = .66f), PaperCrystal.Pill)
                .padding(horizontal = 6.dp, vertical = 2.dp),
        ) {
            Text(pageOf(item.number.toString()), color = Color.White, style = MaterialTheme.typography.labelSmall)
        }
    }
}
