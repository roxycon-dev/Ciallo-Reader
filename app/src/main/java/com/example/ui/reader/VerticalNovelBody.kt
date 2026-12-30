package com.example.ui.reader

import android.content.Context
import android.graphics.Rect
import android.view.ActionMode
import android.view.GestureDetector
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.data.BookTextSpan
import com.example.data.BookTextStyle
import com.example.data.spansIn
import com.example.i18n.tr
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Locale
import org.json.JSONObject
import org.jsoup.nodes.Entities

private const val verticalOrigin = "https://reader.ciallo.invalid/"
private const val selectionItem = 60129

internal data class VerticalTypography(
    val marginHorizontal: Int = 22,
    val marginVertical: Int = 16,
    val paragraphSpacingDp: Float = 8f,
    val letterSpacingEm: Float = .02f,
    val fontWeightValue: Int = 400,
    val fontFamilyIndex: Int = 0,
    val customFontPath: String? = null,
    val textAlignJustify: Boolean = true,
    val localeTag: String = "zh-CN",
)

internal class VerticalDocument(
    val html: String,
    val images: List<String>,
    val text: String,
    val typography: VerticalTypography,
)

@Composable
internal fun VerticalNovelBody(
    title: String,
    chapterNumber: Int,
    text: String,
    spans: List<BookTextSpan>,
    marks: List<ReaderMark>,
    mode: String,
    fontSize: Float,
    lineHeight: Float,
    foreground: Color,
    background: Color,
    offset: Int,
    highlight: com.example.data.SpokenParagraph?,
    highlightColor: Color,
    onOffset: (Int) -> Unit,
    onChapterEnd: (Boolean) -> Unit = {},
    onUserNavigation: () -> Unit = {},
    onToggleChrome: () -> Unit,
    onSelect: (ReaderTextSelection) -> Unit,
    onImage: (String) -> Unit,
    touchBinding: ReaderTouchBinding = ReaderTouchBinding(),
    menuVisible: Boolean = false,
    onTurnAtEdge: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
    tabletMeasure: Boolean = false,
    textLane: ReaderSpread? = null,
    paperTheme: Int = 0,
    paperTextureStrength: Int = 0,
    paperBleedThrough: Int = 0,
    typography: VerticalTypography = VerticalTypography(),
    sentence: com.example.data.SpokenParagraph? = null,
    speaking: Boolean = true,
    followNarration: Boolean = false,
    activeNarration: com.example.data.SpokenParagraph? = null,
    onNarrationVisible: (Boolean) -> Unit = {},
    volumeTurnRequest: Pair<Int, Boolean>? = null,
) {
    val archive = LocalIllustrationArchive.current
    val reducedMotion = com.example.ui.feedback.LocalReduceMotion.current
    // WebView CSS pixels match dp. Convert sp using Compose's scale curve, including
    // Android 14's non-linear accessibility scaling, and disable a second WebView zoom.
    val density = LocalDensity.current
    val scaledSize = with(density) { fontSize.sp.toDp().value }
    val scaledLeading = with(density) { lineHeight.sp.toDp().value }
    val document = remember(title, chapterNumber, text, spans, marks, mode, scaledSize, scaledLeading, foreground,
        background, tabletMeasure, archive, paperTheme, paperTextureStrength, paperBleedThrough, typography) {
        val page = verticalDocument(title, chapterNumber, text, spans, marks, mode, scaledSize, scaledLeading,
            foreground, background, tabletMeasure, paperTheme, paperTextureStrength, paperBleedThrough, typography)
        VerticalDocument(page.html, page.images.map { illustrationPath(it, archive) }, page.text, typography)
    }
    val lastVolumeTurnId = remember { intArrayOf(0) }
    AndroidView(
        factory = { VerticalTextView(it) },
        modifier = modifier.onGloballyPositioned {
            touchBinding.onViewport(androidx.compose.ui.geometry.Rect(it.positionInWindow(), Size(it.size.width.toFloat(), it.size.height.toFloat())))
        },
        update = { view ->
            view.paperTheme = paperTheme
            view.paperBleedThrough = paperBleedThrough
            view.setBackgroundColor(background.toArgb())
            view.onOffset = onOffset
            view.onChapterEnd = onChapterEnd
            view.onNarrationVisible = onNarrationVisible
            view.onUserNavigation = onUserNavigation
            view.onToggleChrome = onToggleChrome
            view.touchZones = touchBinding.zones
            view.updateTextLane(textLane)
            view.onSwipeAction = touchBinding.onAction
            view.onTap = { point, size ->
                val action = if (menuVisible) TouchAction.CONTROLS else
                    touchBinding.zones.zoneAt(point, size)?.tap ?: TouchAction.CONTROLS
                when (action) {
                    TouchAction.NEXT, TouchAction.PREVIOUS -> {
                        onUserNavigation()
                        val next = action == TouchAction.NEXT
                        val direction = if (next.xor(mode == "vertical-rl")) 1 else -1
                        view.turnColumns(direction) { if (it) onTurnAtEdge(next) }
                    }
                    TouchAction.CONTROLS -> onToggleChrome()
                    else -> touchBinding.onAction(action)
                }
            }
            view.onSelect = onSelect
            view.onImage = onImage
            view.updateDocument(document, offset, highlight?.let {
                VerticalSpeech(it.start, it.end, highlightColor.toArgb(), sentence?.start ?: it.start,
                    sentence?.end ?: it.end, speaking, followNarration)
            }, activeNarration?.let { it.start until it.end }, reducedMotion)
            if (volumeTurnRequest != null && volumeTurnRequest.first != lastVolumeTurnId[0]) {
                lastVolumeTurnId[0] = volumeTurnRequest.first
                onUserNavigation()
                val next = volumeTurnRequest.second
                val direction = if (next.xor(mode == "vertical-rl")) 1 else -1
                view.turnColumns(direction) { if (it) onTurnAtEdge(next) }
            }
        },
        onRelease = { view -> view.dispose() }
    )
}

