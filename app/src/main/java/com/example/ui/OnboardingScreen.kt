package com.example.ui

import com.example.i18n.tr

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.ui.mascot.MascotSpriteSheet
import com.example.ui.components.RoxyPaperStage
import com.example.ui.components.pullOutClickable
import com.example.ui.theme.AppFonts
import com.example.ui.wenku.WenkuPillButton
import com.example.ui.wenku.WenkuIconButton
import com.example.ui.wenku.WenkuMotion
import com.example.ui.wenku.WenkuPlaneTabSwitcher
import com.example.ui.wenku.rememberWenkuPlaneDrag
import com.example.ui.wenku.wenkuPlaneSwipe
import com.example.ui.wenku.WenkuSectionHeader
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuTextButton
import com.example.ui.wenku.rememberWenkuAccessibility
import com.example.ui.wenku.wenkuColors
import com.example.ui.wenku.wenkuPagePart

/**
 * 引导页数据。展示文案在**读取时**翻译：这个 list 是顶层 `val`，类加载期就构造好了，
 * 在构造参数里调 `tr()` 会把语言永久冻住。
 */
private data class OnboardingPage(
    private val rawTitle: String,
    private val rawDescription: String,
    val imageRes: Int,
    private val rawLabel: String,
    val code: String,
) {
    val title: String get() = com.example.i18n.tr(rawTitle)
    val description: String get() = com.example.i18n.tr(rawDescription)
    val label: String get() = com.example.i18n.tr(rawLabel)
}

private val onboardingPages = listOf(
    OnboardingPage(
        "Ciallo Reader",
        "小说与漫画，收进一处书架。",
        MascotSpriteSheet.idleDrawable,
        "阅读空间",
        "WELCOME",
    ),
    OnboardingPage(
        "独立书源",
        "首次启动自动拉取，也支持本地导入。",
        MascotSpriteSheet.moveDrawable,
        "找书与导入",
        "LIBRARY",
    ),
    OnboardingPage(
        "自由排版",
        "仿真翻页或滚动阅读，日夜与配色随心切换。",
        MascotSpriteSheet.readingDrawable,
        "阅读外观",
        "READING",
    ),
    OnboardingPage(
        "和 Roxy 一起",
        "轻盈、克制，专注阅读本身。",
        MascotSpriteSheet.happyDrawable,
        "书架伙伴",
        "ROXY",
    ),
)

@Composable
fun OnboardingScreen(
    sourceSyncState: com.example.source.sync.SourceCatalogSyncUiState? = null,
    onRetrySourceSync: () -> Unit = {},
    onFinished: () -> Unit,
) {
    var page by rememberSaveable { mutableIntStateOf(0) }
    var finishing by remember { mutableStateOf(false) }
    val steps = remember { onboardingPages.indices.toList() }
    val swipe = rememberWenkuPlaneDrag(steps)
    val context = androidx.compose.ui.platform.LocalContext.current
    val colors = wenkuColors()
    val reduceMotion = rememberWenkuAccessibility().reduceMotion

    fun finish() {
        if (finishing) return
        finishing = true
        com.example.data.StartupDiagnostics.breadcrumb(context, "onboarding:finish")
        onFinished()
    }

    BackHandler(enabled = page > 0 && !finishing) { page-- }
    Box(
        Modifier.fillMaxSize()
            .background(colors.paper)
            .safeDrawingPadding()
            .testTag("onboarding_screen"),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            Modifier.widthIn(max = 1060.dp).fillMaxSize().padding(horizontal = 22.dp),
        ) {
            Box(Modifier.fillMaxWidth().heightIn(min = 54.dp)) {
                Row(
                    modifier = Modifier.align(Alignment.CenterStart),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (page > 0) {
                        WenkuIconButton(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            "上一步",
                            onClick = { if (!finishing && page > 0) page-- },
                            enabled = !finishing,
                            wenkuSymbol = WenkuSymbol.Back,
                        )
                    }
                    sourceSyncState?.let { sync ->
                        OnboardingSourceSyncPill(sync, onRetrySourceSync)
                    }
                }
                WenkuTextButton(
                    "跳过",
                    ::finish,
                    Modifier.align(Alignment.CenterEnd).testTag("onboarding_skip_button"),
                    compact = true,
                    enabled = !finishing,
                    wenkuSymbol = WenkuSymbol.Forward,
                )
            }

            WenkuPlaneTabSwitcher(
                targetState = page,
                modifier = Modifier.weight(1f).fillMaxWidth()
                    .testTag("onboarding_content_container").wenkuPagePart(1)
                    .wenkuPlaneSwipe(swipe, page, enabled = !finishing) { if (!finishing) page = it },
                direction = { from, to -> to - from },
                drag = swipe,
            ) { index ->
                OnboardingStory(onboardingPages[index], index)
            }

            Column(
                Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
                    modifier = Modifier.semantics { contentDescription = com.example.i18n.stepCounter(page + 1, onboardingPages.size) },
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    onboardingPages.indices.forEach { index ->
                        val width by animateFloatAsState(
                            if (index == page) 22f else 7f,
                            if (reduceMotion) snap() else WenkuMotion.settleSpec(),
                            label = "onboardingStep",
                        )
                        Box(Modifier.size(width.dp, 5.dp).background(
                            if (index == page) MaterialTheme.colorScheme.primary else colors.outline,
                            CircleShape,
                        ))
                    }
                }
                val last = page == onboardingPages.lastIndex
                WenkuPillButton(
                    text = if (!last) tr("下一步") else tr("开始阅读"),
                    onClick = { if (!finishing) { if (last) finish() else page++ } },
                    modifier = Modifier.widthIn(max = 440.dp).fillMaxWidth().testTag("onboarding_action_button"),
                    primary = true,
                    enabled = !finishing,
                )
            }
        }
    }
}

