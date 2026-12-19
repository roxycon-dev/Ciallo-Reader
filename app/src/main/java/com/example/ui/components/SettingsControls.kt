package com.example.ui.components

import com.example.i18n.tr

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import com.example.ui.pageturn.PageTurnType
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.WenkuIcon
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.rememberWenkuAccessibility

/**
 * 设置页统一控件：弹簧分段选择器、翻页动画选择列表、自定义分钟弹窗。
 */

/** 通用水滴分段选择器；调用方的布局、选项 id 与回调保持不变。 */
@Composable
fun SegmentedPillSelector(
    options: List<Pair<Int, String>>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    fontSp: Float = 12f,
) {
    val items = remember(options) { options.map { (id, label) -> LiquidSegmentOption(id, label) } }
    LiquidSegmentedSelector(items, selected, onSelect, modifier, fontSp = fontSp)
}

/** 翻页动画选择行：选中态渐变胶囊 + 弹簧勾选反馈。 */
@Composable
fun PageTurnSelectorRow(
    title: String,
    description: String,
    type: PageTurnType,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val still = !rememberWenkuAccessibility().decorativeMotion
    val highlight by animateFloatAsState(
        if (selected) 1f else 0f,
        animationSpec = if (still) snap() else spring(dampingRatio = .92f, stiffness = 410f),
        label = "pageTurnSelection",
    )
    val scale by animateFloatAsState(
        targetValue = if (pressed && !still) 0.97f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "rowScale"
    )
    val checkScale by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = if (still) snap() else spring(
            dampingRatio = Spring.DampingRatioHighBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "rowCheck"
    )
    // Replaying the current choice is local feedback, not another preference write.
    var playTick by remember(type) { mutableIntStateOf(0) }
    val shape = PaperCrystal.Panel
    val amount = highlight.coerceIn(0f, 1f)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .semantics { this.selected = selected }
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape)
            .background(Brush.horizontalGradient(listOf(
                primary.copy(alpha = .16f * amount), secondary.copy(alpha = .10f * amount)
            )))
            .border((1f + amount * .5f).dp, lerp(
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = .35f),
                primary.copy(alpha = .55f),
                amount
            ), shape)
            .pullOutClickable(interactionSource = interaction, indication = null) {
                if (!selected) onClick() else if (!still) playTick++
            }
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PageTurnPreview(
                type = type,
                playTick = playTick,
                dimmed = !selected,
                modifier = Modifier.padding(end = 14.dp).testTag("page_turn_demo_${type.id}")
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontSize = 14.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                    color = if (selected) primary else MaterialTheme.colorScheme.onSurface
                )
                if (description.isNotBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = description,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                }
            }
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .graphicsLayer {
                        scaleX = checkScale.coerceAtLeast(0f)
                        scaleY = scaleX
                    }
                    .clip(CircleShape)
                    .background(Brush.horizontalGradient(listOf(primary, secondary))),
                contentAlignment = Alignment.Center
            ) {
                WenkuIcon(WenkuSymbol.Check, tint = MaterialTheme.colorScheme.onPrimary,
                    size = 16.dp, entrance = false)
            }
        }
    }
}

