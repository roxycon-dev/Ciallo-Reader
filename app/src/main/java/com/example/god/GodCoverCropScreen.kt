package com.example.god

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.i18n.tr
import com.example.ui.components.PullOutIconButton
import com.example.ui.components.PullOutTextButton
import com.example.ui.cover.CoverCropStage
import com.example.ui.cover.CropState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 神回保留原有 3:4 合成与自由框、CropParams 存档；和书架共用裁剪手势及舞台。 */
@Composable
fun GodCoverCropScreen(
    source: Bitmap?,
    initialCrop: CropParams,
    onCancel: () -> Unit,
    onConfirm: (CropParams) -> Unit,
) {
    BackHandler(onBack = onCancel)
    var rotation by remember(source) { mutableFloatStateOf(initialCrop.rotationDeg) }
    var display by remember(source, rotation) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(source, rotation) {
        display = withContext(Dispatchers.Default) {
            source?.let { GodCoverEngine.rotate(it, rotation) }
        }
    }
    val state = remember(source, rotation) {
        val area = Rect(initialCrop.cropL, initialCrop.cropT, initialCrop.cropR, initialCrop.cropB)
        if (rotation == initialCrop.rotationDeg && !area.isEmpty && area.left >= 0 && area.top >= 0 &&
            area.right <= 1 && area.bottom <= 1 && initialCrop.scale.isFinite()
        ) CropState(false, area, initialCrop.scale)
        else CropState(false, CropState.whole)
    }
    Column(
        modifier = Modifier.fillMaxSize().background(Color(0xFF0B0C0E)).safeDrawingPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PullOutIconButton(
                icon = Icons.Filled.Close, contentDescription = tr("取消"),
                onClick = onCancel, tint = Color.White,
            )
            Text(
                tr("裁剪封面"), color = Color.White, fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f),
            )
            PullOutIconButton(
                icon = Icons.Filled.Refresh, contentDescription = tr("旋转 90°"),
                tint = Color.White, enabled = display != null,
                onClick = { rotation = (rotation + 90f) % 360f },
            )
        }
        Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val bitmap = display
            if (bitmap == null) {
                Text(
                    if (source == null) tr("封面加载失败，请返回重试") else tr("正在准备图片…"),
                    color = Color.White.copy(alpha = 0.7f), fontSize = 14.sp,
                )
            } else CoverCropStage(bitmap, state, Modifier.fillMaxSize())
        }
        Row(
            modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PullOutTextButton(onClick = onCancel, modifier = Modifier.weight(1f)) {
                Text(tr("取消"), color = Color.White.copy(alpha = 0.75f))
            }
            PullOutTextButton(
                onClick = {
                    val area = state.area
                    onConfirm(CropParams(
                        state.zoom, state.offset.x, state.offset.y, rotation,
                        area.left, area.top, area.right, area.bottom,
                    ))
                },
                enabled = display != null,
                modifier = Modifier.weight(1f),
            ) {
                Text(tr("完成"), color = Color(0xFFF5B942), fontWeight = FontWeight.Bold)
            }
        }
    }
}
