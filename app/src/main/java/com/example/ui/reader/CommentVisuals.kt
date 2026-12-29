package com.example.ui.reader

import androidx.compose.animation.core.animateFloatAsState
import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import com.example.ui.wenku.rememberCommentMotion
import com.example.ui.feedback.LocalHapticsEnabled
import com.example.ui.wenku.rememberWenkuAccessibility

private data class CommentBrand(val monogram: String, val ink: Color)

private val commentBrands = mapOf(
    "weread" to CommentBrand("微", Color(0xFF2B8A6E)),
    "douban" to CommentBrand("豆", Color(0xFF3E8E57)),
    "qidian" to CommentBrand("起", Color(0xFFC84B31)),
    "jjwxc" to CommentBrand("晋", Color(0xFFD0832E)),
    "wenku8" to CommentBrand("文", Color(0xFF4F6D9A)),
    "bangumi" to CommentBrand("B", Color(0xFFD15B78)),
    "anilist" to CommentBrand("A", Color(0xFF2D8CD6)),
    "ihuaben" to CommentBrand("话", Color(0xFF4A7DB5)),
    "zongheng" to CommentBrand("纵", Color(0xFFC45B37)),
    "17k" to CommentBrand("17", Color(0xFF2F7E8A)),
    "tencentcomic" to CommentBrand("腾", Color(0xFFE06D2B)),
    "kitsu" to CommentBrand("K", Color(0xFFB85470)),
)

@Composable
internal fun CommentBrandDot(providerId: String) {
    val tint = commentBrands[providerId]?.ink ?: MaterialTheme.colorScheme.primary
    Box(Modifier.size(6.dp).background(tint, CircleShape))
}

@Composable
internal fun CommentBrandBadge(providerId: String, name: String) {
    val colors = MaterialTheme.colorScheme
    val brand = commentBrands[providerId]
    val tint = brand?.ink ?: colors.primary
    Box(
        Modifier.size(26.dp).background(tint.copy(alpha = .16f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(brand?.monogram ?: name.take(1), style = MaterialTheme.typography.labelMedium,
            color = lerp(tint, colors.onSurface, .42f), modifier = Modifier.clearAndSetSemantics {})
    }
}

@Composable
internal fun Modifier.commentPressScale(
    motion: Boolean,
    interaction: MutableInteractionSource,
    pressedScale: Float = .96f,
): Modifier {
    val pressed by interaction.collectIsPressedAsState()
    val commentMotion = rememberCommentMotion()
    val scale by animateFloatAsState(
        if (motion && pressed) pressedScale else 1f,
        if (motion) commentMotion.pillPop() else snap(),
        label = "comment press",
    )
    return graphicsLayer {
        scaleX = if (motion) scale else 1f
        scaleY = scaleX
    }
}

@Composable
internal fun CommentDialogMotion() {
    val view = LocalView.current
    val motion = rememberWenkuAccessibility().decorativeMotion
    DisposableEffect(view, motion) {
        val window = (view.parent as? DialogWindowProvider)?.window
        val animations = window?.attributes?.windowAnimations
        if (!motion) window?.setWindowAnimations(0)
        onDispose { if (!motion && animations != null) window?.setWindowAnimations(animations) }
    }
}

@Composable
internal fun rememberCommentHaptic(contextClick: Boolean = false): () -> Unit {
    val enabled = LocalHapticsEnabled.current
    val view = LocalView.current
    return remember(view, enabled, contextClick) {
        {
            if (enabled) {
                val effect = when {
                    contextClick -> HapticFeedbackConstants.CONTEXT_CLICK
                    Build.VERSION.SDK_INT >= 34 -> HapticFeedbackConstants.SEGMENT_TICK
                    else -> HapticFeedbackConstants.CLOCK_TICK
                }
                view.performHapticFeedback(effect)
            }
        }
    }
}
