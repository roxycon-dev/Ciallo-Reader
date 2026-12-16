package com.example.ui.wenku

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.BitmapShader
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * **一本 3D 书的完整绘制层（纯 `android.graphics`，不依赖 Compose 组合）。**
 *
 * 之所以把它从 [ArchiveShelf] 里抽出来：打开 / 归位动画如果由"书架画布转正"
 * + "覆盖层把贴图放大"两个渲染器接力，就一定有交接断点（旋转结束时缩放的
 * 速度从 0 重新起步，用户看到的就是"两段动画"）。抽成独立渲染器之后，
 * 书架和根覆盖层可以用**同一个** [ShelfVolumeArtist] + **同一个** [ShelfOpenTimeline]
 * 画同一本书，交接那一帧的参数完全一致，画面自然连成一段。
 *
 * 坐标：全部是 px。`ox/oy` 是书"左上后角"的画布坐标，pivotX/Y
 * 是封面面中心（缩放锚点）。
 */

/** The rail can reuse a mutable slot; flight and fold captures stay immutable. */
internal interface ShelfDrawPose {
    val ox: Float
    val oy: Float
    val depthX: Float
    val depthY: Float
    val skew: Float
    val thicknessScale: Float
    val detail: Float
    val alpha: Float
    val scale: Float
    val scaleY: Float
    val radius: Float
    val lift: Float
    val shadowStrength: Float
    val rightOcclusion: Float
    val dim: Float
}

/** 一本书在某一帧的姿态。所有字段都是时间的连续函数，没有任何"切换点"。 */
internal data class ShelfVolumePose(
    override val ox: Float,
    override val oy: Float,
    /** 封面面的水平投影系数：`.66` = 斜看，`1` = 正对读者。 */
    override val depthX: Float,
    /** 封面面的垂直投影系数：`-.16` = 俯视书口可见，`0` = 正对读者。 */
    override val depthY: Float,
    /** 书页顶面斜切。 */
    override val skew: Float,
    /** 书脊厚度系数：`1` = 满厚度，`0` = 收成一页纸。 */
    override val thicknessScale: Float,
    /** 封面工艺（覆膜/布纹/装订槽/倒角）强度；收到 0 就只剩原始贴图。 */
    override val detail: Float,
    override val alpha: Float,
    override val scale: Float,
    override val scaleY: Float = scale,
    /** Device-pixel radius after scaling; zero uses only the standing board bevel. */
    override val radius: Float = 0f,
    override val lift: Float = 0f,
    override val shadowStrength: Float = 0f,
    override val rightOcclusion: Float = 0f,
    override val dim: Float = 0f,
) : ShelfDrawPose

/** 书架静止姿态：斜放、满厚度、满工艺。时间轴 `p = 0` 必须与它逐参数一致。 */
internal val RESTING_VOLUME_POSE = ShelfVolumePose(
    ox = 0f,
    oy = 0f,
    depthX = .66f,
    depthY = -.16f,
    skew = .10f,
    thicknessScale = 1f,
    detail = 1f,
    alpha = 1f,
    scale = 1f
)

/** 绘制一本书需要的全部素材（px 已定，跨画布可直接复用）。 */
internal class ShelfVolumeArt(
    val id: Int,
    /** `depthX = 1` 时封面面满版的宽度。 */
    val coverWidth: Float,
    /** 本书高度（含 ±3.5% 的高度差）。 */
    val body: Float,
    /** 满厚度。 */
    val thickness: Float,
    val topInset: Float,
    val tint: Int,
    val material: Int,
    val cover: ImageBitmap?,
    val number: String,
    val fileCode: String,
    val runs: List<SpineRun>,
    val truncated: Boolean,
    val palette: ShelfPalette,
    val unit: Float,
    val drawSpineText: Boolean = true,
    val showSpineNumber: Boolean = false,
) {
    fun withCover(bitmap: ImageBitmap) = ShelfVolumeArt(
        id, coverWidth, body, thickness, topInset, tint, material, bitmap, number, fileCode,
        runs, truncated, palette, unit, drawSpineText, showSpineNumber
    )
}

/** 书脊竖排的一段文字（拉丁连排、CJK 单字）。 */
internal class SpineRun(val text: String, val latin: Boolean)