/** 自定义分钟弹窗：+/- 步进器，数字弹簧切换。 */
@Composable
fun CustomMinutesDialog(
    current: Int,
    onConfirm: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    var value by rememberSaveable(current) { mutableIntStateOf(current.coerceIn(1, 180)) }
    var text by rememberSaveable(current) { mutableStateOf(value.toString()) }
    fun step(delta: Int) {
        value = (value + delta).coerceIn(1, 180)
        text = value.toString()
    }
    val primary = MaterialTheme.colorScheme.primary
    val still = !rememberWenkuAccessibility().decorativeMotion

    AcrylicDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("自定义休息时间"), fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { input ->
                        val digits = input.filter { it.isDigit() }.take(3)
                        text = digits
                        digits.toIntOrNull()?.let { value = it.coerceIn(1, 180) }
                    },
                    label = { Text(tr("输入分钟数")) },
                    singleLine = true,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Number
                    ),
                    modifier = Modifier.fillMaxWidth().testTag("minutes_input"),
                    shape = PaperCrystal.Small,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = primary,
                        unfocusedBorderColor = primary.copy(alpha = 0.35f),
                        focusedLabelColor = primary
                    )
                )
                Spacer(modifier = Modifier.height(14.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AppActionButton(
                        text = "",
                        onClick = { step(-1) },
                        modifier = Modifier.testTag("minutes_minus").semantics {
                            contentDescription = tr("减少1分钟")
                        },
                        variant = AppButtonVariant.Secondary,
                        buttonSize = AppButtonSize.Small,
                        icon = Icons.Filled.Remove
                    )
                    AnimatedContent(
                        targetState = value,
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.Center,
                        transitionSpec = {
                            if (still) androidx.compose.animation.EnterTransition.None.togetherWith(
                                androidx.compose.animation.ExitTransition.None
                            ) else (scaleIn(initialScale = .7f) + fadeIn()).togetherWith(
                                scaleOut(targetScale = .7f) + fadeOut()
                            )
                        },
                        label = "minutesValue"
                    ) { v ->
                        Text(
                            text = com.example.i18n.minutesValue("$v"),
                            fontSize = if (LocalDensity.current.fontScale > 1.2f) 17.sp else 20.sp,
                            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "'tnum', 'lnum'"),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            fontWeight = FontWeight.Bold,
                            color = primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(primary.copy(alpha = 0.08f))
                                .padding(horizontal = 5.dp, vertical = 8.dp)
                        )
                    }
                    AppActionButton(
                        text = "",
                        onClick = { step(1) },
                        modifier = Modifier.testTag("minutes_plus").semantics {
                            contentDescription = tr("增加1分钟")
                        },
                        variant = AppButtonVariant.Secondary,
                        buttonSize = AppButtonSize.Small,
                        icon = Icons.Filled.Add
                    )
                }
            }
        },
        confirmButton = {
            // AcrylicDialog already defers AppActionButton until the exit is complete.
            val confirmed = value
            AppActionButton(
                text = tr("确定"),
                modifier = Modifier.testTag("minutes_confirm"),
                onClick = { onConfirm(confirmed) },
                variant = AppButtonVariant.Primary,
                buttonSize = AppButtonSize.Small
            )
        },
        dismissButton = {
            val closeOverlay = com.example.ui.components.LocalOverlayClose.current
            PullOutTextButton(onClick = { closeOverlay {  } }) {
                Text(tr("取消"))
            }
        }
    )
}

