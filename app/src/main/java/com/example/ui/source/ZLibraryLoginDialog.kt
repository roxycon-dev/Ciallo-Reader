package com.example.ui.source

import com.example.i18n.tr

import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.data.CredentialVault
import com.example.data.VaultCredential
import com.example.library.ZLibraryWebLoginDialog
import com.example.source.BookSource
import com.example.source.LoginCaptchaChallenge
import com.example.source.LoginCredential
import com.example.source.SourceException
import com.example.source.SourceResult
import com.example.source.zlibrary.ZLibrarySource
import com.example.ui.components.AppIconButton
import com.example.ui.components.AppToast
import com.example.ui.components.SegmentedPillSelector
import com.example.ui.components.paperDismiss
import com.example.ui.components.rememberAsyncState
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.wenku.WenkuMotion
import com.example.ui.wenku.WenkuActionSheet
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuTextButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 通用书源登录窗口（书源管理 / 各站点的“登录 / 验证”入口）。
 *
 * 2026-11 调整：
 * - 窗口垂直居中，键盘弹出时随 IME 上移（此前贴底被键盘盖住）；
 * - 账号密码模式自动从密码箱填入，成功后按需写回（随版本升级保留）；
 * - Z-Library 的 HTTP 登录失败时显示具体原因，并自动切到内置网页登录
 *   （站点把人机验证挡在 rpc.php / eapi 前面，只有网页登录能过）。
 */