/**
 * 打开 / 归位的时间轴：**一个进度，一条路径。**
 *
 * `p` 从 0 到 1 单调推进，所有自由度都是 `p` 的连续函数：
 * - 位置与缩放共用一条钟形曲线（两端速度为 0），所以中途没有速度断点；
 * - 转正（`depthX .66→1`、`depthY -.16→0`、`skew .10→0`、书脊收薄）在 `p≈.02~.64` 完成，
 *   与缩放**重叠**推进，不是"先转正再放大"；
 * - `p = 0` 时返回值与书架静止帧**逐参数相同**，封面工艺也是满强度。
 *
 * 因此"书架最后一帧"和"覆盖层第一帧"不是"插值调得像"，而是同一个函数在同一个 p 上的求值。
 */
internal object ShelfOpenTimeline {
    /** 打开全程：抬起 → 转正 → 铺满。 */
    const val OPEN_MS = 880

    /** 归位全程：比打开略快一点（回程不需要"被拿起来"的仪式感）。 */
    const val CLOSE_MS = 720

    /** 归位时封面盖住阅读器所需的时间：盖满之后再切路由，用户看不到页面切换。 */
    const val CLOSE_COVER_IN_MS = 120

    /** 几何（位置 + 缩放）走完的进度：之后只剩"封面铺满 → 淡出"。 */
    const val GEOMETRY_END = .78f

