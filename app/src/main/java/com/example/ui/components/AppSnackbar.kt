package com.example.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.i18n.tr
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuGlassSurface
import com.example.ui.wenku.WenkuIcon
import com.example.ui.wenku.WenkuIconButton
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuTextButton

/**
 * Snackbar 的**语义分级**。
 *
 * ⚠️ 翻车史：SnackbarHost 曾经一律把消息渲染成 [AppErrorSnackbar]（红色错误卡 +
 * 固定标题「操作出错」）。结果「已移动 2 本到『悬疑』」这种**成功 + 撤销**提示也顶着
 * 一个红色错误框弹出来，用户原话：「操作总是出错，问题是操作根本没有出错」。
 * 所以每条 snackbar 必须自带语义，宿主再按语义挑皮肤。
 */
enum class AppSnackKind { ERROR, TOAST }

/**
 * 带语义的 SnackbarVisuals：message 保持**纯净**（「复制日志」复制到的就是它，
 * 不能为了分流往文本里塞前缀），语义走独立的 [kind] 字段。
 */
class AppSnackbarVisuals(
    override val message: String,
    override val actionLabel: String?,
    override val withDismissAction: Boolean,
    override val duration: SnackbarDuration,
    val kind: AppSnackKind,
) : SnackbarVisuals

/** 统一的 snackbar 入口：默认按「普通提示」走，错误才显式声明。 */
suspend fun SnackbarHostState.showAppSnackbar(
    message: String,
    kind: AppSnackKind = AppSnackKind.TOAST,
    actionLabel: String? = null,
    duration: SnackbarDuration = SnackbarDuration.Short,
): SnackbarResult {
    // An undo window or an actionable failure must not wait behind routine feedback.
    // Only a plain receipt may be displaced; never end an existing action or error.
    if (kind == AppSnackKind.ERROR || actionLabel != null) {
        val showing = currentSnackbarData
        val previous = showing?.visuals as? AppSnackbarVisuals
        if (previous?.kind == AppSnackKind.TOAST && previous.actionLabel == null) {
            showing?.dismiss()
        }
    }
    return showSnackbar(
        AppSnackbarVisuals(
            message = message,
            actionLabel = actionLabel,
            withDismissAction = true,
            duration = duration,
            kind = kind,
        )
    )
}

/**
 * 普通 / 成功的提示卡（取代原来"所有提示都套红色错误框"的做法）。
 *
 * 与 [AppErrorSnackbar] 刻意拉开差距：主色是薄荷而不是 error 红，左侧是勾选而不是
 * 感叹号，**没有「操作出错」这个标题**——成功提示不该有任何"出事了"的暗示。
 */
@Composable
fun AppToastSnackbar(
    message: String,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null,
    onDismissClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) = AppBookmarkNotice(
    message, AppSnackKind.TOAST, actionLabel, onActionClick, onDismissClick, modifier,
)

/** SnackbarHost supplies the live region, dismissal semantics and accessibility timeout. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AppBookmarkNotice(
    message: String,
    kind: AppSnackKind,
    actionLabel: String?,
    onActionClick: (() -> Unit)?,
    onDismissClick: (() -> Unit)?,
    modifier: Modifier,
    copyLabel: String? = null,
    onCopy: (() -> Unit)? = null,
) {
    val error = kind == AppSnackKind.ERROR
    val colors = MaterialTheme.colorScheme
    val accent = if (error) colors.error else colors.primary
    val hasAction = actionLabel != null && onActionClick != null
    val hasCopy = copyLabel != null && onCopy != null
    WenkuGlassSurface(
        modifier = modifier.widthIn(max = 560.dp).fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag(if (error) "app_error_snackbar" else "app_toast_snackbar"),
        shape = PaperCrystal.Panel,
        tint = colors.surface.copy(alpha = .94f),
    ) {
        Column(
            Modifier.fillMaxWidth().drawWithCache {
                val x = 12.dp.toPx()
                val w = 3.5.dp.toPx()
                val h = size.height - 12.dp.toPx()
                val ribbon = Path().apply {
                    moveTo(x, 0f)
                    lineTo(x + w, 0f)
                    lineTo(x + w, h)
                    lineTo(x + w / 2f, h - w)
                    lineTo(x, h)
                    close()
                }
                onDrawBehind { drawPath(ribbon, accent) }
            }.padding(start = 24.dp, end = 8.dp, top = 6.dp, bottom = 6.dp)
        ) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                WenkuIcon(
                    if (error) WenkuSymbol.Warning else WenkuSymbol.CheckCircle,
                    size = 22.dp, tint = accent, animated = false,
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                    if (error) {
                        Text(
                            tr("操作出错"), color = accent,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Text(
                        message, style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurface, fontWeight = FontWeight.Medium,
                        maxLines = if (error) 5 else 3, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (onDismissClick != null) {
                    WenkuIconButton(
                        Icons.Filled.Close, tr("关闭"), onDismissClick,
                        modifier = Modifier.size(48.dp), tint = colors.onSurfaceVariant,
                        wenkuSymbol = WenkuSymbol.Close,
                    )
                }
            }
            // Keep the entire line available for the error body, even on a 320dp phone.
            if (hasCopy || hasAction) {
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (copyLabel != null && onCopy != null) {
                        WenkuTextButton(
                            copyLabel, onCopy, compact = true, wenkuSymbol = WenkuSymbol.Copy,
                            modifier = Modifier.testTag("app_notice_copy"),
                        )
                    }
                    if (actionLabel != null && onActionClick != null) {
                        WenkuTextButton(
                            actionLabel, onActionClick, compact = true, selected = true,
                            modifier = Modifier.testTag("app_notice_action"),
                        )
                    }
                }
            }
        }
    }
}
