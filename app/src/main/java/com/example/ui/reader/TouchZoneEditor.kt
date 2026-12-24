package com.example.ui.reader

import com.example.i18n.tr

import com.example.ui.design.DesignTokens
import com.example.ui.components.PullOutTextButton
import com.example.ui.components.PullOutFilledTonalButton
import com.example.ui.components.PullOutIconButton
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.example.ui.wenku.PaperCrystal
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.components.CialloCrystalSlider
import com.example.ui.components.CrystalSliderVariant
import com.example.ui.components.acrylicPanel
import kotlin.math.*

import androidx.activity.compose.BackHandler
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.text.style.TextAlign

/** In-place editing over the unchanged reader. Geometry always uses the actual engine viewport. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TouchZoneEditor(
    zones: List<TouchZone>?, defaults: List<TouchZone>, defaultDistanceDp: Float,
    comic: Boolean = false, vertical: Boolean = false,
    onSave: (List<TouchZone>?) -> Unit, onDismiss: () -> Unit,
    resetZones: List<TouchZone> = defaults, onRestoreDefault: () -> Unit = {},
    viewportInWindow: Rect? = null,
    onPreview: (List<TouchZone>?, Boolean) -> Unit = { _, _ -> },
    reverse: Boolean = false,
    modeLabel: String? = null,
    allowCalibration: Boolean = true,
    tabletNovel: Boolean = false,
) {
    var draft by remember { mutableStateOf(zones) }
    var resetRequested by remember { mutableStateOf(false) }
    val visible = draft ?: if (resetRequested) resetZones else defaults
    var selectedId by remember { mutableStateOf(visible.firstOrNull()?.id) }
    val selected = visible.firstOrNull { it.id == selectedId }
    val maxDistance = if (tabletNovel) 64f else 360f
    val range = (selected?.distanceDp ?: defaultDistanceDp).coerceAtMost(maxDistance)
    var calibrating by remember { mutableStateOf(false) }
    var completed by remember { mutableStateOf(false) }
    var sample by remember { mutableFloatStateOf(0f) }
    var controlsExpanded by remember { mutableStateOf(false) }
    var toolsAtTop by remember { mutableStateOf(false) }
    var trying by remember { mutableStateOf(false) }
    var geometryOnly by remember { mutableStateOf(false) }
    var activeHandle by remember { mutableStateOf<ZoneHandle?>(null) }
    var moving by remember { mutableStateOf(false) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val pixelDensity = density.density
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val hapticsEnabled = com.example.ui.feedback.LocalHapticsEnabled.current
    fun edit(zone: TouchZone) { draft = visible.map { if (it.id == zone.id) zone.normalized() else it } }
    fun startCalibration() { trying = false; calibrating = true; completed = false; sample = 0f; controlsExpanded = false }
    fun applyPreset(preset: List<TouchZone>) {
        draft = preset
        resetRequested = false
        selectedId = preset.last().id
        calibrating = false
        completed = false
        controlsExpanded = false
    }
    val latestPreview by rememberUpdatedState(onPreview)
    LaunchedEffect(draft, trying) { latestPreview(draft?.takeIf { it.isNotEmpty() }, trying) }
    DisposableEffect(Unit) { onDispose { latestPreview(null, false) } }
    BackHandler {
        when {
            trying -> trying = false
            geometryOnly -> geometryOnly = false
            else -> onDismiss()
        }
    }
    val dim by animateFloatAsState(if (trying) 0f else .17f, spring(1f, 500f), label = "readerEditDim")
    BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInWindow() }) {
        // No scale, aspect ratio, padding or re-pagination is applied to the underlying reading scene.
        val full = Rect(Offset.Zero, Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat()))
        val requested = viewportInWindow?.translate(-origin) ?: full
        val viewport = requested.intersect(full).takeIf { it.width > 0 && it.height > 0 } ?: full
        val viewportWidth = viewport.width / pixelDensity
        val viewportHeight = viewport.height / pixelDensity
        val handleInset = with(density) { 15.dp.toPx() }
        val reduceMotion = com.example.ui.feedback.LocalReduceMotion.current
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = dim)))
        if (!trying) {
            // Sibling shield, never an ancestor gesture interceptor around Android's curl surface.
            Box(Modifier.fillMaxSize().pointerInput(Unit) { awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).consume()
                do { val event = awaitPointerEvent(PointerEventPass.Initial); event.changes.forEach { it.consume() } }
                while (event.changes.any { it.pressed })
            } })
            Box(Modifier.offset { IntOffset(viewport.left.roundToInt(), viewport.top.roundToInt()) }
                .size(with(density) { viewport.width.toDp() }, with(density) { viewport.height.toDp() })) {
                visible.forEachIndexed { index, zone -> key(zone.id) {
                    var born by remember { mutableStateOf(false) }
                    LaunchedEffect(Unit) { born = true }
                    val appearance by animateFloatAsState(if (born) 1f else 0f,
                        if (reduceMotion) snap() else spring(.75f, 430f), label = "zoneCreation")
                    val (l, t, r, b) = listOf(zone.left, zone.top, zone.right, zone.bottom)
                    val selectedLayer = selectedId == zone.id
                    val active by animateFloatAsState(if (selectedLayer) 1f else 0f,
                        if (reduceMotion) snap() else spring(.8f, 450f), label = "zoneSelection")
                    val gripScale by animateFloatAsState(if (selectedLayer && moving) 1.18f else 1f,
                        if (reduceMotion) snap() else spring(.74f, 490f), label = "zoneHandlePress")
                    Canvas(Modifier.fillMaxSize()) {
                        val rect = Rect(l * size.width, t * size.height, r * size.width, b * size.height)
                            .inflate(-(1f - appearance) * min((r-l)*size.width, (b-t)*size.height) * .1f)
                        drawRoundRect(colors.primary.copy(alpha = (.025f + active * .065f) * appearance), rect.topLeft, rect.size, CornerRadius(10f))
                        drawRoundRect(Color.White.copy(alpha = .42f * appearance), rect.topLeft, rect.size, CornerRadius(10f), style = Stroke(DesignTokens.StrokeStrong.toPx()))
                        drawRoundRect(colors.primary.copy(alpha = (.5f + active * .5f) * appearance), rect.topLeft, rect.size, CornerRadius(10f), style = Stroke(DesignTokens.Hairline.toPx()))
                        if (active > .01f && !calibrating) {
                            ZoneHandle.entries.forEach { handle ->
                                val point = handle.point(zone, size, handleInset)
                                val scale = if (activeHandle == handle) gripScale else 1f
                                val outer = 7.dp.toPx() * scale
                                if (handle.x == 0 || handle.y == 0) {
                                    val horizontal = handle.x == 0
                                    val w = if (horizontal) outer * 2.5f else outer * 1.25f
                                    val h = if (horizontal) outer * 1.25f else outer * 2.5f
                                    val grip = Size(w, h)
                                    val anchor = point - Offset(w / 2f, h / 2f)
                                    drawRoundRect(colors.surface.copy(alpha = active), anchor, grip, CornerRadius(outer))
                                    drawRoundRect(colors.primary.copy(alpha = active), anchor, grip, CornerRadius(outer),
                                        style = Stroke(1.5.dp.toPx()))
                                } else {
                                    drawCircle(colors.surface.copy(alpha = active), outer, point)
                                    drawCircle(colors.primary.copy(alpha = active), outer * .63f, point)
                                }
                            }
                        }
                    }
                    // Labels are overlays, so even narrow edge regions remain at their true physical size.
                    val labelWidth = max(120f * pixelDensity, min(viewport.width * .8f, (r-l) * viewport.width - 16f * pixelDensity)).coerceAtMost(viewport.width)
                    if (selectedLayer && !moving && !geometryOnly && !calibrating) Box(Modifier.fillMaxSize()) {
                        Text("${index + 1} · ${zone.tap.label}\n${zone.swipe.label}",
                            color = Color.White, fontSize = DesignTokens.TypeCaption, textAlign = TextAlign.Center,
                            modifier = Modifier.offset { IntOffset((((l+r)*.5f*viewport.width)-labelWidth*.5f).coerceIn(0f, viewport.width-labelWidth).roundToInt(),
                                (((t+b)*.5f*viewport.height)-80f*pixelDensity).coerceAtLeast(t*viewport.height+12f*pixelDensity).roundToInt()) }
                                .width(with(density) { labelWidth.toDp() }).clip(PaperCrystal.Micro)
                                .background(colors.scrim.copy(alpha = .5f)).padding(DesignTokens.SpaceCompact))
                    }
                } }
                val currentVisible by rememberUpdatedState(visible)
                val currentSelected by rememberUpdatedState(selectedId)
                val currentCalibration by rememberUpdatedState(calibrating)
                val currentDraft by rememberUpdatedState(draft)
                val currentEdit by rememberUpdatedState<(TouchZone) -> Unit>({ edit(it) })
                Box(Modifier.fillMaxSize()
                    .semantics { contentDescription = tr("真实阅读区域：拖动区域移动，四角缩放；校准时在选中区域滑动") }
                    .pointerInput(viewport.width, viewport.height, pixelDensity) {
                        val dimensions = Size(size.width.toFloat(), size.height.toFloat())
                        val hitRadius = 25.dp.toPx()
                        val snapMargin = 9.dp.toPx()
                        val snapDistance = Offset(snapMargin / dimensions.width, snapMargin / dimensions.height)
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            down.consume()
                            val draftBeforeDrag = currentDraft
                            val selectedAtDown = currentVisible.firstOrNull { it.id == currentSelected }
                            val measuring = currentCalibration
                            val handle = if (measuring || selectedAtDown == null) null else ZoneHandle.entries
                                .map { it to (it.point(selectedAtDown, dimensions, handleInset) - down.position).getDistance() }
                                .minByOrNull { it.second }?.takeIf { it.second <= hitRadius }?.first
                            val x = down.position.x / dimensions.width
                            val y = down.position.y / dimensions.height
                            val target = when {
                                measuring -> selectedAtDown?.takeIf { it.contains(x, y) }
                                handle != null -> selectedAtDown
                                else -> TouchZone.hit(currentVisible, x, y)
                            } ?: return@awaitEachGesture
                            var dragged = false
                            var released = false
                            try {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (event.changes.any { it.id != down.id && it.pressed }) break
                                    val delta = change.position - down.position
                                    if (!dragged && delta.getDistance() > viewConfiguration.touchSlop) {
                                        dragged = true
                                        moving = !measuring
                                        activeHandle = handle
                                        selectedId = target.id
                                        if (!measuring && hapticsEnabled) haptics.performHapticFeedback(
                                            androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                                    }
                                    if (dragged) {
                                        if (measuring) sample = delta.getDistance() / pixelDensity
                                        else currentEdit(dragTouchZone(target, handle,
                                            Offset(delta.x / dimensions.width, delta.y / dimensions.height), snapDistance))
                                    }
                                    change.consume()
                                    if (!change.pressed) {
                                        released = true
                                        break
                                    }
                                }
                                if (released && !dragged && !measuring) {
                                    selectedId = target.id
                                } else if (released && measuring && sample >= 12f) {
                                    currentEdit(target.copy(distanceDp = sample.coerceIn(12f, maxDistance)))
                                    calibrating = false
                                    completed = true
                                    if (hapticsEnabled) haptics.performHapticFeedback(
                                        androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                                }
                            } finally {
                                if (dragged && !released && !measuring) draft = draftBeforeDrag
                                if (measuring && !released) sample = 0f
                                moving = false
                                activeHandle = null
                            }
                        }
                    })

                if (allowCalibration && selected?.swipe == SwipeAction.PAGE && calibrating) {
                    SwipeCalibrationArt(selected, range, vertical, viewportWidth, viewportHeight, calibrating, completed, sample, reverse)
                }
            }
        }
        AnimatedVisibility(visible = geometryOnly || trying,
            modifier = Modifier.align(Alignment.CenterEnd).safeDrawingPadding().padding(end = DesignTokens.SpaceSm),
            enter = if (reduceMotion) androidx.compose.animation.EnterTransition.None else fadeIn(tween(150)),
            exit = if (reduceMotion) androidx.compose.animation.ExitTransition.None else fadeOut(tween(120))) {
            Column(Modifier.acrylicPanel(PaperCrystal.Card, surfaceAlpha = .97f)
                .padding(horizontal = DesignTokens.SpaceCompact), horizontalAlignment = Alignment.CenterHorizontally) {
                if (trying) Text(tr("正在真实试读"), color = colors.onSurfaceVariant, fontSize = DesignTokens.TypeCaption,
                    modifier = Modifier.padding(top = DesignTokens.SpaceCompact))
                PullOutTextButton(onClick = { if (trying) trying = false else geometryOnly = false }) {
                    Text(tr(if (trying) "返回编辑" else "完成调整"))
                }
            }
        }
        val toolsAlignment by animateFloatAsState(if (toolsAtTop) -1f else 1f,
            if (reduceMotion) snap() else spring(.88f, 420f), label = "touchToolsPlacement")
        AnimatedVisibility(visible = !geometryOnly && !trying && !moving,
            modifier = Modifier.align(BiasAlignment(0f, toolsAlignment)),
            enter = if (reduceMotion) androidx.compose.animation.EnterTransition.None else fadeIn(tween(140)),
            exit = if (reduceMotion) androidx.compose.animation.ExitTransition.None else fadeOut(tween(110))) {
        Column(Modifier
            .safeDrawingPadding().padding(DesignTokens.SpaceSm).widthIn(max = com.example.ui.adaptive.AdaptiveSpec.sheetMaxWidth).fillMaxWidth()
            .acrylicPanel(PaperCrystal.Card, surfaceAlpha = .97f)
            .padding(horizontal = DesignTokens.SpaceMd), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PullOutIconButton(
                    icon = Icons.Default.Close,
                    contentDescription = tr("取消编辑"),
                    onClick = onDismiss
                )
                Column(Modifier.weight(1f).padding(vertical = DesignTokens.SpaceSm)) {
                    Text(tr("自定义触控分区"), style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
                    val headerHint = when {
                        calibrating -> tr("滑动一页以校准距离")
                        completed -> tr("✓ 已校准")
                        modeLabel != null -> modeLabel
                        else -> null
                    }
                    if (headerHint != null) {
                        Text(headerHint, color = colors.primary, fontSize = DesignTokens.TypeCaption)
                    }
                }
                PullOutTextButton(onClick = { onPreview(null, false); if (resetRequested) onRestoreDefault(); onSave(draft); onDismiss() }) {
                    Text(tr("保存"))
                }
            }
            FlowRow(horizontalArrangement = Arrangement.Center, verticalArrangement = Arrangement.Center) {
                PullOutTextButton(onClick = {
                    val added = TouchZone()
                    draft = visible + added
                    selectedId = added.id
                    calibrating = false
                    controlsExpanded = true
                }, enabled = visible.size < 64) { Text(tr("添加分区")) }
                PullOutTextButton(onClick = { controlsExpanded = !controlsExpanded }) { Text(if (controlsExpanded) tr("收起工具") else tr("分区动作")) }
                PullOutTextButton(onClick = { applyPreset(oneHandZones(false)) }) { Text(tr("左手 L")) }
                PullOutTextButton(onClick = { applyPreset(oneHandZones(true)) }) { Text(tr("右手 L")) }
                if (tabletNovel) PullOutTextButton(onClick = { applyPreset(tabletNovelGripZones(!vertical && allowCalibration)) }) {
                    Text(tr("平板双手握持"))
                }
                PullOutTextButton(onClick = { calibrating = false; controlsExpanded = false; trying = true }) { Text(tr("试读")) }
                PullOutIconButton(icon = Icons.Default.OpenInFull, contentDescription = tr("全屏调整"),
                    onClick = { calibrating = false; geometryOnly = true })
                PullOutIconButton(icon = if (toolsAtTop) Icons.Default.VerticalAlignBottom else Icons.Default.VerticalAlignTop,
                    contentDescription = tr("工具移到另一侧"), onClick = { toolsAtTop = !toolsAtTop })
            }
            com.example.ui.components.PullOutVisibility(visible = controlsExpanded) {
                Column(Modifier.fillMaxWidth().heightIn(max = this@BoxWithConstraints.maxHeight * .52f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(DesignTokens.SpaceCompact)) {
                    if (selected != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("分区 ${visible.indexOf(selected) + 1}", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            PullOutTextButton(onClick = { draft = visible.filterNot { it.id == selected.id } + selected }) { Text(tr("置顶")) }
                            PullOutIconButton(
                                icon = Icons.Default.DeleteOutline,
                                contentDescription = tr("删除分区"),
                                onClick = { draft = visible.filterNot { it.id == selected.id }; selectedId = draft?.lastOrNull()?.id; calibrating = false }
                            )
                        }
                        Text(tr("点击行为"), style = MaterialTheme.typography.labelLarge)
                        ActionChoices(TouchAction.entries.filter { !comic || it != TouchAction.LISTEN }, selected.tap, { it.label }) { edit(selected.copy(tap = it)) }
                        Text(tr("滑动行为"), style = MaterialTheme.typography.labelLarge)
                        ActionChoices(SwipeAction.entries, selected.swipe, { it.label }) { swipe ->
                            edit(selected.copy(swipe = swipe, distanceDp = selected.distanceDp.takeIf { swipe == SwipeAction.PAGE }))
                            calibrating = false
                        }
                        if (allowCalibration && selected.swipe == SwipeAction.PAGE) {
                            if (selected.distanceDp != null) {
                                Text("触发距离 ${range.roundToInt()} dp", color = colors.primary, fontSize = DesignTokens.TypeCaption)
                                CialloCrystalSlider(
                                    value = range.coerceIn(12f, maxDistance),
                                    onValueChange = { edit(selected.copy(distanceDp = it)); completed = false },
                                    variant = CrystalSliderVariant.Compact, contentDescription = tr("触发距离"),
                                    valueRange = 12f..maxDistance, formatLabel = { "${it.roundToInt()} dp" },
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(DesignTokens.SpaceSm)) {
                                PullOutTextButton(onClick = { startCalibration() }) { Icon(Icons.Default.Gesture, null); Text(tr("校准滑动")) }
                                if (selected.distanceDp != null) PullOutTextButton(onClick = { edit(selected.copy(distanceDp = null)); completed = false }) {
                                    Text(tr("使用默认距离"))
                                } else PullOutTextButton(onClick = { edit(selected.copy(distanceDp = range.coerceIn(12f, maxDistance))) }) {
                                    Text(tr("手动调整"))
                                }
                            }
                        }
                    }
                    PullOutTextButton(onClick = { draft = null; resetRequested = true; selectedId = resetZones.firstOrNull()?.id; calibrating = false; completed = false }) { Text(tr("重置当前模式")) }
                }
            }
            if (!controlsExpanded && allowCalibration && selected?.swipe == SwipeAction.PAGE &&
                (calibrating || selected.distanceDp != null)) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (calibrating && sample >= 12f) "本次 ${sample.roundToInt()} dp" else if (selected.distanceDp == null) tr("原有判定 · 可拖动范围条端点") else "触发距离 ${range.roundToInt()} dp",
                    Modifier.weight(1f), color = colors.primary, fontSize = DesignTokens.TypeCaption)
                PullOutTextButton(onClick = { if (calibrating) calibrating = false else startCalibration() }) { Text(if (calibrating) tr("手动调整") else tr("重新校准")) }
            }
        }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> ActionChoices(items: List<T>, selected: T, label: (T) -> String, choose: (T) -> Unit) {
    val colors = MaterialTheme.colorScheme
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(DesignTokens.SpaceCompact),
        verticalArrangement = Arrangement.spacedBy(DesignTokens.SpaceCompact),
    ) {
        items.forEach { item ->
            val isSelected = selected == item
            val bg by animateColorAsState(
                targetValue = if (isSelected) colors.primary.copy(alpha = .14f) else colors.surfaceVariant.copy(alpha = .35f),
                label = "touchActionBg",
            )
            val border by animateColorAsState(
                targetValue = if (isSelected) colors.primary.copy(alpha = .52f) else colors.outlineVariant.copy(alpha = .38f),
                label = "touchActionBorder",
            )
            val fg by animateColorAsState(
                targetValue = if (isSelected) colors.primary else colors.onSurfaceVariant,
                label = "touchActionFg",
            )
            Surface(
                shape = PaperCrystal.Pill,
                color = bg,
                border = BorderStroke(if (isSelected) 1.dp else 0.5.dp, border),
                modifier = Modifier
                    .selectable(
                        selected = isSelected,
                        role = androidx.compose.ui.semantics.Role.RadioButton,
                        onClick = { choose(item) },
                    ),
            ) {
                Text(
                    text = label(item),
                    fontSize = DesignTokens.TypeCaption,
                    fontWeight = if (isSelected) androidx.compose.ui.text.font.FontWeight.SemiBold else androidx.compose.ui.text.font.FontWeight.Medium,
                    color = fg,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                )
            }
        }
    }
}

/** Decoration only: never intercepts the calibration pointer stream. */
@Composable
private fun SwipeCalibrationArt(zone: TouchZone, distance: Float, vertical: Boolean, viewportW: Float, viewportH: Float,
                                guiding: Boolean, complete: Boolean, sample: Float, reverse: Boolean) {
    val accent = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val surface = MaterialTheme.colorScheme.surface
    val reduce = com.example.ui.feedback.LocalReduceMotion.current
    val phase = remember { Animatable(0f) }
    val bidirectional = zone.tap != TouchAction.PREVIOUS && zone.tap != TouchAction.NEXT
    var demoAction by remember(zone.id, zone.tap) { mutableStateOf(if (zone.tap == TouchAction.PREVIOUS) TouchAction.PREVIOUS else TouchAction.NEXT) }
    val labelPaint = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textAlign = android.graphics.Paint.Align.CENTER } }
    val flash = remember { Animatable(0f) }
    LaunchedEffect(complete) { if (complete) { flash.snapTo(1f); flash.animateTo(0f, spring(.85f, 180f)) } }
    val animatedDistance by animateFloatAsState(distance, spring(.86f, 580f), label = "swipeRangeLength")
    LaunchedEffect(guiding, reduce, zone.id, zone.tap, reverse) {
        if (guiding && !reduce) while (true) {
            phase.snapTo(0f); phase.animateTo(1f, tween(2200, easing = LinearEasing)); kotlinx.coroutines.delay(450)
            if (bidirectional) demoAction = if (demoAction == TouchAction.NEXT) TouchAction.PREVIOUS else TouchAction.NEXT
        }
    }
    val success by animateFloatAsState(if (complete) 1f else 0f, spring(.55f, 280f), label = "calibrationSuccess")
    Canvas(Modifier.fillMaxSize()) {
        val center = Offset((zone.left + zone.right) * .5f * size.width, (zone.top + zone.bottom) * .5f * size.height)
        val axisScale = if (vertical) size.height / viewportH else size.width / viewportW
        val length = animatedDistance * axisScale
        val axis = if (vertical) Offset(0f, 1f) else Offset(1f, 0f)
        val start = center - axis * (length / 2)
        val end = center + axis * (length / 2)
        drawLine(accent.copy(alpha = .12f), start, end, DesignTokens.SpaceComfortable.toPx(), StrokeCap.Round)
        drawLine(accent.copy(alpha = .7f), start, end, DesignTokens.StrokeStrong.toPx(), StrokeCap.Round)
        drawCircle(surface, DesignTokens.SpaceCompact.toPx(), start); drawCircle(accent, DesignTokens.StrokeStrong.toPx(), start)
        drawCircle(surface, (7 + success * 2).dp.toPx(), end); drawCircle(accent, DesignTokens.SpaceXs.toPx(), end)
        if (flash.value > .01f) {
            drawCircle(secondary.copy(alpha = .24f * flash.value), (12f + 26f * (1f - flash.value)).dp.toPx(), end, style = Stroke(DesignTokens.CardElevation.toPx()))
            for (i in 0..5) { val angle = i * PI.toFloat() / 3; val radius = (12f + 18f * (1f - flash.value)).dp.toPx()
                drawCircle(accent.copy(alpha = flash.value * .65f), 1.5.dp.toPx(), end + Offset(cos(angle), sin(angle)) * radius) }
        }
        if (success > .01f) drawCircle(secondary.copy(alpha = .16f * (1 - (success - 1).coerceAtLeast(0f))), (18 * success).dp.toPx(), end, style = Stroke(DesignTokens.CardElevation.toPx()))
        // Opposite physical directions, including RTL. These are examples, never a gesture constraint.
        val normal = if (vertical) Offset(1f, 0f) else Offset(0f, -1f)
        val actions = if (bidirectional) listOf(TouchAction.PREVIOUS, TouchAction.NEXT) else listOf(zone.tap)
        actions.forEachIndexed { index, action ->
            val sign = swipeGuideSign(action, reverse)
            val lane = center + normal * ((if (index == 0) 22f else -22f).dp.toPx())
            val head = lane + axis * (sign * length / 2f)
            val tail = lane - axis * (sign * length / 2f)
            val guide = Path().apply {
                moveTo(tail.x, tail.y); quadraticTo(center.x + normal.x * 9.dp.toPx(), center.y + normal.y * 9.dp.toPx(), head.x, head.y)
            }
            drawPath(guide, accent.copy(alpha = .5f), style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 5.dp.toPx()))))
            drawLine(accent, head, head - axis * (sign * 7.dp.toPx()) + normal * 4.dp.toPx(), 1.5.dp.toPx(), StrokeCap.Round)
            drawLine(accent, head, head - axis * (sign * 7.dp.toPx()) - normal * 4.dp.toPx(), 1.5.dp.toPx(), StrokeCap.Round)
            labelPaint.color = accent.toArgb(); labelPaint.textSize = 11.sp.toPx()
            drawContext.canvas.nativeCanvas.drawText(action.label, lane.x + normal.x * 12.dp.toPx(),
                lane.y + normal.y * 12.dp.toPx(), labelPaint)
        }
        if (guiding) {
            val direction = swipeGuideSign(demoAction, reverse)
            val demoAxis = axis * direction
            val demoStart = center - demoAxis * (length / 2)
            val p = phase.value
            val travel = ((p - .12f) / .65f).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
            val tip = demoStart + demoAxis * (length * travel)
            val normal = if (vertical) Offset(1f, 0f) else Offset(0f, -1f)
            val path = Path().apply {
                moveTo(demoStart.x, demoStart.y)
                val c1 = demoStart + demoAxis * length * .32f + normal * 7.dp.toPx()
                val c2 = tip - demoAxis * length * .15f + normal * 5.dp.toPx()
                cubicTo(c1.x, c1.y, c2.x, c2.y, tip.x, tip.y)
            }
            drawPath(path, Brush.linearGradient(listOf(secondary.copy(alpha = .25f), accent), demoStart, tip + Offset(1f, 1f)),
                style = Stroke(DesignTokens.CardElevation.toPx(), cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(DesignTokens.SpaceXs.toPx(), 5.dp.toPx()), -p * 60.dp.toPx())))
            val alpha = (sin(PI * p).toFloat() * 1.6f).coerceIn(0f, 1f)
            drawCircle(accent.copy(alpha = .10f * alpha), DesignTokens.SpaceLoose.toPx(), tip)
            drawRoundRect(surface.copy(alpha = .9f * alpha), tip - Offset(5.dp.toPx(), DesignTokens.CardElevation.toPx()), Size(DesignTokens.SpaceMd.toPx(), 26.dp.toPx()), CornerRadius(7.dp.toPx()))
            drawCircle(Color.White.copy(alpha = alpha * .8f), DesignTokens.SpaceXs.toPx(), tip + Offset(DesignTokens.Hairline.toPx(), DesignTokens.SpaceXs.toPx()))
            drawCircle(accent.copy(alpha = .7f * alpha), DesignTokens.SpaceCompact.toPx(), tip, style = Stroke(DesignTokens.Hairline.toPx()))
            if (sample > 0) drawLine(secondary, demoStart, demoStart + demoAxis * (sample * axisScale), DesignTokens.CardElevation.toPx(), StrokeCap.Round)
        }
    }
}
