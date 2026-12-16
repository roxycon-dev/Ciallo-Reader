package com.example.ui.cover

import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.example.i18n.tr
import com.example.ui.components.AppToast
import com.example.ui.components.PullOutDialog
import com.example.ui.components.PullOutTextButton
import com.example.ui.feedback.HapticKind
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.feedback.rememberAppHaptics
import com.example.ui.wenku.CoverAtmosphereCache
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuMotion
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.crystalRim
import com.example.ui.wenku.rememberWenkuAccessibility
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private class Composition(val source: Bitmap, val turns: Int = 0, val mirror: Boolean = false) {
    val width = if (turns % 2 == 0) source.width else source.height
    val height = if (turns % 2 == 0) source.height else source.width
    val bleed = CropState(true, CropState.centered(width, height, true))
    val free = CropState(false, CropState.whole)

    // Rotation is in display coordinates (after mirroring), not raw image coordinates.
    fun rotate() = Composition(source, (turns + if (mirror) 3 else 1) % 4, mirror)

    fun flip() = Composition(source, turns, !mirror).also { next ->
        fun reflect(old: CropState, new: CropState) {
            val area = old.area
            new.area = Rect(1f - area.right, area.top, 1f - area.left, area.bottom)
            new.zoom = old.zoom
        }
        reflect(bleed, next.bleed)
        reflect(free, next.free)
    }
}

private class DisplayFrame(val composition: Composition, val image: Bitmap) {
    val token = Any() // A small identity for previews; don't retain retired transformed bitmaps.
}

/** The caller closes its management sheet only after onSave returns from a successful write.
 * The picker load, transforms and encoding belong to this dialog's lifetime, never a global job. */
@Composable
fun BookCoverCropScreen(
    source: CoverSource,
    onCancel: () -> Unit,
    onSave: suspend (jpeg: ByteArray) -> Unit,
) = key(source) {
    val context = LocalContext.current
    val cancel by rememberUpdatedState(onCancel)
    val save by rememberUpdatedState(onSave)
    val scope = rememberCoroutineScope()
    val transformLock = remember { Mutex() }
    val haptics = rememberAppHaptics()
    val reduceMotion = rememberWenkuAccessibility().reduceMotion
    var edit by remember { mutableStateOf<Composition?>(null) }
    var frame by remember { mutableStateOf<DisplayFrame?>(null) }
    var surround by remember { mutableStateOf(false) }
    var encoding by remember { mutableStateOf<Job?>(null) }
    var writing by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var closing by remember { mutableStateOf(false) }
    var expandedProof by remember { mutableStateOf<Preview?>(null) }
    val proofVisibility = remember { MutableTransitionState(false) }
    fun proofOnStage() =
        proofVisibility.currentState || proofVisibility.targetState || !proofVisibility.isIdle
    val showingProof = proofOnStage()
    LaunchedEffect(showingProof) {
        if (!proofOnStage()) expandedProof = null
    }
    val busy = encoding != null
    fun closeEditor() {
        if (closing || writing) return
        closing = true
        encoding?.cancel()
        cancel()
    }
    val dismiss: () -> Unit = {
        if (proofVisibility.targetState) proofVisibility.targetState = false
        else if (!proofOnStage()) closeEditor()
    }
    LaunchedEffect(source) {
        val loaded = CustomCoverEngine.load(context, source)
        if (loaded == null) {
            AppToast.makeText(context, tr("图片无法解析，请更换其他图片"), Toast.LENGTH_SHORT).show()
            closeEditor()
        } else edit = Composition(loaded)
    }

    val current = edit
    LaunchedEffect(current) {
        if (current == null) return@LaunchedEffect
        val display = try {
            // A cancelled native bitmap rotation may still finish. Don't queue several
            // 2048px allocations in parallel when the controls are tapped repeatedly.
            transformLock.withLock {
                withContext(Dispatchers.Default) {
                    CustomCoverEngine.transform(current.source, current.turns, current.mirror)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
        if (edit !== current || closing) return@LaunchedEffect
        if (display == null) {
            AppToast.makeText(context, tr("图片无法解析，请更换其他图片"), Toast.LENGTH_SHORT).show()
            closeEditor()
        } else frame = DisplayFrame(current, display)
    }
    val displayed = frame
    val transforming = displayed?.composition !== current
    val state = displayed?.composition?.let { if (surround) it.free else it.bleed }
    val finish: () -> Unit = finish@{
        // Read live state, not the previous frame's click closure. Rapid edits may reach
        // this callback before the UI can disable Done.
        val latest = frame ?: return@finish
        if (latest.composition !== edit || encoding != null || proofOnStage() || closing) return@finish
        val mode = surround
        val selection = (if (mode) latest.composition.free else latest.composition.bleed).area
        failed = false
        encoding = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val bytes = CustomCoverEngine.jpeg(latest.image, selection, mode)
                ensureActive()
                writing = true // Don't dismiss while the atomic file/Room mutation is committing.
                save(bytes)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            } catch (_: OutOfMemoryError) {
                failed = true
            } finally {
                writing = false
                encoding = null
            }
        }
        encoding?.start()
    }
    // The existing crop-stage/toolbar may also be hosted from other features and read
    // the application motion local. Give them the same setting as the new controls here.
    CompositionLocalProvider(LocalReduceMotion provides reduceMotion) {
        PullOutDialog(
            onDismissRequest = dismiss,
            properties = DialogProperties(
                usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
                dismissOnClickOutside = false, dismissOnBackPress = !writing,
            ),
        ) {
            Column(Modifier.fillMaxSize().background(CropRoomInk).safeDrawingPadding()) {
                CropRoomHeader(
                    saving = busy, showingProof = showingProof,
                    canCancel = !writing && !closing,
                    canSave = displayed != null && !transforming && !busy && !showingProof && !closing,
                    dismiss = dismiss, finish = finish,
                )
                if (failed) Text(
                    tr("保存失败，请重试"), color = CropRoomGold, fontSize = 13.sp,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                )
                if (displayed == null || current == null || state == null) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Loading(false) }
                } else Box(Modifier.weight(1f)) {
                    EditorBody(
                        displayed, current, state, transforming,
                        enabled = !busy && !showingProof && !closing,
                        hiddenFromProof = showingProof,
                        onExpand = { proof ->
                            val liveCrop = if (surround) displayed.composition.free else displayed.composition.bleed
                            if (!proofOnStage() && encoding == null && frame === displayed &&
                                displayed.composition === edit && proof.matches(displayed.token, liveCrop) && !closing
                            ) {
                                haptics.perform(HapticKind.LIGHT)
                                expandedProof = proof
                                proofVisibility.targetState = true
                            }
                        },
                        onMode = {
                            if (!proofOnStage() && encoding == null && !closing && surround != it) {
                                haptics.perform(HapticKind.SELECTION)
                                surround = it
                            }
                        },
                        onTransform = { change ->
                            if (!proofOnStage() && encoding == null && !closing) edit = edit?.let(change)
                        },
                    )
                    CropRoomProof(expandedProof, proofVisibility, reduceMotion, Modifier.matchParentSize())
                }
            }
        }
    }
}