    private fun smooth(x: Float): Float {
        val t = x.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    fun poseAt(
        p: Float,
        art: ShelfVolumeArt,
        restOx: Float,
        restOy: Float,
        targetCenterX: Float,
        targetCenterY: Float,
        targetScale: Float,
        /** 非 null 时直接用它当透明度（归位：封面从阅读器这一侧淡入）。 */
        alphaOverride: Float? = null,
        restLift: Float = 0f,
    ): ShelfVolumePose {
        val progress = p.coerceIn(0f, 1f)
        // 位置/缩放：一条钟形曲线，两端导数为 0，中途不会"重新起步"。
        // 几何在 GEOMETRY_END 处走到终点（封面正好铺满整屏），之后的进度只做淡出。
        val moveT = smooth(progress / GEOMETRY_END)
        // 转正：与缩放重叠，在 64% 处收干净。
        val flatT = smooth((progress - .02f) / .62f)
        val depthX = .66f + (1f - .66f) * flatT
        val depthY = -.16f * (1f - flatT)
        val skew = .10f * (1f - flatT)
        val thicknessScale = 1f - flatT
        // 工艺收得比几何更晚一点，但铺满前必须收干净：
        // 最后一帧只剩原始贴图，和阅读器的第一眼不会打架。
        val detail = 1f - smooth((progress - .30f) / .44f)
        val alpha = alphaOverride
            ?: (1f - smooth((progress - .80f) / .20f))

        val thickness = art.thickness * thicknessScale
        val dx = art.coverWidth * depthX
        val dy = art.coverWidth * depthY
        val restPivotX = restOx + thickness + dx * .5f
        val restPivotY = restOy + art.topInset + dy * .5f + art.body * .5f
        val pivotX = restPivotX + (targetCenterX - restPivotX) * moveT
        val pivotY = restPivotY + (targetCenterY - restPivotY) * moveT
        val scale = 1f + (targetScale - 1f) * moveT
        // ox/oy 由"封面面中心必须落在 pivot 上"反解出来：p = 0 时恰好等于书架上的静止位置。
        val ox = if (progress == 0f) restOx else pivotX - (thickness + dx * .5f)
        val oy = if (progress == 0f) restOy else pivotY - (art.topInset + dy * .5f + art.body * .5f)
        return ShelfVolumePose(
            ox = ox,
            oy = oy,
            depthX = depthX,
            depthY = depthY,
            skew = skew,
            thicknessScale = thicknessScale,
            detail = detail,
            alpha = alpha.coerceIn(0f, 1f),
            scale = scale,
            lift = restLift,
            shadowStrength = restLift * (1f - flatT),
            rightOcclusion = 0f,
            dim = 0f,
        )
    }

    /** Portrait fills the transition; landscape uses a centered, uncropped book-like target. */
    fun fillScale(art: ShelfVolumeArt, viewportWidth: Float, viewportHeight: Float, bookLike: Boolean = false): Float {
        if (art.coverWidth <= 0f || art.body <= 0f) return 1f
        val widthScale = viewportWidth / art.coverWidth
        val heightScale = viewportHeight / art.body
        return if (bookLike) min(widthScale, heightScale) * .90f
        else max(widthScale, heightScale)
    }
}

/**
 * 把 [ShelfVolumeArt] + [ShelfVolumePose] 画到任意 Canvas 上。
 * 书架每帧用它画静止的书，覆盖层用同一个实例画飞行中的那一本。
 */
internal class ShelfVolumeArtist {
    // Paints belong to this Canvas client, never to a book. In particular, no map,
    // bitmap, title string or numbered stamp survives a cover replacement or a lock.
    private val day = ShelfVolumePaint(Studio.Day)
    private val night = ShelfVolumePaint(Studio.Night)
    private val cloth = texturePaint(Stock.cloth)
    private val matte = texturePaint(Stock.matte)
    private val matrix = Matrix()
    private val values = FloatArray(9).apply { this[8] = 1f }
    private val radii = FloatArray(8)
    private val destination = RectF()
    private val shadowPath = Path()
    private val topPath = Path()
    private val pagePath = Path()
    private val spinePath = Path()
    private val coverPath = Path()

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL_AND_STROKE
        strokeJoin = Paint.Join.ROUND
    }
    private val hairline = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val codePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.CENTER
    }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }

    fun draw(canvas: Canvas, art: ShelfVolumeArt, pose: ShelfDrawPose) {
        if (pose.alpha <= .004f || art.coverWidth < 4f || art.body < 4f ||
            pose.scale <= 0f || pose.scaleY <= 0f || art.unit <= 0f) return
        val save = canvas.save()
        try {
            if (abs(pose.scale - 1f) > 1e-4f || abs(pose.scaleY - 1f) > 1e-4f) {
                val x = pose.ox + art.thickness * pose.thicknessScale + art.coverWidth * pose.depthX * .5f
                val y = pose.oy + art.topInset + art.coverWidth * pose.depthY * .5f + art.body * .5f
                canvas.scale(pose.scale, pose.scaleY, x, y)
            }
            canvas.translate(pose.ox, pose.oy + art.topInset)
            drawVolume(canvas, art, pose)
        } finally {
            canvas.restoreToCount(save)
        }
    }

    /** Map the unit square into the two projected axes of a board or a paper stack. */
    private fun axes(xx: Float, xy: Float, yx: Float, yy: Float, x: Float = 0f, y: Float = 0f) {
        values[0] = xx; values[1] = yx; values[2] = x
        values[3] = xy; values[4] = yy; values[5] = y
        matrix.setValues(values)
    }

    private fun layer(
        canvas: Canvas, paint: Paint, alpha: Float, width: Float, height: Float, x: Float = 0f
    ) {
        paint.alpha = opacity(alpha)
        val save = canvas.save()
        canvas.translate(x, 0f)
        canvas.scale(width, height)
        canvas.drawRect(0f, 0f, 1f, 1f, paint)
        canvas.restoreToCount(save)
    }

    private fun drawVolume(canvas: Canvas, art: ShelfVolumeArt, pose: ShelfDrawPose) {
        val paint = if (art.palette.isDark) night else day
        val unit = art.unit
        val ink = pose.alpha.coerceIn(0f, 1f)
        val detail = pose.detail.coerceIn(0f, 1f)
        val t = (art.thickness * pose.thicknessScale).coerceAtLeast(0f)
        val dx = art.coverWidth * pose.depthX
        val dy = art.coverWidth * pose.depthY
        val skew = pose.skew
        if (t > .01f) {
            val spine = harmonizeSpineColor(art.tint, art.palette.isDark)
            val cast = pose.lift * detail * ink * pose.shadowStrength
            if (cast > .01f && t > .4f * unit) {
                shadowPath.rewind()
                shadowPath.moveTo(0f, 0f)
                shadowPath.lineTo(t, t * skew)
                shadowPath.lineTo(t + dx, t * skew + dy)
                shadowPath.lineTo(t + dx, t * skew + dy + art.body)
                shadowPath.lineTo(t, t * skew + art.body)
                shadowPath.lineTo(0f, art.body)
                shadowPath.close()
                shadow.color = coverShadowColor(art.palette.shadow, spine)
                castShadow(canvas, 3f * unit, 4f * unit, unit, .10f * cast)
                castShadow(canvas, 6f * unit, 8f * unit, 3.2f * unit, .06f * cast)
                castShadow(canvas, 10f * unit, 13f * unit, 6.2f * unit, .03f * cast)
            }
            val crown = min(t * .13f, 2f * unit) * pose.thicknessScale
            drawTop(canvas, art, pose, paint, spine, t, crown, dx, dy, ink, detail)
            drawSpine(canvas, art, pose, paint, spine, t, crown, ink, detail)
        }
        axes(pose.depthX, pose.depthY, 0f, 1f, t, t * skew)
        canvas.concat(matrix)
        drawCover(canvas, art, pose, paint, ink, detail)
    }

    private fun castShadow(canvas: Canvas, x: Float, y: Float, spread: Float, alpha: Float) {
        val save = canvas.save()
        canvas.translate(x, y)
        shadow.strokeWidth = 2f * spread
        shadow.alpha = opacity(alpha)
        canvas.drawPath(shadowPath, shadow)
        canvas.restoreToCount(save)
    }

    private fun drawTop(
        canvas: Canvas, art: ShelfVolumeArt, pose: ShelfDrawPose, paint: ShelfVolumePaint,
        spine: Int, t: Float, crown: Float, dx: Float, dy: Float, ink: Float, detail: Float
    ) {
        val skew = pose.skew
        val unit = art.unit
        val palette = art.palette
        val thicknessScale = pose.thicknessScale
        topPath.rewind()
        topPath.moveTo(0f, 0f)
        topPath.quadTo(t * .48f, t * skew * .45f - crown, t, t * skew)
        topPath.lineTo(t + dx, t * skew + dy)
        topPath.lineTo(dx, dy)
        topPath.close()
        fill.color = tintAlpha(spine, ink)
        canvas.drawPath(topPath, fill)
        axes(t, t * skew, dx, dy)
        paint.board.shader?.setLocalMatrix(matrix)
        paint.board.alpha = opacity(ink)
        canvas.drawPath(topPath, paint.board)

        val boardThick = (t * .16f).coerceIn(.65f * unit, 2.2f * unit) * thicknessScale
        val inset = max(boardThick, min(t * .25f, 2.4f * unit))
        val fore = 1f - min(art.coverWidth * .032f, 3f * unit) * thicknessScale / art.coverWidth
        val span = t - 2f * inset
        if (span > .01f) {
            val bx = dx * fore
            val by = dy * fore
            pagePath.rewind()
            pagePath.moveTo(inset, inset * skew)
            pagePath.lineTo(t - inset, (t - inset) * skew)
            pagePath.lineTo(t - inset + bx, (t - inset) * skew + by)
            pagePath.lineTo(inset + bx, inset * skew + by)
            pagePath.close()
            // The paper gradient runs along the depth vector. The recess runs across
            // thickness. A screen-space horizontal gradient would mix those two axes.
            val save = canvas.save()
            canvas.clipPath(pagePath)
            axes(span, span * skew, bx, by, inset, inset * skew)
            val paper = canvas.save()
            canvas.concat(matrix)
            paint.paper.alpha = opacity(ink)
            canvas.drawRect(0f, 0f, 1f, 1f, paint.paper)
            paint.recess.alpha = opacity(ink * detail)
            canvas.drawRect(0f, 0f, 1f, 1f, paint.recess)
            canvas.restoreToCount(paper)

            val lines = (span * .85f / unit).roundToInt().coerceIn(7, 20)
            val lineInk = smooth((span - 2f * unit) / (5f * unit)) * ink * detail
            if (lineInk > 0f) {
                hairline.strokeWidth = max(.4f * unit, .46f)
                for (i in 1..lines) {
                    val x = inset + span * i / (lines + 1)
                    val strength = if (i % 4 == 0) .22f else .09f
                    val variation = .90f + ((i * 7) % 11) * .02f
                    hairline.color = tintAlpha(palette.pageLine, strength * variation * lineInk)
                    canvas.drawLine(x, x * skew, x + bx, x * skew + by, hairline)
                }
            }

            // An inset woven headband, never two stripes across the outside spine.
            val bandInk = .70f * smooth((thicknessScale - .25f) / .5f) * ink * detail
            if (bandInk > 0f) {
                val thread = shade(spine, if (palette.isDark) .30f else -.18f)
                val stitches = (span / unit).roundToInt().coerceIn(2, 32)
                val length = (span * .15f).coerceIn(unit, 2.2f * unit) / art.coverWidth
                val seam = canvas.save()
                axes(span, span * skew, dx * length, dy * length, inset, inset * skew)
                canvas.concat(matrix)
                for (i in 0 until stitches) {
                    fill.color = tintAlpha(if (i % 2 == 0) thread else palette.highlight, bandInk)
                    canvas.drawRect(i.toFloat() / stitches, 0f, (i + 1f) / stitches, 1f, fill)
                }
                canvas.restoreToCount(seam)
            }
            canvas.restoreToCount(save)
        }
        hairline.strokeWidth = .7f * unit
        hairline.color = tintAlpha(palette.highlight, .38f * ink * detail)
        canvas.drawLine(t, t * skew, t + dx, t * skew + dy, hairline)
    }

    private fun drawSpine(
        canvas: Canvas, art: ShelfVolumeArt, pose: ShelfDrawPose, paint: ShelfVolumePaint,
        spine: Int, t: Float, crown: Float, ink: Float, detail: Float
    ) {
        val body = art.body
        val unit = art.unit
        val save = canvas.save()
        axes(1f, pose.skew, 0f, 1f)
        canvas.concat(matrix)
        spinePath.rewind()
        spinePath.moveTo(0f, 0f)
        spinePath.quadTo(t * .48f, -crown, t, 0f)
        spinePath.lineTo(t, body)
        spinePath.quadTo(t * .48f, body + crown * .65f, 0f, body)
        spinePath.close()
        // Only the sampled and harmonized stock tint belongs on the spine. Never
        // squeeze a slice of the cover (and the author's text) onto this surface.
        fill.color = tintAlpha(spine, ink)
        canvas.drawPath(spinePath, fill)
        canvas.clipPath(spinePath)
        val finish = ink * detail
        val fullHeight = body + 2f * crown
        val film = canvas.save()
        canvas.translate(0f, -crown)
        layer(canvas, paint.spineWash, finish, t, fullHeight)
        stockTexture(canvas, art.material, unit, t, fullHeight, finish, true)
        val cylindrical = when (art.material) {
            MATERIAL_CLOTH -> paint.clothLight
            MATERIAL_GLOSS -> paint.glossLight
            else -> paint.matteLight
        }
        layer(canvas, cylindrical, finish, t, fullHeight)
        layer(canvas, paint.cap, finish, t, 10f * unit)
        canvas.restoreToCount(film)

        if (art.material == MATERIAL_CLOTH) {
            val rib = .14f * finish * smooth((t / unit - 8f) / 2f) * smooth((detail - .10f) / .2f)
            if (rib > 0f) {
                for (i in 0..1) {
                    val y = if (i == 0) 15f * unit else body - 16f * unit
                    fill.color = tintAlpha(art.palette.highlight, rib)
                    canvas.drawRect(0f, y - unit, t, y, fill)
                    fill.color = tintAlpha(art.palette.shadow, rib)
                    canvas.drawRect(0f, y, t, y + 1.2f * unit, fill)
                }
            }
        }
        val labelAlpha = smooth((pose.thicknessScale - .32f) / .68f) * ink * min(detail + .15f, 1f)
        if (art.drawSpineText && labelAlpha > 0f) drawLettering(canvas, art, spine, t, labelAlpha)
        canvas.restoreToCount(save)
    }

    /** Also used by the editor's reveal. Caller supplies a clipped, sheared spine canvas. */
    internal fun drawLettering(canvas: Canvas, art: ShelfVolumeArt, spine: Int, t: Float, alpha: Float) {
        val unit = art.unit
        val ink = inkOn(spine)
        val cx = t * .5f
        val y0 = unit * 7.5f
        val y1 = art.body - unit * 8.5f
        hairline.strokeWidth = .48f * unit
        hairline.color = tintAlpha(ink, .22f * alpha)
        canvas.drawLine(.18f * t, y0, .82f * t, y0, hairline)
        canvas.drawLine(.18f * t, y1, .82f * t, y1, hairline)
        var top = y0 + unit * 3f
        if (art.showSpineNumber && art.number.isNotEmpty()) {
            codePaint.textSize = min(art.palette.codeSize, t * .66f)
            codePaint.letterSpacing = art.palette.codeSpacing
            codePaint.color = tintAlpha(ink, .8f * alpha)
            val width = codePaint.measureText(art.number)
            val save = canvas.save()
            if (width > t * .88f) canvas.scale(t * .88f / width, 1f, cx, top)
            canvas.drawText(art.number, cx, top - codePaint.ascent(), codePaint)
            canvas.restoreToCount(save)
            top += art.palette.codeLine + unit
        }
        val runs = art.runs
        val available = y1 - 3f * unit - top
        if (runs.isEmpty() || available <= 0f) return
        titlePaint.textSize = (t * .51f).coerceIn(6.2f * unit, 9.5f * unit)
        val line = titlePaint.textSize * 1.15f
        val baseline = -(titlePaint.ascent() + titlePaint.descent()) * .5f
        var extent = if (art.truncated) line else 0f
        for (i in runs.indices) extent += runHeight(runs[i], unit, line)
        // Never add/drop an entire run as thickness changes. Fit the same inscription
        // throughout the motion, including exceptionally long Latin names.
        // During a flight, a thin spine can shrink below the 6.2dp type floor
        // before the imprint fades out. Scale its whole run, don't clip strokes.
        val scale = minOf(1f, available / extent, .86f * t / titlePaint.textSize)
        val lettering = canvas.save()
        canvas.translate(cx, top + (available - scale * extent) * .5f)
        canvas.scale(scale, scale)
        val lightInk = luminance(ink) > .5f
        val impression = if (lightInk) art.palette.shadow else art.palette.highlight
        val shift = (if (lightInk) -.45f else .45f) * unit
        val under = tintAlpha(impression, .24f * alpha)
        val over = tintAlpha(ink, .88f * alpha)
        var y = 0f
        for (i in runs.indices) {
            val run = runs[i]
            val height = runHeight(run, unit, line)
            val center = y + height * .5f
            val glyph = canvas.save()
            canvas.translate(0f, center)
            if (run.latin) canvas.rotate(90f)
            titlePaint.color = under
            if (run.latin) canvas.drawText(run.text, shift, baseline, titlePaint)
            else canvas.drawText(run.text, 0f, baseline + shift, titlePaint)
            titlePaint.color = over
            canvas.drawText(run.text, 0f, baseline, titlePaint)
            canvas.restoreToCount(glyph)
            y += height
        }
        if (art.truncated) {
            titlePaint.color = over
            canvas.drawText("·", 0f, y + line * .5f + baseline, titlePaint)
        }
        canvas.restoreToCount(lettering)
    }

    private fun runHeight(run: SpineRun, unit: Float, line: Float) =
        if (run.latin) max(line, titlePaint.measureText(run.text) + unit) else line

    private fun stockTexture(
        canvas: Canvas, material: Int, unit: Float, width: Float, height: Float, finish: Float, spine: Boolean
    ) {
        val paint = when (material) {
            MATERIAL_CLOTH -> cloth
            MATERIAL_MATTE -> matte
            else -> return
        }
        val strength = if (material == MATERIAL_CLOTH) {
            if (spine) .26f else .16f
        } else {
            if (spine) .16f else .11f
        }
        matrix.setScale(unit * .55f, unit * .55f)
        paint.shader?.setLocalMatrix(matrix)
        paint.alpha = opacity(strength * finish)
        canvas.drawRect(0f, 0f, width, height, paint)
    }

    private fun drawCover(
        canvas: Canvas, art: ShelfVolumeArt, pose: ShelfDrawPose,
        paint: ShelfVolumePaint, ink: Float, detail: Float
    ) {
        val cover = art.coverWidth
        val body = art.body
        val unit = art.unit
        destination.set(0f, 0f, cover, body)
        if (pose.radius > .01f) {
            coverPath.rewind()
            coverPath.addRoundRect(destination, pose.radius / pose.scale, pose.radius / pose.scaleY, Path.Direction.CW)
            canvas.clipPath(coverPath)
        } else if (detail > .004f) {
            val bevel = 1.9f * unit * detail
            radii[2] = bevel; radii[3] = bevel; radii[4] = bevel; radii[5] = bevel
            coverPath.rewind()
            coverPath.addRoundRect(destination, radii, Path.Direction.CW)
            canvas.clipPath(coverPath)
        }
        val bitmap = art.cover
        if (bitmap == null) {
            // Paper while the raster loads. The actual art must not gain a colored
            // backing or a second alpha pass, especially during a transparent handoff.
            fill.color = tintAlpha(art.palette.paper, ink)
            canvas.drawRect(destination, fill)
        } else {
            bitmapPaint.alpha = opacity(ink)
            canvas.drawBitmap(bitmap.asAndroidBitmap(), null, destination, bitmapPaint)
        }
        if (detail <= .004f) return
        val finish = ink * detail
        if (art.material == MATERIAL_GLOSS) {
            val angle = ((1f - pose.depthX) / .34f).coerceIn(0f, 1f)
            val center = .68f - .38f * angle
            matrix.setTranslate(center - .5f, 0f)
            paint.gloss.shader?.setLocalMatrix(matrix)
            layer(canvas, paint.gloss, finish, cover, body)
        } else {
            stockTexture(canvas, art.material, unit, cover, body, finish, false)
        }
        layer(canvas, paint.diffuse, finish, cover, body)
        if (pose.rightOcclusion > .01f) {
            layer(canvas, paint.occlusion, pose.rightOcclusion * finish, .72f * cover, body, .28f * cover)
        }
        layer(canvas, paint.groove, finish, min(cover * .11f, 10f * unit), body)
        val edge = 2.6f * unit
        layer(canvas, paint.bevel, finish, edge, body, cover - edge)
        fill.color = tintAlpha(art.palette.highlight, .22f * finish)
        canvas.drawRect(0f, 0f, cover, .7f * unit, fill)
        if (pose.dim > .005f) {
            fill.color = tintAlpha(art.palette.shadow, pose.dim * ink)
            canvas.drawRect(destination, fill)
        }
    }
}

