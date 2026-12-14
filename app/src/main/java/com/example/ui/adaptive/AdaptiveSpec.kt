package com.example.ui.adaptive

import androidx.annotation.DimenRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R

import com.example.ui.wenku.LocalFoldPosture

/**
 * Window, not device, geometry. Height is the stable visible window height, never the
 * transient IME: opening a keyboard must not switch tabs or discard a reading spread.
 * A medium rectangular split or a square/unusually large portrait uses one main canvas.
 */
@Immutable
enum class WindowPosture {
    PHONE_PORTRAIT, PHONE_LANDSCAPE, TABLET_PORTRAIT, TABLET_LANDSCAPE, FOLDABLE_HINGE;

    val isTablet: Boolean get() = this == TABLET_PORTRAIT || this == TABLET_LANDSCAPE ||
        this == FOLDABLE_HINGE
    val isCompactHeight: Boolean get() = this == PHONE_LANDSCAPE
}

internal fun windowPosture(widthDp: Int, heightDp: Int, hasHinge: Boolean = false): WindowPosture = when {
    hasHinge -> WindowPosture.FOLDABLE_HINGE
    widthDp < 600 -> WindowPosture.PHONE_PORTRAIT
    heightDp < 500 -> WindowPosture.PHONE_LANDSCAPE
    widthDp >= 900 && widthDp > heightDp -> WindowPosture.TABLET_LANDSCAPE
    else -> WindowPosture.TABLET_PORTRAIT
}

@Composable
fun rememberWindowPosture(): WindowPosture {
    val config = LocalConfiguration.current
    return windowPosture(config.screenWidthDp, config.screenHeightDp, LocalFoldPosture.current.hinge != null)
}

/** Side navigation is also useful on a short landscape phone and never straddles a book fold. */
internal fun usesNavigationRail(posture: WindowPosture, bookFold: Boolean) =
    posture == WindowPosture.TABLET_LANDSCAPE || posture == WindowPosture.PHONE_LANDSCAPE ||
        (posture == WindowPosture.FOLDABLE_HINGE && bookFold)

@Immutable
enum class WindowWidthClass { COMPACT, MEDIUM, EXPANDED }

/** Compatibility shim for existing controls. Prefer actual slot constraints for grid density. */
@Composable
fun rememberWindowWidthClass(): WindowWidthClass = when (rememberWindowPosture()) {
    WindowPosture.PHONE_PORTRAIT, WindowPosture.PHONE_LANDSCAPE -> WindowWidthClass.COMPACT
    WindowPosture.TABLET_PORTRAIT -> WindowWidthClass.MEDIUM
    WindowPosture.TABLET_LANDSCAPE -> WindowWidthClass.EXPANDED
    WindowPosture.FOLDABLE_HINGE -> if (LocalConfiguration.current.screenWidthDp >= 840)
        WindowWidthClass.EXPANDED else WindowWidthClass.MEDIUM
}

object AdaptiveSpec {
    /** 居中弹窗最大宽（手机 0.86~0.92f 比例宽不受影响，平板钳到 520dp）。 */
    val dialogMaxWidth: Dp = 520.dp

    /** 底部面板最大宽（竖屏/窄窗）；与漫画阅读器设置面板一致。 */
    val sheetMaxWidth: Dp = 560.dp

    /** 底部面板横屏最大宽；横屏纵向空间宝贵，放宽换并排内容（漫画设置面板第 11 条同源）。 */
    val sheetMaxWidthLandscape: Dp = 840.dp

    /** 全屏滚动页（设置/统计/缓存管理）在平板上的内容最大宽，居中呈现。 */
    val pageContentMaxWidth: Dp = 720.dp
}

/** 四个关键宽度的运行时快照（资源真源 + 常量兜底），见 [rememberAdaptiveSizing]。 */
@Immutable
data class AdaptiveSizing(
    val dialogMaxWidth: Dp,
    val sheetMaxWidth: Dp,
    val sheetMaxWidthLandscape: Dp,
    val pageContentMaxWidth: Dp,
)

/**
 * 组合期读取当前窗口适用的自适应宽度表。
 *
 * 数值来自 res/dimen（可被 values-sw600dp/、values-sw840dp/ 覆盖）；
 * 读取失败时回退 [AdaptiveSpec] 同名常量，保证永不抛异常。
 * 以 configuration 为 key 记忆：折叠屏开合/分屏/旋转（configChanges 不重建）
 * 时 configuration 变化 → 自动重算。
 */
@Composable
fun rememberAdaptiveSizing(): AdaptiveSizing {
    val configuration = LocalConfiguration.current
    val resources = LocalContext.current.resources
    val density = resources.displayMetrics.density
    return remember(configuration.screenWidthDp, configuration.screenHeightDp, configuration.smallestScreenWidthDp, density, resources) {
        fun dimen(@DimenRes id: Int, fallback: Dp): Dp = runCatching {
            Dp(resources.getDimension(id) / density)
        }.getOrDefault(fallback)

        AdaptiveSizing(
            dialogMaxWidth = dimen(R.dimen.adaptive_dialog_max_width, AdaptiveSpec.dialogMaxWidth),
            sheetMaxWidth = dimen(R.dimen.adaptive_sheet_max_width, AdaptiveSpec.sheetMaxWidth),
            sheetMaxWidthLandscape = dimen(
                R.dimen.adaptive_sheet_max_width_landscape,
                AdaptiveSpec.sheetMaxWidthLandscape,
            ),
            pageContentMaxWidth = dimen(
                R.dimen.adaptive_page_max_width,
                AdaptiveSpec.pageContentMaxWidth,
            ),
        )
    }
}

