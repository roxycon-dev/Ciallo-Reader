package com.example.ui

import android.content.Context
import android.graphics.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.unit.Density
import com.example.ui.mascot.MascotSpriteSheet
import com.example.ui.wenku.ShelfCoverFonts
import com.example.ui.wenku.generateShelfCover
import java.io.File
import kotlin.math.max
import kotlin.math.min

private const val WIDTH = 960
private const val HEIGHT = 1280
private val ink = 0xff292921.toInt()
private val pine = 0xff254e4b.toInt()
private val vermilion = 0xff963e30.toInt()
private val ochre = 0xff88472f.toInt()
private val indigo = 0xff314b72.toInt()
private val paper = 0xfffaf7ea.toInt()
private val muted = 0xff626359.toInt()
private val brass = 0xffb69560.toInt()

/** A fresh, bounded raster. It never screenshots the view hierarchy or contacts
 * an image service. Pass only the covers the user selected in this preview. */
internal fun renderReadingPlate(
    context: Context, report: ReadingPlate, covers: List<PlateCover>, fonts: ShelfCoverFonts,
): Bitmap {
    val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    fun text(
        value: String, x: Float, y: Float, size: Float, width: Float, color: Int,
        face: Typeface = fonts.author, align: Paint.Align = Paint.Align.LEFT, spacing: Float = 0f,
    ) {
        paint.typeface = face
        paint.textAlign = align
        paint.color = color
        paint.textSize = size
        paint.letterSpacing = spacing
        paint.fontFeatureSettings = "'tnum', 'lnum'"
        val measured = paint.measureText(value)
        if (measured > width) paint.textSize = size * width / measured
        canvas.drawText(value, x, y, paint)
    }
    val en = report.english
    val edition = when (report.period) {
        0 -> if (en) "WEEKLY" else "本周阅读"
        1 -> if (en) "MONTHLY" else "本月阅读"
        else -> if (en) "YEARBOOK" else "阅读年鉴"
    }

    canvas.paperField()
    paint.color = brass
    paint.strokeWidth = 1.5f
    canvas.drawLine(76f, 127f, 884f, 127f, paint)
    canvas.drawLine(76f, 1073f, 884f, 1073f, paint)
    text("CIALLO   /   READER", 77f, 105f, 22f, 450f, pine, spacing = .2f)
    text("EX LIBRIS", 884f, 105f, 22f, 305f, pine, align = Paint.Align.RIGHT, spacing = .24f)
    text(if (en) "Ciallo Ex Libris" else "Ciallo 藏书票", 72f, 221f, 68f, 452f, ink, fonts.title)
    text(edition, 884f, 184f, 28f, 300f, vermilion, fonts.title, Paint.Align.RIGHT, .14f)
    text(report.dates, 884f, 224f, 22f, 350f, muted, align = Paint.Align.RIGHT, spacing = .03f)

    canvas.bookRow(context, covers.take(5), fonts)
    text(if (en) "TIME SPENT READING" else "累 计 阅 读", 480f, 673f, 23f, 665f,
        pine, align = Paint.Align.CENTER, spacing = .12f)
    text(report.duration, 480f, 792f, 106f, 804f, ink, fonts.title, Paint.Align.CENTER)
    text(report.summary, 480f, 853f, 29f, 800f, muted, align = Paint.Align.CENTER)
    canvas.heat(report)
    text(if (en) "Daily activity" else "每日阅读", 76f, 1040f, 22f, 325f, muted)
    text(if (en) "Less" else "少", 667f, 1040f, 20f, 72f, muted, align = Paint.Align.RIGHT)
    for (i in 0..4) {
        paint.color = heatInks[i]
        val x = 686f + i * 27
        canvas.drawRoundRect(x, 1022f, x + 21f, 1043f, 3f, 3f, paint)
    }
    text(if (en) "More" else "多", 884f, 1040f, 20f, 58f, muted, align = Paint.Align.RIGHT)
    text(if (en) "One page at a time." else "一页一页，读到今天。", 76f, 1154f,
        40f, 590f, pine, fonts.title)
    text("CIALLO READER    /    ROXY", 79f, 1202f, 20f, 565f, muted, spacing = .15f)
    canvas.roxyStamp(context, fonts)
    return bitmap
}