private data class VerticalSpeech(
    val start: Int, val end: Int, val color: Int, val sentenceStart: Int, val sentenceEnd: Int,
    val speaking: Boolean, val follow: Boolean,
)

private class VerticalTextView(context: Context) : WebView(context) {
    var onOffset: (Int) -> Unit = {}
    var onChapterEnd: (Boolean) -> Unit = {}
    var onNarrationVisible: (Boolean) -> Unit = {}
    var onUserNavigation: () -> Unit = {}
    var onToggleChrome: () -> Unit = {}
    var onTap: ((Offset, IntSize) -> Unit)? = null
    var touchZones: List<TouchZone>? = null
    var onSwipeAction: (TouchAction) -> Unit = {}
    var onSelect: (ReaderTextSelection) -> Unit = {}
    var onImage: (String) -> Unit = {}
    @Volatile var paperTheme: Int = 0
    @Volatile var paperBleedThrough: Int = 0
    @Volatile private var document: VerticalDocument? = null
    @Volatile private var requestedUrl = ""
    private var generation = 0L
    private var loaded = false
    private var offset = 0
    private var highlight: VerticalSpeech? = null
    private var reduceHighlightMotion = false
    private var narrationRange: IntRange? = null
    private var reportedDrag = false
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downPoint = Offset.Zero
    private var downZone: TouchZone? = null
    private var zoneOwnsSwipe = false
    private var textLane: ReaderSpread? = null
    private var outsideLaneDrag = false
    private var lastDragX = 0f

    fun updateTextLane(lane: ReaderSpread?) {
        if (textLane == lane) return
        textLane = lane
        applyTextLane()
    }

    private fun applyTextLane() {
        if (!loaded || width <= 0) return
        val density = resources.displayMetrics.density.coerceAtLeast(.1f)
        val lane = textLane
        val start = (lane?.let { it.leftEnd - it.leafWidth } ?: 0).coerceAtLeast(0) / density
        val end = (lane?.let { width - it.leftEnd } ?: 0).coerceAtLeast(0) / density
        evaluateJavascript("document.getElementById('reader').style.cssText = 'left:${start}px;right:${end}px'", null)
    }

