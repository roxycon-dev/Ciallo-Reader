package com.example.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.comments.CommentProviderDescriptor
import com.example.comments.NovelCommentRepository
import com.example.data.PreferencesManager
import com.example.i18n.tr
import com.example.ui.components.GlassCard
import com.example.ui.components.paperOverscroll
import com.example.ui.glasskit.GlassManagementPage
import com.example.ui.reader.CommentBrandBadge
import com.example.ui.reader.CommentDecor
import com.example.ui.reader.commentDecor
import com.example.ui.reader.commentInkFor
import com.example.ui.reader.readerPaperColors
import com.example.comments.AnchorKind
import com.example.comments.CommentHeat
import com.example.comments.QuoteSpan
import com.example.comments.ResolvedParagraphComments
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import com.example.ui.reader.commentPressScale
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuMotion
import com.example.ui.wenku.rememberWenkuAccessibility
import com.example.ui.wenku.wenkuPagePart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun CommentSettingsScreen(
    prefs: PreferencesManager,
    repository: NovelCommentRepository,
    onBack: () -> Unit,
) {
    GlassManagementPage(tr("小说评论"), "", onBack) { insets ->
        val direction = LocalLayoutDirection.current
        val motion = rememberWenkuAccessibility().decorativeMotion
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            CommentSettingsContent(
                prefs, repository, Modifier.widthIn(max = 680.dp).fillMaxSize().paperOverscroll(enabled = motion),
                PaddingValues(
                    start = insets.calculateStartPadding(direction) + 16.dp,
                    top = insets.calculateTopPadding() + 8.dp,
                    end = insets.calculateEndPadding(direction) + 16.dp,
                    bottom = insets.calculateBottomPadding() + 24.dp,
                ),
            )
        }
    }
}

@Composable
internal fun NovelCommentSettingsEntry(
    prefs: PreferencesManager,
    repository: NovelCommentRepository,
    onClick: () -> Unit,
) {
    val availability = rememberCommentAvailability(prefs)
    val colors = MaterialTheme.colorScheme
    val motion = rememberWenkuAccessibility().decorativeMotion
    val haptics = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    GlassCard(
        Modifier.fillMaxWidth().commentPressScale(motion, interaction, .985f).clip(PaperCrystal.Panel)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
        shape = PaperCrystal.Panel,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(38.dp).background(colors.primary.copy(alpha = .11f), PaperCrystal.Control),
                contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Forum, null, Modifier.size(20.dp), tint = colors.primary)
            }
            Text(tr("小说评论"), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            CommentAvailabilityPill(availability, repository.providerDescriptors, motion)
            Icon(Icons.Rounded.ChevronRight, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant)
        }
    }
}

private data class CommentAvailability(val enabled: Boolean, val disabled: Set<String>)

@Composable
private fun rememberCommentAvailability(prefs: PreferencesManager): CommentAvailability {
    fun read() = CommentAvailability(prefs.novelCommentsEnabled, prefs.disabledCommentProviders)
    var availability by remember(prefs) { mutableStateOf(read()) }
    DisposableEffect(prefs) {
        val unregister = prefs.observeCommentAvailability { availability = read() }
        availability = read()
        onDispose(unregister)
    }
    return availability
}

