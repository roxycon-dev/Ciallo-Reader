package com.example.ui.glasskit

import androidx.compose.ui.text.font.FontFamily
import com.example.i18n.tr

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.ui.unit.Dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.example.ui.theme.AppFonts
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.components.AppIconButton
import com.example.ui.wenku.wenkuTabTitle

private val ManagementBarHeight = 48.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GlassManagementPage(
    title: String,
    code: String,
    onBack: () -> Unit,
    titleFontFamily: FontFamily? = null,
    contentMaxWidth: Dp = 1120.dp,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    val scroll = TopAppBarDefaults.pinnedScrollBehavior()
    val headerHeight = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + ManagementBarHeight
    val headerTravel = with(LocalDensity.current) { ManagementBarHeight.toPx() }
    GlassKitHost(topGradientHeight = headerHeight + 24.dp) {
        Scaffold(
            modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
            containerColor = Color.Transparent,
            topBar = {
                Box {
                    GlassTopBarStrip(
                        (-scroll.state.contentOffset / headerTravel).coerceIn(0f, 1f),
                        Modifier.fillMaxWidth().height(headerHeight)
                    )
                    GlassManagementTopBar(
                        title, code, scroll, onBack,
                        titleFontFamily = titleFontFamily, contentMaxWidth = contentMaxWidth, actions = actions
                    )
                }
            },
            content = content,
        )
    }
}

/** ArchiveHeaderBar and ArchiveRouteTitle use a compact, centered label and archive code. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GlassManagementTopBar(
    title: String,
    code: String,
    scrollBehavior: TopAppBarScrollBehavior,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    titleFontFamily: FontFamily? = null,
    contentMaxWidth: Dp = 1120.dp,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val colors = MaterialTheme.colorScheme
    val titleLine = 18.sp
    val codeLine = 12.sp
    val lineGap = 3.dp
    // Leave 2dp per edge for glyph metrics. Use scaled line heights rather than a
    // fontScale threshold so Android's non-linear text scaling is respected.
    val showCode = with(LocalDensity.current) {
        titleLine.toDp() + codeLine.toDp() + lineGap <= ManagementBarHeight - 4.dp
    }
    CenterAlignedTopAppBar(
        title = {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(lineGap)
            ) {
                Text(title, Modifier.wenkuTabTitle(0), fontWeight = FontWeight.Bold, color = colors.onSurface, fontSize = 14.sp, lineHeight = titleLine,
                    fontFamily = titleFontFamily, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (showCode && code.isNotBlank()) Text(code, Modifier.wenkuTabTitle(1).clearAndSetSemantics { }, color = colors.onSurfaceVariant,
                    fontFamily = AppFonts.Default, fontSize = 9.sp, lineHeight = codeLine, letterSpacing = .7.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        },
        navigationIcon = {
            Box(Modifier.wenkuTabTitle(0, strength = .55f)) {
                AppIconButton(Icons.AutoMirrored.Filled.ArrowBack, tr("返回"), onClick = onBack)
            }
        },
        actions = {
            Row(Modifier.wenkuTabTitle(0, strength = .55f), verticalAlignment = Alignment.CenterVertically, content = actions)
        },
        scrollBehavior = scrollBehavior,
        expandedHeight = ManagementBarHeight,
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent, scrolledContainerColor = Color.Transparent),
        modifier = modifier.fillMaxWidth()
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
            .wrapContentWidth(Alignment.CenterHorizontally)
            .widthIn(max = contentMaxWidth).fillMaxWidth()
    )
}