    fun turnColumns(direction: Int, onBoundary: (Boolean) -> Unit) {
        if (!loaded) return
        val sign = direction.coerceIn(-1, 1)
        val url = requestedUrl
        evaluateJavascript("""(function() {
            const reader = document.getElementById('reader');
            if (!reader) return false;
            const from = reader.scrollLeft;
            const range = Math.max(0, reader.scrollWidth - reader.clientWidth);
            const rtl = getComputedStyle(reader).writingMode === 'vertical-rl';
            if ($sign < 0 ? (from <= (rtl ? -range : 0) + 1) : (from >= (rtl ? 0 : range) - 1)) return true;
            reader.scrollBy({left: reader.clientWidth * 0.9 * $sign, behavior: 'smooth'});
            return false;
        })()""") { result -> if (loaded && url == requestedUrl) onBoundary(result == "true") }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != oldw) applyTextLane()
    }
    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(event: MotionEvent) = true

        override fun onSingleTapConfirmed(event: MotionEvent): Boolean {
            if (hitTestResult?.type in setOf(HitTestResult.IMAGE_TYPE, HitTestResult.SRC_IMAGE_ANCHOR_TYPE)) return false
            val point = Offset(event.x, event.y)
            evaluateJavascript("window.getSelection().isCollapsed") { collapsed ->
                if (collapsed == "true") onTap?.invoke(point, IntSize(width, height)) ?: onToggleChrome()
            }
            return true
        }
    })

    init {
        @Suppress("SetJavaScriptEnabled")
        settings.javaScriptEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.domStorageEnabled = false
        settings.useWideViewPort = false
        settings.textZoom = 100
        settings.javaScriptCanOpenWindowsAutomatically = false
        settings.cacheMode = android.webkit.WebSettings.LOAD_NO_CACHE
        setOnLongClickListener {
            val hit = hitTestResult ?: return@setOnLongClickListener false
            if (!loaded || hit.type !in setOf(HitTestResult.IMAGE_TYPE, HitTestResult.SRC_IMAGE_ANCHOR_TYPE)) {
                return@setOnLongClickListener false
            }
            val uri = android.net.Uri.parse(hit.extra ?: return@setOnLongClickListener false)
            if (uri.host != "reader.ciallo.invalid") return@setOnLongClickListener false
            val index = uri.lastPathSegment?.toIntOrNull() ?: return@setOnLongClickListener false
            val image = document?.images?.getOrNull(index) ?: return@setOnLongClickListener false
            onImage(image)
            true
        }
        overScrollMode = View.OVER_SCROLL_NEVER
        isHorizontalScrollBarEnabled = false
        // The bridge receives only an offset from the generated reader document.
        addJavascriptInterface(object {
            @JavascriptInterface
            fun report(url: String, position: Int, atEnd: Boolean) {
                post {
                    if (loaded && url == requestedUrl) onChapterEnd(atEnd)
                    if (loaded && url == requestedUrl && position != offset &&
                        position in 0..(document?.text?.length ?: -1)) {
                        offset = position
                        onOffset(position)
                    }
                }
            }
            @JavascriptInterface
            fun narrationVisible(url: String, start: Int, visible: Boolean) {
                post {
                    if (loaded && url == requestedUrl && narrationRange?.first == start) {
                        onNarrationVisible(visible)
                    }
                }
            }
        }, "ReaderPosition")
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val id = request.url.path?.removePrefix("/open/")?.toIntOrNull()
                if (request.url.host == "reader.ciallo.invalid" && id != null) {
                    document?.images?.getOrNull(id)?.let(onImage)
                }
                return true
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val source = document ?: return emptyResponse()
                if (request.url.scheme != "https" || request.url.host != "reader.ciallo.invalid") return emptyResponse()
                if (request.url.toString() == requestedUrl) {
                    return WebResourceResponse("text/html", "UTF-8", ByteArrayInputStream(source.html.toByteArray(Charsets.UTF_8)))
                }
                if (request.url.toString() == verticalOrigin + "font") {
                    return verticalFontResponse(context, source.typography) ?: emptyResponse()
                }
                if (request.url.path == "/paper") {
                    val bytes = PaperTextures.paperRawBytes(context, paperTheme) ?: return emptyResponse()
                    return WebResourceResponse("image/webp", null, ByteArrayInputStream(bytes))
                }
                if (request.url.path == "/bleed") {
                    val dark = request.url.getQueryParameter("d") == "1"
                    val strength = request.url.getQueryParameter("s")?.toIntOrNull() ?: paperBleedThrough
                    val bytes = PaperTextures.bleedOverlayBytes(context, dark, strength) ?: return emptyResponse()
                    return WebResourceResponse("image/png", null, ByteArrayInputStream(bytes))
                }
                val id = request.url.path?.removePrefix("/image/")?.toIntOrNull() ?: return emptyResponse()
                val image = source.images.getOrNull(id) ?: return emptyResponse()
                return imageResponse(image) ?: emptyResponse()
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (url != requestedUrl) return
                loaded = true
                applyTextLane()
                jump(offset)
                evaluateJavascript("reportPosition()", null)
                highlightParagraph(highlight, reduceHighlightMotion)
                observeNarration()
            }
        }
    }

    private var narrationTouch = false

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> narrationTouch = true
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> narrationTouch = false
        }
        val point = Offset(event.x, event.y)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                reportedDrag = false
                downPoint = point
                downZone = touchZones.zoneAt(point, IntSize(width, height))
                zoneOwnsSwipe = false
                outsideLaneDrag = false
                lastDragX = point.x
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                downZone = null
                outsideLaneDrag = false
            }
            MotionEvent.ACTION_MOVE -> {
                val zone = downZone
                if (!reportedDrag && event.pointerCount == 1 && zone.allowsNativeSwipe() &&
                    kotlin.math.abs(point.x - downPoint.x) > touchSlop &&
                    kotlin.math.abs(point.x - downPoint.x) > kotlin.math.abs(point.y - downPoint.y)) {
                    reportedDrag = true
                    onUserNavigation()
                }
                val lane = textLane
                val canStartLaneDrag = lane != null && zone.allowsNativeSwipe() && !zoneOwnsSwipe &&
                    (downPoint.x < lane.leftEnd - lane.leafWidth || downPoint.x >= lane.leftEnd) &&
                    kotlin.math.abs(point.x - downPoint.x) > touchSlop &&
                    kotlin.math.abs(point.x - downPoint.x) > kotlin.math.abs(point.y - downPoint.y)
                if (event.pointerCount == 1 && (outsideLaneDrag || canStartLaneDrag)) {
                    if (!outsideLaneDrag) {
                        val cancel = MotionEvent.obtain(event)
                        try {
                            cancel.action = MotionEvent.ACTION_CANCEL
                            gestures.onTouchEvent(cancel)
                            super.dispatchTouchEvent(cancel)
                        } finally { cancel.recycle() }
                        outsideLaneDrag = true
                    }
                    val delta = (lastDragX - point.x) / resources.displayMetrics.density.coerceAtLeast(.1f)
                    if (delta.isFinite() && loaded) {
                        evaluateJavascript("document.getElementById('reader').scrollBy($delta, 0)", null)
                    }
                    lastDragX = point.x
                    return true
                }
                if (outsideLaneDrag) return true
                if (!zoneOwnsSwipe && !zone.allowsNativeSwipe() && event.pointerCount == 1 &&
                    event.eventTime - event.downTime < ViewConfiguration.getLongPressTimeout() &&
                    (point - downPoint).getDistance() > touchSlop) {
                    zoneOwnsSwipe = true
                    val cancel = MotionEvent.obtain(event)
                    try {
                        cancel.action = MotionEvent.ACTION_CANCEL
                        gestures.onTouchEvent(cancel)
                        super.dispatchTouchEvent(cancel)
                    } finally { cancel.recycle() }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (outsideLaneDrag) {
                    outsideLaneDrag = false
                    return true
                }
                if (zoneOwnsSwipe) {
                    zoneOwnsSwipe = false
                    val zone = downZone
                    downZone = null
                    val density = resources.displayMetrics.density
                    val threshold = zone?.distanceDp?.times(density) ?: width * .15f
                    if (event.actionMasked == MotionEvent.ACTION_UP && (point - downPoint).getDistance() >= threshold) {
                        when (zone?.swipe) {
                            SwipeAction.CONTROLS -> onSwipeAction(TouchAction.CONTROLS)
                            SwipeAction.SETTINGS -> onSwipeAction(TouchAction.SETTINGS)
                            else -> Unit
                        }
                    }
                    return true
                }
            }
        }
        if (zoneOwnsSwipe) return true
        gestures.onTouchEvent(event)
        return super.dispatchTouchEvent(event)
    }

    private fun observeNarration() {
        val range = narrationRange
        val start = range?.first ?: -1
        val end = range?.last?.plus(1) ?: -1
        evaluateJavascript("observeNarration($start, $end)", null)
    }

    fun updateDocument(
        value: VerticalDocument, requestedOffset: Int, spoken: VerticalSpeech?, narration: IntRange?, reducedMotion: Boolean,
    ) {
        val highlightChanged = spoken != highlight || reducedMotion != reduceHighlightMotion
        reduceHighlightMotion = reducedMotion
        if (document !== value) {
            document = value
            offset = requestedOffset
            highlight = spoken
            narrationRange = narration
            loaded = false
            requestedUrl = verticalOrigin + "document/" + (++generation)
            loadUrl(requestedUrl)
        } else {
            if (requestedOffset != offset) {
                offset = requestedOffset
                if (loaded) jump(requestedOffset)
            }
            if (highlightChanged) {
                highlight = spoken
                if (loaded) highlightParagraph(spoken, reducedMotion)
            }
            if (narrationRange != narration) {
                narrationRange = narration
                if (loaded) observeNarration()
            }
        }
    }

    private fun jump(index: Int) {
        evaluateJavascript("locate(" + index.coerceAtLeast(0) + ")") { }
    }

    private fun highlightParagraph(span: VerticalSpeech?, reducedMotion: Boolean) {
        if (span == null) {
            evaluateJavascript("speakAt(-1, -1, '', -1, -1, false, $reducedMotion, false)", null)
            return
        }
        val color = span.color
        val css = "rgba(${android.graphics.Color.red(color)},${android.graphics.Color.green(color)}," +
            "${android.graphics.Color.blue(color)},${android.graphics.Color.alpha(color) / 255f})"
        evaluateJavascript("speakAt(${span.start}, ${span.end}, '$css', ${span.sentenceStart}, ${span.sentenceEnd}, " +
            "${span.speaking}, $reducedMotion, ${span.follow && !narrationTouch})", null)
    }

    override fun startActionMode(callback: ActionMode.Callback, type: Int): ActionMode? =
        super.startActionMode(selectionCallback(callback), type)

    private fun selectionCallback(callback: ActionMode.Callback) = object : ActionMode.Callback2() {
        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
            if (!callback.onCreateActionMode(mode, menu)) return false
            menu.add(0, selectionItem, 0, tr("查词与批注"))
            return true
        }

        override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean = callback.onPrepareActionMode(mode, menu)

        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
            if (item.itemId != selectionItem) return callback.onActionItemClicked(mode, item)
            evaluateJavascript("readSelection()") { result ->
                val selected = runCatching { JSONObject(result) }.getOrNull()
                val text = document?.text.orEmpty()
                val start = selected?.optInt("start", -1) ?: -1
                val end = selected?.optInt("end", -1) ?: -1
                if (start >= 0 && end in (start + 1)..text.length) {
                    val windowStart = (start - 180).coerceAtLeast(0)
                    val windowEnd = (end + 380).coerceAtMost(text.length)
                    onSelect(ReaderTextSelection(text.substring(windowStart, windowEnd),
                        start - windowStart, end - windowStart, windowStart))
                }
                mode.finish()
            }
            return true
        }

        override fun onDestroyActionMode(mode: ActionMode) = callback.onDestroyActionMode(mode)
        override fun onGetContentRect(mode: ActionMode, view: View, outRect: Rect) {
            if (callback is ActionMode.Callback2) callback.onGetContentRect(mode, view, outRect)
            else super.onGetContentRect(mode, view, outRect)
        }
    }

    private fun emptyResponse() = WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(ByteArray(0)))

    private fun imageResponse(path: String): WebResourceResponse? = runCatching {
        val file = File(path)
        val bytes = if (path.startsWith("epzip:")) NovelInlineImages.NovelImageCache.readEpubImageBytes(path)
            else file.takeIf { it.isFile && it.length() <= 16L * 1024 * 1024 }?.readBytes()
        if (bytes == null || bytes.size > 16 * 1024 * 1024) return null
        val format = when (path.substringAfterLast('.').lowercase(Locale.ROOT)) {
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "bmp" -> "image/bmp"
            else -> "image/jpeg"
        }
        WebResourceResponse(format, null, ByteArrayInputStream(bytes))
    }.getOrNull()

    fun dispose() {
        loaded = false
        removeJavascriptInterface("ReaderPosition")
        stopLoading()
        destroy()
    }
}

