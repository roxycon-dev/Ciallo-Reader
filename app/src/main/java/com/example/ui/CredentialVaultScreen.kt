package com.example.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.filled.Add
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.data.CredentialVault
import com.example.data.VaultCredential
import com.example.i18n.readerStringResource
import com.example.i18n.tr
import com.example.source.BookSource
import com.example.ui.adaptive.AdaptiveSpec
import com.example.ui.components.AppIconButton
import com.example.ui.components.AppToast
import com.example.ui.components.CompletionGlyph
import com.example.ui.components.GlassCard
import com.example.ui.components.paperDismiss
import com.example.ui.components.paperOverscroll
import com.example.ui.components.pullOutClickable
import com.example.ui.components.pullOutSelectable
import com.example.ui.glasskit.GlassManagementPage
import com.example.ui.source.SourceCredentialFields
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuActionSheet
import com.example.ui.wenku.WenkuIcon
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuTextButton
import com.example.ui.wenku.rememberWenkuAccessibility
import com.example.ui.wenku.wenkuPagePart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Credentials remain in the existing, device-local encrypted store; no saveable plaintext state. */
@Composable
fun CredentialVaultScreen(sources: List<BookSource>, onBack: () -> Unit) {
    val context = LocalContext.current
    var entries by remember(context) { mutableStateOf(CredentialVault.list(context)) }
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<VaultCredential?>(null) }
    var deleteTarget by remember { mutableStateOf<VaultCredential?>(null) }
    val available = remember(sources) {
        sources.filter { it.requiresLogin }.ifEmpty { sources }.sortedBy { it.name }
    }
    val ready = remember(context, entries) { CredentialVault.isAvailable(context) }
    val colors = MaterialTheme.colorScheme

    fun reload() {
        entries = CredentialVault.list(context)
    }

    // The shared top bar owns the status bar inset. Consume its padding exactly once.
    val viewport = androidx.compose.ui.platform.LocalConfiguration.current
    val wide = viewport.screenWidthDp >= 720 && viewport.screenHeightDp >= 500
    GlassManagementPage(tr("密码箱"), "SYSTEM / VAULT", onBack, actions = {
        if (wide) AppIconButton(
            icon = Icons.Filled.Add, contentDescription = tr("添加账号"), onClick = { adding = true },
            enabled = available.isNotEmpty() && ready, wenkuSymbol = WenkuSymbol.Add,
        )
    }) { insets ->
        Box(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets), contentAlignment = Alignment.TopCenter) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(if (wide && LocalDensity.current.fontScale < 1.3f) 2 else 1),
                modifier = Modifier.widthIn(max = if (wide) 1120.dp else AdaptiveSpec.pageContentMaxWidth)
                    .fillMaxSize().paperOverscroll().testTag("credential_vault"),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item("vault_notice", span = { GridItemSpan(maxLineSpan) }) {
                    Row(
                        Modifier.fillMaxWidth().wenkuPagePart(1).padding(horizontal = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        WenkuIcon(WenkuSymbol.Shield, tint = colors.primary, entrance = false)
                        Text(
                            tr("加密保存在本机，升级 App 不会丢；不随备份迁移到新设备"),
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                        )
                    }
                }
                if (!ready) {
                    item("vault_unavailable", span = { GridItemSpan(maxLineSpan) }) {
                        GlassCard(Modifier.fillMaxWidth(), shape = PaperCrystal.Panel) {
                            Text(
                                tr("系统安全存储不可用，密码箱暂时无法读写。请在设备解锁后重试，或检查系统安全设置。"),
                                Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium, color = colors.error,
                            )
                        }
                    }
                } else if (entries.isEmpty()) {
                    item("vault_empty", span = { GridItemSpan(maxLineSpan) }) {
                        GlassCard(Modifier.fillMaxWidth().wenkuPagePart(2), shape = PaperCrystal.Panel) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(tr("还没有保存的账号"), fontWeight = FontWeight.SemiBold)
                                Text(
                                    tr("登录书源时勾选「保存到密码箱」，或点下面的按钮手动添加。"),
                                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                items(entries, key = { "vault_entry:" + it.sourceId }) { entry ->
                    VaultRow(
                        entry = entry,
                        onEdit = { editing = entry },
                        onDelete = { deleteTarget = entry },
                        onCopy = { copyToClipboard(context, it) },
                    )
                }
                if (!wide) item("vault_add", span = { GridItemSpan(maxLineSpan) }) {
                    WenkuTextButton(
                        tr("添加账号"), { adding = true }, Modifier.fillMaxWidth(),
                        selected = true, enabled = available.isNotEmpty() && ready, wenkuSymbol = WenkuSymbol.Add,
                    )
                }
            }
        }
    }

    if (adding || editing != null) {
        VaultEditorSheet(
            sources = available,
            initial = editing,
            onDismiss = { adding = false; editing = null },
            onDelete = editing?.let { target -> { deleteTarget = target } },
            onSave = { credential ->
                if (CredentialVault.save(context, credential)) {
                    reload()
                    adding = false
                    editing = null
                    AppToast.makeText(context, tr("已保存到密码箱"), Toast.LENGTH_SHORT).show()
                } else {
                    AppToast.makeText(context, tr("保存失败：系统安全存储不可用或字段为空"), Toast.LENGTH_SHORT).show()
                }
            },
        )
    }

    deleteTarget?.let { target ->
        WenkuActionSheet(tr("删除密码箱账号"), onDismiss = { deleteTarget = null }) {
            Text(tr("将删除「%s」保存的账号密码，书源本身的登录状态不受影响。").replace("%s", target.sourceName))
            WenkuTextButton(
                tr("删除"), paperDismiss {
                    if (CredentialVault.delete(context, target.sourceId)) {
                        if (editing?.sourceId == target.sourceId) editing = null
                        reload()
                    } else {
                        AppToast.makeText(context, tr("无法删除"), Toast.LENGTH_SHORT).show()
                    }
                },
                Modifier.fillMaxWidth().testTag("vault_confirm_delete"),
                color = colors.error, wenkuSymbol = WenkuSymbol.Delete,
            )
            WenkuTextButton(tr("取消"), paperDismiss {}, Modifier.fillMaxWidth(), wenkuSymbol = WenkuSymbol.Close)
        }
    }
}