/** 封面材质：布面 / 哑光纸 / 亮面覆膜。由书 id 稳定决定，不随主题变化。 */
internal const val MATERIAL_CLOTH = 0
internal const val MATERIAL_MATTE = 1
internal const val MATERIAL_GLOSS = 2

internal const val CLOTH_TILE_SEED = 11L

private fun opacity(a: Float): Int = (255f * a.coerceIn(0f, 1f)).roundToInt()

private fun tintAlpha(rgb: Int, alpha: Float): Int =
    (rgb and 0x00ffffff) or (opacity(alpha) shl 24)

private fun smooth(value: Float): Float {
    val t = value.coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

private fun mixRgb(a: Int, b: Int, f: Float): Int {
    val ar = a ushr 16 and 255
    val ag = a ushr 8 and 255
    val ab = a and 255
    return android.graphics.Color.rgb(
        (ar + ((b ushr 16 and 255) - ar) * f).roundToInt(),
        (ag + ((b ushr 8 and 255) - ag) * f).roundToInt(),
        (ab + ((b and 255) - ab) * f).roundToInt()
    )
}

/** Desaturate against luminance, not black, so midtones keep the sampled cover hue. */
internal fun harmonizeSpineColor(rawTint: Int, isDark: Boolean): Int {
    val light = luminance(rawTint)
    val gray = (255f * light).roundToInt()
    val stock = mixRgb(gray * 0x010101, rawTint, .74f)
    return when {
        light > .87f -> mixRgb(stock, if (isDark) 0xffa79f91.toInt() else 0xffd9d0bc.toInt(), .42f)
        light < .13f -> mixRgb(stock, if (isDark) 0xff464441.toInt() else 0xff52504d.toInt(), .34f)
        else -> stock
    }
}

internal fun coverShadowColor(shadow: Int, spineTint: Int): Int = mixRgb(shadow, spineTint, .11f)

private enum class Studio(
    val paper: Int, val paperDeep: Int, val paperLight: Int, val highlight: Int, val shadow: Int
) {
    Day(0xfff4efe1.toInt(), 0xffd8ceb8.toInt(), 0xfffcf8ee.toInt(), 0xfffffef8.toInt(), 0xff241c13.toInt()),
    Night(0xff3b3a34.toInt(), 0xff2a2925.toInt(), 0xff504c43.toInt(), 0xfff7f6f0.toInt(), 0xff080705.toInt())
}

/** One lighting rig for all book sizes and all tints, in normalized coordinates. */
private class ShelfVolumePaint(studio: Studio) {
    private val warm = studio.highlight
    private val dark = studio.shadow
    private fun light(a: Float) = tintAlpha(warm, a)
    private fun shadow(a: Float) = tintAlpha(dark, a)
    private fun gradient(
        colors: IntArray, stops: FloatArray? = null, x: Float = 1f, y: Float = 0f,
        x0: Float = 0f, y0: Float = 0f
    ) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(x0, y0, x, y, colors, stops, Shader.TileMode.CLAMP)
    }

    val board = gradient(intArrayOf(shadow(.08f), light(.11f), light(.03f)), x = 0f, y = 1f)
    val paper = gradient(
        intArrayOf(studio.paperDeep, studio.paper, studio.paperLight, shade(studio.paperLight, .08f)),
        floatArrayOf(0f, .22f, .84f, 1f), x = 0f, y = 1f
    )
    val recess = gradient(
        intArrayOf(shadow(.28f), shadow(.04f), shadow(0f), shadow(.22f)),
        floatArrayOf(0f, .18f, .68f, 1f)
    )
    val spineWash = gradient(
        intArrayOf(light(.04f), light(0f), shadow(0f), shadow(.07f)),
        floatArrayOf(0f, .49f, .51f, 1f), x = 0f, y = 1f
    )
    private fun cylinder(peak: Float) = gradient(
        intArrayOf(shadow(.28f), light(.08f), light(peak), tintAlpha(0, .02f),
            shadow(.16f), shadow(.34f), shadow(.44f)),
        floatArrayOf(0f, .09f, .29f, .58f, .84f, .95f, 1f)
    )
    val clothLight = cylinder(.09f)
    val matteLight = cylinder(.13f)
    val glossLight = cylinder(.20f)
    val cap = gradient(intArrayOf(light(.22f), light(0f)), x = 0f, y = 1f)
    val gloss = gradient(
        intArrayOf(light(0f), light(.04f), light(.12f), light(.04f), light(0f)),
        floatArrayOf(0f, .24f, .5f, .76f, 1f), x0 = .06f, y0 = .38f, x = .94f, y = .62f
    )
    val diffuse = gradient(
        intArrayOf(light(.055f), light(0f), shadow(0f), shadow(.08f)),
        floatArrayOf(0f, .47f, .53f, 1f), y = 1f
    )
    val occlusion = gradient(intArrayOf(shadow(0f), shadow(.08f), shadow(.22f), shadow(.30f)))
    val groove = gradient(
        intArrayOf(shadow(.34f), shadow(.15f), light(.20f), shadow(.06f), shadow(0f)),
        floatArrayOf(0f, .20f, .42f, .62f, 1f)
    )
    val bevel = gradient(intArrayOf(light(0f), light(.14f), shadow(.24f)))
}

