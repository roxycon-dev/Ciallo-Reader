package com.example.ui.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import com.example.ui.components.PlayPauseMorphButton
import com.example.ui.components.LocalRenderQuality
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import androidx.navigation.NavHostController
import com.example.MainViewModel
import com.example.data.ListeningState
import com.example.i18n.tr
import com.example.library.LibraryViewModel
import com.example.ui.components.AppRailWidth
import com.example.ui.components.pullOutClickable
import com.example.ui.theme.AppFonts
import com.example.ui.reader.listening.*
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.navigation.compose.currentBackStackEntryAsState
import com.example.ui.wenku.*
import kotlin.math.abs
import kotlin.math.sin

internal data class ListeningDock(val bottom: Dp, val rail: Boolean)

@Composable
internal fun GlobalListeningMiniPill(
    placement: ListeningPlacement?,
    dock: State<ListeningDock?>,
    navigationBottom: Dp,
    nav: NavHostController,
    model: MainViewModel,
    library: LibraryViewModel,
) {
    val manager = model.ttsManager
    val entry by nav.currentBackStackEntryAsState()
    val view = LocalView.current
    val undo = rememberListeningUndo(manager)
    var stoppedBounds by remember { mutableStateOf<PillBounds?>(null) }
    var stoppedRoute by remember { mutableStateOf<String?>(null) }
    // Don't subscribe to paragraph/timer changes while the placement is hidden.
    val playback = if (placement != null) manager.state.collectAsStateWithLifecycle().value else null
    val visible = placement?.takeIf { playback?.matchesTarget(it.target) == true }
    val anchor = when {
        visible == null -> null
        visible.home -> dock.value
        else -> ListeningDock(navigationBottom, false)
    }
    val bounds = if (visible != null && anchor != null) PillBounds(anchor, visible.height) else null
    ListeningPillPresence(bounds, ended = rememberListeningIdentity(manager.state) == null) { onThrow ->
        if (visible == null || playback == null) return@ListeningPillPresence
        val target = visible.target
        // Revalidate publication and the opaque source/work pair on release. A
        // pointer event can arrive between a re-lock and the next composition.
        fun allowed() = nav.currentBackStackEntry?.destination?.route == visible.route &&
            model.currentListeningTarget()?.sameWorkAs(target) == true
        key(target.key, target.online?.sourceId, target.online?.id) {
            ListeningPillContent(
                target, playback, visible.height,
                onOpen = { if (allowed()) openListeningDestination(visible, nav, model, library) },
                onToggle = { if (allowed()) { view.listeningHaptic(ListeningHaptic.Toggle); manager.toggleFromMiniPlayer(target.key) } },
                onStop = {
                    if (allowed()) {
                        stoppedBounds = bounds
                        stoppedRoute = visible.route
                        view.listeningHaptic(ListeningHaptic.Stop)
                        manager.stop()
                    }
                },
                onThrow = onThrow,
            )
        }
    }
    LaunchedEffect(undo, stoppedBounds) {
        if (undo == null && stoppedBounds != null) {
            delay(140)
            stoppedBounds = null
            stoppedRoute = null
        }
    }
    val stopped = if (stoppedBounds != null) manager.stoppedChapter() else null
    val identity = stopped?.let { ListeningIdentity(it.bookKey, it.bookTitle, it.onlineBook) }
    val accessible = identity != null && rememberVisibleListeningTarget(model, identity) != null
    if (accessible && entry?.destination?.route == stoppedRoute && !WenkuSheetRegistry.anyOpen &&
        LocalWindowInfo.current.isWindowFocused && WindowInsets.ime.getBottom(LocalDensity.current) == 0) {
        stoppedBounds?.let { geometry ->
            val colors = MaterialTheme.colorScheme
            val chrome = remember(colors.surface, colors.onSurface, colors.primary) {
                listeningChrome(colors.surface, colors.onSurface, colors.primary)
            }
            val atEnd = listeningPillAtEnd(com.example.ui.adaptive.rememberWindowPosture())
            Box(Modifier.fillMaxSize().listeningPillDock(geometry, atEnd),
                contentAlignment = if (atEnd) Alignment.BottomEnd else Alignment.BottomCenter) {
                val reduce = com.example.ui.feedback.LocalReduceMotion.current
                AnimatedVisibility(undo != null, modifier = Modifier.padding(horizontal = 16.dp),
                    enter = if (reduce) fadeIn(tween(120)) else fadeIn(tween(180, delayMillis = 80)) +
                        scaleIn(tween(180, delayMillis = 80, easing = EaseOutCubic), initialScale = .92f),
                    exit = fadeOut(tween(140))) {
                    ListeningUndoChip(chrome, onUndo = {
                        if (undo != null && model.currentListeningTarget(identity) != null) {
                            view.listeningHaptic(ListeningHaptic.Toggle)
                            manager.undoStop()
                        }
                    })
                }
            }
        }
    }
}