@Composable
internal fun VaultRow(
    entry: VaultCredential,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onCopy: (String) -> Boolean,
) {
    val colors = MaterialTheme.colorScheme
    val motion = rememberWenkuAccessibility().decorativeMotion
    var revealed by remember(entry.sourceId, entry.updatedAt) { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, entry.sourceId, entry.updatedAt) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_PAUSE) revealed = false }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    GlassCard(Modifier.fillMaxWidth(), shape = PaperCrystal.Panel) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(entry.sourceName.ifBlank { entry.sourceId }, fontWeight = FontWeight.SemiBold)
                    Text(entry.username, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                AppIconButton(Icons.Filled.Edit, tr("编辑"), onClick = {
                    revealed = false
                    onEdit()
                }, wenkuSymbol = WenkuSymbol.Edit)
                AppIconButton(Icons.Filled.Delete, tr("删除"), onClick = {
                    revealed = false
                    onDelete()
                }, wenkuSymbol = WenkuSymbol.Delete)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                AnimatedContent(
                    targetState = revealed, modifier = Modifier.weight(1f),
                    transitionSpec = {
                        val enter = fadeIn(tween(if (motion) 140 else 0)) +
                            slideInVertically(tween(if (motion) 190 else 0)) { it / 4 }
                        val exit = if (motion && targetState) fadeOut(tween(75)) else ExitTransition.None
                        (enter togetherWith exit).using(null)
                    },
                    label = "vaultVisibility",
                ) { show ->
                    // Also gate the outgoing slot: masking must not leave a readable exit frame.
                    Text(if (show && revealed) entry.password else "••••••••",
                        style = MaterialTheme.typography.bodyMedium)
                }
                AppIconButton(
                    if (revealed) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    if (revealed) tr("隐藏密码") else tr("显示密码"),
                    onClick = { revealed = !revealed },
                    wenkuSymbol = if (revealed) WenkuSymbol.EyeOff else WenkuSymbol.Eye,
                )
            }
            val account = readerStringResource(R.string.service_vault_account)
            val password = tr("密码")
            val copyAccount: @Composable (Modifier) -> Unit = { modifier ->
                VaultCopyPill(account, tr("复制账号"), tr("已复制账号"), WenkuSymbol.Profile, modifier) {
                    onCopy(entry.username)
                }
            }
            val copyPassword: @Composable (Modifier) -> Unit = { modifier ->
                VaultCopyPill(password, tr("复制密码"), tr("已复制密码"), WenkuSymbol.Shield, modifier) {
                    onCopy(entry.password)
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val scale = LocalDensity.current.fontScale
                if (maxWidth < 256.dp * scale) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(tr("复制"), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                        copyAccount(Modifier.fillMaxWidth())
                        copyPassword(Modifier.fillMaxWidth())
                    }
                } else {
                    Row(
                        Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(tr("复制"), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                        copyAccount(Modifier.weight(1f))
                        copyPassword(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun VaultCopyPill(
    label: String, description: String, confirmation: String, icon: WenkuSymbol,
    modifier: Modifier, copy: () -> Boolean,
) {
    val context = LocalContext.current
    val failure = readerStringResource(R.string.service_copy_error)
    val motion = rememberWenkuAccessibility().decorativeMotion
    val ink = MaterialTheme.colorScheme.primary
    var activation by remember { mutableIntStateOf(0) }
    val rebound = remember { Animatable(1f) }
    LaunchedEffect(activation, motion) {
        if (activation == 0 || !motion) rebound.snapTo(1f)
        if (activation != 0) {
            if (motion) {
                rebound.snapTo(.84f)
                rebound.animateTo(1f, spring(.49f, 620f))
            }
            delay(1150)
            activation = 0
        }
    }
    Box(
        modifier.heightIn(min = 48.dp)
            .semantics {
                contentDescription = description
                if (activation != 0) stateDescription = confirmation
            }
            .clip(PaperCrystal.Pill)
            .pullOutClickable(role = Role.Button) {
                val copied = copy()
                activation = if (copied) activation + 1 else 0
                AppToast.makeText(context, if (copied) confirmation else failure, Toast.LENGTH_SHORT).show()
            },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.fillMaxWidth()
                .graphicsLayer { scaleX = rebound.value; scaleY = rebound.value }
                .background(ink.copy(alpha = .11f), PaperCrystal.Pill)
                .padding(horizontal = 6.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (activation != 0 && motion) key(activation) { CompletionGlyph(ink, Modifier.size(18.dp)) }
            else WenkuIcon(if (activation != 0) WenkuSymbol.CheckCircle else icon,
                size = 18.dp, tint = ink, entrance = false, animated = motion)
            // Measure with the exact resolved style, then centre the icon/label as a single unit.
            // Matching min/max width avoids intrinsic rounding on scaled Latin text at mdpi.
            val labelStyle = androidx.compose.material3.LocalTextStyle.current.merge(
                MaterialTheme.typography.labelLarge,
            ).copy(textAlign = TextAlign.Center)
            val measurer = rememberTextMeasurer()
            val measured = remember(measurer, label, labelStyle) {
                measurer.measure(label, style = labelStyle).size.width
            }
            Text(
                label, modifier = Modifier.width(with(LocalDensity.current) { (measured + 4).toDp() }),
                style = labelStyle, color = ink,
            )
        }
    }
}

@Composable
private fun VaultEditorSheet(
    sources: List<BookSource>,
    initial: VaultCredential?,
    onDismiss: () -> Unit,
    onDelete: (() -> Unit)?,
    onSave: (VaultCredential) -> Unit,
) {
    var selectedId by remember { mutableStateOf(initial?.sourceId ?: sources.firstOrNull()?.id.orEmpty()) }
    var username by remember { mutableStateOf(initial?.username.orEmpty()) }
    var password by remember { mutableStateOf(initial?.password.orEmpty()) }
    val scope = rememberCoroutineScope()
    val selectedSource = sources.firstOrNull { it.id == selectedId }
    val canSave = selectedId.isNotBlank() && username.isNotBlank() && password.isNotBlank()

    WenkuActionSheet(
        if (initial == null) tr("添加账号") else readerStringResource(R.string.service_vault_edit),
        onDismiss,
        fitKeyboard = true,
        centerVertically = true,
    ) {
        if (initial == null) {
            Text(tr("选择书源"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                sources.forEach { source ->
                    key(source.id) {
                        VaultSourceChoice(source.name, selectedId == source.id) { selectedId = source.id }
                    }
                }
            }
        } else {
            Text(
                tr("书源：%s").replace("%s", initial.sourceName.ifBlank { initial.sourceId }),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        SourceCredentialFields(username, { username = it }, password, { password = it }, true) {}
        Text(
            tr("只保存在本机（加密），不会上传；升级 App 后仍然可用。"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        WenkuTextButton(
            tr("保存"),
            {
                if (canSave) {
                    scope.launch {
                        onSave(
                            VaultCredential(
                                sourceId = selectedId,
                                sourceName = selectedSource?.name ?: initial?.sourceName ?: selectedId,
                                username = username.trim(),
                                password = password,
                            )
                        )
                    }
                }
            },
            Modifier.fillMaxWidth(),
            selected = true,
            enabled = canSave,
            wenkuSymbol = WenkuSymbol.Check,
        )
        if (onDelete != null) {
            WenkuTextButton(
                tr("删除这条账号"),
                { onDelete() },
                Modifier.fillMaxWidth(),
                compact = true,
                wenkuSymbol = WenkuSymbol.Delete,
            )
        }
    }
}

@Composable
internal fun VaultSourceChoice(name: String, selected: Boolean, select: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val motion = rememberWenkuAccessibility().decorativeMotion
    val scale = animateFloatAsState(
        if (motion && pressed) .972f else 1f,
        if (motion) spring(.72f, 580f) else tween(0),
        label = "vaultSourcePress",
    )
    val colors = MaterialTheme.colorScheme
    val ink = if (selected) colors.primary else colors.onSurfaceVariant
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
            .clip(PaperCrystal.Small)
            .background(if (selected) ink.copy(alpha = .13f) else Color.Transparent)
            .pullOutSelectable(selected, interaction, indication = null, role = Role.RadioButton, onClick = select)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        WenkuIcon(if (selected) WenkuSymbol.Selected else WenkuSymbol.Circle, size = 20.dp,
            tint = ink, active = selected, entrance = false)
        Text(name, modifier = Modifier.weight(1f), color = if (selected) ink else colors.onSurface)
    }
}

private fun copyToClipboard(context: Context, text: String): Boolean = runCatching {
    val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clip = ClipData.newPlainText("ciallo-vault", text)
    // The compatibility key also works on API 24–32; do not expose a preview of a copied credential.
    clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
    manager.setPrimaryClip(clip)
    true
}.getOrDefault(false)