// Resources opens a packaged font file as a stream so WebView can load its bytes.
@android.annotation.SuppressLint("ResourceType")
private fun openVerticalFont(context: Context, @androidx.annotation.FontRes id: Int): java.io.InputStream =
    context.resources.openRawResource(id)

// The only font resource is an opaque virtual URL. No path from the document,
// query strings or book contents is ever resolved on the filesystem.
internal fun verticalFontResponse(context: Context, type: VerticalTypography): WebResourceResponse? = runCatching {
    val variable = android.os.Build.VERSION.SDK_INT >= 26
    val stream = when (type.fontFamilyIndex) {
        1 -> openVerticalFont(context, if (variable) R.font.noto_serif_sc_variable else R.font.noto_serif_sc_regular)
        2 -> openVerticalFont(context, if (variable) R.font.noto_sans_sc_variable else R.font.noto_sans_sc_regular)
        4 -> readerFontFile(context, type.customFontPath.orEmpty())?.inputStream() ?: return null
        else -> return null
    }.buffered()
    try {
        stream.mark(4)
        val signature = java.io.DataInputStream(stream).readInt()
        stream.reset()
        val mime = when (signature) {
            0x00010000 -> "font/ttf"
            0x4f54544f -> "font/otf"
            0x74746366 -> "font/collection"
            else -> { stream.close(); return null }
        }
        WebResourceResponse(mime, null, 200, "OK", mapOf("Cache-Control" to "no-store"), stream)
    } catch (failure: Exception) {
        stream.close()
        throw failure
    }
}.getOrNull()