/**
 * Width = min(parent * fraction, cap). The outer cap is applied BEFORE fillMaxWidth
 * introduces tight constraints. Dividing by the fraction avoids applying it twice.
 */
@Composable
fun Modifier.adaptiveDialogWidth(fraction: Float = 0.86f): Modifier {
    val share = fraction.takeIf { it.isFinite() && it > 0f }?.coerceAtMost(1f) ?: .86f
    return widthIn(max = rememberAdaptiveSizing().dialogMaxWidth / share).fillMaxWidth(share)
}

/** Content-width only: keep the scrim and any gesture plane full viewport. */
@Composable
fun Modifier.adaptiveSheetWidth(): Modifier {
    val configuration = LocalConfiguration.current
    val landscape = configuration.screenWidthDp > configuration.screenHeightDp
    val sizing = rememberAdaptiveSizing()
    val max = if (landscape) sizing.sheetMaxWidthLandscape else sizing.sheetMaxWidth
    return widthIn(max = max).fillMaxWidth()
}

/**
 * 页面内容宽（第十五轮新增）：给全屏滚动页/页头等内容级容器钳制最大宽度，
 * 须挂在居中宿主（`Box(contentAlignment = Alignment.TopCenter)` 或
 * [AdaptivePageContent]）内使用。设置/统计/缓存管理三页已内联同款写法，
 * 此助手供后续页面与整改统一引用（如 TabScreenHeader 宽屏对齐内容）。
 */
fun Modifier.adaptivePageWidth(): Modifier =
    widthIn(max = AdaptiveSpec.pageContentMaxWidth).fillMaxWidth()

/**
 * M3 ModalBottomSheet 内容宿主：sheet 窗口本身全宽，此包装让内容在宽屏设备上
 * 居中限宽，手机全宽不变。fillMaxHeight 的 sheet（0.6f/0.9f 高度型）传 fillHeight。
 */
@Composable
fun AdaptiveSheetContent(
    modifier: Modifier = Modifier,
    fillHeight: Boolean = false,
    maxInnerWidth: Dp = AdaptiveSpec.sheetMaxWidth,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(
        modifier then Modifier
            .fillMaxWidth()
            .then(if (fillHeight) Modifier.fillMaxSize() else Modifier),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            Modifier
                .widthIn(max = maxInnerWidth)
                .fillMaxWidth()
                .then(if (fillHeight) Modifier.fillMaxSize() else Modifier),
            content = content
        )
    }
}

/** 全屏滚动页内容宿主：平板/横屏居中限宽 720dp，手机全宽。 */
@Composable
fun AdaptivePageContent(
    modifier: Modifier = Modifier,
    maxInnerWidth: Dp = AdaptiveSpec.pageContentMaxWidth,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier then Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Box(Modifier.widthIn(max = maxInnerWidth).fillMaxSize(), content = content)
    }
}


/** Keep the same compositions while controls move from above the content to its start edge. */
@Composable
internal fun AdaptiveWorkspace(
    modifier: Modifier = Modifier,
    splitAt: Dp = 720.dp,
    sidebarWidth: Dp = 288.dp,
    landscapeOnly: Boolean = false,
    controls: @Composable (split: Boolean) -> Unit,
    content: @Composable (split: Boolean) -> Unit,
) {
    val latestControls = rememberUpdatedState(controls)
    val latestContent = rememberUpdatedState(content)
    // 两槽各建一份「可搬迁」的组合实体：跨断点 / 旋转 / 分屏时只换父容器，不 dispose 重建，
    // 列表滚动位置、查询输入、焦点都原样带走。搬迁后的 lambda 本身必须稳定，最新内容由
    // rememberUpdatedState 提供，所以 split 变化仍然能正确传给槽内内容。
    val controlsSlot = remember {
        movableContentOf<Boolean> { split -> latestControls.value(split) }
    }
    val contentSlot = remember {
        movableContentOf<Boolean> { split -> latestContent.value(split) }
    }

    val (observeSpine, spine) = rememberWorkspaceSpine()
    BoxWithConstraints(modifier.then(observeSpine)) {
        // Let standard layouts bound the remaining space during live resize.
        val boundedHeight = maxHeight.value.isFinite()
        val split = spine != null || (maxWidth.value.isFinite() && maxWidth >= splitAt &&
            maxWidth > sidebarWidth && (!landscapeOnly || maxWidth > maxHeight))
        if (split) {
            Row(Modifier.fillMaxSize()) {
                Column(Modifier.width(spine?.startWidth ?: sidebarWidth).fillMaxHeight()) {
                    controlsSlot(true)
                }
                Spacer(Modifier.width(spine?.gap ?: 16.dp))
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    contentSlot(true)
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxWidth()) {
                    controlsSlot(false)
                }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .then(
                            if (boundedHeight) Modifier.weight(1f) else Modifier
                        )
                ) {
                    contentSlot(false)
                }
            }
        }
    }
}