private fun Canvas.paperField() {
    val brush = Paint(Paint.ANTI_ALIAS_FLAG)
    brush.shader = LinearGradient(0f, 0f, width.toFloat(), height.toFloat(), paper, 0xffeee8d7.toInt(), Shader.TileMode.CLAMP)
    drawPaint(brush)
    // Small deterministic tile keeps the paper texture independent of output dimensions.
    val side = 192
    val pixels = IntArray(side * side)
    val random = java.util.Random(423L)
    repeat(pixels.size / 12) {
        val start = random.nextInt(pixels.size)
        val step = if (random.nextBoolean()) 1 else side + 1
        val tint = ((3 + random.nextInt(9)) shl 24) or 0x6f4e2d
        repeat(1 + random.nextInt(6)) { pixels[(start + it * step) % pixels.size] = tint }
    }
    val tile = Bitmap.createBitmap(pixels, side, side, Bitmap.Config.ARGB_8888)
    brush.shader = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    drawPaint(brush)
    brush.shader = null
    tile.recycle()
    brush.style = Paint.Style.STROKE
    brush.color = brass
    brush.strokeWidth = 2f
    drawRect(34f, 34f, width - 34f, height - 34f, brush)
    brush.strokeWidth = 1f
    drawRect(42f, 42f, width - 42f, height - 42f, brush)
}

private fun Canvas.bookRow(context: Context, covers: List<PlateCover>, fonts: ShelfCoverFonts) {
    val count = if (covers.isEmpty()) 3 else covers.size
    val w = when (count) { 5 -> 146f; 4 -> 175f; else -> 208f }
    val h = w * 1.49f
    val step = w + 26f
    val brush = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    for (i in 0 until count) {
        val delta = i - (count - 1) / 2f
        save()
        translate(480f + delta * step, 438f + kotlin.math.abs(delta) * 8f)
        rotate(4f * delta)
        translate(-w / 2f, -h / 2f)
        brush.color = 0x132a2418
        drawRoundRect(2f, 11f, w + 5f, h + 13f, 8f, 8f, brush)
        brush.color = 0xffd6c9ad.toInt()
        drawRoundRect(0f, 4f, w, h + 6f, 4f, 4f, brush)
        val cover = covers.getOrNull(i)
        if (cover == null) {
            // Anonymous collector's edition: original geometry, no title-derived hue.
            anonymousVolume(i, w, h, fonts)
        } else {
            val image = privatePlateCover(context, cover.path) ?: generateShelfCover(
                cover.title.take(120), "", "BOOK", false, 316, 472, Density(1f), fonts,
            ).asAndroidBitmap()
            val scale = max(w / image.width, h / image.height)
            val dx = (w - image.width * scale) / 2f
            val dy = (h - image.height * scale) / 2f
            save()
            clipRect(0f, 0f, w, h)
            brush.color = paper
            drawRect(0f, 0f, w, h, brush)
            drawBitmap(image, null, RectF(dx, dy, w - dx, h - dy), brush)
            restore()
            image.recycle()
        }
        brush.shader = LinearGradient(0f, 0f, w * .1f, 0f,
            intArrayOf(0x46000000, 0x12ffffff, 0x38000000, 0x00000000), null, Shader.TileMode.CLAMP)
        drawRect(0f, 0f, w, h, brush)
        brush.shader = null
        restore()
    }
}

private fun Canvas.anonymousVolume(index: Int, w: Float, h: Float, fonts: ShelfCoverFonts) {
    val brush = Paint(Paint.ANTI_ALIAS_FLAG)
    val cloth = when (index) { 0 -> ochre; 1 -> pine; else -> indigo }
    brush.color = cloth
    drawRoundRect(0f, 0f, w, h, 4f, 4f, brush)
    brush.color = 0xffe9ca8d.toInt()
    brush.style = Paint.Style.STROKE
    brush.strokeWidth = 1.5f
    drawRect(21f, 13f, w - 13f, h - 13f, brush)
    val cx = w / 2f + 4f
    // Three volumes: dawn, a valley and a crescent. No synthetic titles or activity.
    save()
    clipRect(26f, 66f, w - 18f, h - 69f)
    val orbit = Path().apply { addCircle(cx, h * .49f, w * .30f, Path.Direction.CW) }
    drawPath(orbit, brush)
    clipPath(orbit)
    brush.style = Paint.Style.FILL
    val sunX = cx + (index - 1) * 18f
    val sunY = h * .42f
    drawCircle(sunX, sunY, if (index == 1) 12f else 24f, brush)
    if (index == 2) {
        brush.color = cloth
        drawCircle(sunX + 10f, sunY - 6f, 22f, brush)
    }
    brush.style = Paint.Style.STROKE
    brush.color = 0xffe9ca8d.toInt()
    repeat(16) { row ->
        val y = h * .51f + row * 5.6f
        val wave = Path().apply {
            moveTo(30f, y)
            cubicTo(92f, y + 42f - index * 20f, 132f, y - 50f + index * 22f, w - 12f, y)
        }
        drawPath(wave, brush)
    }
    restore()
    brush.style = Paint.Style.FILL
    brush.typeface = fonts.title
    brush.textAlign = Paint.Align.CENTER
    brush.textSize = 18f
    drawText(listOf("I", "II", "III")[index], cx, 56f, brush)
    brush.typeface = fonts.author
    brush.letterSpacing = .18f
    brush.textSize = 14f
    drawText("CIALLO", cx, h - 38f, brush)
}