internal fun verticalDocument(
    title: String,
    chapterNumber: Int,
    text: String,
    spans: List<BookTextSpan>,
    marks: List<ReaderMark>,
    mode: String,
    fontSize: Float,
    lineHeight: Float,
    foreground: Color,
    background: Color,
    tabletMeasure: Boolean,
    paperTheme: Int = 0,
    paperTextureStrength: Int = 0,
    paperBleedThrough: Int = 0,
    typography: VerticalTypography = VerticalTypography(),
): VerticalDocument {
    val images = mutableListOf<String>()
    fun htmlColor(color: Color) = "#" + (color.toArgb() and 0xffffff).toString(16).padStart(6, '0')
    val cssMode = if (mode == "vertical-lr") mode else "vertical-rl"
    val dark = isDarkReaderTheme(paperTheme, background)
    val weight = (typography.fontWeightValue.coerceIn(300, 600) - if (dark) 35 else 0).coerceAtLeast(300)
    val horizontal = typography.marginHorizontal.coerceIn(12, 48)
    val vertical = typography.marginVertical.coerceIn(8, 40)
    val spacing = typography.paragraphSpacingDp.coerceIn(0f, 24f)
    val tracking = typography.letterSpacingEm.coerceIn(-.02f, .15f)
    val family = when (typography.fontFamilyIndex) {
        1 -> "ReaderFace,serif"
        2, 4 -> "ReaderFace,sans-serif"
        3 -> "monospace"
        else -> "system-ui,sans-serif"
    }
    val language = when (typography.localeTag) {
        "zh-TW", "ja-JP" -> typography.localeTag
        else -> "zh-CN"
    }
    val alignment = if (typography.textAlignJustify) "justify" else "start"
    val ink = foreground.toArgb()
    val alpha = foreground.alpha * if (dark) .92f else 1f
    val inkCss = "rgba(${(ink ushr 16) and 255},${(ink ushr 8) and 255},${ink and 255},$alpha)"
    val html = buildString {
        append("<!doctype html><html lang='$language'><head><meta charset='UTF-8'><meta name='viewport' content='width=device-width,initial-scale=1'>")
        append("<meta http-equiv='Content-Security-Policy' content=\"default-src 'none'; img-src https://reader.ciallo.invalid; font-src 'self'; style-src 'unsafe-inline'; script-src 'unsafe-inline'\">")
        append("<style>")
        if (family.startsWith("ReaderFace,")) {
            append("@font-face{font-family:ReaderFace;src:url('/font');font-weight:100 900;font-display:block;}")
        }
        append("html{-webkit-text-size-adjust:100%;background:").append(if (background.alpha == 0f) "transparent" else htmlColor(background))
        append(";color:").append(inkCss).append(";font-size:").append(fontSize.coerceIn(8f, 200f)).append("px;line-height:")
        append(lineHeight.coerceIn(10f, 400f)).append("px;}#reader{writing-mode:").append(cssMode)
        append(";text-orientation:mixed;text-combine-upright:digits 2;font-feature-settings:'vchw' 1;")
        append("font-family:$family;font-weight:$weight;letter-spacing:${tracking}em;text-align:$alignment;line-break:strict;")
        val hasTexture = paperTextureStrength > 0 && PaperTextures.paperDrawableRes(paperTheme) != null
        val hasBleed = paperBleedThrough > 0 && (PaperTextures.paperDrawableRes(paperTheme) != null || paperTheme == 9)
        if (hasBleed && hasTexture) {
            val bleedUrl = "/bleed?d=${if (dark) 1 else 0}&s=$paperBleedThrough"
            val paperUrl = "/paper?t=${paperTheme}_${paperTextureStrength}"
            if (paperTextureStrength == 1) {
                val r = (background.red * 255).toInt().coerceIn(0, 255)
                val g = (background.green * 255).toInt().coerceIn(0, 255)
                val b = (background.blue * 255).toInt().coerceIn(0, 255)
                append("background-image:url('").append(bleedUrl).append("'),linear-gradient(rgba($r,$g,$b,0.48),rgba($r,$g,$b,0.48)),url('").append(paperUrl).append("');")
                append("background-size:460px 100%,100% 100%,148px 148px;background-repeat:repeat-x,repeat,repeat;background-attachment:local,local,local;")
            } else {
                append("background-image:url('").append(bleedUrl).append("'),url('").append(paperUrl).append("');")
                append("background-size:460px 100%,148px 148px;background-repeat:repeat-x,repeat;background-attachment:local,local;")
            }
        } else if (hasBleed) {
            val bleedUrl = "/bleed?d=${if (dark) 1 else 0}&s=$paperBleedThrough"
            append("background-image:url('").append(bleedUrl).append("');")
            append("background-size:460px 100%;background-repeat:repeat-x;background-attachment:local;")
        } else if (hasTexture) {
            val url = "/paper?t=${paperTheme}_${paperTextureStrength}"
            if (paperTextureStrength == 1) {
                val r = (background.red * 255).toInt().coerceIn(0, 255)
                val g = (background.green * 255).toInt().coerceIn(0, 255)
                val b = (background.blue * 255).toInt().coerceIn(0, 255)
                append("background-image:linear-gradient(rgba($r,$g,$b,0.48),rgba($r,$g,$b,0.48)),url('").append(url).append("');")
            } else {
                append("background-image:url('").append(url).append("');")
            }
            append("background-size:148px 148px;background-repeat:repeat;background-attachment:local;")
        }
        append("}")
        if (tabletMeasure) {
            // Limit the printed column, not the WebView or its gesture hit bounds.
            append("#reader#reader{padding-top:max(${vertical}px,calc((100vh - 920px)/2));padding-bottom:max(${vertical}px,calc((100vh - 920px)/2));}")
        }
        append("""
            html,body{width:100%;height:100%;margin:0;overflow:hidden;}
            #reader{position:fixed;top:0;right:0;bottom:0;left:0;overflow-x:auto;overflow-y:hidden;
                box-sizing:border-box;padding:${vertical}px ${horizontal}px;scrollbar-width:none;}
            #reader::-webkit-scrollbar{display:none;}
            h1{font-size:1.32em;line-height:1.35;margin:0 14px 0 26px;font-weight:700;text-align:start;}
            h1 small{display:block;font:500 10px/1.5 sans-serif;letter-spacing:1.4px;
                font-variant-numeric:tabular-nums lining-nums;opacity:.69;margin-block-end:4px;}
            h1:after{content:'◆';display:block;font-size:6px;line-height:1;opacity:.65;
                padding-inline-start:34px;background:linear-gradient(currentColor,currentColor) center top / 1px 28px no-repeat;}
            p{margin:0;white-space:pre-wrap;overflow-wrap:anywhere;}
            p+p{margin-block-start:${spacing}px;}
            .digits{text-combine-upright:all;}
            .quoted{border-inline-start:2px solid currentColor;padding-inline-start:1em;
                border-inline-start-color:rgba(${(ink ushr 16) and 255},${(ink ushr 8) and 255},${ink and 255},.26);}
            .center{text-align:center;}.end{text-align:end;}
            img{max-height:82vh;max-width:86vw;object-fit:contain;margin:0 10px;}
            """.trimIndent())
        append("</style></head><body><main id='reader'>")
        if (title.isNotBlank()) {
            append("<h1>")
            val label = chapterEyebrow(chapterNumber, title)
            if (label.isNotEmpty()) append("<small>").append(label).append("</small>")
            append(escapeReaderHtml(title)).append("</h1>")
        }
        var lineStart = 0
        for (line in text.split('\n')) {
            val lineEnd = lineStart + line.length
            if (line.isNotBlank()) {
                val flags = spansIn(spans, lineStart, lineEnd).firstOrNull()?.style ?: 0
                append("<p class='")
                if (flags and BookTextStyle.Quote != 0) append("quoted ")
                if (flags and BookTextStyle.AlignCenter != 0) append("center")
                if (flags and BookTextStyle.AlignEnd != 0) append("end")
                append("' data-start='").append(lineStart).append("' data-end='").append(lineEnd).append("'>")
                var offset = lineStart
                for (block in NovelInlineImages.splitIntoBlocks(line, 10_000f, 10_000f)) {
                    when (block) {
                        is NovelInlineImages.InlineBlock.Text -> {
                            val boundaries = sortedSetOf(offset, offset + block.text.length)
                            val styles = spansIn(spans, offset, offset + block.text.length).toList()
                            val visibleMarks = marks.filter { it.end > offset && it.start < offset + block.text.length }
                            for (style in styles) {
                                boundaries.add(maxOf(offset, style.start))
                                boundaries.add(minOf(offset + block.text.length, style.end))
                            }
                            for (mark in visibleMarks) {
                                boundaries.add(maxOf(offset, mark.start))
                                boundaries.add(minOf(offset + block.text.length, mark.end))
                            }
                            // Chromium does not consistently support the CSS digits keyword.
                            // Keep each 1–2 digit cluster a plain text node with its original offset.
                            for (run in digitRuns.findAll(block.text)) {
                                if (run.value.length <= 2) {
                                    boundaries.add(offset + run.range.first)
                                    boundaries.add(offset + run.range.last + 1)
                                }
                            }
                            var styleIndex = 0
                            boundaries.zipWithNext().forEach { (start, end) ->
                                while (styleIndex < styles.size && styles[styleIndex].end <= start) styleIndex++
                                val style = styles.getOrNull(styleIndex)?.takeIf { it.start <= start }?.style ?: 0
                                val mark = visibleMarks.lastOrNull { it.start <= start && it.end > start }
                                val fragment = block.text.substring(start - offset, end - offset)
                                append("<span")
                                if (fragment.length <= 2 && fragment.all { it in '0'..'9' }) append(" class='digits'")
                                append(" data-offset='").append(start).append("' style='")
                                append(verticalCss(style))
                                if (mark != null) {
                                    if (mark.underline) append("text-decoration:underline;text-underline-offset:2px;")
                                    else append("background:").append(htmlColor(mark.color.copy(alpha = 1f))).append("44;")
                                }
                                append("'>").append(escapeReaderHtml(fragment)).append("</span>")
                            }
                        }
                        is NovelInlineImages.InlineBlock.Image -> {
                            val index = images.size
                            images.add(block.path)
                            append("<a href='/open/").append(index).append("'><img src='/image/")
                                .append(index).append("' alt=''></a>")
                        }
                    }
                    offset += block.raw.length
                }
                append("</p>")
            }
            lineStart = lineEnd + 1
        }
        append("</main><script>").append(verticalScript).append("</script></body></html>")
    }
    return VerticalDocument(html, images, text, typography)
}

