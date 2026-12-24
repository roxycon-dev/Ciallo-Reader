package com.example.library

import com.example.ui.wenku.PaperCrystal
import com.example.i18n.tr

import com.example.ui.components.PullOutIconButton
import com.example.ui.components.pullOutClickable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.ui.graphics.graphicsLayer
import com.example.ui.feedback.AppMotion
import com.example.ui.feedback.LocalReduceMotion
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.source.BookFormat
import com.example.ui.components.AppActionButton
import com.example.ui.components.AppButtonSize
import com.example.ui.components.AppButtonVariant
import com.example.ui.components.ChasingDots

/**
 * 下载格式选择弹窗（亚克力立牌玻璃，与全局弹窗统一风格）。
 * 加载中显示"正在获取格式…"，加载完成后列出可选格式，点击即下载。
 */
@Composable
fun FormatPickerDialog(
    bookTitle: String,
    formats: List<BookFormat>,
    loading: Boolean,
    onPick: (BookFormat) -> Unit,
    onDismiss: () -> Unit,
) {
    com.example.ui.components.AcrylicDialog(
        onDismissRequest = onDismiss,
        dismissEnabled = !loading,
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = tr("选择下载格式"),
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = bookTitle,
                            fontFamily = com.example.ui.theme.AppFonts.Serif,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (!loading) {
                        PullOutIconButton(
                            icon = Icons.Default.Close,
                            contentDescription = tr("关闭"),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            onClick = com.example.ui.components.paperDismiss(onDismiss)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                if (loading) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp)
                    ) {
                        ChasingDots(color = MaterialTheme.colorScheme.primary)
                        Text(
                            tr("获取格式中…"),
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        formats.forEach { fmt ->
                            FormatRow(
                                format = fmt,
                                onClick = { onPick(fmt) }
                            )
                        }
                    }
                }
            }
        },
    )
}

@Composable
private fun FormatRow(format: BookFormat, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val reduce = LocalReduceMotion.current
    val scale by animateFloatAsState(
        if (pressed && !reduce) 0.98f else 1f,
        animationSpec = AppMotion.press(),
        label = "formatRowScale",
    )
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = PaperCrystal.Inset,
        color = colors.surfaceContainerHigh.copy(alpha = 0.48f),
        border = androidx.compose.foundation.BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = 0.52f)),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(PaperCrystal.Inset)
            .pullOutClickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            )
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Surface(
                shape = PaperCrystal.Small,
                color = colors.primary.copy(alpha = 0.11f),
            ) {
                Text(
                    text = format.format.uppercase(),
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp,
                    color = colors.primary,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = format.sizeText?.takeIf { it.isNotBlank() } ?: format.format.uppercase(),
                    fontWeight = FontWeight.Medium,
                    fontSize = 13.sp,
                    color = colors.onSurfaceVariant
                )
            }
            AppActionButton(
                text = tr("下载"),
                onClick = onClick,
                variant = AppButtonVariant.Secondary,
                buttonSize = AppButtonSize.Small,
                icon = Icons.Default.Download
            )
        }
    }
}