@Composable
private fun CropRoomHeader(
    saving: Boolean,
    showingProof: Boolean,
    canCancel: Boolean,
    canSave: Boolean,
    dismiss: () -> Unit,
    finish: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        CropToolButton(
            WenkuSymbol.Close, tr(if (showingProof) "关闭" else "取消"),
            enabled = canCancel, onClick = dismiss, modifier = Modifier.testTag("cover-cancel"),
        )
        Text(
            tr("裁剪封面"), color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        PullOutTextButton(onClick = finish, enabled = canSave, modifier = Modifier.testTag("cover-done")) {
            if (saving) Loading(true) else Text(tr("完成"), color = CropRoomGold, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun CropRoomProof(
    proof: Preview?,
    visibility: MutableTransitionState<Boolean>,
    reduceMotion: Boolean,
    modifier: Modifier,
) {
    AnimatedVisibility(
        visibleState = visibility, modifier = modifier,
        enter = if (reduceMotion) EnterTransition.None
            else fadeIn(tween(180)) + scaleIn(tween(260, easing = WenkuMotion.ease), initialScale = .92f),
        exit = if (reduceMotion) ExitTransition.None
            else fadeOut(tween(140)) + scaleOut(tween(160, easing = WenkuMotion.ease), targetScale = .92f),
    ) {
        if (proof != null) Box(
            Modifier.fillMaxSize().background(CropRoomInk)
                .clickable(enabled = visibility.targetState, role = Role.Button, onClickLabel = tr("关闭")) {
                    visibility.targetState = false
                }
                .testTag("cover-proof-expanded").padding(18.dp),
            contentAlignment = Alignment.Center,
        ) {
            Image(proof.image.asImageBitmap(), tr("封面预览"), Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun Loading(saving: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!rememberWenkuAccessibility().reduceMotion) {
            CircularProgressIndicator(Modifier.size(18.dp), color = CropRoomGold, strokeWidth = 2.dp)
        }
        Text(if (saving) tr("正在保存…") else tr("正在准备图片…"), color = Color.White, fontSize = 13.sp)
    }
}

private data class Preview(
    val image: Bitmap, val spine: Color, val frameToken: Any, val area: Rect, val locked: Boolean,
) {
    fun matches(token: Any, state: CropState) =
        frameToken === token && area == state.area && locked == state.locked
}

@Composable
private fun EditorBody(
    frame: DisplayFrame,
    current: Composition,
    state: CropState,
    transforming: Boolean,
    enabled: Boolean,
    hiddenFromProof: Boolean,
    onExpand: (Preview) -> Unit,
    onMode: (Boolean) -> Unit,
    onTransform: ((Composition) -> Composition) -> Unit,
) {
    // Use the same compositor and left-16% sampler as the finished 3D shelf. Retain the
    // previous thumbnail during a drag, but don't open stale proof for a different crop.
    var preview by remember { mutableStateOf<Preview?>(null) }
    val selection = state.area
    val reduceMotion = rememberWenkuAccessibility().reduceMotion
    val spineTint = animateColorAsState(
        preview?.spine ?: Color.Gray,
        animationSpec = if (reduceMotion) snap() else tween(220, easing = WenkuMotion.ease),
        label = "cover-proof-spine-color",
    )
    LaunchedEffect(frame, state, selection, transforming) {
        if (transforming) return@LaunchedEffect
        delay(150)
        try {
            preview = withContext(Dispatchers.Default) {
                val rendered = CustomCoverEngine.render(frame.image, selection, !state.locked, preview = true)
                Preview(rendered, Color(CoverAtmosphereCache.spine(rendered.asImageBitmap())), frame.token, selection, state.locked)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            preview = null
        } catch (_: OutOfMemoryError) {
            preview = null
        }
    }
    BoxWithConstraints(
        Modifier.fillMaxSize().then(if (hiddenFromProof) Modifier.clearAndSetSemantics { } else Modifier)
    ) {
        val wide = maxWidth > maxHeight && maxWidth >= 440.dp
        val rail = minOf(220.dp, maxWidth * .40f)
        val footer = minOf(180.dp, maxHeight * .46f)
        val controls = if (wide) Modifier.align(Alignment.CenterEnd).width(rail).fillMaxHeight()
            else Modifier.align(Alignment.BottomCenter).widthIn(max = 480.dp).fillMaxWidth().height(footer)
        CoverCropStage(
            frame.image, state,
            modifier = Modifier.fillMaxSize()
                .padding(end = if (wide) rail else 0.dp, bottom = if (wide) 0.dp else footer)
                .testTag("cover-stage"),
            enabled = enabled && !transforming,
        )
        Column(
            controls.verticalScroll(rememberScrollState(), enabled = !hiddenFromProof).padding(horizontal = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
        ) {
            val proof = preview
            val canExpand = enabled && !transforming && proof?.matches(frame.token, state) == true
            Row(
                Modifier.heightIn(min = 48.dp).clip(PaperCrystal.Pill).background(Color.White.copy(.08f))
                    .crystalRim(PaperCrystal.Pill, strength = .28f)
                    .clickable(enabled = canExpand, role = Role.Button) { if (proof != null) onExpand(proof) }
                    .testTag("cover-proof")
                    .padding(horizontal = 11.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                if (proof != null) Image(
                    proof.image.asImageBitmap(), null,
                    Modifier.size(25.dp, 35.dp).clip(PaperCrystal.BookShape),
                ) else Spacer(Modifier.size(25.dp, 35.dp))
                Box(Modifier.size(11.dp).drawBehind { drawCircle(spineTint.value) })
                Text(tr("书脊色预览"), color = Color.White, fontSize = 12.sp)
            }
            if (current.width > current.height * 1.05f && state.locked) {
                Text(
                    tr("横图推荐使用氛围留白"), color = CropRoomGold, fontSize = 12.sp, lineHeight = 16.sp,
                    modifier = Modifier.clickable(enabled = enabled, role = Role.Button) { onMode(true) },
                )
            }
            CropModePill(surround = !state.locked, enabled = enabled, onMode = onMode)
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CropToolButton(
                    WenkuSymbol.RotateRight, tr("旋转 90°"),
                    enabled = enabled, onClick = { onTransform { it.rotate() } },
                    modifier = Modifier.testTag("cover-rotate"),
                )
                CropToolButton(
                    WenkuSymbol.MirrorHorizontal, tr("水平镜像"),
                    enabled = enabled, onClick = { onTransform { it.flip() } },
                    active = current.mirror, modifier = Modifier.testTag("cover-mirror"),
                )
                CropToolButton(
                    WenkuSymbol.Refresh, tr("重置构图"),
                    enabled = enabled, onClick = { onTransform { Composition(it.source) } },
                    modifier = Modifier.testTag("cover-reset"),
                )
            }
        }
    }
}
