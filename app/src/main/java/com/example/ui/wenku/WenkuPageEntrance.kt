package com.example.ui.wenku

import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier

/** The route lends its push clock to the incoming labels. The outgoing scene stays fully painted. */
@Composable
internal fun WenkuPageEntrance(
    route: Transition<EnterExitState>,
    content: @Composable () -> Unit,
) {
    var presented by rememberSaveable { mutableStateOf(false) }
    val firstPresentation = remember { !presented }
    LaunchedEffect(Unit) { presented = true }
    val animate = firstPresentation &&
        rememberWenkuAccessibility().decorativeMotion && LocalWenkuDecorativeMotion.current
    if (!animate) {
        content()
        return
    }
    val progress = route.animateFloat(
        transitionSpec = {
            if (initialState == EnterExitState.PreEnter && targetState == EnterExitState.Visible) {
                tween(WenkuMotion.ENTER_MS, easing = LinearEasing)
            } else {
                snap()
            }
        },
        label = "routeContentEntrance",
    ) { phase -> if (phase == EnterExitState.PreEnter) 0f else 1f }
    // 防御性兜底：入场进度取自导航转场，而所有 wenkuReveal / wenkuPagePart 在进度 0 处
    // return@drawWithContent —— 一个像素都不画。一旦某次转场没能把页面推进到 Visible
    // （转场被打断、或以后新增的导航路径出现同类竞态），整页就只剩背景色。
    // 这里再挂一条独立入场时钟取两者较大值：正常路径仍是转场时钟（420ms，行为不变），
    // 转场不推进时由这条时钟在 840ms 内把页面露满，不会再留下空页。
    val fallback = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        fallback.animateTo(1f, tween(WenkuMotion.ENTER_MS * 2, easing = LinearEasing))
    }
    val clock = remember(progress, fallback) {
        derivedStateOf { maxOf(progress.value, fallback.value) }
    }
    WenkuContentClock(clock, content)
}

fun Modifier.wenkuPagePart(order: Int = 0): Modifier = wenkuReveal(order)
