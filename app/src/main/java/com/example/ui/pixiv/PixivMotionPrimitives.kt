package com.example.ui.pixiv

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.i18n.tr
import com.example.ui.feedback.HapticKind
import com.example.ui.feedback.rememberAppHaptics
import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.crystalRim
import com.example.ui.wenku.rememberWenkuAccessibility
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal val PixivHeartRose = Color(0xFFFF5C8A)

internal fun formatPixivCount(count: Int): String = when {
    count >= 100_000 -> "${count / 10_000}w"
    count >= 10_000 -> String.format(java.util.Locale.ROOT, "%.1fw", count / 10_000f)
    count >= 1_000 -> String.format(java.util.Locale.ROOT, "%.1fk", count / 1_000f)
    else -> count.toString()
}

/** Tactile spring press scale honoring reduced-motion accessibility. */
internal fun Modifier.pixivSpringPress(
    interactionSource: MutableInteractionSource,
    enabled: Boolean = true,
    pressedScale: Float = 0.962f,
): Modifier = composed {
    val pressed by interactionSource.collectIsPressedAsState()
    val reduce = rememberWenkuAccessibility().reduceMotion
    val scale by animateFloatAsState(
        targetValue = if (enabled && pressed && !reduce) pressedScale else 1f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 520f),
        label = "pixivPressScale",
    )
    graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/** Circular frosted-glass icon button for overlay top bars. */
@Composable
internal fun PixivFrostedCircleButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    enabled: Boolean = true,
    active: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val colors = MaterialTheme.colorScheme
    val bg by animateColorAsState(
        targetValue = if (active) colors.primary.copy(alpha = 0.92f) else colors.surface.copy(alpha = 0.80f),
        animationSpec = tween(180),
        label = "pixivCircleBg",
    )
    val fg by animateColorAsState(
        targetValue = if (active) colors.onPrimary else colors.onSurface,
        animationSpec = tween(180),
        label = "pixivCircleFg",
    )
    Box(
        modifier = modifier
            .size(size)
            .pixivSpringPress(interaction, enabled = enabled, pressedScale = 0.90f)
            .clip(CircleShape)
            .background(bg)
            .crystalRim(CircleShape, strength = 0.72f)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClickLabel = contentDescription,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (enabled) fg else fg.copy(alpha = 0.42f),
            modifier = Modifier.size(20.dp),
        )
    }
}

