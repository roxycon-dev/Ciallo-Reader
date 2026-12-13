/*
 * MAX 卡片增强特效 —— 概念源自 ChromaFlow(扫光辉光) + Shimmerfy(珠光流动)。
 *
 *  · Modifier.chromaFlowEdge()：一道彩色光带沿卡片边缘顺时针巡游（ChromaFlow 思路）；
 *  · Modifier.shimmerPearl()：卡面珠光微光层缓慢漂移（ShimmerFy 思路）；
 *  · 叠加 glassSheen 高光扫过 = 三层动态效果。
 *
 * 仅在 RenderQuality.MAX 时生效，其余档位零开销。
 */
package com.example.ui.components

import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.sin

/**
 * 边缘彩色光带巡游：沿卡片轮廓画一圈渐变描边，亮段沿周长匀速移动。
 * 灵感来自 ChromaFlow 的 sweep glow，适配为 border 巡游。
 */
@Composable
fun Modifier.chromaFlowEdge(
    primary: Color,
    secondary: Color,
    cornerRadiusDp: Float = 24f,
    durationMillis: Int = 3500
): Modifier {
    val time = glassTime() ?: return this
    return drawWithCache {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@drawWithCache onDrawBehind {}
        val stroke = Stroke(width = 2.dp.toPx())
        val path = Path().apply { addRoundRect(w, h, cornerRadiusDp.dp.toPx()) }
        val pivot = Offset(w / 2f, h / 2f)
        val brush = Brush.sweepGradient(
            colors = listOf(
                Color.Transparent,
                primary.copy(alpha = .12f),
                secondary.copy(alpha = .18f),
                Color.White.copy(alpha = .22f),
                secondary.copy(alpha = .18f),
                primary.copy(alpha = .12f),
                Color.Transparent,
            ),
            center = pivot,
        )
        val period = durationMillis.coerceAtLeast(1).toFloat()
        onDrawBehind {
            val phase = (time.value % period) / period
            rotate(phase * 360f, pivot) { drawPath(path, brush, style = stroke) }
        }
    }
}

/**
 * 珠光光斑的三个色标：与 phase 无关，组合期常量化。
 * 原实现写在 `drawBehind` 里 → 每帧新建一次 `listOf` + 两次 `Color.copy`（纯浪费）。
 */
private val SHIMMER_PEARL_COLORS = listOf(
    Color.White.copy(alpha = 0.10f),
    Color.White.copy(alpha = 0.04f),
    Color.Transparent
)

/**
 * 珠光微光层：卡面上一块柔和的椭圆渐变光斑缓慢漂移（ShimmerFy 思路）。
 */
@Composable
fun Modifier.shimmerPearl(
    baseColor: Color,
    durationMillis: Int = 4000
): Modifier {
    val time = glassTime() ?: return this
    return drawWithCache {
        val w = size.width
        val h = size.height
        val radius = (minOf(w, h) * .55f).coerceAtLeast(1f)
        val pearl = Brush.radialGradient(SHIMMER_PEARL_COLORS, Offset.Zero, radius)
        onDrawBehind {
            val phase = 1f - kotlin.math.abs(time.value / durationMillis % 2f - 1f)
            translate(w * (.2f + .6f * phase), h * (.3f + .15f * sin(phase * PI.toFloat()))) {
                drawCircle(pearl, radius, Offset.Zero)
            }
        }
    }
}

private fun Path.addRoundRect(w: Float, h: Float, r: Float) {
    val maxR = minOf(w, h) / 2f
    val cr = r.coerceAtMost(maxR)
    moveTo(cr, 0f)
    lineTo(w - cr, 0f)
    quadraticBezierTo(w, 0f, w, cr)
    lineTo(w, h - cr)
    quadraticBezierTo(w, h, w - cr, h)
    lineTo(cr, h)
    quadraticBezierTo(0f, h, 0f, h - cr)
    lineTo(0f, cr)
    quadraticBezierTo(0f, 0f, cr, 0f)
    close()
}
