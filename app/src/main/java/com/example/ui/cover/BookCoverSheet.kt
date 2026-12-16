package com.example.ui.cover

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.Book
import com.example.data.CoverInfo
import com.example.data.CoverTarget
import com.example.i18n.tr
import com.example.source.SourceManager
import com.example.ui.components.AppToast
import com.example.ui.components.CardTweaks
import com.example.ui.feedback.LocalHapticsEnabled
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuActionSheet
import com.example.ui.wenku.WenkuGlassSurface
import com.example.ui.wenku.WenkuIcon
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.wenkuColors
import com.example.ui.wenku.wenkuPagePart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal enum class CoverPillTone { Primary, Secondary, Restore }

private val CoverActionInset = 8.dp
private val CoverActionGap = 6.dp
private val CoverActionIcon = 18.dp

@Composable
private fun secondaryLabelStyle() =
    MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium)

// Reuse the same contact, settle, radial light and icon-activation pipeline as Wenku paper cards.
private val CoverPillContact = CardTweaks(tiltMaxDeg = 2f, pressStrength = 7f / 6f, pressRadius = 1f)

@Composable
internal fun CoverPillButton(
    text: String,
    symbol: WenkuSymbol,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tone: CoverPillTone = CoverPillTone.Secondary,
    onClick: () -> Unit,
) {
    val colors = wenkuColors()
    val accent = MaterialTheme.colorScheme.primary
    val error = MaterialTheme.colorScheme.error
    val fill = when (tone) {
        CoverPillTone.Primary -> lerp(colors.panel, accent, if (colors.isDark) .22f else .14f)
        CoverPillTone.Secondary -> colors.raised
        CoverPillTone.Restore -> lerp(colors.panel, error, .08f)
    }
    val textColor = if (tone == CoverPillTone.Restore) error else colors.ink
    val iconColor = if (tone == CoverPillTone.Primary) accent else textColor
    val haptics = LocalHapticFeedback.current
    val hapticsEnabled = LocalHapticsEnabled.current
    val touch = if (tone == CoverPillTone.Restore) HapticFeedbackType.LongPress else HapticFeedbackType.TextHandleMove
    val state = if (enabled) Modifier else Modifier.alpha(.38f).semantics(mergeDescendants = true) {
        role = Role.Button
        disabled()
    }
    WenkuGlassSurface(
        modifier = modifier.fillMaxWidth().then(state),
        shape = PaperCrystal.Pill,
        tint = fill,
        blur = 0.dp,
        cardTweaks = CoverPillContact,
        contentPadding = PaddingValues(horizontal = if (tone == CoverPillTone.Secondary) CoverActionInset else 12.dp),
        onClick = if (!enabled) null else {
            {
                if (hapticsEnabled) haptics.performHapticFeedback(touch)
                onClick()
            }
        },
    ) {
        Row(
            Modifier.fillMaxWidth()
                .heightIn(min = if (tone == CoverPillTone.Primary) 50.dp else 48.dp)
                .padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WenkuIcon(symbol = symbol, size = CoverActionIcon, tint = iconColor, entrance = false)
            Spacer(Modifier.width(if (tone == CoverPillTone.Secondary) CoverActionGap else 8.dp))
            Text(
                text, color = textColor, textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f, fill = false),
                fontWeight = if (tone == CoverPillTone.Primary) FontWeight.SemiBold else FontWeight.Medium,
                style = if (tone == CoverPillTone.Secondary) secondaryLabelStyle() else MaterialTheme.typography.labelLarge,
            )
        }
    }
}

private sealed interface CoverRoute {
    data object Options : CoverRoute
    data object Artwork : CoverRoute
    data class Crop(val source: CoverSource, val back: CoverRoute, val sourceBook: Book? = null) : CoverRoute
}

