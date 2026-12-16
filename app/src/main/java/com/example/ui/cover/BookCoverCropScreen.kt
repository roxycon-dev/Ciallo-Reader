package com.example.ui.cover

import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Flip
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.example.i18n.tr
import com.example.ui.components.AppToast
import com.example.ui.components.PullOutDialog
import com.example.ui.components.PullOutIconButton
import com.example.ui.components.PullOutTextButton
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.wenku.CoverAtmosphereCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Ink = Color(0xFF0F1014)
private val Gold = Color(0xFFFFD693)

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
    var edit by remember { mutableStateOf<Composition?>(null) }
    var surround by remember { mutableStateOf(false) }
    var encoding by remember { mutableStateOf<Job?>(null) }
    var writing by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    val busy = encoding != null
    val dismiss: () -> Unit = {
        when {
            expanded -> expanded = false
            !writing -> { encoding?.cancel(); cancel() }
        }
    }
    LaunchedEffect(source) {
        val loaded = CustomCoverEngine.load(context, source)
        if (loaded == null) {
            AppToast.makeText(context, tr("图片无法解析，请更换其他图片"), Toast.LENGTH_SHORT).show()
            cancel()
        } else edit = Composition(loaded)
    }

    val current = edit
    val state = if (surround) current?.free else current?.bleed
    var display by remember(current) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(current) {
        if (current == null) return@LaunchedEffect
        display = try {
            withContext(Dispatchers.Default) {
                CustomCoverEngine.transform(current.source, current.turns, current.mirror)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
        if (display == null) {
            AppToast.makeText(context, tr("图片无法解析，请更换其他图片"), Toast.LENGTH_SHORT).show()
            cancel()
        }
    }
    val image = display
    val finish: () -> Unit = finish@{
        if (image == null || state == null || encoding != null || expanded) return@finish
        val selection = state.area
        val mode = surround
        failed = false
        encoding = scope.launch {
            try {
                val bytes = CustomCoverEngine.jpeg(image, selection, mode)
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
    }
    PullOutDialog(
        onDismissRequest = dismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
            dismissOnClickOutside = false, dismissOnBackPress = !writing,
        ),
    ) {
        Column(Modifier.fillMaxSize().background(Ink).safeDrawingPadding()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PullOutIconButton(
                    icon = Icons.Default.Close, contentDescription = tr("取消"),
                    onClick = dismiss, enabled = !writing, tint = Color.White,
                )
                Text(
                    tr("裁剪封面"), color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f), maxLines = 1,
                )
                PullOutTextButton(
                    onClick = finish, enabled = image != null && !busy && !expanded,
                    modifier = Modifier.testTag("cover-done"),
                ) {
                    if (busy) Loading(true) else Text(tr("完成"), color = Gold, fontWeight = FontWeight.Bold)
                }
            }
            if (failed) Text(
                tr("保存失败，请重试"), color = Gold, fontSize = 13.sp,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
            if (image == null || current == null || state == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Loading(false) }
            } else EditorBody(
                image, current, state, busy, expanded,
                onExpand = { expanded = !expanded },
                onMode = { surround = it },
                onChange = { edit = it },
            )
        }
    }
}

@Composable
private fun Loading(saving: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!LocalReduceMotion.current) CircularProgressIndicator(Modifier.size(18.dp), color = Gold, strokeWidth = 2.dp)
        Text(if (saving) tr("正在保存…") else tr("正在准备图片…"), color = Color.White, fontSize = 13.sp)
    }
}

private data class Preview(val image: Bitmap, val spine: Color)