private val digitRuns = Regex("[0-9]+")

private fun verticalCss(flags: Int): String = buildString {
    with(BookTextStyle) {
        if (flags and Bold != 0) append("font-weight:bold;")
        if (flags and Quote != 0) append("font-family:serif;font-size:.94em;opacity:.78;")
        else if (flags and Italic != 0) append("font-style:italic;")
        if (flags and Ruby != 0) append("font-size:.75em;")
        if (flags and (Code or Table) != 0) append("font-family:monospace;")
        if (flags and Heading != 0) append("font-size:1.18em;")
        if (flags and Super != 0) append("vertical-align:super;font-size:.75em;")
        if (flags and Sub != 0) append("vertical-align:sub;font-size:.75em;")
        if (flags and (Underline or Strike) != 0) {
            append("text-decoration:")
            if (flags and Underline != 0) append("underline ")
            if (flags and Strike != 0) append("line-through")
            append(';')
        }
    }
}

private fun escapeReaderHtml(value: String): String = Entities.escape(value)

private val verticalScript = """
    const reader = document.getElementById('reader');
    const lines = [...reader.querySelectorAll('[data-start]')];
    const rightFirst = getComputedStyle(reader).writingMode === 'vertical-rl';
    function reportPosition() {
      const atEnd = Math.abs(reader.scrollLeft) + reader.clientWidth >= reader.scrollWidth - 1;
      ReaderPosition.report(location.href, currentOffset(), atEnd);
    }
    let scrollTimer;
    reader.addEventListener('scroll', () => {
      clearTimeout(scrollTimer);
      scrollTimer = setTimeout(reportPosition, 120);
    }, {passive:true});
    function paragraph(at) {
      let low = 0, high = lines.length;
      while (low < high) {
        const mid = low + ((high - low) >> 1);
        if (+lines[mid].dataset.end < at) low = mid + 1; else high = mid;
      }
      return lines[Math.min(low, lines.length - 1)];
    }
    function locate(at) {
      if (at <= 0) { reader.scrollLeft = 0; return; }
      const node = paragraph(at);
      if (!node) return;
      const part = [...node.querySelectorAll('[data-offset]')].reverse().find(it => +it.dataset.offset <= at);
      if (part && part.firstChild) {
        const range = document.createRange();
        let index = Math.max(0, Math.min(at - +part.dataset.offset, part.textContent.length - 1));
        const walk = document.createTreeWalker(part, NodeFilter.SHOW_TEXT);
        let text = walk.nextNode();
        while (text && index >= text.length) {
          index -= text.length;
          text = walk.nextNode();
        }
        if (!text) return;
        range.setStart(text, index);
        range.setEnd(text, index + 1);
        const r = range.getBoundingClientRect();
        const box = reader.getBoundingClientRect(), pad = parseFloat(getComputedStyle(reader).paddingLeft);
        reader.scrollLeft += rightFirst ? r.right - box.right + pad : r.left - box.left - pad;
      } else { node.scrollIntoView({block:'start',inline:'start'}); }
    }
    function absoluteOffset(node, offset) {
      const part = (node.nodeType === 1 ? node : node.parentElement)?.closest('[data-offset]');
      if (!part) return -1;
      const range = document.createRange();
      range.setStart(part,0); range.setEnd(node,offset);
      return +part.dataset.offset + range.toString().length;
    }
    function currentOffset() {
      const box = reader.getBoundingClientRect(), style = getComputedStyle(reader);
      const inset = parseFloat(style.paddingLeft) + parseFloat(style.lineHeight) / 2;
      const x = rightFirst ? box.right - inset : box.left + inset;
      const top = box.top + parseFloat(style.paddingTop);
      for (const y of [top + 4, top + 28, top + 68, box.top + reader.clientHeight / 2]) {
        const range = document.caretRangeFromPoint(x,y);
        const at = range ? absoluteOffset(range.startContainer,range.startOffset) : -1;
        if (at >= 0) return at;
      }
      return -1;
    }
    function readSelection() {
      const selected = window.getSelection();
      if (!selected || selected.isCollapsed) return {};
      const range = selected.getRangeAt(0);
      const start = absoluteOffset(range.startContainer,range.startOffset);
      const end = absoluteOffset(range.endContainer,range.endOffset);
      return {start:start,end:end};
    }
    const speechOverlay = document.createElement('div');
    speechOverlay.setAttribute('aria-hidden', 'true');
    speechOverlay.style.cssText = 'position:fixed;inset:0;pointer-events:none;z-index:1;overflow:hidden';
    document.body.appendChild(speechOverlay);
    let speakingTarget = null, sentenceLayer = null, clauseLayer = null, outgoing = null;
    function speechRects(start, end) {
      const node = paragraph(start);
      if (!node) return [];
      const rects = [];
      for (const part of node.querySelectorAll('[data-offset]')) {
        const text = part.firstChild, from = +part.dataset.offset;
        if (!text || text.nodeType !== Node.TEXT_NODE) continue;
        const left = Math.max(0, start - from), right = Math.min(text.length, end - from);
        if (left >= right) continue;
        const range = document.createRange();
        range.setStart(text, left); range.setEnd(text, right);
        rects.push(...range.getClientRects());
      }
      return rects;
    }
    function paintBand(layer) {
      if (!layer) return;
      const bounds = reader.getBoundingClientRect();
      const bands = [];
      for (const rect of speechRects(layer.start, layer.end)) {
        const x = Math.max(bounds.left - 2, rect.left - 1.5), y = Math.max(bounds.top - 2, rect.top - 3);
        const w = Math.min(bounds.right + 2, rect.right + 1.5) - x;
        const h = Math.min(bounds.bottom + 2, rect.bottom + 3) - y;
        if (w <= 0 || h <= 0) continue;
        const band = document.createElement('div');
        band.style.cssText = 'position:absolute;left:' + x + 'px;top:' + y + 'px;width:' + w + 'px;height:' + h +
          'px;border-radius:' + Math.min(6,w/2.6) + 'px;background:' + layer.color;
        bands.push(band);
      }
      layer.element.replaceChildren(...bands);
    }
    function makeBand(start, end, color, opacity, duration) {
      const element = document.createElement('div');
      speechOverlay.appendChild(element);
      const band = {element, start, end, color};
      paintBand(band);
      if (duration && element.animate) element.animate([{opacity:0},{opacity}], duration);
      element.style.opacity = opacity;
      return band;
    }
    function fadeBand(layer, opacity, duration) {
      if (!layer) return;
      const element = layer.element;
      if (duration && element.animate) element.animate([{opacity:getComputedStyle(element).opacity},{opacity}], duration);
      element.style.opacity = opacity;
      if (!opacity) setTimeout(() => element.remove(), duration);
    }
    function speakAt(start, end, color, sentenceStart, sentenceEnd, speaking, reduced, following) {
      const last = speakingTarget;
      if (start < 0 || end <= start) {
        const fadeDuration = reduced ? 0 : 220;
        fadeBand(sentenceLayer, 0, fadeDuration);
        fadeBand(clauseLayer, 0, fadeDuration);
        fadeBand(outgoing, 0, fadeDuration);
        speakingTarget = null;
        setTimeout(() => {
          if (speakingTarget === null) {
            speechOverlay.style.transition = '';
            speechOverlay.style.opacity = '1';
          }
        }, fadeDuration);
        sentenceLayer = clauseLayer = outgoing = null;
        return;
      }
      speakingTarget = {start, end, sentenceStart, sentenceEnd};
      const dim = speaking ? 1 : .45;
      speechOverlay.style.transition = reduced ? '' : 'opacity ' + (speaking ? 180 : 240) + 'ms';
      speechOverlay.style.opacity = dim;
      const sentenceIsClause = sentenceStart === start && sentenceEnd === end;
      if (sentenceIsClause || !sentenceLayer || last.sentenceStart !== sentenceStart || last.sentenceEnd !== sentenceEnd) {
        if (sentenceLayer) sentenceLayer.element.remove();
        sentenceLayer = sentenceIsClause ? null : makeBand(sentenceStart, sentenceEnd, color, .30, reduced ? 0 : 160);
      }
      if (!last || last.start !== start || last.end !== end) {
        if (outgoing) outgoing.element.remove();
        outgoing = clauseLayer;
        fadeBand(outgoing, 0, reduced ? 0 : 120);
        clauseLayer = makeBand(start, end, color, 1, reduced ? 0 : 160);
      }
      if (following && (!last || last.start !== start)) {
        const rect = speechRects(start, end)[0], box = reader.getBoundingClientRect();
        if (rect && rect.left < box.left) reader.scrollBy({left: -reader.clientWidth, behavior: reduced ? 'instant' : 'smooth'});
        else if (rect && rect.right > box.right) reader.scrollBy({left: reader.clientWidth, behavior: reduced ? 'instant' : 'smooth'});
      }
    }
    let narrationRange = null, lastNarrationVisible = null;
    function reportNarrationVisibility() {
      if (!narrationRange) return;
      const viewport = reader.getBoundingClientRect();
      const visible = speechRects(narrationRange.start, narrationRange.end).some(rect =>
        rect.right > viewport.left && rect.left < viewport.right &&
        rect.bottom > viewport.top && rect.top < viewport.bottom
      );
      if (visible !== lastNarrationVisible) {
        lastNarrationVisible = visible;
        ReaderPosition.narrationVisible(location.href, narrationRange.start, visible);
      }
    }
    function observeNarration(start, end) {
      narrationRange = start >= 0 && end > start ? {start, end} : null;
      lastNarrationVisible = null;
      reportNarrationVisibility();
    }
    let narrationVisibilityTimer;
    function redrawSpeech() {
      paintBand(sentenceLayer); paintBand(outgoing); paintBand(clauseLayer);
      if (narrationRange) {
        clearTimeout(narrationVisibilityTimer);
        narrationVisibilityTimer = setTimeout(reportNarrationVisibility, 120);
      }
    }
    reader.addEventListener('scroll', redrawSpeech, {passive:true});
    window.addEventListener('resize', redrawSpeech, {passive:true});
""".trimIndent()
