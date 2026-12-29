package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.comments.CommentSecretStore
import com.example.comments.NovelCommentRepository
import com.example.data.PreferencesManager
import com.example.i18n.tr
import com.example.source.SourceException
import com.example.source.SourceResult
import com.example.ui.components.AppIconButton
import com.example.ui.components.AppSwitch
import com.example.ui.components.GlassCard
import com.example.ui.components.LocalRenderQuality
import com.example.ui.components.PaperTextField
import com.example.ui.reader.CommentBrandBadge
import com.example.comments.CommentLoginTarget
import com.example.ui.reader.CommentWebLoginDialog
import com.example.ui.reader.logoutCommentProvider
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuSheetDialog
import com.example.ui.wenku.WenkuTextButton
import com.example.ui.wenku.rememberWenkuAccessibility
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun NovelCommentSettingsSection(prefs: PreferencesManager, repository: NovelCommentRepository) {
    CommentSettingsContent(prefs, repository, Modifier.fillMaxWidth(), PaddingValues(0.dp), inline = true)
}

@Composable
internal fun CommentAccountSettings(repository: NovelCommentRepository, motion: Boolean) {
    val context = LocalContext.current
    val secrets = remember(repository, context) { repository.secretStore ?: CommentSecretStore(context) }
    val scope = rememberCoroutineScope()
    val style = MaterialTheme.typography
    val colors = MaterialTheme.colorScheme
    val revisions by repository.providerRevisions.collectAsStateWithLifecycle()
    val loggedIn by produceState(emptyMap<String, Boolean>(), repository, revisions) {
        value = CommentLoginTarget.entries.associate { it.providerId to repository.isProviderLoggedIn(it.providerId) }
    }
    val maskedKey by produceState<String?>(null, secrets, revisions["weread"]) {
        value = secrets.readWeReadApiKey()?.takeIf(String::isNotBlank)?.let(::maskWeReadApiKey)
    }
    var loginProvider by remember { mutableStateOf<String?>(null) }
    var showKey by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    GlassCard(Modifier.fillMaxWidth(), shape = PaperCrystal.Panel) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
            CommentLoginTarget.entries.forEachIndexed { index, target ->
                if (index > 0) CommentSettingsDivider()
                val providerId = target.providerId
                val logged = loggedIn[providerId] == true
                val title = tr(target.title)
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(vertical = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    CommentBrandBadge(providerId, title)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(title, style = style.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        AnimatedVisibility(logged,
                            enter = if (motion) fadeIn() + scaleIn(initialScale = .75f) else EnterTransition.None,
                            exit = if (motion) fadeOut() + scaleOut(targetScale = .75f) else ExitTransition.None) {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(7.dp).background(commentActiveDot, CircleShape))
                                Text(tr("已登录"), Modifier
                                    .background(commentActiveDot.copy(alpha = .12f), CircleShape)
                                    .padding(horizontal = 5.dp, vertical = 2.dp),
                                    color = colors.onSurfaceVariant, style = style.labelSmall, maxLines = 1)
                            }
                        }
                    }
                    if (target == CommentLoginTarget.WEREAD && repository.weReadProvider != null) {
                        AppIconButton(Icons.Rounded.Key, tr("API Key"), onClick = { showKey = true },
                            glyphSize = 19.dp, tint = if (maskedKey == null) colors.onSurfaceVariant else colors.primary)
                    }
                    WenkuTextButton(tr(if (logged) "退出" else "登录"), compact = true, selected = !logged,
                        enabled = providerId in loggedIn && !busy, onClick = {
                            status = null
                            if (!logged) loginProvider = providerId
                            else scope.launch {
                                busy = true
                                try {
                                    logoutCommentProvider(context, providerId, repository)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    status = "退出失败"
                                } finally {
                                    busy = false
                                }
                            }
                        })
                }
            }
            status?.let { Icon(Icons.Filled.CloudOff, tr(it), Modifier.padding(vertical = 4.dp), tint = colors.error) }
        }
    }
    loginProvider?.let { providerId ->
        CommentWebLoginDialog(providerId, repository, onOutcome = { _, _ -> loginProvider = null },
            onDismiss = { loginProvider = null })
    }
    if (showKey) WeReadApiKeyDialog(repository, secrets, maskedKey) { showKey = false }
}

