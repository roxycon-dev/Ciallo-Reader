package eu.wewox.pagecurl.page

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotateRad
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import eu.wewox.pagecurl.ExperimentalPageCurlApi
import eu.wewox.pagecurl.config.PageCurlConfig
import eu.wewox.pagecurl.utils.lineLineIntersection
import eu.wewox.pagecurl.utils.rotate
import kotlin.math.atan2

/** Reusable four-point flap and its expanded shadow. Duplicate a collapsed corner exactly
 * as the original Polygon.offset did; normals on zero-length edges must be zero. */
internal class FlapGeometry {
    val front = Path()
    val back = Path()
    val shadow = Path()
    private val points = FloatArray(8)
    private val normals = FloatArray(8)

    private fun point(index: Int): Offset = Offset(points[index * 2], points[index * 2 + 1])
    private fun normal(index: Int): Offset = Offset(normals[index * 2], normals[index * 2 + 1])
    private fun Offset.unit(): Offset = getDistance().let { if (it == 0f) this else this / it }

    private fun corner(index: Int, offset: Offset) {
        points[index * 2] = offset.x
        points[index * 2 + 1] = offset.y
        if (index == 0) back.moveTo(offset.x, offset.y) else back.lineTo(offset.x, offset.y)
    }

    fun update(top: Offset, bottom: Offset, width: Float, height: Float, radius: Float): Boolean {
        front.rewind()
        front.moveTo(0f, 0f)
        front.lineTo(top.x, top.y)
        front.lineTo(bottom.x, bottom.y)
        front.lineTo(0f, height)
        front.close()
        back.rewind()
        if (top.x >= width && bottom.x >= width) return false
        val right = if (top.x >= width || bottom.x >= width)
            lineLineIntersection(top, bottom, Offset(width, 0f), Offset(width, height)) ?: return false
        else Offset.Zero
        corner(0, if (top.x < width) top else right)
        corner(1, if (top.x < width) Offset(width, 0f) else right)
        corner(2, if (bottom.x < width) Offset(width, height) else right)
        corner(3, if (bottom.x < width) bottom else right)
        back.close()
        if (radius <= 0f) return true
        shadow.rewind()
        for (i in 0..3) {
            val side = point((i + 1) % 4) - point(i)
            val n = Offset(side.y, -side.x).unit()
            normals[i * 2] = n.x
            normals[i * 2 + 1] = n.y
        }
        for (i in 0..3) {
            val p = point(i) + (normal((i + 3) % 4) + normal(i)).unit() * radius
            if (i == 0) shadow.moveTo(p.x, p.y) else shadow.lineTo(p.x, p.y)
        }
        shadow.close()
        return true
    }
}

@ExperimentalPageCurlApi
internal fun Modifier.drawCurl(config: PageCurlConfig, edge: () -> Edge): Modifier = drawWithCache {
    val bounds = size.toRect()
    val paths = FlapGeometry()
    val radius = if (config.shadowAlpha > 0f) config.shadowRadius.toPx() else 0f
    val shadowColor = config.shadowColor.copy(alpha = config.shadowAlpha).toArgb()
    val shadowOffset = Offset(-config.shadowOffset.x.toPx(), config.shadowOffset.y.toPx())
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.TRANSPARENT }
    val overlay = config.backPageColor.copy(alpha = 1f - config.backPageContentAlpha)
    // Pre-P hardware canvases cannot draw non-text shadow layers. Lazily allocate only
    // when a page actually peels and retain the scratch bitmap for this size.
    val legacy by lazy(LazyThreadSafetyMode.NONE) {
        val pad = 2 * radius
        val bitmap = Bitmap.createBitmap((size.width + pad * 2).toInt().coerceAtLeast(1),
            (size.height + pad * 2).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        bitmap to Canvas(bitmap).apply { translate(pad, pad) }
    }
    onDrawWithContent {
        val fold = edge()
        if (fold.top == bounds.topLeft && fold.bottom == bounds.bottomLeft) return@onDrawWithContent
        if (fold.top == bounds.topRight && fold.bottom == bounds.bottomRight) {
            drawContent()
            return@onDrawWithContent
        }
        val a = lineLineIntersection(bounds.topLeft, bounds.topRight, fold.top, fold.bottom)
        val b = lineLineIntersection(bounds.bottomLeft, bounds.bottomRight, fold.top, fold.bottom)
        if (a == null || b == null || !a.x.isFinite() || !b.x.isFinite()) {
            drawContent()
            return@onDrawWithContent
        }
        val top = Offset(a.x.coerceAtLeast(0f), a.y)
        val bottom = Offset(b.x.coerceAtLeast(0f), b.y)
        val flap = paths.update(top, bottom, size.width, size.height, radius)
        clipPath(paths.front) { this@onDrawWithContent.drawContent() }
        if (!flap) return@onDrawWithContent
        val angle = Math.PI.toFloat() - atan2(top.y - bottom.y, top.x - bottom.x) * 2
        withTransform({
            scale(-1f, 1f, pivot = bottom)
            rotateRad(angle, pivot = bottom)
        }) {
            if (radius > 0f) {
                val offset = shadowOffset.rotate(2 * Math.PI.toFloat() - angle)
                paint.setShadowLayer(radius, offset.x, offset.y, shadowColor)
                drawIntoCanvas { canvas ->
                    if (Build.VERSION.SDK_INT >= 28) {
                        canvas.nativeCanvas.drawPath(paths.shadow.asAndroidPath(), paint)
                    } else {
                        val (bitmap, buffer) = legacy
                        bitmap.eraseColor(android.graphics.Color.TRANSPARENT)
                        buffer.drawPath(paths.shadow.asAndroidPath(), paint)
                        canvas.nativeCanvas.drawBitmap(bitmap, -2 * radius, -2 * radius, null)
                    }
                }
            }
            clipPath(paths.back) {
                this@onDrawWithContent.drawContent()
                drawRect(overlay)
            }
        }
    }
    // One child display list, replayed inside the two clips. Unlike a frozen screenshot,
    // this also handles asynchronous images, selections, type changes and resizes.
}.graphicsLayer { }