@Composable
internal fun CommentSettingsContent(
    prefs: PreferencesManager,
    repository: NovelCommentRepository,
    modifier: Modifier,
    contentPadding: PaddingValues,
    inline: Boolean = false,
) {
    val availability = rememberCommentAvailability(prefs)
    var underlines by remember(prefs) { mutableStateOf(prefs.showCommentUnderlines) }
    var rail by remember(prefs) { mutableStateOf(prefs.showCommentHeatRail) }
    val (previewPaper, previewInk) = readerPaperColors(prefs.readerTheme, prefs.customBgColor, prefs.customTextColor)
    var badges by remember(prefs) { mutableStateOf(prefs.showParagraphCommentBadges) }
    var footer by remember(prefs) { mutableStateOf(prefs.showChapterCommentFooter) }
    var aggregate by remember(prefs) { mutableStateOf(prefs.commentAggregateEnabled) }
    var autoMatch by remember(prefs) { mutableStateOf(prefs.autoMatchCommentsForLocalBooks) }
    val scope = rememberCoroutineScope()
    val motion = rememberWenkuAccessibility().decorativeMotion
    val providers = repository.providerDescriptors
    val hero: @Composable () -> Unit = {
        GlassCard(Modifier.fillMaxWidth().wenkuPagePart(1), shape = PaperCrystal.Panel) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                CommentSwitch(
                    tr("小说评论"), availability.enabled, icon = null,
                    titleStyle = MaterialTheme.typography.titleMedium,
                    accessory = {
                        AnimatedVisibility(availability.enabled,
                            enter = if (motion) fadeIn() + scaleIn(initialScale = .82f) else EnterTransition.None,
                            exit = if (motion) fadeOut() + scaleOut(targetScale = .82f) else ExitTransition.None) {
                            CommentAvailabilityPill(availability.copy(enabled = true), providers, motion)
                        }
                    },
                ) { prefs.novelCommentsEnabled = it }
            }
        }
    }
    val sources: @Composable () -> Unit = {
        CommentSettingsPart(availability.enabled, 2, motion) {
            CommentSettingsLabel(tr("评论源"))
            GlassCard(Modifier.fillMaxWidth(), shape = PaperCrystal.Panel) {
                Column(Modifier.padding(horizontal = 14.dp)) {
                    CommentSwitch(tr("聚合多评论源"), aggregate) {
                        aggregate = it
                        prefs.commentAggregateEnabled = it
                    }
                }
            }
            for (pair in providers.chunked(2)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (source in pair) {
                        CommentSourceTile(source, source.id !in availability.disabled, motion, Modifier.weight(1f)) { checked ->
                            prefs.setCommentProviderEnabled(source.id, checked)
                            scope.launch { withContext(NonCancellable) { repository.onProviderToggled(source.id) } }
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
    val display: @Composable () -> Unit = {
        CommentSettingsPart(availability.enabled, 3, motion) {
            CommentSettingsLabel(tr("段评"))
            CommentDisplayCard(tr("下划线"), underlines, PreviewDecoration.Underline, previewPaper, previewInk) {
                underlines = it
                prefs.showCommentUnderlines = it
            }
            CommentDisplayCard(tr("段尾气泡"), badges, PreviewDecoration.Pill, previewPaper, previewInk) {
                badges = it
                prefs.showParagraphCommentBadges = it
            }
            CommentDisplayCard(tr("热力边条"), rail, PreviewDecoration.Rail, previewPaper, previewInk) {
                rail = it
                prefs.showCommentHeatRail = it
            }
            GlassCard(Modifier.fillMaxWidth(), shape = PaperCrystal.Panel) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
                    CommentSwitch(tr("页脚气泡"), footer, icon = Icons.Rounded.ChatBubbleOutline) {
                        footer = it
                        prefs.showChapterCommentFooter = it
                    }
                    CommentSettingsDivider()
                    CommentSwitch(tr("自动匹配书籍"), autoMatch, icon = Icons.Rounded.AutoAwesome) {
                        autoMatch = it
                        prefs.autoMatchCommentsForLocalBooks = it
                    }
                }
            }
        }
    }
    val accounts: @Composable () -> Unit = {
        CommentSettingsPart(availability.enabled, 4, motion) {
            CommentSettingsLabel(tr("账号"))
            CommentAccountSettings(repository, motion)
        }
    }
    if (inline) {
        Column(modifier.padding(contentPadding)) {
            hero()
            sources()
            display()
            accounts()
        }
    } else {
        LazyColumn(modifier, contentPadding = contentPadding) {
            item("preview") { hero() }
            item("sources") { sources() }
            item("display") { display() }
            item("accounts") { accounts() }
        }
    }
}

@Composable
private fun CommentSettingsPart(enabled: Boolean, order: Int, motion: Boolean, content: @Composable ColumnScope.() -> Unit) {
    AnimatedVisibility(enabled, Modifier.fillMaxWidth().wenkuPagePart(order),
        enter = if (motion) expandVertically(WenkuMotion.spring()) + fadeIn() else EnterTransition.None,
        exit = if (motion) shrinkVertically(WenkuMotion.spring()) + fadeOut() else ExitTransition.None) {
        Column(Modifier.fillMaxWidth().padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content)
    }
}

@Composable
private fun CommentSettingsLabel(title: String) {
    Text(title, Modifier.padding(start = 4.dp), style = MaterialTheme.typography.titleSmall)
}

@Composable
internal fun CommentSettingsDivider() {
    HorizontalDivider(thickness = .5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .6f))
}

internal val commentActiveDot = Color(0xFF3E8E57)

@Composable
private fun CommentAvailabilityPill(
    availability: CommentAvailability,
    sources: List<CommentProviderDescriptor>,
    motion: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    val count = sources.count { it.id !in availability.disabled }.takeIf { availability.enabled }
    AnimatedContent(count, transitionSpec = {
        if (motion) (fadeIn(tween(160)) + scaleIn(initialScale = .9f)) togetherWith fadeOut(tween(100))
        else (EnterTransition.None togetherWith ExitTransition.None).using(null)
    }, label = "comment availability") { active ->
        Row(
            Modifier.background(colors.onSurface.copy(alpha = .06f), CircleShape)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            if (active != null) Box(Modifier.size(6.dp).background(commentActiveDot, CircleShape))
            Text(if (active == null) tr("关") else "$active/${sources.size}",
                style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun CommentSourceTile(
    source: CommentProviderDescriptor,
    checked: Boolean,
    motion: Boolean,
    modifier: Modifier,
    onChange: (Boolean) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val fill by animateColorAsState(if (checked) colors.primary.copy(alpha = .09f) else colors.surfaceContainerLow,
        if (motion) tween(180) else snap(), label = "comment source fill")
    val border by animateColorAsState(
        if (checked) colors.primary.copy(alpha = .32f) else colors.outlineVariant.copy(alpha = .54f),
        if (motion) tween(180) else snap(), label = "comment source edge",
    )
    val name = tr(source.name)
    Row(
        modifier.commentPressScale(motion, interaction, .97f).clip(PaperCrystal.Inset)
            .background(fill).border(.5.dp, border, PaperCrystal.Inset)
            .toggleable(checked, interaction, indication = null, role = Role.Checkbox) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onChange(it)
            }.heightIn(min = 54.dp).padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        CommentBrandBadge(source.id, name)
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
            if (!checked) Box(Modifier.size(18.dp).border(1.5.dp, colors.outlineVariant, CircleShape))
            androidx.compose.animation.AnimatedVisibility(checked,
                enter = if (motion) scaleIn(WenkuMotion.spring(), initialScale = .6f) + fadeIn() else EnterTransition.None,
                exit = if (motion) scaleOut(targetScale = .6f) + fadeOut() else ExitTransition.None) {
                Icon(Icons.Rounded.CheckCircle, null, Modifier.size(18.dp), tint = colors.primary)
            }
        }
    }
}

private enum class PreviewDecoration { Underline, Pill, Rail }

@Composable
private fun CommentDisplayCard(
    title: String, enabled: Boolean, decoration: PreviewDecoration, paper: Color, ink: Color,
    onChange: (Boolean) -> Unit,
) {
    GlassCard(Modifier.fillMaxWidth(), shape = PaperCrystal.Panel) {
        Column(Modifier.padding(horizontal = 14.dp).padding(bottom = 10.dp)) {
            CommentSwitch(title, enabled, onChange = onChange)
            val excerpt = tr("风吹过窗前的树梢。")
            val palette = remember(paper, ink) { commentInkFor(paper, ink) }
            val gutter = with(LocalDensity.current) { 12.dp.toPx() }
            val decor = remember(decoration, enabled, excerpt) {
                val span = QuoteSpan(excerpt.indices, CommentHeat.BLAZING, "preview", 123, excerpt)
                CommentDecor("preview", 0, mapOf(0 to ResolvedParagraphComments(
                    0, 123, emptyList(), heat = CommentHeat.BLAZING, spans = if (decoration == PreviewDecoration.Underline)
                        listOf(span) else emptyList(), kind = if (decoration == PreviewDecoration.Underline)
                        AnchorKind.QUOTE else AnchorKind.PARAGRAPH_TEXT,
                )), mapOf(0 to 0), 0, showUnderlines = enabled && decoration == PreviewDecoration.Underline,
                    showPills = enabled && decoration == PreviewDecoration.Pill,
                    showHeatRail = enabled && decoration == PreviewDecoration.Rail, paragraphText = mapOf(0 to excerpt))
            }
            var layout by remember(excerpt) { mutableStateOf<TextLayoutResult?>(null) }
            Box(Modifier.fillMaxWidth().background(paper, PaperCrystal.Inset)
                .padding(horizontal = 12.dp, vertical = 5.dp)) {
                Text(excerpt, Modifier.fillMaxWidth().testTag("comment-preview-${decoration.name}")
                    .commentDecor(layout, decor, palette, textLeft = gutter, animateReveal = false),
                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Serif),
                    color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis, onTextLayout = { layout = it })
            }
        }
    }
}