@Composable
private fun EditorBody(
    image: Bitmap,
    current: Composition,
    state: CropState,
    busy: Boolean,
    expanded: Boolean,
    onExpand: () -> Unit,
    onMode: (Boolean) -> Unit,
    onChange: (Composition) -> Unit,
) {
    // Use the same compositor and left-16% sampler as the finished 3D shelf. Retain the
    // previous preview during a drag; a late result cannot replace the next composition.
    var preview by remember(image, state) { mutableStateOf<Preview?>(null) }
    val selection = state.area
    LaunchedEffect(image, state, selection, busy) {
        if (busy) return@LaunchedEffect
        delay(150)
        try {
            preview = withContext(Dispatchers.Default) {
                val rendered = CustomCoverEngine.render(image, selection, !state.locked, preview = true)
                Preview(rendered, Color(CoverAtmosphereCache.spine(rendered.asImageBitmap())))
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            preview = null
        } catch (_: OutOfMemoryError) {
            preview = null
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth > maxHeight && maxWidth >= 440.dp
        val rail = minOf(200.dp, maxWidth * .38f)
        val footer = minOf(164.dp, maxHeight * .46f)
        val controls = if (wide) Modifier.align(Alignment.CenterEnd).width(rail).fillMaxHeight()
            else Modifier.align(Alignment.BottomCenter).widthIn(max = 480.dp).fillMaxWidth().height(footer)
        CoverCropStage(
            image, state,
            modifier = Modifier.fillMaxSize()
                .padding(end = if (wide) rail else 0.dp, bottom = if (wide) 0.dp else footer)
                .testTag("cover-stage"),
            enabled = !busy && !expanded,
        )
        Column(
            controls.verticalScroll(rememberScrollState()).padding(horizontal = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
        ) {
            Row(
                Modifier.clip(RoundedCornerShape(12.dp)).background(Color.White.copy(.075f))
                    .clickable(enabled = !busy && preview != null, onClick = onExpand)
                    .padding(horizontal = 9.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                val proof = preview
                if (proof != null) Image(
                    proof.image.asImageBitmap(), tr("封面预览"),
                    Modifier.size(25.dp, 35.dp).clip(RoundedCornerShape(3.dp)),
                ) else Spacer(Modifier.size(25.dp, 35.dp))
                Box(Modifier.size(11.dp).background(proof?.spine ?: Color.Gray, CircleShape))
                Text(tr("书脊色预览"), color = Color.White, fontSize = 12.sp)
            }
            if (current.width > current.height * 1.05f && state.locked) {
                Text(
                    tr("横图推荐使用氛围留白"), color = Gold, fontSize = 12.sp, lineHeight = 16.sp,
                    modifier = Modifier.clickable(enabled = !busy, role = Role.Button) { onMode(true) },
                )
            }
            val modes: @Composable (Modifier) -> Unit = { modifier ->
                for (surround in listOf(false, true)) {
                    val selected = surround != state.locked
                    Box(
                        modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(14.dp))
                            .background(if (selected) Gold else Color.White.copy(.09f))
                            .selectable(selected, enabled = !busy, role = Role.RadioButton) { onMode(surround) }
                            .testTag(if (surround) "cover-surround" else "cover-bleed")
                            .padding(horizontal = 5.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (surround) tr("氛围留白") else tr("满版裁剪"),
                            color = if (selected) Ink else Color.White, fontSize = 13.sp, lineHeight = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
            if (wide) modes(Modifier.fillMaxWidth())
            else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                modes(Modifier.weight(1f))
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PullOutIconButton(
                    icon = Icons.Default.RotateRight, contentDescription = tr("旋转 90°"),
                    enabled = !busy, onClick = { onChange(current.rotate()) }, tint = Color.White,
                    modifier = Modifier.testTag("cover-rotate"),
                )
                PullOutIconButton(
                    icon = Icons.Default.Flip, contentDescription = tr("水平镜像"),
                    enabled = !busy, onClick = { onChange(current.flip()) },
                    tint = if (current.mirror) Gold else Color.White, modifier = Modifier.testTag("cover-mirror"),
                )
                PullOutIconButton(
                    icon = Icons.Default.RestartAlt, contentDescription = tr("重置构图"),
                    enabled = !busy, onClick = { onChange(Composition(current.source)) }, tint = Color.White,
                    modifier = Modifier.testTag("cover-reset"),
                )
            }
        }
        val proof = preview
        if (expanded && proof != null) Image(
            proof.image.asImageBitmap(), tr("封面预览"),
            Modifier.fillMaxSize().background(Ink).clickable(onClick = onExpand).padding(18.dp),
        )
    }
}