/** 自定义免打扰更新天数弹窗：+/- 步进器，数字弹簧切换（1..365 天）。 */
@Composable
fun CustomUpdateMuteDaysDialog(
    current: Int,
    onConfirm: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var value by rememberSaveable(current) { mutableIntStateOf(current.coerceIn(1, 365)) }
    var text by rememberSaveable(current) { mutableStateOf(value.toString()) }
    fun step(delta: Int) {
        value = (value + delta).coerceIn(1, 365)
        text = value.toString()
    }
    val primary = MaterialTheme.colorScheme.primary
    val still = !rememberWenkuAccessibility().decorativeMotion

    AcrylicDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("自定义免打扰天数"), fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { input ->
                        val digits = input.filter { it.isDigit() }.take(3)
                        text = digits
                        digits.toIntOrNull()?.let { value = it.coerceIn(1, 365) }
                    },
                    label = { Text(tr("输入天数")) },
                    singleLine = true,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Number
                    ),
                    modifier = Modifier.fillMaxWidth().testTag("mute_days_input"),
                    shape = PaperCrystal.Small,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = primary,
                        unfocusedBorderColor = primary.copy(alpha = 0.35f),
                        focusedLabelColor = primary
                    )
                )
                Spacer(modifier = Modifier.height(14.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AppActionButton(
                        text = "",
                        onClick = { step(-1) },
                        modifier = Modifier.testTag("mute_days_minus").semantics {
                            contentDescription = tr("减少1天")
                        },
                        variant = AppButtonVariant.Secondary,
                        buttonSize = AppButtonSize.Small,
                        icon = Icons.Filled.Remove
                    )
                    AnimatedContent(
                        targetState = value,
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.Center,
                        transitionSpec = {
                            if (still) androidx.compose.animation.EnterTransition.None.togetherWith(
                                androidx.compose.animation.ExitTransition.None
                            ) else (scaleIn(initialScale = .7f) + fadeIn()).togetherWith(
                                scaleOut(targetScale = .7f) + fadeOut()
                            )
                        },
                        label = "muteDaysValue"
                    ) { v ->
                        val label = if (com.example.i18n.LocalStrings.current.isEnglish) {
                            if (v == 1) "1 day" else "$v days"
                        } else "$v 天"
                        Text(
                            text = label,
                            fontSize = if (LocalDensity.current.fontScale > 1.2f) 17.sp else 20.sp,
                            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "'tnum', 'lnum'"),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            fontWeight = FontWeight.Bold,
                            color = primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(primary.copy(alpha = 0.08f))
                                .padding(horizontal = 5.dp, vertical = 8.dp)
                        )
                    }
                    AppActionButton(
                        text = "",
                        onClick = { step(1) },
                        modifier = Modifier.testTag("mute_days_plus").semantics {
                            contentDescription = tr("增加1天")
                        },
                        variant = AppButtonVariant.Secondary,
                        buttonSize = AppButtonSize.Small,
                        icon = Icons.Filled.Add
                    )
                }
            }
        },
        confirmButton = {
            val confirmed = value
            AppActionButton(
                text = tr("确定"),
                modifier = Modifier.testTag("mute_days_confirm"),
                onClick = { onConfirm(confirmed) },
                variant = AppButtonVariant.Primary,
                buttonSize = AppButtonSize.Small
            )
        },
        dismissButton = {
            val closeOverlay = com.example.ui.components.LocalOverlayClose.current
            PullOutTextButton(onClick = { closeOverlay { } }) {
                Text(tr("取消"))
            }
        }
    )
}

/**
 * 迷你试翻预览页（40×54dp）：用每种翻页效果自己的缓动曲线，
 * 把一张"纸"从起始帧翻到结束帧。未选中的行静止在起始帧。
 */