/**
 * Animated heart button with spring overshoot + expanding rose ring burst.
 * Tap toggles bookmark; long-press opens privacy/tag bookmark sheet.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PixivHeartBurstButton(
    bookmarked: Boolean,
    contentDescription: String,
    modifier: Modifier = Modifier,
    containerSize: Dp = 36.dp,
    iconSize: Dp = 19.dp,
    touchTargetSize: Dp = 48.dp,
    darkBackdrop: Boolean = true,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val reduce = rememberWenkuAccessibility().reduceMotion
    val haptics = rememberAppHaptics()
    val heartScale = remember { Animatable(1f) }
    val ringProgress = remember { Animatable(0f) }
    val tint by animateColorAsState(
        targetValue = when {
            bookmarked -> PixivHeartRose
            darkBackdrop -> Color.White
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = tween(180),
        label = "heartTint",
    )
    val bg by animateColorAsState(
        targetValue = when {
            darkBackdrop && bookmarked -> Color(0xD8291B24)
            darkBackdrop -> Color(0xB81E1C22)
            bookmarked -> PixivHeartRose.copy(alpha = 0.14f)
            else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f)
        },
        animationSpec = tween(180),
        label = "heartBg",
    )

    Box(
        modifier = modifier
            .size(touchTargetSize)
            .clip(CircleShape)
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClickLabel = contentDescription,
                onLongClickLabel = if (onLongClick != null) tr("在 Pixiv 管理收藏") else null,
                onClick = {
                    val willBookmark = !bookmarked
                    haptics.perform(if (willBookmark) HapticKind.MEDIUM else HapticKind.LIGHT)
                    if (!reduce) {
                        scope.launch {
                            heartScale.snapTo(0.84f)
                            heartScale.animateTo(
                                targetValue = 1.30f,
                                animationSpec = spring(dampingRatio = 0.45f, stiffness = 900f),
                            )
                            heartScale.animateTo(
                                targetValue = 1f,
                                animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = 500f),
                            )
                        }
                        if (willBookmark) {
                            scope.launch {
                                ringProgress.snapTo(0f)
                                ringProgress.animateTo(1f, tween(380))
                                ringProgress.snapTo(0f)
                            }
                        }
                    }
                    onClick()
                },
                onLongClick = onLongClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (ringProgress.value > 0f && ringProgress.value < 1f) {
            val p = ringProgress.value
            Box(
                Modifier
                    .size(containerSize * (1f + p * 0.62f))
                    .border(
                        width = (2.2f * (1f - p)).dp,
                        color = PixivHeartRose.copy(alpha = (1f - p) * 0.85f),
                        shape = CircleShape,
                    ),
            )
        }
        Box(
            modifier = Modifier
                .size(containerSize)
                .graphicsLayer {
                    scaleX = heartScale.value
                    scaleY = heartScale.value
                }
                .clip(CircleShape)
                .background(bg)
                .crystalRim(CircleShape, strength = if (darkBackdrop) 0.55f else 0.72f),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (bookmarked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                contentDescription = contentDescription,
                tint = tint,
                modifier = Modifier.size(iconSize),
            )
        }
    }
}

/** Center-screen blooming rose heart triggered by double-tapping an artwork. */
@Composable
internal fun PixivFloatingHeartBurst(
    trigger: Int,
    modifier: Modifier = Modifier,
) {
    val reduce = rememberWenkuAccessibility().reduceMotion
    val scale = remember { Animatable(0f) }
    val alpha = remember { Animatable(0f) }
    val ring = remember { Animatable(0f) }
    LaunchedEffect(trigger) {
        if (trigger <= 0) return@LaunchedEffect
        if (reduce) {
            scale.snapTo(1f)
            alpha.snapTo(0.95f)
            delay(420)
            alpha.snapTo(0f)
            scale.snapTo(0f)
            return@LaunchedEffect
        }
        launch {
            ring.snapTo(0.3f)
            ring.animateTo(1.55f, tween(520))
        }
        launch {
            alpha.snapTo(1f)
            delay(360)
            alpha.animateTo(0f, tween(280))
        }
        scale.snapTo(0.25f)
        scale.animateTo(1.18f, spring(dampingRatio = 0.48f, stiffness = 460f))
        scale.animateTo(1f, spring(dampingRatio = 0.7f, stiffness = 380f))
        delay(220)
        scale.snapTo(0f)
    }
    if (alpha.value > 0.01f) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .size(104.dp)
                    .scale(ring.value)
                    .border(3.dp, PixivHeartRose.copy(alpha = alpha.value * 0.55f), CircleShape),
            )
            Icon(
                imageVector = Icons.Filled.Favorite,
                contentDescription = null,
                tint = PixivHeartRose.copy(alpha = alpha.value),
                modifier = Modifier
                    .size(84.dp)
                    .scale(scale.value),
            )
        }
    }
}

/** Floating frosted capsule toast — never pushes layout around. */
@Composable
internal fun PixivFloatingStatusToast(
    message: String?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(message) {
        if (!message.isNullOrBlank()) {
            delay(2300)
            onDismiss()
        }
    }
    AnimatedVisibility(
        visible = !message.isNullOrBlank(),
        modifier = modifier,
        enter = fadeIn(tween(180)) + slideInVertically(
            spring(dampingRatio = 0.78f, stiffness = 480f),
        ) { it / 2 },
        exit = fadeOut(tween(200)) + slideOutVertically(tween(200)) { it / 2 },
    ) {
        Box(
            Modifier
                .clip(PaperCrystal.Pill)
                .background(MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.92f))
                .crystalRim(PaperCrystal.Pill, strength = 0.4f)
                .padding(horizontal = 16.dp, vertical = 10.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            Text(
                text = message.orEmpty(),
                color = MaterialTheme.colorScheme.inverseOnSurface,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Icon-badge list tile used inside Pixiv bottom sheets. */
@Composable
internal fun PixivSheetActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val alpha = if (enabled) 1f else 0.42f
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pixivSpringPress(interaction, enabled = enabled, pressedScale = 0.98f)
            .clip(PaperCrystal.Panel)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(PaperCrystal.Small)
                .background(tint.copy(alpha = 0.11f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = tint.copy(alpha = alpha), modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = tint.copy(alpha = alpha),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
