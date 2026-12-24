package com.example.ui.shelf

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.i18n.LocalStrings
import com.example.i18n.tr
import com.example.ui.components.AppIconButton
import com.example.ui.components.PaperTextField
import com.example.ui.components.paperDismiss
import com.example.ui.feedback.AppMotion
import com.example.ui.feedback.LocalReduceMotion
import com.example.ui.wenku.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal class CategoryWords(private val english: Boolean) {
    operator fun invoke(zh: String, en: String) = if (english) en else zh
}

@Composable
internal fun categoryWords(): CategoryWords {
    val english = LocalStrings.current.isEnglish
    return remember(english) { CategoryWords(english) }
}

@Composable
internal fun CategorySheet(
    title: String, creating: Boolean, onNew: () -> Unit, onDismiss: () -> Unit,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val t = categoryWords()
    val reduce = LocalWenkuReduceMotion.current || LocalReduceMotion.current
    CompositionLocalProvider(LocalReduceMotion provides reduce, LocalWenkuReduceMotion provides reduce) {
        WenkuSheetDialog(
            onDismissRequest = onDismiss, fitKeyboard = true,
        ) {
            Column(Modifier.fillMaxWidth().semantics { paneTitle = title }
                .padding(horizontal = 20.dp, vertical = 12.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(title, Modifier.weight(1f).semantics { heading() }, maxLines = 2,
                        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold)
                    CategoryButton(if (creating) t("收起", "Hide") else t("新建", "New"),
                        if (creating) WenkuSymbol.Up else WenkuSymbol.Add,
                        Modifier.testTag("category_new"), selected = true, click = onNew)
                    AppIconButton(Icons.Filled.Close, tr("关闭面板"), onClick = paperDismiss {})
                }
                if (subtitle != null) Text(subtitle, color = wenkuColors().inkSecondary,
                    fontSize = WenkuTokens.TypeSection, lineHeight = 16.sp)
                content()
            }
        }
    }
}

@Composable
internal fun CategoryButton(
    label: String, icon: WenkuSymbol? = null, modifier: Modifier = Modifier,
    selected: Boolean = false, danger: Boolean = false, enabled: Boolean = true,
    descending: Boolean? = null, click: () -> Unit,
) {
    val c = MaterialTheme.colorScheme
    val ink = when {
        !enabled -> c.onSurface.copy(alpha = .46f)
        danger -> c.error
        selected -> c.primary
        else -> wenkuColors().ink
    }
    val fill by animateColorAsState(
        if (selected || danger) ink.copy(alpha = .12f) else c.onSurface.copy(alpha = .055f),
        animationSpec = AppMotion.press(),
        label = "categoryBtnFill",
    )
    Box(modifier.heightIn(min = 42.dp).pressScale(.95f, enabled, click), contentAlignment = Alignment.Center) {
        Row(Modifier.heightIn(min = 32.dp).background(fill, PaperCrystal.Pill)
            .padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (icon != null) WenkuIcon(icon, size = 15.dp, tint = ink, entrance = false)
            Text(label, fontSize = 12.5.sp, lineHeight = 16.sp, color = ink, fontWeight = FontWeight.Medium)
            if (descending != null) {
                val t = categoryWords()
                val description = if (descending) t("降序", "Descending") else t("升序", "Ascending")
                CategoryArrow(!descending, WenkuSymbol.ArrowDown, Modifier.semantics { contentDescription = description })
            }
        }
    }
}

@Composable
internal fun CategoryArrow(up: Boolean, icon: WenkuSymbol = WenkuSymbol.Down, modifier: Modifier = Modifier) {
    val angle by animateFloatAsState(if (up) 180f else 0f,
        if (LocalReduceMotion.current) snap() else WenkuMotion.spring(), label = "categoryArrow")
    WenkuIcon(icon, size = 16.dp, tint = wenkuColors().inkSecondary, entrance = false,
        modifier = modifier.graphicsLayer { rotationZ = angle })
}

@Composable
internal fun CategoryCount(count: Int) {
    Text(count.toString(), Modifier.background(MaterialTheme.colorScheme.onSurface.copy(alpha = .07f),
        PaperCrystal.Pill).padding(horizontal = 6.dp, vertical = 2.dp),
        color = wenkuColors().inkSecondary, fontSize = 11.sp, lineHeight = 14.sp)
}

@Composable
internal fun CategoryDivider() {
    HorizontalDivider(Modifier.padding(start = 16.dp), thickness = .5.dp, color = wenkuColors().hairline)
}

@Composable
internal fun CategoryReveal(visible: Boolean, content: @Composable () -> Unit) {
    if (LocalReduceMotion.current) {
        if (visible) content()
    } else {
        AnimatedVisibility(visible,
            enter = expandVertically(animationSpec = WenkuMotion.spring(), expandFrom = Alignment.Top) +
                fadeIn(tween(180, easing = WenkuMotion.ease)),
            exit = shrinkVertically(tween(220, easing = WenkuMotion.ease), shrinkTowards = Alignment.Top) +
                fadeOut(tween(120)),
        ) { content() }
    }
}

/** Submit via IME or button, but never twice. A rejected write leaves the input intact. */
@Composable
internal fun CategoryInlineEditor(
    value: String, change: (String) -> Unit, submit: (String) -> Job, original: String? = null,
    tag: String = "category_name", onCancel: (() -> Unit)? = null,
) {
    val t = categoryWords()
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    var busy by remember { mutableStateOf(false) }
    val valid = value.isNotBlank() && value.trim() != original && !busy
    // Use a value-capturing lambda for both paths. A local function reference can
    // compare equal across recompositions and retain the initial (invalid) text.
    val save: () -> Unit = {
        if (valid && !busy) {
            busy = true
            scope.launch {
                try { submit(value.trim()).join() } finally { busy = false }
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        PaperTextField(
            value = value,
            onValueChange = change,
            singleLine = true,
            readOnly = busy,
            modifier = Modifier.weight(1f).focusRequester(focus).testTag(tag),
            label = { Text(t("分类名称", "Category name"), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { save() }),
        )
        CategoryButton(if (original == null) t("创建", "Create") else t("保存", "Save"),
            modifier = Modifier.testTag("${tag}_save"), selected = true, enabled = valid, click = save)
        if (onCancel != null) AppIconButton(Icons.Filled.Close, t("取消改名", "Cancel rename"),
            enabled = !busy, onClick = onCancel)
    }
    LaunchedEffect(focus) {
        focus.requestFocus()
        keyboard?.show()
    }
}
