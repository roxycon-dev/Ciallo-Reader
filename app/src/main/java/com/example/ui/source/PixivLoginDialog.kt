package com.example.ui.source

import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.i18n.tr
import com.example.source.BookSource
import com.example.source.LoginCredential
import com.example.source.SourceResult
import com.example.source.impl.PixivAuth
import com.example.ui.components.AppToast
import com.example.ui.components.PaperTextField
import com.example.ui.components.SegmentedPillSelector
import com.example.ui.components.paperDismiss
import com.example.ui.feedback.AppMotion
import com.example.ui.wenku.WenkuActionSheet
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuTextButton
import kotlinx.coroutines.launch

/**
 * Pixiv sign-in sheet: primary path is the official web login page (PKCE), with a token paste
 * fallback for users who already have a refresh_token. No password is typed inside the app.
 */
@Composable
fun PixivLoginDialog(
    source: BookSource,
    onDismiss: () -> Unit,
    onSuccess: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var mode by remember(source.id) { mutableIntStateOf(0) }
    var token by remember(source.id) { mutableStateOf("") }
    var loading by remember(source.id) { mutableStateOf(false) }
    var error by remember(source.id) { mutableStateOf<String?>(null) }
    var webLogin by remember(source.id) { mutableStateOf(false) }
    val closeAfterSuccess = paperDismiss(onSuccess)

    LaunchedEffect(source.id) { PixivAuth.init(context) }

    WenkuActionSheet(
        tr("登录 Pixiv"),
        onDismiss,
        dismissEnabled = !loading,
        fitKeyboard = true,
        centerVertically = true,
    ) {
        SegmentedPillSelector(
            options = listOf(0 to tr("网页登录"), 1 to tr("粘贴 Token")),
            selected = mode,
            onSelect = { if (!loading) { mode = it; error = null } },
            fontSp = 14f,
        )
        AnimatedContent(
            targetState = mode,
            modifier = Modifier.fillMaxWidth().animateContentSize(AppMotion.settle()),
            transitionSpec = { fadeIn(AppMotion.icon()).togetherWith(fadeOut(AppMotion.icon())) },
            label = "pixivLoginMode",
        ) { currentMode ->
            if (currentMode == 0) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        tr("在 Pixiv 官方页面授权，应用不接触密码。"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    WenkuTextButton(
                        tr("打开 Pixiv 登录页"),
                        onClick = { error = null; webLogin = true },
                        Modifier.fillMaxWidth(),
                        selected = true,
                        enabled = !loading,
                        wenkuSymbol = WenkuSymbol.Shield,
                    )
                    error?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            } else {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    PaperTextField(
                        value = token,
                        onValueChange = { token = it; error = null },
                        label = { Text(tr("Refresh Token / Access Token")) },
                        placeholder = { Text("refresh_token=… 或 Bearer eyJ…") },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 112.dp),
                        enabled = !loading,
                    )
                    Text(
                        tr("建议粘贴 refresh_token（自动续期）；access_token 约 1 小时过期。"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    error?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                    WenkuTextButton(
                        if (loading) tr("登录中") else tr("确认登录"),
                        onClick = {
                            if (loading || token.isBlank()) return@WenkuTextButton
                            loading = true
                            error = null
                            scope.launch {
                                try {
                                    when (val result = source.login(LoginCredential(cookie = token.trim()))) {
                                        is SourceResult.Success -> {
                                            loading = false
                                            AppToast.makeText(context, tr("登录成功"), Toast.LENGTH_SHORT).show()
                                            closeAfterSuccess()
                                        }
                                        is SourceResult.Error -> {
                                            loading = false
                                            error = result.exception.message ?: tr("登录失败")
                                        }
                                    }
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    loading = false
                                    error = e.message ?: tr("登录失败")
                                }
                            }
                        },
                        Modifier.fillMaxWidth(),
                        selected = true,
                        enabled = !loading && token.isNotBlank(),
                        wenkuSymbol = WenkuSymbol.Check,
                    )
                }
            }
        }
        WenkuTextButton(tr("取消"), onDismiss, Modifier.fillMaxWidth(), enabled = !loading, compact = true)
    }

    if (webLogin) {
        PixivWebLoginDialog(
            onOutcome = { ok, message ->
                webLogin = false
                if (ok) {
                    AppToast.makeText(context, tr("登录成功"), Toast.LENGTH_SHORT).show()
                    closeAfterSuccess()
                } else if (!message.isNullOrBlank()) {
                    error = message
                }
            },
            onDismiss = { webLogin = false },
        )
    }
}