private val heatInks = intArrayOf(0xffdedacb.toInt(), 0xffbbcdbb.toInt(),
    0xff84a294.toInt(), 0xff50786b.toInt(), pine)

private fun Canvas.heat(report: ReadingPlate) {
    val peak = (report.daily.maxOrNull() ?: 0L).coerceAtLeast(1L)
    val weekly = report.daily.size > 60
    val leading = if (weekly) report.mondayOffset else 0
    val columns = if (weekly) (leading + report.daily.size + 6) / 7 else report.daily.size.coerceAtLeast(1)
    val dx = 808f / columns
    val brush = Paint(Paint.ANTI_ALIAS_FLAG)
    report.daily.forEachIndexed { i, seconds ->
        val n = leading + i
        val x = 76f + dx * (if (weekly) n / 7 else n)
        val y = 893f + (if (weekly) (n % 7) * 15f else 0f)
        val ratio = seconds.toFloat() / peak
        val level = if (seconds == 0L) 0 else (1 + ratio * 3.4f).toInt().coerceIn(1, 4)
        brush.color = heatInks[level]
        if (weekly) {
            drawRoundRect(x, y, x + dx - 3f, y + 12f, 2.5f, 2.5f, brush)
        } else {
            drawRoundRect(x, y + 90f * (1f - ratio), x + dx - min(6f, dx * .18f),
                y + 102f, 4f, 4f, brush)
        }
    }
}

private fun Canvas.roxyStamp(context: Context, fonts: ShelfCoverFonts) {
    save()
    translate(790f, 1151f)
    rotate(-9f)
    val brush = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    brush.style = Paint.Style.STROKE
    brush.color = vermilion
    brush.strokeWidth = 4f
    drawCircle(0f, 0f, 74f, brush)
    brush.strokeWidth = 1.4f
    drawCircle(0f, 0f, 67f, brush)
    val art = BitmapFactory.decodeResource(context.resources, MascotSpriteSheet.readingDrawable,
        BitmapFactory.Options().apply { inScaled = false })
    if (art != null) {
        brush.colorFilter = ColorMatrixColorFilter(floatArrayOf(
            .13f,.25f,.04f,0f,132f, .22f,.43f,.08f,0f,52f,
            .22f,.44f,.08f,0f,40f, 0f,0f,0f,1f,0f,
        ))
        val scale = 97f / max(art.width, art.height)
        val w = art.width * scale / 2f
        val h = art.height * scale / 2f
        drawBitmap(art, null, RectF(-w, -h - 9f, w, h - 9f), brush)
        art.recycle()
        brush.colorFilter = null
    }
    brush.typeface = fonts.title
    brush.style = Paint.Style.FILL
    brush.textSize = 14f
    brush.letterSpacing = .12f
    brush.textAlign = Paint.Align.CENTER
    drawText("ROXY", 0f, 52f, brush)
    restore()
}

private val coverRoots = setOf("comic_covers", "epub_covers", "fb2_covers", "mobi_covers", "download_covers", "custom_covers")

/** Only decode regular artwork copied by our importers. Never open a history URL,
 * content provider, arbitrary absolute path, or an oversized decompression target. */
internal fun privatePlateCover(context: Context, path: String?): Bitmap? {
    if (path.isNullOrBlank()) return null
    return try {
        val file = File(path.removePrefix("file://")).canonicalFile
        val parent = file.parentFile ?: return null
        if (parent.parentFile != context.filesDir.canonicalFile || parent.name !in coverRoots ||
            !file.isFile || file.length() !in 1L..32_000_000L) return null
        if (parent.name == "custom_covers" &&
            com.example.data.customCoverFile(context.filesDir, path)?.canonicalFile != file) return null
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, options)
        if (options.outWidth <= 0 || options.outHeight <= 0) return null
        val longest = max(options.outWidth, options.outHeight)
        if (longest > 32_768) return null
        options.inJustDecodeBounds = false
        while (longest / options.inSampleSize.coerceAtLeast(1) > 768) {
            options.inSampleSize = options.inSampleSize.coerceAtLeast(1) * 2
        }
        BitmapFactory.decodeFile(file.path, options)
    } catch (_: Exception) {
        null
    }
}