@Composable
private fun PageTurnPreview(
    type: PageTurnType,
    playTick: Int,
    dimmed: Boolean,
    modifier: Modifier = Modifier
) {
    val pageBg = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
    val lineColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.22f)
    val nextLineColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.38f)
    val edgeColor = MaterialTheme.colorScheme.outlineVariant

    // 每种效果使用自己真实的缓动曲线：卷曲是纸张阻尼的减速曲线
    val easing = when (type) {
        PageTurnType.SIMULATE -> CubicBezierEasing(0.2f, 0.7f, 0.25f, 1f)
        PageTurnType.COVER -> FastOutSlowInEasing
        PageTurnType.SLIDE -> LinearEasing
        PageTurnType.FADE -> FastOutSlowInEasing
        PageTurnType.SCROLL -> LinearEasing
    }

    val still = !rememberWenkuAccessibility().decorativeMotion
    // A static page has no animation state or asynchronous first frame. Removing
    // the effect also cancels any replay when motion is disabled mid-turn.
    val progress = if (dimmed || still) null else remember(type) { Animatable(0f) }
    if (progress != null) {
        LaunchedEffect(progress, playTick) {
            progress.snapTo(0f)
            progress.animateTo(1f, tween(520, easing = easing))
        }
    }

    Canvas(modifier = modifier.size(width = 40.dp, height = 54.dp)) {
        val w = size.width
        val h = size.height
        val p = progress?.value ?: .55f

        // 纸面：实色圆角矩形 + 细描边（暗色主题下也能与卡片底分离）
        drawRoundRect(color = pageBg, cornerRadius = CornerRadius(6f, 6f))
        drawRoundRect(
            color = edgeColor,
            cornerRadius = CornerRadius(6f, 6f),
            style = Stroke(width = 1.dp.toPx())
        )

        fun drawLines(alpha: Float, xShift: Float, color: Color) {
            for (i in 0..3) {
                val lineW = w - 12f - (if (i == 3) w * 0.28f else 0f)
                drawRoundRect(
                    color = color.copy(alpha = color.alpha * alpha.coerceIn(0f, 1f)),
                    topLeft = Offset(6f + xShift, 8f + i * (h - 16f) / 4f),
                    size = Size(lineW, 3f),
                    cornerRadius = CornerRadius(1.5f, 1.5f)
                )
            }
        }

        when (type) {
            PageTurnType.SIMULATE -> {
                translate(left = -3f * p) { drawLines(1f, 0f, lineColor) }
                // 右下角折起：背面纸 + 折痕暗带 + 纸缘高光
                val fold = (w * 0.62f) * p
                if (fold > 2f) {
                    val path = Path().apply {
                        moveTo(w, h)
                        lineTo(w - fold, h)
                        lineTo(w, h - fold)
                        close()
                    }
                    drawPath(path, color = pageBg)
                    drawPath(
                        path,
                        brush = Brush.linearGradient(
                            listOf(Color.Black.copy(alpha = 0.16f * p), Color.Transparent),
                            start = Offset(w - fold, h),
                            end = Offset(w, h - fold)
                        )
                    )
                    drawLine(
                        color = Color.White.copy(alpha = 0.55f * p),
                        start = Offset(w - fold, h),
                        end = Offset(w, h - fold),
                        strokeWidth = 1.5f
                    )
                }
            }
            PageTurnType.COVER -> {
                drawLines(1f, 0f, lineColor)
                val sheetX = w * (1f - p)
                drawRect(color = pageBg, topLeft = Offset(sheetX, 0f), size = Size(w - sheetX, h))
                if (sheetX > 1f) {
                    drawRect(
                        brush = Brush.horizontalGradient(
                            listOf(Color.Black.copy(alpha = 0.22f), Color.Transparent),
                            startX = sheetX - 5f,
                            endX = sheetX + 2f
                        ),
                        topLeft = Offset(sheetX - 5f, 0f),
                        size = Size(7f, h)
                    )
                }
            }
            PageTurnType.SLIDE -> {
                // 裁剪到纸面内，平移的行不允许溢出到"书外"
                clipRect(0f, 0f, w, h) {
                    translate(left = -w * 0.85f * p) { drawLines(1f, 0f, lineColor) }
                    translate(left = w * (1f - p) * 0.9f) { drawLines(0.45f, 0f, nextLineColor) }
                }
            }
            PageTurnType.FADE -> {
                drawLines(1f - p, -2f * p, lineColor)
                drawLines(p, 2f * p, nextLineColor)
            }
            PageTurnType.SCROLL -> {
                clipRect(0f, 0f, w, h) {
                    val gap = (h - 16f) / 4f
                    translate(top = -p * gap * 2.4f) {
                        for (i in 0..5) {
                            val lineW = w - 12f - (if (i % 4 == 3) w * 0.28f else 0f)
                            drawRoundRect(
                                color = lineColor,
                                topLeft = Offset(6f, 8f + i * gap),
                                size = Size(lineW, 3f),
                                cornerRadius = CornerRadius(1.5f, 1.5f)
                            )
                        }
                    }
                }
                drawRoundRect(
                    color = edgeColor,
                    topLeft = Offset(w - 3f, 6f + p * (h - 18f)),
                    size = Size(2.5f, 10f),
                    cornerRadius = CornerRadius(1.2f, 1.2f)
                )
            }
        }
    }
}