@Composable
private fun OnboardingStory(page: OnboardingPage, index: Int) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val viewportHeight = maxHeight
        val imageSize = (viewportHeight * .40f).coerceIn(96.dp, if (maxWidth >= 600.dp && maxHeight >= 500.dp) 260.dp else 190.dp)
        val wide = maxWidth >= 760.dp && maxWidth > maxHeight
        val art: @Composable () -> Unit = {
            RoxyPaperStage(
                page.imageRes, imageSize,
                Modifier.fillMaxWidth().wenkuPagePart(1).testTag("onboarding_illustration_card_$index"),
            )
        }
        val description: @Composable () -> Unit = {
            Text(
                page.title,
                modifier = Modifier.fillMaxWidth().wenkuPagePart(2),
                style = MaterialTheme.typography.headlineSmall,
                fontFamily = AppFonts.Serif,
                fontWeight = FontWeight.ExtraBold,
                textAlign = if (wide) TextAlign.Start else TextAlign.Center,
            )
            Text(
                page.description,
                modifier = Modifier.fillMaxWidth().wenkuPagePart(3)
                    .testTag("onboarding_description_$index"),
                // Balance the translated sentences at the actual width and font scale.
                // On a 360dp display a greedy break used to strand just “读。”.
                style = MaterialTheme.typography.bodyMedium.copy(
                    lineBreak = androidx.compose.ui.text.style.LineBreak.Heading,
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = if (wide) TextAlign.Start else TextAlign.Center,
            )
        }
        Column(
            Modifier.fillMaxSize()
                .verticalScroll(rememberScrollState())
                .heightIn(min = viewportHeight)
                .padding(horizontal = 2.dp, vertical = 12.dp),
            verticalArrangement = if (wide) Arrangement.spacedBy(14.dp, Alignment.CenterVertically) else Arrangement.SpaceBetween,
        ) {
            if (wide) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f)) { art() }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        WenkuSectionHeader(
                            "0${index + 1}", page.code, page.label,
                        )
                        description()
                    }
                }
            } else {
                WenkuSectionHeader(
                    "0${index + 1}", page.code, page.label,
                )
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    art()
                    description()
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun OnboardingSourceSyncPill(
    state: com.example.source.sync.SourceCatalogSyncUiState,
    onRetry: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val checking = state.phase == com.example.source.sync.SourceCatalogSyncPhase.Checking ||
        (state.phase == com.example.source.sync.SourceCatalogSyncPhase.Idle && state.revision == null)
    val failed = state.phase == com.example.source.sync.SourceCatalogSyncPhase.Failed
    val ready = state.revision != null && !checking && !failed
    if (!checking && !failed && !ready) return

    val accent = when {
        failed -> colors.error
        ready -> colors.primary
        else -> colors.onSurfaceVariant
    }
    val label = when {
        checking -> tr("正在拉取独立书源…")
        failed -> tr("书源拉取失败 · 重试")
        else -> {
            val count = state.managedSourceCount ?: 0
            if (count > 0) tr("独立书源已就绪 · %d").format(count) else tr("独立书源已就绪")
        }
    }
    Row(
        modifier = Modifier
            .testTag("onboarding_source_sync_pill")
            .clip(CircleShape)
            .background(
                if (ready) colors.primary.copy(alpha = 0.09f)
                else if (failed) colors.error.copy(alpha = 0.10f)
                else colors.surfaceVariant.copy(alpha = 0.55f),
                CircleShape,
            )
            .border(
                0.5.dp,
                if (ready) colors.primary.copy(alpha = 0.24f)
                else if (failed) colors.error.copy(alpha = 0.28f)
                else colors.outlineVariant.copy(alpha = 0.35f),
                CircleShape,
            )
            .then(
                if (failed) Modifier.pullOutClickable(onClick = onRetry) else Modifier
            )
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (checking) {
            androidx.compose.material3.CircularProgressIndicator(
                modifier = Modifier.size(12.dp),
                strokeWidth = 1.6.dp,
                color = colors.primary,
            )
        } else {
            com.example.ui.wenku.WenkuIcon(
                symbol = if (failed) WenkuSymbol.Warning else WenkuSymbol.CheckCircle,
                tint = accent,
                size = 14.dp,
                entrance = false,
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = accent,
        )
    }
}
