package com.example.ui.pageturn

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/** Record the turning sheet once. Both clipped faces share its content and selection state. */
@Composable
internal fun CurlPageLayers(
    forward: Boolean,
    dragX: () -> Float,
    dragY: () -> Float,
    downY: Float,
    paper: PaperPalette,
    current: @Composable () -> Unit,
    next: @Composable () -> Unit,
    previous: @Composable () -> Unit,
    novelPaper: com.example.ui.reader.NovelPaper? = null,
) {
    Box(Modifier.fillMaxSize()) {
        if (forward) next() else current()
        Box(Modifier.fillMaxSize().drawWithCache {
            val w = size.width.coerceAtLeast(1f)
            val h = size.height.coerceAtLeast(1f)
            val top = downY < h * .35f
            val bottom = downY > h * .65f
            val anchor = if (top) 0f else if (bottom) h else downY
            val front = Path()
            val flap = Path()
            val edge = Path()
            val shadow = Brush.horizontalGradient(
                listOf(Color.Black.copy(alpha = .26f), Color.Black.copy(alpha = .09f), Color.Transparent), 0f, 1f)
            val shade = Brush.horizontalGradient(
                0f to Color.Black.copy(alpha = .17f), .18f to Color.Black.copy(alpha = .07f),
                .4f to Color.White.copy(alpha = .09f), .58f to Color.White.copy(alpha = .04f),
                .82f to Color.Black.copy(alpha = .03f), 1f to Color.Transparent, startX = 0f, endX = 1f)
            val brightEdge = Stroke(2.4f)
            val darkEdge = Stroke(.9f)
            onDrawWithContent {
                val dx = abs(dragX()).coerceAtMost(w)
                val dy = (anchor + dragY()).coerceIn(0f, h) - anchor
                // The crease travels one viewport. The reflected edge travels twice
                // as far, so the turning sheet clears the viewport at commit.
                val fold = if (forward) w - dx else dx
                val touch = 2f * fold - w
                val progress = fold / w
                val fade = 4f * progress * (1f - progress)
                val radius = (32f + .16f * hypot(w - fold, dy)) * (.65f + .35f * fade)
                val arc = -(radius * .6f).coerceAtMost(40f) * fade
                fun adjust(x: Float, corner: Boolean) = if (corner) x + dy * .15f * fade else x
                val ft = adjust(fold, top)
                val fb = adjust(fold, bottom)
                val tt = adjust(touch, top)
                val tb = adjust(touch, bottom)
                front.reset()
                front.moveTo(0f, 0f)
                front.lineTo(ft, 0f)
                front.cubicTo(fold + arc, h * .35f, fold + arc, h * .65f, fb, h)
                front.lineTo(0f, h)
                front.close()
                clipPath(front) { this@onDrawWithContent.drawContent() }
                val angle = Math.toDegrees(atan2((ft - fb).toDouble(), h.toDouble())).toFloat()
                val pivot = Offset(fb, h)
                val shadowOrigin = pivot
                val shadowWidth = (radius * 2.4f * fade).coerceAtMost(140f)
                if (shadowWidth > 0f) {
                    translate(shadowOrigin.x, h) {
                        rotate(angle, Offset.Zero) {
                            scale(shadowWidth, 1f, Offset.Zero) {
                                drawRect(shadow, Offset(0f, -2f * h), Size(1f, 3f * h), alpha = fade)
                            }
                        }
                    }
                }
                if (w - fold <= 2f || fold <= 0f) return@onDrawWithContent
                flap.reset()
                flap.moveTo(ft, 0f)
                flap.cubicTo(fold + arc, h * .35f, fold + arc, h * .65f, fb, h)
                flap.lineTo(tb, h)
                flap.cubicTo(touch + arc * .5f, h * .65f, touch + arc * .5f, h * .35f, tt, 0f)
                flap.close()
                clipPath(flap) {
                    drawRect(paper.face.copy(alpha = paper.baseAlpha))
                    novelPaper?.grain?.let {
                        drawRect(it, alpha = (novelPaper.grainOpacity * 0.72f).coerceIn(0f, 1f))
                    }
                    rotate(2f * angle, pivot) {
                        scale(-1f, 1f, pivot) { this@onDrawWithContent.drawContent() }
                    }
                    drawRect(paper.face.copy(alpha = .25f))
                    translate(fold, 0f) {
                        scale(fold - w, 1f, Offset.Zero) {
                            drawRect(shade, Offset(-1f, 0f), Size(3f, h), alpha = fade)
                        }
                    }
                }
                edge.reset()
                edge.moveTo(tt, 0f)
                edge.cubicTo(touch + arc * .5f, h * .35f, touch + arc * .5f, h * .65f, tb, h)
                drawPath(edge, paper.edgeHighlight.copy(alpha = .92f), style = brightEdge)
                drawPath(edge, paper.edgeStroke.copy(alpha = .2f), style = darkEdge)
            }
        // The child RenderNode is reused by both draws. Compose invalidates it when the
        // actual page changes, not when the outer clip/drag changes.
        }.graphicsLayer { }) { if (forward) current() else previous() }
    }
}