/** Only one modal at a time. The picker state belongs to the edit, not to its temporary window. */
@Composable
internal fun BookCoverSheet(
    info: CoverInfo,
    sources: SourceManager,
    initialSource: CoverSource?,
    initialSpine: Boolean,
    onDismiss: () -> Unit,
    onSave: suspend (jpeg: ByteArray, sourceBook: Book?) -> Unit,
    onReset: suspend () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val book = (info.target as? CoverTarget.Shelf)?.book
    val favorite = (info.target as? CoverTarget.Favorite)?.favorite
    var route by remember {
        mutableStateOf<CoverRoute>(initialSource?.let { CoverRoute.Crop(it, CoverRoute.Options) } ?: CoverRoute.Options)
    }
    val artworkState = rememberBookArtworkPickerState()
    var busy by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        if (busy && route == CoverRoute.Options) {
            busy = false
            if (uri != null) route = CoverRoute.Crop(CoverSource.uri(uri), CoverRoute.Options)
        }
    }
    val options = CoverRoute.Options
    val artwork = CoverRoute.Artwork
    when (val active = route) {
        is CoverRoute.Crop -> {
            BookCoverCropScreen(
                active.source,
                onCancel = { if (route === active) route = active.back },
                onSave = { jpeg ->
                    check(active.source.canCommit() && route === active)
                    onSave(jpeg, active.sourceBook)
                },
            )
            return
        }
        CoverRoute.Artwork -> {
            BookArtworkPickerSheet(
                info, sources, artworkState,
                onDismiss = { if (route == artwork) route = options },
                onPick = { chosen, sourceBook ->
                    if (route == artwork) route = CoverRoute.Crop(chosen, artwork, sourceBook)
                },
            )
            return
        }
        CoverRoute.Options -> Unit
    }

    val editor = LocalBookCoverEditor.current
    val availableSources by sources.availableSources.collectAsState()
    val source = availableSources.firstOrNull { it.id == favorite?.sourceId }
    var canPickInside by remember(info, source, sources, context, editor) { mutableStateOf(false) }
    LaunchedEffect(info, source, sources, context, editor) {
        canPickInside = try {
            canPickCoverArtwork(context, info, sources, editor::canOpen)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
    }
    val isNovel = coverArtworkIsNovel(info, sources)
    val hasCustom = book?.hasCustomCover == true || favorite?.hasCustomCover == true
    WenkuActionSheet(tr("更换封面"), onDismiss = onDismiss, dismissEnabled = !busy) {
        val format = coverArtworkFormat(info, sources)
        val preview = rememberCoverPreview(info.target, sources, format)
        Box(Modifier.fillMaxWidth().wenkuPagePart(1)) {
            BookCoverPreview(info, preview, initialSpine = initialSpine, format = format)
        }
        CoverPillButton(
            tr("从相册选择图片"), WenkuSymbol.Album,
            Modifier.wenkuPagePart(2).testTag("cover-gallery"),
            enabled = !busy, tone = CoverPillTone.Primary,
        ) {
            if (!busy && route == options) {
                busy = true
                try {
                    picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
                } catch (_: RuntimeException) {
                    busy = false
                    AppToast.makeText(context, tr("无法打开图片选择器"), Toast.LENGTH_SHORT).show()
                }
            }
        }
        val insideLabel = if (isNovel) tr("从书内插图选取") else tr("从漫画页选取")
        val adjustLabel = tr("微调当前封面")
        val chooseInside: @Composable (Modifier) -> Unit = { modifier ->
            CoverPillButton(
                insideLabel,
                WenkuSymbol.Image, modifier.testTag("cover-inside"), enabled = !busy,
            ) { if (!busy && route == options) route = artwork }
        }
        val adjust: @Composable (Modifier) -> Unit = { modifier ->
            CoverPillButton(
                adjustLabel, WenkuSymbol.Crop,
                modifier.testTag("cover-adjust"), enabled = !busy && preview != null,
            ) {
                if (!busy && route == options) {
                    preview?.let { route = CoverRoute.Crop(it.source, options) }
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().wenkuPagePart(3)) {
            // A fixed dp threshold stranded the last character of the EPUB action at 384dp.
            // Count both icons and all insets, using the actual translated labels and font scale.
            val gap = 10.dp
            val fitsPair = if (!canPickInside) false else {
                val measurer = rememberTextMeasurer()
                val style = secondaryLabelStyle()
                fun labelWidth(text: String) = measurer.measure(text, style, softWrap = false, maxLines = 1).size.width
                val longest = maxOf(labelWidth(insideLabel), labelWidth(adjustLabel))
                with(LocalDensity.current) {
                    val slot = (constraints.maxWidth - gap.roundToPx()) / 2
                    val chrome = CoverActionInset.roundToPx() * 2 + CoverActionGap.roundToPx() + CoverActionIcon.roundToPx()
                    slot >= chrome + longest + 1
                }
            }
            if (fitsPair) {
                Row(horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically) {
                    chooseInside(Modifier.weight(1f))
                    adjust(Modifier.weight(1f))
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (canPickInside) chooseInside(Modifier)
                    adjust(Modifier)
                }
            }
        }
        if (hasCustom) {
            CoverPillButton(
                tr("恢复默认封面"), WenkuSymbol.Refresh,
                Modifier.wenkuPagePart(4).padding(top = 2.dp).testTag("cover-default"),
                enabled = !busy, tone = CoverPillTone.Restore,
            ) {
                if (!busy && route == options) {
                    busy = true
                    scope.launch {
                        try {
                            onReset()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            AppToast.makeText(context, tr("恢复失败，请重试"), Toast.LENGTH_SHORT).show()
                        } finally {
                            busy = false
                        }
                    }
                }
            }
        }
    }
}