@Composable
fun ZLibraryLoginDialog(
    source: BookSource,
    onDismiss: () -> Unit,
    onSuccess: () -> Unit,
    onRegister: (suspend () -> Unit)? = null,
) {
    if (source.id == "pixiv") {
        PixivLoginDialog(source = source, onDismiss = onDismiss, onSuccess = onSuccess)
        return
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val registrationUrl by rememberAsyncState<String?>(null, source) {
        value = withTimeoutOrNull(5_000) { source.getRegistrationUrl() }
    }
    val isJsSource = source.id.startsWith("js_")
    val siteVerification = source.id in setOf("js_mycomic", "js_bilimanga", "xbookcn")
    val savedCredential = remember(source.id) { CredentialVault.get(context, source.id) }
    var loginMode by remember(source.id) { mutableIntStateOf(0) }
    var username by remember(source.id) { mutableStateOf(savedCredential?.username.orEmpty()) }
    var password by remember(source.id) { mutableStateOf(savedCredential?.password.orEmpty()) }
    var cookie by remember(source.id) { mutableStateOf("") }
    var showCaptcha by remember(source.id) { mutableStateOf(source.loginRequiresCaptcha) }
    var captcha by remember(source.id) { mutableStateOf<LoginCaptchaChallenge?>(null) }
    var captchaAnswer by remember(source.id) { mutableStateOf("") }
    var captchaLoading by remember(source.id) { mutableStateOf(false) }
    var captchaError by remember(source.id) { mutableStateOf<String?>(null) }
    var saveToVault by remember(source.id) { mutableStateOf(true) }
    var loading by remember(source.id) { mutableStateOf(false) }
    var syncingWebLogin by remember(source.id) { mutableStateOf(false) }
    var error by remember(source.id) { mutableStateOf<String?>(null) }
    var webLogin by remember(source.id) { mutableStateOf(false) }
    val usesBearerToken = source.loginUsesBearerToken
    val title = if (siteVerification) "验证 ${source.name}" else "登录 ${source.name}"
    val closeAfterSuccess = paperDismiss(onSuccess)

    fun refreshCaptcha() {
        if (captchaLoading) return
        captchaLoading = true
        captchaError = null
        captchaAnswer = ""
        scope.launch {
            try {
                when (val fetched = source.fetchLoginCaptcha()) {
                    is SourceResult.Success -> {
                        captcha = fetched.data
                        captchaError = null
                    }
                    is SourceResult.Error -> {
                        captcha = null
                        captchaError = fetched.exception.message ?: tr("图片验证码加载失败，点击重试")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } finally {
                captchaLoading = false
            }
        }
    }

    LaunchedEffect(source.id, loginMode, showCaptcha) {
        if (!siteVerification && loginMode == 0 && showCaptcha && captcha == null && !captchaLoading && captchaError == null) {
            refreshCaptcha()
        }
    }

    fun saveCredentialIfNeeded() {
        if (saveToVault && !siteVerification && loginMode == 0 &&
            username.isNotBlank() && password.isNotBlank()
        ) {
            CredentialVault.save(
                context,
                VaultCredential(
                    sourceId = source.id,
                    sourceName = source.name,
                    username = username.trim(),
                    password = password
                )
            )
        }
    }

    WenkuActionSheet(
        title,
        onDismiss,
        dismissEnabled = !loading,
        fitKeyboard = !siteVerification || source.id == "xbookcn",
        centerVertically = !siteVerification,
    ) {
        val keyboard = LocalSoftwareKeyboardController.current
        val xbookcnCookieMode = source.id == "xbookcn" && loginMode == 1
        val webFallbackAvailable = !siteVerification && source is ZLibrarySource

        val canSubmit = !loading && when {
            xbookcnCookieMode -> cookie.isNotBlank()
            siteVerification -> true
            loginMode == 0 -> username.isNotBlank() && password.isNotBlank() &&
                (!showCaptcha || (captcha != null && captchaAnswer.trim().isNotEmpty()))
            else -> cookie.isNotBlank()
        }
        val submit: () -> Unit = {
            if (canSubmit) {
                keyboard?.hide()
                loading = true
                error = null
                scope.launch {
                    val credential = if (siteVerification || loginMode == 1) {
                        LoginCredential(cookie = cookie)
                    } else {
                        LoginCredential(
                            username = username.trim(),
                            password = password,
                            extraData = if (showCaptcha && captcha != null) {
                                mapOf(
                                    LoginCredential.EXTRA_CAPTCHA_ID to captcha!!.id,
                                    LoginCredential.EXTRA_CAPTCHA_ANSWER to captchaAnswer.trim(),
                                )
                            } else emptyMap(),
                        )
                    }
                    try {
                        when (val result = source.login(credential)) {
                            is SourceResult.Success -> {
                                saveCredentialIfNeeded()
                                AppToast.makeText(context, if (siteVerification) tr("验证成功") else tr("登录成功"), Toast.LENGTH_SHORT).show()
                                closeAfterSuccess()
                            }
                            is SourceResult.Error -> {
                                loading = false
                                error = result.exception.message ?: if (siteVerification) tr("站点验证尚未完成") else tr("登录失败")
                                val kind = (result.exception as? SourceException.LoginError)?.kind
                                if (showCaptcha && loginMode == 0) {
                                    refreshCaptcha()
                                } else if (!siteVerification && !webFallbackAvailable && loginMode == 0 &&
                                    kind == SourceException.LoginFailureKind.NEEDS_VERIFICATION
                                ) {
                                    when (val fetched = source.fetchLoginCaptcha()) {
                                        is SourceResult.Success -> {
                                            showCaptcha = true
                                            captcha = fetched.data
                                            captchaAnswer = ""
                                            captchaError = null
                                        }
                                        is SourceResult.Error -> {
                                            captchaError = fetched.exception.message
                                        }
                                    }
                                }
                                if (webFallbackAvailable && (kind == null || kind in setOf(
                                        SourceException.LoginFailureKind.CREDENTIALS,
                                        SourceException.LoginFailureKind.NEEDS_VERIFICATION,
                                        SourceException.LoginFailureKind.UNRECOGNIZED_RESPONSE,
                                        SourceException.LoginFailureKind.RATE_LIMITED
                                    ))
                                ) {
                                    webLogin = true
                                }
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        loading = false
                        error = e.message ?: "登录失败"
                    }
                }
            }
        }

        if (!isJsSource && !siteVerification) {
            SegmentedPillSelector(
                options = listOf(0 to tr("账号密码"), 1 to if (usesBearerToken) tr("粘贴 Token") else tr("粘贴 Cookie")),
                selected = loginMode,
                onSelect = { if (!loading) { loginMode = it; error = null } },
                fontSp = 14f,
            )
        }
        if (siteVerification && source.id == "xbookcn") {
            // 书阁 CF managed challenge：内置 WebView 真人过盾，或粘贴已过盾的 Cookie。
            val xbookcnReduceMotion = LocalReduceMotion.current
            SegmentedPillSelector(
                options = listOf(0 to tr("内置验证"), 1 to tr("粘贴 Cookie")),
                selected = loginMode,
                onSelect = { if (!loading) { loginMode = it; error = null } },
                fontSp = 14f,
            )
            AnimatedContent(
                targetState = loginMode,
                transitionSpec = {
                    if (xbookcnReduceMotion) EnterTransition.None togetherWith ExitTransition.None
                    else fadeIn(tween(WenkuMotion.ENTER_MS)) togetherWith fadeOut(tween(WenkuMotion.EXIT_MS))
                },
                label = "xbookcnVerifyMethod",
            ) { mode ->
                if (mode == 0) {
                    Text(
                        tr("在内置浏览器中完成站点验证。如果网站要求登录，请在网页里登录或注册。打开书阁内容页后，应用会保存会话并返回。"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    OutlinedTextField(
                        value = cookie,
                        onValueChange = { cookie = it },
                        label = { Text("cf_clearance Cookie") },
                        placeholder = { Text("cf_clearance=…; cf_chl_rc_ni=…") },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 112.dp),
                        enabled = !loading,
                        shape = RoundedCornerShape(16.dp),
                    )
                }
            }
        } else if (siteVerification) {
            Text(
                "在应用内完成站点验证后会自动返回，浏览凭据由应用保存。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            val reduceMotion = LocalReduceMotion.current
            AnimatedContent(
                targetState = loginMode,
                transitionSpec = {
                    if (reduceMotion) EnterTransition.None togetherWith ExitTransition.None
                    else {
                        val direction = if (targetState > initialState) 1 else -1
                        (slideInHorizontally(tween(WenkuMotion.ENTER_MS, easing = WenkuMotion.ease)) { direction * it / 8 } +
                            fadeIn(tween(WenkuMotion.ENTER_MS))) togetherWith
                            (slideOutHorizontally(tween(WenkuMotion.EXIT_MS, easing = WenkuMotion.ease)) { -direction * it / 8 } +
                                fadeOut(tween(WenkuMotion.EXIT_MS)))
                    }
                },
                label = "sourceLoginMethod",
            ) { mode ->
                if (mode == 0) {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        SourceCredentialFieldsContent(
                            username = username,
                            onUsernameChange = { username = it; error = null },
                            password = password,
                            onPasswordChange = { password = it; error = null },
                            enabled = !loading,
                            passwordImeAction = if (showCaptcha) ImeAction.Next else ImeAction.Done,
                            onSubmit = submit,
                        )
                        if (showCaptcha) {
                            val currentCaptcha = captcha
                            val bitmap = remember(currentCaptcha) {
                                currentCaptcha?.imageBytes?.let { bytes ->
                                    runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
                                }
                            }
                            val maxLen = currentCaptcha?.maxLength ?: 6
                            val uppercaseOnly = currentCaptcha?.uppercase ?: true
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                OutlinedTextField(
                                    value = captchaAnswer,
                                    onValueChange = { raw ->
                                        val cleaned = raw.filter { !it.isWhitespace() }.take(maxLen)
                                        captchaAnswer = if (uppercaseOnly) cleaned.uppercase() else cleaned
                                        error = null
                                    },
                                    label = { Text(tr("图片验证码")) },
                                    placeholder = { Text(tr("输入验证码")) },
                                    singleLine = true,
                                    enabled = !loading,
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(16.dp),
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Ascii,
                                        imeAction = ImeAction.Done,
                                    ),
                                    keyboardActions = KeyboardActions(onDone = { submit() }),
                                )
                                Box(
                                    modifier = Modifier
                                        .width(132.dp)
                                        .height(52.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .border(
                                            width = 1.dp,
                                            color = MaterialTheme.colorScheme.outlineVariant,
                                            shape = RoundedCornerShape(14.dp),
                                        )
                                        .clickable(enabled = !loading && !captchaLoading) { refreshCaptcha() },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    when {
                                        captchaLoading -> CircularProgressIndicator(
                                            modifier = Modifier.size(22.dp),
                                            strokeWidth = 2.dp,
                                        )
                                        bitmap != null -> Image(
                                            bitmap = bitmap,
                                            contentDescription = tr("图片验证码"),
                                            contentScale = ContentScale.Fit,
                                            modifier = Modifier.fillMaxSize().padding(4.dp),
                                        )
                                        else -> Text(
                                            tr("点击刷新"),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                            }
                            Text(
                                text = captchaError ?: currentCaptcha?.hint ?: tr("看不清？点图片换一张"),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (captchaError != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = cookie,
                            onValueChange = { cookie = it; error = null },
                            label = {
                                Text(if (usesBearerToken) tr("JWT Token（access_token / refresh_token）") else "Cookie")
                            },
                            placeholder = {
                                Text(
                                    if (usesBearerToken) "access_token=eyJ…; refresh_token=eyJ… 或 Bearer eyJ…"
                                    else "remix_userid=…; remix_userkey=…"
                                )
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 112.dp),
                            enabled = !loading,
                            shape = RoundedCornerShape(16.dp),
                        )
                        if (usesBearerToken) {
                            Text(
                                text = tr("该站点使用 localStorage 中的 JWT（Authorization: Bearer）鉴权，不使用 Cookie；access_token 有效期仅 2 小时，建议同时粘贴 refresh_token 或直接使用账号密码 + 验证码登录以自动续期。"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            if (savedCredential != null && loginMode == 0 &&
                username == savedCredential.username && password == savedCredential.password
            ) {
                Text(
                    tr("已从密码箱自动填入账号；登录成功后会自动更新密码箱"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (loginMode == 0) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = saveToVault, onCheckedChange = { saveToVault = it }, enabled = !loading)
                    Column(Modifier.weight(1f)) {
                        Text(tr("保存到密码箱"), style = MaterialTheme.typography.bodyMedium)
                        Text(
                            tr("加密保存在本机，升级 App 不会丢"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
                if (syncingWebLogin) Text(tr("网页登录成功，正在同步登录状态…"), style = MaterialTheme.typography.bodySmall)
                error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        val action = when {
            xbookcnCookieMode -> tr("校验 Cookie")
            siteVerification && loading -> tr("等待站点验证")
            siteVerification -> tr("打开站点验证")
            loading -> tr("登录中")
            else -> tr("确认登录")
        }
        WenkuTextButton(
            action, submit, Modifier.fillMaxWidth(),
            selected = true, enabled = canSubmit,
            wenkuSymbol = if (siteVerification) WenkuSymbol.Shield else WenkuSymbol.Check,
        )
        if (webFallbackAvailable && !loading) {
            WenkuTextButton(
                tr("改用内置网页登录（可过人机验证）"),
                { error = null; webLogin = true },
                Modifier.fillMaxWidth(),
                enabled = true,
                compact = true,
                wenkuSymbol = WenkuSymbol.Shield,
            )
        }

        if (onRegister != null) {
            WenkuTextButton(
                tr("没有账号？注册新账号"),
                onClick = {
                    loading = true
                    error = null
                    scope.launch {
                        try {
                            onRegister()
                            AppToast.makeText(context, tr("注册成功，已自动登录"), Toast.LENGTH_SHORT).show()
                            closeAfterSuccess()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            loading = false
                            error = e.message ?: "注册失败"
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(), enabled = !loading,
                compact = true, wenkuSymbol = WenkuSymbol.PersonAdd,
            )
        }
        registrationUrl?.let { url ->
            WenkuTextButton(
                tr("没有账号？注册新账号"),
                onClick = {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }.onFailure {
                        AppToast.makeText(context, tr("无法打开注册页面"), Toast.LENGTH_SHORT).show()
                    }
                },
                modifier = Modifier.fillMaxWidth(), enabled = !loading,
                compact = true, wenkuSymbol = WenkuSymbol.External,
            )
        }
    }

    if (webLogin) {
        ZLibraryWebLoginDialog(
            domain = com.example.library.ZLibraryNodeConfig.domain
                .ifBlank { com.example.library.ZLibraryNodeManager.DEFAULT_NODE },
            email = username.trim(),
            password = password,
            onOutcome = { cookies, host, message ->
                if (cookies != null) {
                    loading = true
                    syncingWebLogin = true
                    error = null
                    scope.launch {
                        try {
                            val result = source.login(
                                LoginCredential(
                                    cookie = cookies,
                                    extraData = mapOf("domain" to (host ?: "")),
                                )
                            )
                            when (result) {
                                is SourceResult.Success -> {
                                    saveCredentialIfNeeded()
                                    AppToast.makeText(context, tr("登录成功"), Toast.LENGTH_SHORT).show()
                                    closeAfterSuccess()
                                }
                                is SourceResult.Error -> {
                                    error = result.exception.message ?: tr("网页登录成功但会话同步失败，请重试")
                                }
                            }
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            error = tr("网页登录成功但会话同步失败，请重试")
                        } finally {
                            syncingWebLogin = false
                            loading = false
                        }
                    }
                } else {
                    error = message
                }
            },
            onDismiss = { webLogin = false },
        )
    }
}

@Composable
internal fun SourceCredentialFields(
    username: String,
    onUsernameChange: (String) -> Unit,
    password: String,
    onPasswordChange: (String) -> Unit,
    enabled: Boolean,
    onSubmit: () -> Unit,
) = SourceCredentialFieldsContent(
    username = username,
    onUsernameChange = onUsernameChange,
    password = password,
    onPasswordChange = onPasswordChange,
    enabled = enabled,
    passwordImeAction = ImeAction.Done,
    onSubmit = onSubmit,
)

@Composable
private fun SourceCredentialFieldsContent(
    username: String,
    onUsernameChange: (String) -> Unit,
    password: String,
    onPasswordChange: (String) -> Unit,
    enabled: Boolean,
    passwordImeAction: ImeAction,
    onSubmit: () -> Unit,
) {
    var passwordVisible by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = username,
            onValueChange = onUsernameChange,
            label = { Text(tr("邮箱 / 账号")) },
            singleLine = true,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
        )
        OutlinedTextField(
            value = password,
            onValueChange = onPasswordChange,
            label = { Text(tr("密码")) },
            singleLine = true,
            enabled = enabled,
            visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = passwordImeAction),
            keyboardActions = KeyboardActions(onDone = { onSubmit() }),
            trailingIcon = {
                AppIconButton(
                    if (passwordVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    if (passwordVisible) tr("隐藏密码") else tr("显示密码"),
                    onClick = { passwordVisible = !passwordVisible },
                    enabled = enabled,
                    wenkuSymbol = if (passwordVisible) WenkuSymbol.EyeOff else WenkuSymbol.Eye,
                )
            },
        )
    }
}