private fun texturePaint(tile: Bitmap) = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
    shader = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
}

/** Only these two small immutable patterns are shared between artists. */
private object Stock {
    val cloth = tile(true)
    val matte = tile(false)

    private fun tile(woven: Boolean): Bitmap {
        val size = 48
        val random = java.util.Random(if (woven) CLOTH_TILE_SEED else 47L)
        val pixels = IntArray(size * size)
        for (y in 0 until size) {
            for (x in 0 until size) {
                val n = y * size + x
                if (woven) {
                    val weave = if ((x + y) % 2 == 0) 10 else -8
                    val value = 118 + random.nextInt(46) - 23 + weave
                    pixels[n] = android.graphics.Color.argb(16 + random.nextInt(22), value, value, value)
                } else {
                    val fiber = if (random.nextBoolean()) 0xfff6f0 else 0x423725
                    val strength = 8 + random.nextInt(48)
                    pixels[n] = (strength shl 24) or fiber
                    if (x > 0 && strength > 49) pixels[n - 1] = ((strength / 2) shl 24) or fiber
                }
            }
        }
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
    }
}

/** 3D 书架用到的全部颜色与 px 尺寸：一次算好，绘制期不再查主题。 */
internal class ShelfPalette(colors: WenkuColors, density: Float) {
    val isDark: Boolean = colors.isDark
    val densityUnit: Float = density
    val floorInk: Int = (if (colors.isDark) colors.milk else Color(0xFF8A806B)).toArgb()
    val border: Int = colors.outline.toArgb()
    val ink: Int = colors.ink.toArgb()
    val secondary: Int = colors.inkSecondary.toArgb()