@Composable
internal fun CommentSwitch(
    title: String,
    checked: Boolean,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    titleStyle: TextStyle = MaterialTheme.typography.bodyMedium,
    accessory: @Composable () -> Unit = {},
    onChange: (Boolean) -> Unit,
) {
    val motion = rememberWenkuAccessibility().decorativeMotion
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        Text(title, Modifier.weight(1f), style = titleStyle)
        accessory()
        val semantics = Modifier.semantics { contentDescription = title }
        val quality = LocalRenderQuality.current
        val haptics = LocalHapticFeedback.current
        if (enabled) AppSwitch(checked, {
            if (!motion || !quality.enhancedMotion) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onChange(it)
        }, semantics, animate = motion)
        else Switch(checked, onChange, semantics, enabled = false)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WeReadApiKeyDialog(
    repository: NovelCommentRepository,
    secrets: CommentSecretStore,
    maskedKey: String?,
    onDismiss: () -> Unit,
) {
    val provider = repository.weReadProvider ?: return
    val uriHandler = LocalUriHandler.current
    var draft by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val style = MaterialTheme.typography
    val colors = MaterialTheme.colorScheme
    val motion = rememberWenkuAccessibility().decorativeMotion
    fun changeKey(clear: Boolean) {
        val token = draft.trim()
        if (!clear && (token.isBlank() || token.any { it !in '!'..'~' })) {
            status = "微信读书 API Key 格式无效"
            return
        }
        busy = true
        scope.launch {
            try {
                withContext(NonCancellable) {
                    if (clear) secrets.clearWeReadApiKey() else secrets.saveWeReadApiKey(token)
                    repository.invalidateProviderCache("weread")
                }
                draft = ""
                status = if (clear) "密钥已清除" else "密钥已保存"
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                status = if (clear) "无法清除密钥，请重试" else "无法保存密钥，请检查系统安全存储"
            } finally {
                busy = false
            }
        }
    }
    WenkuSheetDialog(
        onDismissRequest = { if (!busy) onDismiss() }, grabber = false, alignCenter = true,
        wideMaxWidth = 400.dp, portraitMaxWidth = 400.dp, fitKeyboard = true, dismissGesturesEnabled = !busy,
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("微信读书 API Key"), Modifier.weight(1f), style = style.titleMedium)
                AppIconButton(Icons.AutoMirrored.Rounded.OpenInNew, tr("获取微信读书 Key"), onClick = {
                    uriHandler.openUri("https://weread.qq.com/r/weread-skills")
                }, glyphSize = 18.dp)
                AppIconButton(Icons.Rounded.Close, tr("关闭"), onDismiss, enabled = !busy, glyphSize = 18.dp)
            }
            PaperTextField(draft, { draft = it; status = null },
                Modifier.fillMaxWidth().semantics { contentDescription = tr("API Key") },
                singleLine = true, enabled = !busy,
                placeholder = { Text(maskedKey ?: "wrk-…") },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                WenkuTextButton(tr("保存"), { changeKey(false) }, enabled = !busy && draft.isNotBlank(),
                    selected = true, compact = true)
                WenkuTextButton(tr("测试连接"), {
                    busy = true
                    status = null
                    scope.launch {
                        try {
                            val token = draft.trim().ifBlank { secrets.readWeReadApiKey().orEmpty() }
                            status = when (val result = provider.validateKey(token)) {
                                is SourceResult.Success -> "连接成功"
                                is SourceResult.Error -> weReadConnectionError(result.exception)
                            }
                        } finally {
                            busy = false
                        }
                    }
                }, enabled = !busy && (draft.isNotBlank() || maskedKey != null), compact = true)
                if (maskedKey != null) WenkuTextButton(tr("清除"), { changeKey(true) }, enabled = !busy, compact = true)
            }
            if (busy) {
                if (motion) LinearProgressIndicator(Modifier.fillMaxWidth())
                else Box(Modifier.fillMaxWidth().height(2.dp).background(colors.primary.copy(alpha = .35f))
                    .semantics { progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate })
            }
            status?.let {
                val ok = it == "密钥已清除" || it == "密钥已保存" || it == "连接成功"
                Icon(if (ok) Icons.Filled.CheckCircle else Icons.Filled.CloudOff, tr(it),
                    Modifier.size(20.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    tint = if (ok) colors.primary else colors.error)
            }
        }
    }
}

internal fun maskWeReadApiKey(key: String): String {
    val prefix = if (key.length > 4 && key.startsWith("wrk-")) "wrk-" else ""
    val body = key.removePrefix(prefix)
    return prefix + "****" + if (body.length > 4) body.takeLast(4) else ""
}

private fun weReadConnectionError(error: SourceException): String = when (error) {
    is SourceException.LoginError -> when (error.kind) {
        SourceException.LoginFailureKind.CREDENTIALS -> "连接失败，微信读书 API Key 无效或已过期"
        SourceException.LoginFailureKind.RATE_LIMITED -> "连接失败，请求过于频繁，请稍后重试"
        else -> "连接失败"
    }
    else -> "连接失败"
}
