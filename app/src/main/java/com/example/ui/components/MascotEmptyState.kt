package com.example.ui.components

import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.mascot.MascotMood
import com.example.ui.mascot.mascotMoodOf
import com.example.ui.theme.AppFonts
import com.example.ui.wenku.LocalWenkuPaneVisible
import com.example.ui.wenku.rememberWenkuAccessibility
import com.example.ui.wenku.wenkuColors
import com.example.ui.wenku.wenkuTabTitle

/** One paper stage for onboarding and empty shelves. The drawing stays cached;
 * only the sprite layer reads a clock, and only for a visible, motion-enabled pane. */
@Composable
internal fun RoxyPaperStage(
    mascotResId: Int,
    imageSize: Dp,
    modifier: Modifier = Modifier,
    imageModifier: Modifier = Modifier,
) {
    val colors = wenkuColors()
    val mood = mascotMoodOf(mascotResId)
    val moving = LocalWenkuPaneVisible.current &&
        LocalRenderQuality.current > RenderQuality.LOW &&
        rememberWenkuAccessibility().decorativeMotion
    val phase = if (moving) {
        val period = when (mood) {
            MascotMood.HAPPY -> 860
            MascotMood.RUN -> 480
            MascotMood.SAD -> 3200
            else -> 2300
        }
        rememberInfiniteTransition(label = "roxy").animateFloat(
            0f, 1f,
            infiniteRepeatable(tween(period, easing = EaseInOutSine), RepeatMode.Reverse),
            label = "roxyBreath",
        )
    } else null
    Box(
        modifier = modifier.height(imageSize + 26.dp).drawWithCache {
            val y = size.height - 14.dp.toPx()
            val x = size.width / 2f
            val r = minOf(size.height * .44f, size.width * .44f).coerceAtLeast(1f)
            val warm = Color(0xFFE0B16B).copy(alpha = if (colors.isDark) .17f else .26f)
            val glow = Brush.radialGradient(
                listOf(warm, warm.copy(alpha = 0f)),
                center = Offset(x - r * .09f, y - r * .92f), radius = r,
            )
            val ink = colors.ink.copy(alpha = .35f)
            val rule = Brush.horizontalGradient(
                listOf(ink.copy(alpha = 0f), ink, ink.copy(alpha = 0f)),
                x - r * 1.32f, x + r * 1.32f,
            )
            onDrawBehind {
                drawRect(glow)
                drawOval(
                    color = Color(0xFF2A2418).copy(alpha = if (colors.isDark) .48f else .09f),
                    topLeft = Offset(x - r * .48f, y - 2.dp.toPx()),
                    size = Size(r * .96f, 4.dp.toPx()),
                )
                drawLine(rule, Offset(0f, y), Offset(size.width, y), .75.dp.toPx())
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painterResource(mascotResId), contentDescription = null,
            modifier = imageModifier.size(imageSize).graphicsLayer {
                val t = phase?.value ?: 0f
                transformOrigin = TransformOrigin(.5f, 1f)
                scaleY = 1f + (if (mood == MascotMood.HAPPY) .044f else .018f) * t
                scaleX = 1f + .008f * t
                translationY = if (mood == MascotMood.HAPPY) -3.dp.toPx() * t else 0f
                translationX = if (mood == MascotMood.RUN) 2.dp.toPx() * t else 0f
                alpha = if (mood == MascotMood.SAD) 1f - .06f * t else 1f
            },
        )
    }
}

@Composable
fun MascotEmptyState(
    mascotResId: Int,
    title: String,
    description: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null,
    testTagPrefix: String = "mascot_empty_state"
) {
    // A favorite sheet can have a fixed, very short viewport. Lazy grid cells
    // already have an unbounded scrolling parent and must not nest another one.
    BoxWithConstraints(
        modifier.fillMaxWidth().testTag(testTagPrefix),
        contentAlignment = Alignment.Center,
    ) {
        val constrained = constraints.hasBoundedHeight
        val scroll = if (constrained) Modifier.verticalScroll(rememberScrollState()) else Modifier
        val small = constrained && maxHeight < 340.dp
        Column(
            modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth()
                .then(scroll).padding(horizontal = 22.dp, vertical = if (small) 10.dp else 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            RoxyPaperStage(
                mascotResId, if (small) 88.dp else 128.dp,
                Modifier.fillMaxWidth().wenkuTabTitle(0, strength = .55f),
                Modifier.testTag("${testTagPrefix}_mascot_image"),
            )
            Spacer(Modifier.height(10.dp))
            Text(
                // Keep localization lookups intact; trim only legacy presentation marks.
                title.removeSurrounding("「", "」").removeSurrounding("\""),
                style = MaterialTheme.typography.titleLarge, fontFamily = AppFonts.Serif,
                fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().wenkuTabTitle(1).testTag("${testTagPrefix}_title"),
            )
            Spacer(Modifier.height(8.dp))
            Text(
                description, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().wenkuTabTitle(2, strength = .7f)
                    .testTag("${testTagPrefix}_description"),
            )
            if (actionLabel != null && onActionClick != null) {
                Spacer(Modifier.height(20.dp))
                com.example.ui.wenku.WenkuPillButton(
                    text = actionLabel, onClick = onActionClick, primary = true,
                    modifier = Modifier.wenkuTabTitle(2, strength = .7f)
                        .testTag("${testTagPrefix}_action_button"),
                )
            }
        }
    }
}