@Composable
private fun listeningPillAtEnd(posture: com.example.ui.adaptive.WindowPosture): Boolean =
    posture == com.example.ui.adaptive.WindowPosture.TABLET_LANDSCAPE || LocalFoldPosture.current.isBook

@Composable
private fun Modifier.listeningPillDock(bounds: PillBounds, atEnd: Boolean): Modifier =
    windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
        .padding(start = if (bounds.dock.rail) AppRailWidth else 0.dp, end = if (atEnd) 4.dp else 0.dp,
            bottom = bounds.dock.bottom + if (atEnd) 14.dp else 10.dp)

internal fun ListeningTarget.sameWorkAs(other: ListeningTarget): Boolean =
    key == other.key && local?.id == other.local?.id &&
        online?.sourceId == other.online?.sourceId && online?.id == other.online?.id

internal fun ListeningState.matchesTarget(target: ListeningTarget): Boolean {
    val active = identity() ?: return false
    return active.key == target.key && active.online?.sourceId == target.online?.sourceId &&
        active.online?.id == target.online?.id
}

internal fun ListeningState.drivesRecord(): Boolean =
    chapter != null && playing && !preparing && !finished && buffering == null && error == null

internal data class PillBounds(val dock: ListeningDock, val height: Dp)
internal data class PillThrow(val offset: Float, val velocity: Float, val width: Int)

/** Never use AnimatedVisibility on book data. Only scalar bounds survive a real
 * stop. Loss of permission/focus, a modal or an unknown route tears down every
 * layer synchronously, including all actions, artwork and accessibility nodes. */
@Composable
internal fun ListeningPillPresence(
    bounds: PillBounds?,
    ended: Boolean,
    content: @Composable ((PillThrow) -> Unit) -> Unit,
) {
    var previous by remember { mutableStateOf<PillBounds?>(null) }
    if (bounds == null && previous == null) return
    val motion = rememberWenkuAccessibility().decorativeMotion && LocalRenderQuality.current.decorativeEffects
    val shown = bounds != null
    if (!shown && (!ended || !motion)) {
        SideEffect { previous = null }
        return
    }
    val geometry = bounds ?: previous ?: return
    val launch = remember { mutableStateOf<PillThrow?>(null) }
    val progress = remember { Animatable(if (motion) 0f else 1f) }
    if (shown) SideEffect { previous = bounds }
    val impulse = if (shown) null else launch.value
    LaunchedEffect(shown, motion) {
        when {
            !motion -> progress.snapTo(1f)
            shown -> {
                launch.value = null
                progress.animateTo(1f, spring(dampingRatio = .86f, stiffness = 470f))
            }
            else -> {
                val v = if (impulse == null) 0f else
                    (abs(impulse.velocity) / (impulse.width - abs(impulse.offset)).coerceAtLeast(1f))
                        .coerceAtMost(18f)
                progress.animateTo(0f, spring(dampingRatio = 1f, stiffness = 680f), initialVelocity = -v)
                previous = null
            }
        }
    }
    val posture = com.example.ui.adaptive.rememberWindowPosture()
    val atEnd = listeningPillAtEnd(posture)
    // The pill artwork already has a 16dp horizontal gutter; add 4dp, not another 20dp.
    val cap = if (atEnd) 376.dp else if (posture.isTablet) 412.dp else 510.dp
    Box(
        Modifier.fillMaxSize().listeningPillDock(geometry, atEnd),
        contentAlignment = if (atEnd) Alignment.BottomEnd else Alignment.BottomCenter,
    ) {
        Box(Modifier.widthIn(max = cap).fillMaxWidth().height(geometry.height).graphicsLayer {
            val p = if (motion) progress.value.coerceIn(0f, 1f) else 1f
            alpha = p
            if (impulse == null) {
                translationY = size.height * .36f * (1f - p)
                scaleX = .72f + .28f * p
                scaleY = .85f + .15f * p
            } else {
                val edge = if (impulse.offset > 0f) size.width else -size.width
                translationX = impulse.offset + (edge - impulse.offset) * (1f - p)
            }
        }) {
            if (shown) content { launch.value = it }
            else Spacer(Modifier.fillMaxSize().padding(horizontal = 16.dp)
                .background(MaterialTheme.colorScheme.surface.copy(alpha = .80f), PaperCrystal.Pill))
        }
    }
}