    /** 纸页（切口）纸色：暖白，暗色主题压成暖灰，绝不纯白。 */
    private val studio = if (isDark) Studio.Night else Studio.Day
    val paper: Int = studio.paper
    val paperDeep: Int = studio.paperDeep
    val paperLight: Int = studio.paperLight
    val shadow: Int = studio.shadow
    val pageLine: Int = (if (colors.isDark) Color(0xFF1C1B18) else Color(0xFFB3A88F)).toArgb()
    val highlight: Int = studio.highlight

    val codeSize: Float = 7.6f * density
    val codeLine: Float = 7.6f * 1.3f * density
    val codeSpacing: Float = .9f / 7.6f
    val titleSize: Float = 9f * density
    val titleLine: Float = 9f * 1.06f * density
    val spinePadV: Float = 9f * density
    val gapAfterNumber: Float = 6f * density
    val gapBeforeDot: Float = 5f * density
    val dotRadius: Float = 2.4f * density
    val dotSize: Float = 4.8f * density
    val hairline: Float = .7f * density
    val pageInset: Float = 2.1f * density
    val overhang: Float = 1.6f * density
    val spineRadius: Float = 4.4f * density
    val hingeWidth: Float = 2.4f * density
}

/** 页数 → 厚度：一章按 9 页估；没有章节信息时按 id 稳定兜底（各本厚薄不同）。 */
internal fun volumeThicknessPx(chapters: Int, id: Int, density: Float): Float {
    val pages = if (chapters > 0) chapters * 9f else 140f + (abs(id * 37) % 240)
    val thicknessDp = (6.0f + sqrt(pages) * .40f).coerceIn(7.5f, 25f)
    return thicknessDp * density
}

/** 高度差 ±3.5%：真实书架没有两本一样高，太大又会让标题错位。 */
internal fun volumeHeightScale(id: Int): Float {
    val swing = ((abs(id * 131) % 100) / 100f) - .5f
    return 1f + swing * .07f
}

/** 材质按 id 稳定分配，不随主题/滚动变化。 */
internal fun volumeMaterial(id: Int, titleLength: Int): Int =
    when (abs(id * 17 + titleLength) % 3) {
        0 -> MATERIAL_CLOTH
        1 -> MATERIAL_MATTE
        else -> MATERIAL_GLOSS
    }
