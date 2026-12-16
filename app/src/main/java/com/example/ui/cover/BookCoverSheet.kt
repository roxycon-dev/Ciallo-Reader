package com.example.ui.cover

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.data.CoverInfo
import com.example.data.CoverTarget
import com.example.i18n.tr
import com.example.source.SourceManager
import com.example.ui.components.AppSwitch
import com.example.ui.components.AppToast
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuActionSheet
import com.example.ui.wenku.WenkuGlassSurface
import com.example.ui.wenku.wenkuColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun CoverAction(
    text: String,
    icon: ImageVector = Icons.Outlined.Book,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    val ink = wenkuColors().ink
    val alpha = if (enabled) 1f else .5f
    WenkuGlassSurface(
        modifier = modifier.fillMaxWidth(),
        shape = PaperCrystal.Panel,
        tint = accent.copy(alpha = .045f),
        onClick = onClick.takeIf { enabled },
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Row(Modifier.heightIn(min = 30.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(22.dp), tint = accent.copy(alpha = alpha))
            Spacer(Modifier.width(12.dp))
            Text(text, Modifier.weight(1f), color = ink.copy(alpha = alpha), style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/** The sheet, inner-art picker and cropper never leave overlapping modal windows behind. */
@Composable
internal fun BookCoverSheet(
    info: CoverInfo,
    sources: SourceManager,
    initialSource: CoverSource?,
    onDismiss: () -> Unit,
    onSave: suspend (jpeg: ByteArray, sync: Boolean) -> Unit,
    onReset: suspend (sync: Boolean) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val book = (info.target as? CoverTarget.Shelf)?.book
    val favorite = (info.target as? CoverTarget.Favorite)?.favorite
    var crop by remember { mutableStateOf(initialSource) }
    var artwork by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var sync by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        busy = false
        if (uri != null) crop = CoverSource.uri(uri)
    }
    crop?.let { source ->
        BookCoverCropScreen(source, onCancel = { crop = null }, onSave = { onSave(it, sync) })
        return
    }
    if (artwork && book != null) {
        BookArtworkPickerSheet(
            book, info.chapters, onDismiss = { artwork = false },
            onPick = { chosen -> artwork = false; crop = chosen },
        )
        return
    }
    val canPickInside by produceState(book?.isComic == true, book) {
        if (book != null && !book.isComic) value = hasBookArtwork(context, book)
    }
    val hasCustom = book?.hasCustomCover == true || !favorite?.customCoverPath.isNullOrBlank()
    WenkuActionSheet(tr("更换封面"), onDismiss = onDismiss, dismissEnabled = !busy) {
        val preview = rememberCoverPreview(info.target, sources)
        BookCoverPreview(info, preview)
        CoverAction(tr("从相册选择图片"), Icons.Outlined.PhotoLibrary, !busy, Modifier.testTag("cover-gallery")) {
            if (!busy) {
                busy = true
                try {
                    picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
                } catch (_: RuntimeException) {
                    busy = false
                    AppToast.makeText(context, tr("无法打开图片选择器"), Toast.LENGTH_SHORT).show()
                }
            }
        }
        if (canPickInside) {
            CoverAction(
                if (book?.isComic == true) tr("从漫画页选取") else tr("从书内插图选取"),
                Icons.Outlined.CollectionsBookmark, !busy, Modifier.testTag("cover-inside"),
            ) { if (!busy) artwork = true }
        }
        CoverAction(
            tr("微调当前封面"), Icons.Outlined.Crop, !busy && preview != null, Modifier.testTag("cover-adjust"),
        ) { if (!busy) crop = preview?.source }
        if (hasCustom) {
            CoverAction(
                tr("恢复默认封面"), Icons.Outlined.Restore, !busy, Modifier.testTag("cover-default"),
            ) {
                if (!busy) {
                    busy = true
                    scope.launch {
                        try {
                            onReset(sync)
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
        if (info.canSync) {
            val label = if (favorite == null) tr("同时更新「我喜欢的」封面") else tr("同时更新「我的书架」封面")
            Row(
                Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label, Modifier.weight(1f), color = wenkuColors().ink, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.width(10.dp))
                AppSwitch(sync, { if (!busy) sync = it },
                    Modifier.testTag("cover-sync").semantics { contentDescription = label })
            }
        }
    }
}