internal fun dismissListeningPill(distance: Float, width: Int, density: Float, velocity: Float = 0f): Boolean {
    if (!distance.isFinite() || width <= 0 || density <= 0f || !density.isFinite()) return false
    val threshold = maxOf(width * .32f, 96f * density)
    if (abs(distance) >= threshold) return true
    // A small high-speed flick is intentional, a jitter or reversal is not.
    return velocity.isFinite() && distance * velocity > 0f && abs(velocity) >= 1100f * density
}

internal fun ListeningState.paragraphProgress(): Float {
    val count = chapter?.paragraphs?.size ?: return 0f
    return if (count == 0) 0f else (paragraph.coerceIn(0, count - 1) + 1f) / count
}

@Composable
internal fun ListeningPillContent(
    target: ListeningTarget,
    playback: ListeningState,
    height: Dp,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
    onStop: () -> Unit,
    onThrow: (PillThrow) -> Unit = {},
) {
    if (!playback.matchesTarget(target)) return
    val chapter = playback.chapter ?: return
    val running = playback.playing || playback.preparing
    val fraction = playback.chapterProgress
    val buffering = rememberListeningBuffering(playback.buffering ?: "正在准备语音".takeIf { playback.preparing })
    val colors = MaterialTheme.colorScheme
    val chrome = remember(colors.surface, colors.onSurface, colors.primary) {
        listeningChrome(colors.surface, colors.onSurface, colors.primary)
    }
    val view = LocalView.current
    val animate = rememberWenkuAccessibility().decorativeMotion && LocalRenderQuality.current.decorativeEffects
    val stop by rememberUpdatedState(onStop)
    val fling by rememberUpdatedState(onThrow)
    var offset by remember(target.key) { mutableFloatStateOf(0f) }
    var dragging by remember(target.key) { mutableStateOf(false) }
    val displacement = animateFloatAsState(
        offset, if (dragging || !animate) snap() else spring(stiffness = Spring.StiffnessMedium),
        label = "listeningDismiss",
    )
    WenkuGlassSurface(
        modifier = Modifier.widthIn(max = 510.dp).fillMaxWidth().padding(horizontal = 16.dp)
            .height(height).testTag("listening_mini_pill")
            // Read in a stable, untranslated input frame. A translated pointer
            // receiver otherwise feeds its own displacement back into velocity.
            .pointerInput(target.key, animate) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    if (down.isConsumed) return@awaitEachGesture
                    var snapped = false
                    val tracker = VelocityTracker()
                    tracker.addPosition(down.uptimeMillis, down.position)
                    try {
                        while (true) {
                            val change = awaitPointerEvent(PointerEventPass.Initial).changes.singleOrNull()
                                ?: break
                            if (change.id != down.id || change.isConsumed) break
                            tracker.addPosition(change.uptimeMillis, change.position)
                            val travel = change.position - down.position
                            if (!dragging) {
                                if (!change.pressed || (abs(travel.y) > abs(travel.x) &&
                                        abs(travel.y) > viewConfiguration.touchSlop)) {
                                    break
                                }
                                if (abs(travel.x) < viewConfiguration.touchSlop) continue
                                dragging = true
                            }
                            change.consume()
                            offset = travel.x.coerceIn(-size.width.toFloat(), size.width.toFloat())
                            if (!snapped && dismissListeningPill(offset, size.width, density, 0f)) {
                                snapped = true
                                view.listeningHaptic(ListeningHaptic.Snap)
                            }
                            if (!change.pressed) {
                                val speed = tracker.calculateVelocity().x.takeIf { it.isFinite() } ?: 0f
                                if (dismissListeningPill(offset, size.width, density, speed)) {
                                    if (animate) fling(PillThrow(offset, speed, size.width))
                                    stop()
                                }
                                break
                            }
                        }
                    } finally {
                        dragging = false
                        offset = 0f
                    }
                }
            }.graphicsLayer {
                translationX = if (!animate) 0f else if (dragging) offset else displacement.value
                alpha = if (animate) 1f - (abs(translationX) / size.width.coerceAtLeast(1f)).coerceAtMost(.35f) else 1f
            },
        shape = PaperCrystal.Pill,
        tint = colors.surface.copy(alpha = .92f),
    ) {
        Box(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxSize().padding(start = 14.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier.weight(1f).fillMaxHeight().testTag("listening_mini_open")
                        .semantics {
                            customActions = listOf(CustomAccessibilityAction(tr("停止朗读")) { stop(); true })
                        }
                        .pullOutClickable(role = Role.Button, onClickLabel = tr("返回阅读"), onClick = onOpen),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ListeningVinyl(target.title, target.cover, chrome, running, buffering != null,
                        fraction, playback.error != null, 44.dp, outerInk = colors.onSurface, outerSurface = colors.surface)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            target.title, color = colors.onSurface,
                            fontFamily = AppFonts.Serif, fontSize = 15.sp,
                            lineHeight = 20.sp, fontWeight = FontWeight.Bold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            (playback.error ?: buffering ?: playback.notice)?.let { listeningStatus(it) } ?: chapter.title,
                            color = if (playback.error != null) colors.error else colors.onSurfaceVariant,
                            style = MaterialTheme.typography.labelSmall.copy(lineHeight = 17.sp),
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    ListeningBars(running && buffering == null && playback.error == null && animate, colors.primary)
                }
                PlayPauseMorphButton(
                    isPlaying = running, onClick = onToggle,
                    description = tr(if (running) "暂停" else "继续听书"),
                    modifier = Modifier.testTag("listening_mini_toggle"),
                    sizeDp = 48, motion = animate, haptic = false,
                )
            }
            val smoothFraction by animateFloatAsState(
                targetValue = fraction,
                animationSpec = if (animate) tween(220, easing = FastOutSlowInEasing) else snap(),
                label = "listeningMiniProgress",
            )
            Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 30.dp)
                    .height(2.dp).clip(CircleShape).background(colors.primary.copy(alpha = .15f))
                    .testTag("listening_mini_progress")
                    .semantics { progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f) },
            ) {
                Spacer(
                    Modifier.fillMaxWidth(smoothFraction).fillMaxHeight()
                        .clip(CircleShape).background(colors.primary),
                )
            }
        }
    }
}

@Composable
private fun ListeningBars(animate: Boolean, ink: Color) {
    val amplitude = animateFloatAsState(if (animate) 1f else 0f, tween(300), label = "listening bars")
    val phase = remember { mutableFloatStateOf(0f) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, animate) {
        if (!animate) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val start = withFrameNanos { it }
            val from = phase.floatValue
            while (true) withFrameNanos {
                phase.floatValue = ((from + (it - start) / 1_240_000_000.0 * Math.PI * 2) % (Math.PI * 2)).toFloat()
            }
        }
    }
    Canvas(Modifier.padding(horizontal = 8.dp).size(15.dp, 20.dp)) {
        for (i in 0..2) {
            val x = size.width * (i + .5f) / 3f
            val pulse = sin(phase.floatValue + 1.8f * i) * .13f * amplitude.value
            val radius = size.height * ((if (i == 1) .31f else .20f) + pulse)
            drawLine(ink, Offset(x, center.y - radius), Offset(x, center.y + radius),
                strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
        }
    }
}
