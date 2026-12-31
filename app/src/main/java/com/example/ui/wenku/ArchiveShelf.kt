package com.example.ui.wenku

import androidx.compose.foundation.layout.widthIn
import com.example.ui.adaptive.rememberWindowPosture
import androidx.compose.foundation.layout.Spacer
import com.example.ui.adaptive.WindowPosture
import com.example.R
import com.example.i18n.readerStringResource
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import com.example.ui.feedback.LocalHapticsEnabled
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowOutward
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImagePainter
import coil.compose.rememberAsyncImagePainter
import com.example.ui.shelf.ShelfCoverPixels
import com.example.data.Book
import com.example.ui.components.pullOutClickable
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin

/**
 * ArchiveFileCarousel 的 Compose 等价实现（重写版）。
 *
 * 逐行对照参考仓库，不再"接近"而是照搬：
 *
 * 1. `archive_shelf_geometry.dart`
 *    - L8  `depthX = .66`, `depthY = -.30`, `rowStep = 2.5`
 *    - L9  `spineFor(w) = (w*.043).clamp(14,18)`
 *    - L10 `pitchFor(w) = spineFor(w) + 11`
 *    - L11 `coverFor(w) = (w*.32).clamp(100,128)`
 *    - L12 `bodyHeight(cover) = (cover-20)*166/118 + 54`
 *    - L13 `footprint = spine + cover*depthX`
 *    - L14 `pullDistance = cover*.84`
 *    - L15 `baseY = -cover*depthY + height*.60 + 12`
 *    - L17 `rowHeight = baseY + height + 60`
 *    - L19 保留抽拉时的弧线；落在台面的书使用同一高度，不让远端超出画布。
 *    - L24 `origin(cover,height,weight) = (-pull*depthX, baseY - pull*depthY - height*.60*lift)`
 *      （`pull = pullDistance*weight*(1.24-.24*weight)`，`lift = w*w*(3-2w)`）
 *
 * 2. `archive_wave.dart` `_WavePose` (L1156-1269)
 *    - L1191 `inkStart = ((index-focus+8)/24).clamp(0,.65)`
 *    - L1192 `inkProgress = Interval(start,start+.35,easeOutCubic)(entrance)`
 *    - L1197 `loadingLift`
 *    - L1204 `focus = count<2 ? 0 : edgeSlots + logicalFocus % count`
 *    - L1209 `poolCount = count<2 || !repeatFill ? count : count + edgeSlots*2`
 *    - L1210 `bookIndex(slot)`
 *    - L1232 `configure`: `edgeSlots = ceil((w/2 + footprint + pull*depthX)/pitch) + 2`
 *    - L1261 `weight = cos(d/1.48 * pi/2)^2`
 *
 * 3. `ArchiveShelfSceneRender.performLayout` (L1438-1471)
 *    - L1459 `start = viewport/2 - footprint/2 + pull*depthX`
 *    - L1466 `x_i = start + i*pitch`，绘制偏移 `x_i - focus*pitch, railY(i)`
 *    - 子盒尺寸 `Size(spine + cover, rowHeight)`；`_BookVolume.height = bodyHeight(cover)`
 *      （archive_wave.dart L259 + L665，不是视口高度）
 *
 * 4. 先按各书实际厚度投射接触阴影，再按槽位升序画实体；书脚沿轨道齐平。
 * 5. 实体、折叠和飞行共用 ShelfVolumeArtist 的精装书模型及同一组光照参数。
 *
 * 6. `archive_spine_title.dart`
 *    - L5 `archiveSpineRuns`（拉丁连排、CJK 单字）
 *    - L31 `fontSize 9, height 1.08, w600`，`runs.take(7)`，超过 7 段补省略号，
 *      拉丁段 > 24 字符截 23 + '…'，整体 `FittedBox(scaleDown)`
 *
 * 7. `archive_design.dart` L14/L17/L22-24：milk #FEFDF8、raised #2D2D2D、圆角 3/4
 *
 * 8. `archive_shelf_loading.dart` L8 `archiveLoadingLift`
 *    `phase = frame/1.7s - lane*.075`; `crest = (1+sin(2pi*phase))/2`;
 *    `lift = -9*crest*crest*remaining`
 *
 * 9. `archive_scroll_simulation.dart`：`e^-4.4t`、`v0/4.4`、
 *    `handoffSpeed = pitch*4`、`k = w^2 = 144`、`d = 2w = 24`、三次落地
 *
 * 每帧只做矩阵/平移 + 已缓存 Path/Paint/Typeface；封面位图每本只光栅化一次。
 */
@Composable
fun ArchiveShelf(
    books: List<Book>,
    onBookClick: (Book) -> Unit,
    modifier: Modifier = Modifier,
    initialIndex: Int? = null,
    showChrome: Boolean = true,
    scopeKey: String = "shelf",
    downloadedComicIds: Set<Int> = emptySet(),
    onManage: ((Book) -> Unit)? = null,
    onShowAll: (() -> Unit)? = null,
    catalogKey: ((Book) -> Pair<String, String>?)? = null,
    registerDragHit: ((((Offset) -> String?)?) -> Unit)? = null,
    dragKey: (Book) -> String = { it.id.toString() },
    dragCover: (String, Rect) -> Unit = { _, _ -> },
) {
    if (books.isEmpty()) return
    val shelfBooks = remember(books) { books.take(60) }
    val context = LocalContext.current
    val density = LocalDensity.current
    val colors = wenkuColors()
    val a11y = rememberWenkuAccessibility()
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val motion = remember { ShelfTravel() }
    val fold = LocalShelfFold.current
    val catalog = com.example.ui.components.LocalCatalogFlights.current
    val latestCatalogKey by rememberUpdatedState(catalogKey)
    val latestOpenBook by rememberUpdatedState(onBookClick)
    val skipEntrance = remember(fold) {
        fold?.active == true || WenkuVolumeFlightBridge.request?.returning == true ||
            catalog?.request?.let { it.returning && it.volume != null } == true
    }
    val tactile by rememberUpdatedState(LocalHapticsEnabled.current)
    fun tick() {
        val now = android.os.SystemClock.uptimeMillis()
        if (tactile && now - motion.lastTick >= 45L) {
            motion.lastTick = now
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }
    val volumes = remember(shelfBooks) { shelfBooks.mapIndexed { index, book -> ShelfVolume.of(index, book) } }
    val coverFonts = rememberShelfCoverFonts()
    val covers = remember(scopeKey, coverFonts) { ShelfCoverStore() }
    val scene = remember(covers) { ShelfScene() }
    val paneVisible = LocalWenkuPaneVisible.current
    // 连点保护：飞行期间不再拿起第二本。
    var openingLocked by remember { mutableStateOf(false) }

    val starting = remember(shelfBooks, initialIndex) {
        // 打开一本书再返回时，必须回到刚才那本：先看调用方给的 index，
        // 再看本作用域的内存（跨重组/跨返回都活着），最后才按最近阅读时间兜底。
        (initialIndex
            ?: ArchiveShelfMemory.indexFor(scopeKey, shelfBooks)
            ?: shelfBooks.indexOf(shelfBooks.maxByOrNull { it.lastReadTime } ?: shelfBooks.first()))
            .coerceIn(0, shelfBooks.lastIndex)
    }
    val logicalFocus = remember { Animatable(starting.toFloat()) }
    val reveal = remember { Animatable(if (a11y.reduceMotion || skipEntrance) 1f else 0f) }
    val frameNanos = remember { mutableStateOf(0L) }

    LaunchedEffect(a11y.reduceMotion) {
        if (a11y.reduceMotion || skipEntrance) {
            reveal.snapTo(1f)
            return@LaunchedEffect
        }
        reveal.snapTo(0f)
        // archive_wave.dart L1197: loadingLift 读的是全局帧时间戳，只有入场期间需要。
        launch {
            while (true) {
                frameNanos.value = withFrameNanos { it }
                if (reveal.value >= 1f) break
            }
        }
        reveal.animateTo(1f, tween(520, easing = LinearEasing))
    }
    // Only clamp when the collection shrinks; never reset the active book on a
    // background DB emission (the shelf must keep the user's swiped position).
    LaunchedEffect(shelfBooks.size, a11y.reduceMotion) {
        motion.job?.cancel()
        logicalFocus.snapTo(wrapFocus(logicalFocus.value, shelfBooks.size))
    }
    // 无限轮播：logicalFocus 可以无限增大/减小（12 后面就是 1、2、3…），
    // 书号一律对 count 取模；这里只把"当前是哪一本"折回 0..count-1。
    val activeIndex by remember(shelfBooks.size) {
        derivedStateOf { floorMod(logicalFocus.value.roundToInt(), shelfBooks.size) }
    }
    // 记住停在哪一本（按作用域分开：书架 / 我喜欢的各记各的），
    // 这样打开阅读器再返回、或切去别的 Tab 再回来，都停在刚才那本。
    LaunchedEffect(scopeKey, activeIndex, shelfBooks.size) {
        shelfBooks.getOrNull(activeIndex)?.let { ArchiveShelfMemory.remember(scopeKey, it.id) }
    }

    val shelfPosture = rememberWindowPosture()
    BoxWithConstraints(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val split = showChrome && shelfPosture == WindowPosture.TABLET_LANDSCAPE && maxWidth >= 760.dp
        val wide = shelfPosture == WindowPosture.TABLET_PORTRAIT || shelfPosture == WindowPosture.FOLDABLE_HINGE
        val viewportWidth = when {
            split -> (maxWidth - 24.dp) * .62f
            wide -> minOf(maxWidth * .92f, 960.dp)
            else -> minOf(maxWidth, METRICS_MAX_VIEWPORT)
        }
        val metrics = remember(viewportWidth, density.density, split) {
            ShelfMetrics.of(viewportWidth.value, density.density, compact = split)
        }
    // Reference rowHeight keeps a 60dp ink band below the shelf; inside this app that band
    // pushes the caption under the dock, so the drawing box keeps the 10px shadow tail plus 12dp.
    val rowHeight = with(density) { (metrics.baseYPx + metrics.bodyPx + 12f * density.density).toDp() }
        val warm = remember(activeIndex, shelfBooks.size, metrics) { shelfWarmWindow(activeIndex, shelfBooks.size, metrics) }
        val nearPixels = ShelfCoverPixels.forDisplay(metrics.coverPx, metrics.bodyPx)
        val farPixels = ShelfCoverPixels.forDisplay(metrics.coverPx, metrics.bodyPx, distant = true)
        // Only the focused book and its two neighbours on either side show a large cover face.
        // Keep a small texture for distant spines and promote it as it reaches the centre.
        val targets = warm.mapIndexed { rank, index ->
            val book = shelfBooks[index]
            val pixels = if (rank < 5) nearPixels else farPixels
            val source = ShelfCoverSource(book.effectiveCoverUri, book.isCoverValid, book.title, book.author, colors.isDark)
            val painter = androidx.compose.runtime.key(book.id, source, pixels) {
                if (covers.ready(book.id, source, pixels)) null else rememberShelfPainter(book, context, pixels)
            }
            // Never read a Compose painter or mutate Coil's drawable on the worker.
            val success = painter?.state as? AsyncImagePainter.State.Success
            val drawable = remember(source, success) {
                success?.result?.drawable?.constantState?.newDrawable(context.resources)?.mutate()
            }
            ShelfCoverTarget(book, source, pixels, drawable)
        }
        // Schedule work separately from draw invalidation. Finishing a texture
        // must not cancel its neighbour's raster pass or wait for that pass to finish.
        var rasterPass by remember(covers) { mutableIntStateOf(0) }
        LaunchedEffect(targets, covers, rasterPass, density.density) {
            val portrait = Density(density.density)
            covers.retain(targets)
            var budget = COVER_RASTER_BUDGET
            for ((book, source, pixels, drawable) in targets) {
                if (budget <= 0) break
                val existing = covers.get(book.id)
                val shrink = existing != null && existing.width > pixels.width * 1.3f
                val ready = covers.ready(book.id, source, pixels)
                if (ready && !shrink) continue
                val placeholder = existing == null || covers.placeholderNeedsResize(book.id, pixels)
                if (drawable == null && !placeholder && !shrink) continue
                val prepared = withContext(Dispatchers.Default) {
                    val raster = rasterizeShelfCover(drawable, pixels.width, pixels.height)
                    val image = raster ?: when {
                        shrink -> android.graphics.Bitmap.createScaledBitmap(
                            existing.asAndroidBitmap(), pixels.width, pixels.height, true
                        ).asImageBitmap()
                        placeholder -> generateShelfCover(
                            title = book.title, author = book.author, tag = book.shelfFormat(),
                            dark = source.dark, widthPx = pixels.width, heightPx = pixels.height,
                            density = portrait, fonts = coverFonts
                        )
                        else -> return@withContext null
                    }
                    Triple(image, dominantEdgeColor(image), raster == null && !ready)
                } ?: continue
                covers.put(book.id, source, prepared.first, prepared.second, prepared.third)
                budget--
            }
            // Release completed painters and pick up anything beyond this frame's budget.
            if (budget < COVER_RASTER_BUDGET) rasterPass++
        }

        val center = metrics.startXPx + metrics.pullPx * METRICS_DEPTH_X

        // 画布在 root 里的位置：飞行落点必须用 root 坐标，不能拿行内坐标直接喂给覆盖层。
        // 普通 FloatArray 而非 state：onGloballyPositioned 在布局阶段写 state 会触发
        // 「布局→重组→布局」死循环（R15 实测：切列表模式直接 ANR），这里只在点击时读。
        val sceneOrigin = remember { FloatArray(2) }
        if (fold != null) {
            androidx.compose.runtime.DisposableEffect(fold, metrics, volumes, colors, covers) {
                var lastGeneration = -1
                var lastX = Float.NaN
                var lastY = Float.NaN
                var lastFocus = Float.NaN
                var window = emptyList<ShelfFoldVolume>()
                val capture: () -> List<ShelfFoldVolume> = sample@{
                    // Alpha-zero layers can skip the first draw. Sample the same live
                    // revision as the rail, even when focus and position are unchanged.
                    val focus = logicalFocus.value
                    val generation = covers.generation
                    if (lastGeneration == generation && lastX == sceneOrigin[0] &&
                        lastY == sceneOrigin[1] && lastFocus == focus) {
                        return@sample window
                    }
                    scene.bind(metrics, volumes, covers, colors)
                    lastGeneration = generation
                    lastX = sceneOrigin[0]
                    lastY = sceneOrigin[1]
                    lastFocus = focus
                    val count = volumes.size
                    val centerIndex = focus.roundToInt()
                    window = (-2..2).map { floorMod(centerIndex + it, count) }.distinct().mapNotNull { index ->
                        val art = scene.artAt(index) ?: return@mapNotNull null
                        metrics.capture(index, focus, count, art, sceneOrigin)
                    }.sortedBy { it.distance }
                    window
                }
                fold.sample = capture
                onDispose { if (fold.sample === capture) fold.sample = null }
            }
        }

        /**
         * 把这本书整本交给根覆盖层：**同一个渲染器、同一条时间轴**，从书架上的斜书
         * 一路画到铺满全屏。书架这边只要在起飞后不再画它，交接处就没有第二个渲染器可言。
         */
        fun launchVolume(book: Book, index: Int): Boolean {
            if (fold?.active == true) return false
            scene.bind(metrics, volumes, covers, colors)
            val art = scene.artAt(index) ?: return false
            // 书架上的静止姿态（行内坐标）→ 换成 root 坐标，覆盖层拿到的第一帧和刚看到的一模一样。
            val source = metrics.capture(index, logicalFocus.value, shelfBooks.size, art, sceneOrigin)
            val restOx = source.x
            val restOy = source.y
            if (latestCatalogKey != null) {
                // A favourite lands on its actual detail cover, not a fullscreen reader.
                val identity = latestCatalogKey?.invoke(book) ?: return false
                catalog?.launch(
                    identity.first, identity.second,
                    androidx.compose.ui.geometry.Rect(restOx, restOy, restOx + art.coverWidth, restOy + art.body),
                    art.cover, source
                )
                return false // Navigate now; the destination supplies its measured target.
            }
            return com.example.ui.wenku.WenkuVolumeFlightBridge.begin(
                bookKey = book.id.toString(),
                bookId = book.id,
                art = art,
                restOx = restOx,
                restOy = restOy,
                restLift = source.restLift,
                onArrive = { latestOpenBook(book) }
            )
        }

        fun openBook(book: Book) {
            if (fold?.acceptsInput == false || catalog?.request?.volume != null) return
            val index = shelfBooks.indexOf(book)
            if (index < 0) {
                latestOpenBook(book)
                return
            }
            ArchiveShelfMemory.remember(scopeKey, book.id)
            if (openingLocked || fold?.active == true || WenkuVolumeFlightBridge.request != null) return
            // 起飞失败（没有封面贴图 / 素材还没准备好 / 减少动效）：直接进阅读器，
            // 不能出现"点了没反应"。
            if (a11y.reduceMotion || !launchVolume(book, index)) {
                latestOpenBook(book)
                return
            }
            openingLocked = true
            scope.launch {
                // 解锁放在飞行结束之后：连点不会把两本书同时拿起来。
                com.example.ui.wenku.WenkuVolumeFlightBridge.awaitIdle(book.id.toString())
                openingLocked = false
            }
        }

        fun centre(target: Int) {
            val count = shelfBooks.size
            if (count < 2) return
            // 无限轮播：同一本书有无数个等价槽位，取离当前焦点最近的那个，
            // 于是"下一本"从最后一本跨到第一本只需要动一格，而不是倒着扫回去。
            val base = floorMod(target, count)
            val k = ((logicalFocus.value - base) / count).roundToInt()
            val destination = base + k * count
            if (abs(logicalFocus.value - destination) < .01f) return
            motion.job?.cancel()
            motion.job = scope.launch {
                if (a11y.reduceMotion) {
                    logicalFocus.snapTo(wrapFocus(destination.toFloat(), count))
                } else {
                    logicalFocus.animateTo(
                        destination.toFloat(),
                        tween(WenkuMotion.ENTER_MS, easing = SHELF_CENTRE_CURVE)
                    )
                    // 动画结束后折回 0 起步，避免焦点数值无限增长。
                    logicalFocus.snapTo(wrapFocus(logicalFocus.value, count))
                }
            }
        }

        fun slotAt(point: Offset): Int? {
            val count = shelfBooks.size
            if (count <= 0) return null
            val focus = metrics.focusOf(logicalFocus.value, count)
            val first = floor(focus - metrics.edgeSlots - 2f).toInt()
            val last = ceil(focus + metrics.edgeSlots + 2f).toInt()
            var hit: Int? = null
            for (slot in first..last) {
                val distance = slot - focus
                val left = metrics.startXPx + distance * metrics.pitchPx + metrics.originX(distance)
                val top = metrics.railY(distance) + metrics.originY(distance) + metrics.coverPx * METRICS_DEPTH_Y
                val right = left + metrics.footprintPx
                val bottom = top + metrics.bodyPx + metrics.coverPx * (-METRICS_DEPTH_Y) + metrics.spinePx * .10f
                if (point.x >= left && point.x <= right && point.y >= top && point.y <= bottom) {
                    if (shelfFrontFraction(distance) >= .5f) return slot
                    hit = slot
                }
            }
            return hit
        }

        if (registerDragHit != null) {
            val latestDragKey by rememberUpdatedState(dragKey)
            val latestDragCover by rememberUpdatedState(dragCover)
            val latestSlot by rememberUpdatedState<(Offset) -> Int?>({ slotAt(it) })
            DisposableEffect(registerDragHit, shelfBooks, metrics) {
                registerDragHit { root ->
                    val point = root - Offset(sceneOrigin[0], sceneOrigin[1])
                    val slot = latestSlot(point)
                    val book = slot?.let { shelfBooks[metrics.bookIndexOf(it, shelfBooks.size)] }
                    if (book == null || fold?.acceptsInput == false || fold?.active == true) null else {
                        val key = latestDragKey(book)
                        val left = sceneOrigin[0] + point.x - metrics.coverPx / 2f
                        val top = sceneOrigin[1] + point.y - metrics.bodyPx / 2f
                        latestDragCover(key, Rect(left, top, left + metrics.coverPx, top + metrics.bodyPx))
                        key
                    }
                }
                onDispose { registerDragHit(null) }
            }
        }

        fun tap(point: Offset) {
            val count = shelfBooks.size
            val focus = metrics.focusOf(logicalFocus.value, count)
            val slot = slotAt(point)
            if (slot == null) {
                val centerX = metrics.startXPx + metrics.pullPx * METRICS_DEPTH_X
                if (count <= 1 || abs(point.x - centerX) <= metrics.coverPx * .42f) {
                    shelfBooks.getOrNull(activeIndex)?.let(::openBook)
                }
                return
            }
            // archive_wave.dart L161 _tap: 命中的就是中心书才打开，否则先滚到中心。
            val bookIndex = metrics.bookIndexOf(slot, count)
            if (abs(slot - focus) < .30f) shelfBooks.getOrNull(bookIndex)?.let(::openBook)
            else centre(bookIndex)
        }

        val scene: @Composable () -> Unit = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(rowHeight)
                    .clipToBounds()
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(rowHeight)
                        .onGloballyPositioned { coordinates ->
                            val origin = coordinates.positionInRoot()
                            sceneOrigin[0] = origin.x
                            sceneOrigin[1] = origin.y
                        }
                        .drawBehind {
                            // Retained tabs stop drawing when hidden. On re-entry bind the
                            // latest artwork even if no gesture or animation is running.
                            if (!paneVisible) return@drawBehind
                            scene.bind(metrics, volumes, covers, colors)
                            // 在**绘制阶段**读飞行状态：进度每帧都变，读在组合里会让整个
                            // 书架每帧重组；读在这里只会让这一块画布重绘。
                            val flight = com.example.ui.wenku.WenkuVolumeFlightBridge.request
                            // CatalogOverlay cannot paint before the destination has a measured face.
                            val flyingFavorite = catalog?.request?.takeIf { it.target != null && !it.dialog }
                                ?.volume?.art?.id
                            scene.painter.draw(
                                scope = this,
                                arts = scene.arts,
                                logicalFocus = logicalFocus.value,
                                entrance = reveal.value,
                                frameNanos = frameNanos.value,
                                reduceMotion = a11y.reduceMotion,
                                flyingBookId = flight?.bookId ?: flyingFavorite,
                                flyingProgress = if (flyingFavorite != null) 1f else WenkuVolumeFlightBridge.progress
                            )
                        }
                )

                // 只暴露当前书与左右邻书，避免 60 个语义节点在拖动时逐帧布局。
                val semanticIndices = remember(activeIndex, shelfBooks.size) {
                    val n = shelfBooks.size
                    if (n <= 1) listOf(0)
                    else listOf(activeIndex, (activeIndex - 1 + n) % n, (activeIndex + 1) % n).distinct()
                }
                semanticIndices.forEach { index ->
                    val book = shelfBooks.getOrNull(index) ?: return@forEach
                    val selectedNow = index == activeIndex
                    Box(
                        modifier = Modifier
                            .shelfSemanticBox(index, logicalFocus, metrics, shelfBooks.size)
                            .semantics {
                                role = Role.Button
                                selected = selectedNow
                                contentDescription =
                                    "《${book.title}》，${book.author.ifBlank { com.example.i18n.AppLocale.t("未知作者") }}${if (selectedNow) com.example.i18n.AppLocale.t("，当前选中") else ""}"
                                if (fold?.acceptsInput == false || fold?.active == true) {
                                    disabled()
                                } else {
                                    onClick(label = com.example.i18n.AppLocale.t("打开")) {
                                        openBook(book)
                                        true
                                    }
                                }
                            }
                    )
                }

                // A real hit-test surface above the painted volumes and the
                // semantics-only nodes. Relying on the parent pointerInput to
                // receive taps here is not reliable inside a lazy scroll host.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(rowHeight)
                        .background(Color.Transparent)
                        .pointerInput(shelfBooks, metrics, scene, a11y.reduceMotion) {
                            val touchSlop = viewConfiguration.touchSlop
                            val densityScale = density.density
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val stopping = motion.job?.isActive == true || logicalFocus.isRunning
                                motion.job?.cancel()
                                var nearest = logicalFocus.value.roundToInt()
                                val tracker = VelocityTracker()
                                tracker.addPosition(down.uptimeMillis, down.position)
                                var horizontal = false
                                var moved = false
                                var cancelled = false
                                var lastX = down.position.x
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (change.isConsumed && !horizontal) {
                                        cancelled = true
                                        break
                                    }
                                    if (!change.pressed) {
                                        tracker.addPosition(change.uptimeMillis, change.position)
                                        break
                                    }
                                    tracker.addPosition(change.uptimeMillis, change.position)
                                    val dx = change.position.x - down.position.x
                                    val dy = change.position.y - down.position.y
                                    if (!horizontal && hypot(dx, dy) > touchSlop) {
                                        moved = true
                                        if (abs(dx) > abs(dy) * 1.2f) {
                                            horizontal = true
                                            lastX = change.position.x - (dx - kotlin.math.sign(dx) * touchSlop)
                                        } else if (abs(dy) >= abs(dx)) {
                                            cancelled = true
                                            break
                                        }
                                    }
                                    if (horizontal) {
                                        val amount = change.position.x - lastX
                                        lastX = change.position.x
                                        change.consume()
                                        // 无限轮播：不夹在 0..last，划到最后一本继续划就是第 1 本。
                                        val next = logicalFocus.value - amount / metrics.pitchPx
                                        if (nearest != next.roundToInt()) {
                                            nearest = next.roundToInt()
                                            tick()
                                        }
                                        scope.launch { logicalFocus.snapTo(next) }
                                    }
                                }
                                if (!moved && !cancelled && stopping) {
                                    val nearestBook = logicalFocus.value.roundToInt().toFloat()
                                    motion.job = scope.launch {
                                        if (!a11y.reduceMotion) logicalFocus.animateTo(nearestBook, WenkuMotion.spring())
                                        logicalFocus.snapTo(wrapFocus(nearestBook, shelfBooks.size))
                                    }
                                } else if (!moved && !cancelled) {
                                    tap(down.position)
                                } else if (horizontal) {
                                    // ⚠️ 符号：拖拽里 `next = focus - amount/pitch`，即"手指往左
                                    // （amount<0）→ 焦点往后翻"。惯性模拟的 position 用的就是
                                    // focus*pitch，所以必须喂**取反后的**手指速度；直接喂
                                    // tracker 的 x 速度会让松手瞬间往反方向甩，表现为
                                    // "怎么划都到不了尽头 / 划一下又被拉回来"。
                                    val velocity = -tracker.calculateVelocity().x
                                    val from = logicalFocus.value
                                    if (a11y.reduceMotion) {
                                        scope.launch { logicalFocus.snapTo(from.roundToInt().toFloat()) }
                                    } else {
                                        val simulation = ShelfScrollSimulation(
                                            position = from * metrics.pitchPx,
                                            velocity = velocity,
                                            pitch = metrics.pitchPx,
                                            minVelocity = 50f * densityScale
                                        )
                                        val target = simulation.target / metrics.pitchPx
                                        val fromPx = from * metrics.pitchPx
                                        val toPx = target * metrics.pitchPx
                                        if (abs(toPx - fromPx) < .01f) {
                                            scope.launch {
                                                logicalFocus.snapTo(wrapFocus(target, shelfBooks.size))
                                            }
                                        } else {
                                            motion.job = scope.launch {
                                                val start = withFrameNanos { it }
                                                do {
                                                    val seconds = (withFrameNanos { it } - start) / 1_000_000_000f
                                                    val value = simulation.x(seconds) / metrics.pitchPx
                                                    if (nearest != value.roundToInt()) {
                                                        nearest = value.roundToInt()
                                                        tick()
                                                    }
                                                    logicalFocus.snapTo(value)
                                                } while (!simulation.isDone(seconds))
                                                logicalFocus.snapTo(wrapFocus(target, shelfBooks.size))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                )
            }

        }
        val caption: @Composable (Modifier) -> Unit = { captionModifier ->
            Column(captionModifier) {
            if (showChrome) {
                ArchiveShelfCaption(
                    book = shelfBooks[activeIndex],
                    isDownloadedComic = shelfBooks[activeIndex].id in downloadedComicIds,
                    index = activeIndex,
                    count = shelfBooks.size,
                    onPrevious = if (shelfBooks.size > 1) {
                        { centre((activeIndex - 1 + shelfBooks.size) % shelfBooks.size) }
                    } else null,
                    onNext = if (shelfBooks.size > 1) {
                        { centre((activeIndex + 1) % shelfBooks.size) }
                    } else null,
                    onOpen = { openBook(shelfBooks[activeIndex]) },
                    tabletop = split,
                    edgeSteps = split || wide,
                    onManage = onManage?.let { manage -> {
                        if (fold?.acceptsInput != false && !openingLocked) manage(shelfBooks[activeIndex])
                    } }
                )
                if (books.size > shelfBooks.size && onShowAll != null) {
                    androidx.compose.material3.TextButton(onClick = onShowAll) {
                        Text(readerStringResource(R.string.shelf_all, shelfBooks.size))
                    }
                }
            }
        }
        }
        if (split) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(viewportWidth)) { scene() }
                Spacer(Modifier.width(24.dp))
                WenkuGlassSurface(
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                    tint = colors.panel.copy(alpha = .96f),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                ) { caption(Modifier.fillMaxWidth()) }
            }
        } else {
            Column(Modifier.width(viewportWidth), horizontalAlignment = Alignment.CenterHorizontally) {
                scene()
                caption(Modifier.fillMaxWidth())
            }
        }

    }
}

private class ShelfTravel {
    var job: Job? = null
    var lastTick = 0L
}

@Composable
private fun ArchiveShelfCaption(
    book: Book,
    isDownloadedComic: Boolean,
    index: Int,
    count: Int,
    onPrevious: (() -> Unit)?,
    onNext: (() -> Unit)?,
    onOpen: () -> Unit,
    onManage: (() -> Unit)?,
    tabletop: Boolean = false,
    edgeSteps: Boolean = false,
) {
    val colors = wenkuColors()
    val str = com.example.i18n.LocalStrings.current
    Column(Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 4.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pullOutClickable(onClick = onOpen)
                .padding(vertical = 8.dp, horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f).padding(end = 10.dp),
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(2.dp)
            ) {
                // app_language.dart:239-369: characters fold one by one (780ms clock, per-char
                // delay Random(hash ^ generation) * .52) instead of a whole-string cross fade.
                WenkuMorphText(
                    text = book.title,
                    style = androidx.compose.ui.text.TextStyle(
                        fontSize = 17.sp,
                        lineHeight = 23.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.ink,
                        fontFamily = com.example.ui.theme.AppFonts.Serif
                    ),
                    maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
                Text(
                    text = buildString {
                        append(book.author.ifBlank { str.t("未知作者") })
                        if (isDownloadedComic) {
                            append(" · " + str.downloadedChapterCount(book.totalChapters))
                        } else if (book.totalChapters > 0) {
                            append(" · " + str.chapters((book.currentChapterIndex + 1).coerceAtMost(book.totalChapters), book.totalChapters))
                        }
                    },
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (onManage != null) {
                com.example.ui.components.AppIconButton(
                    icon = Icons.Filled.MoreHoriz, contentDescription = readerStringResource(R.string.shelf_manage),
                    modifier = Modifier.size(48.dp), onClick = onManage, wenkuSymbol = WenkuSymbol.More
                )
            } else Icon(
                imageVector = Icons.Filled.ArrowOutward,
                contentDescription = null,
                tint = colors.ink.copy(alpha = .82f),
                modifier = Modifier.size(20.dp)
            )
        }
        if (tabletop) {
            WenkuPillButton(str.t("继续阅读"), onClick = onOpen, primary = true,
                modifier = Modifier.fillMaxWidth())
        }
        if (count > 1) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = if (edgeSteps) androidx.compose.foundation.layout.Arrangement.SpaceBetween
                    else androidx.compose.foundation.layout.Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                ShelfStepButton(
                    icon = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                    label = str.t("上一本"),
                    enabled = onPrevious != null,
                    onClick = { onPrevious?.invoke() },
                    wenkuSymbol = WenkuSymbol.ArrowLeft
                )
                Text(
                    text = "%02d / %02d".format(index + 1, count),
                    fontSize = 10.sp,
                    letterSpacing = 1.sp,
                    color = colors.inkSecondary,
                    modifier = Modifier.padding(horizontal = 8.dp)
                )
                ShelfStepButton(
                    icon = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    label = str.t("下一本"),
                    enabled = onNext != null,
                    onClick = { onNext?.invoke() },
                    wenkuSymbol = WenkuSymbol.ArrowRight
                )
            }
        }
    }
}

@Composable
private fun ShelfStepButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    wenkuSymbol: WenkuSymbol? = null
) {
    val colors = wenkuColors()
    com.example.ui.components.AppIconButton(
        icon = icon,
        contentDescription = label,
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .size(48.dp)
            .background(colors.ink.copy(alpha = if (enabled) .06f else .025f), CircleShape),
        tint = colors.ink.copy(alpha = .82f),
        glyphSize = 17.dp,
        wenkuSymbol = wenkuSymbol
    )
}

@Composable
private fun rememberShelfPainter(book: Book, context: android.content.Context, pixels: ShelfCoverPixels): AsyncImagePainter? {
    val model = remember(book.effectiveCoverUri, book.isCoverValid) {
        val uri = book.effectiveCoverUri
        when {
            uri.isNullOrBlank() -> null
            uri.startsWith("content://") -> android.net.Uri.parse(uri)
            // 「我喜欢的」是在线收藏，封面是远程 URL：ArchiveShelf 现在两个板块共用，
            // 这里必须认 http(s)，否则收藏 3D 书架全是空白书脊。
            uri.startsWith("http://") || uri.startsWith("https://") -> uri
            // 收藏板块的本地缩略图是**裸路径**（`/data/data/…/thumb.jpg`），
            // 而 Book.isCoverValid 只对数据库里的本地书有意义 —— 收藏是运行时拼出来的
            // Book，这个字段天然是 false。过去这里直接判死，收藏 3D 书架就全变空白纸卡。
            else -> {
                val path = if (uri.startsWith("file://")) uri.substring(7) else uri
                java.io.File(path)
            }
        }
    }
    if (model == null) return null
    val request = remember(model, pixels, context) { pixels.request(context, model) }
    return rememberAsyncImagePainter(request)
}

// ---------------------------------------------------------------------------
// geometry — archive_shelf_geometry.dart 1:1
// ---------------------------------------------------------------------------

private const val METRICS_DEPTH_X = .66f
private const val METRICS_DEPTH_Y = -.16f
private const val METRICS_ROW_STEP = 2.5f
private const val METRICS_RADIUS = 1.48f
private val METRICS_MAX_VIEWPORT = 520.dp
private val SHELF_CENTRE_CURVE = CubicBezierEasing(.2f, 1.06f, .35f, 1f)

/** 平滑起停（smoothstep）：0 处导数为 0，动画第一帧不会有速度跳变。 */
private fun smoothStep(t: Float): Float {
    val x = t.coerceIn(0f, 1f)
    return x * x * (3f - 2f * x)
}

/** 全部字段 px（= Dart logical px × density），比例与常量完全一致。 */
internal class ShelfMetrics(
    val density: Float,
    val viewportPx: Float,
    val spinePx: Float,
    val pitchPx: Float,
    val coverPx: Float,
    val bodyPx: Float,
    val baseYPx: Float,
    val rowHeightPx: Float,
    val footprintPx: Float,
    val pullPx: Float,
    val startXPx: Float,
    val edgeSlots: Int
) {
    companion object {
        fun of(widthDp: Float, density: Float, compact: Boolean = false): ShelfMetrics {
            val spine = (widthDp * .043f).coerceIn(14f, 18f)
            // A desktop display bay should show individual books, not repeated rows
            // of indistinguishable spines. Touch, drawing and return use this same pitch.
            val pitch = if (compact) com.example.ui.shelf.shelfDisplayPitch(widthDp) else spine + 11f
            val cover = (widthDp * .32f).coerceIn(100f, if (compact) 109f else 128f)
            val body = (cover - 20f) * 166f / 118f + 54f
            val baseY = -cover * METRICS_DEPTH_Y + body * .60f + 12f
            val rowHeight = baseY + body + 60f
            val footprint = spine + cover * METRICS_DEPTH_X
            val pull = cover * .84f
            // _WavePose.configure (archive_wave.dart L1238): edgeSlots 由视口算，
            // 小库也不缩减 —— 缩减会露出书架两端，看起来像一面白墙。
            val edgeSlots = ceil((widthDp / 2f + footprint + pull * METRICS_DEPTH_X) / pitch)
                .toInt() + 2
            val start = widthDp / 2f - footprint / 2f + pull * METRICS_DEPTH_X
            return ShelfMetrics(
                density = density,
                viewportPx = widthDp * density,
                spinePx = spine * density,
                pitchPx = pitch * density,
                coverPx = cover * density,
                bodyPx = body * density,
                baseYPx = baseY * density,
                rowHeightPx = rowHeight * density,
                footprintPx = footprint * density,
                pullPx = pull * density,
                startXPx = start * density,
                edgeSlots = edgeSlots
            )
        }
    }

    // Only moving volumes follow the old curved pull-out arc. Applying it to the
    // resting row added up to 39.55dp on the right, clipping the feet in a 12dp apron.
    fun railY(distance: Float, lift: Float = liftAt(distance)): Float =
        (distance * METRICS_ROW_STEP + distance * distance * .45f) * density * lift

    /** archive_wave.dart L1261: `cos(d / 1.48 * pi/2)^2`。 */
    fun weight(distance: Float): Float {
        val d = abs(distance)
        if (d >= METRICS_RADIUS) return 0f
        val value = cos(d / METRICS_RADIUS * (PI / 2).toFloat())
        return value * value
    }

    private fun pullOf(distance: Float): Float {
        val w = weight(distance)
        return pullPx * w * (1.24f - .24f * w)
    }

    fun liftAt(distance: Float): Float = smoothStep(weight(distance))

    fun originX(distance: Float): Float = -pullOf(distance) * METRICS_DEPTH_X

    fun originY(distance: Float, lift: Float = liftAt(distance)): Float =
        baseYPx - pullOf(distance) * METRICS_DEPTH_Y - bodyPx * .60f * lift

    fun focusOf(logicalFocus: Float, count: Int): Float =
        if (count < 2) 0f else edgeSlots + logicalFocus

    /**
     * 槽位 → 书号。**无限轮播**：取模回绕，12 的右边接回 1、2、3…
     *
     * 这样任何槽位都有书，滑到最后一本继续滑就是第 1 本 —— 和初版一致。
     * 焦点书永远在中央，由 [focusOf] 保证。
     */
    fun bookIndexOf(slot: Int, count: Int): Int =
        if (count < 2) 0 else floorMod(slot - edgeSlots, count)
}

/** 取模到 `0 until count`（负数也落到正区间）。 */
private fun floorMod(value: Int, count: Int): Int {
    if (count <= 0) return 0
    val result = value % count
    return if (result < 0) result + count else result
}

/** 把无限增长的焦点折回 `0 until count`；小数部分保留，渲染对 ±count 平移不变。 */
private fun wrapFocus(value: Float, count: Int): Float {
    if (count <= 0) return 0f
    val result = value % count
    return if (result < 0f) result + count else result
}

/**
 * archive_wave.dart L1191/L1197/L1232 —— `_WavePose` 的入场与滚动物理。
 */
private fun inkStartOf(distance: Float): Float = ((distance + 8f) / 24f).coerceIn(0f, .65f)

private fun inkProgressOf(entrance: Float, start: Float): Float {
    val end = start + .35f
    val t = entrance.coerceIn(0f, 1f)
    if (t <= start) return 0f
    if (t >= end) return 1f
    return WenkuMotion.ease.transform((t - start) / (end - start))
}

/** archive_shelf_loading.dart L8，返回 px。 */
private fun loadingLiftPx(frameNanos: Long, distance: Float, remaining: Float, density: Float): Float {
    if (remaining <= 0f) return 0f
    val phase = frameNanos / 1_700_000_000f - distance * .075f
    val crest = (1f + sin((phase * (2f * PI.toFloat())))) / 2f
    return -9f * crest * crest * remaining * density
}

// ---------------------------------------------------------------------------
// scroll simulation — archive_scroll_simulation.dart
// ---------------------------------------------------------------------------

private const val SHELF_DRAG_RATE = 4.4f
private const val SHELF_OMEGA = 12f

/**
 * `ArchiveScrollSimulation`：先惯性（v0 以 e^-4.4t 衰减，位移 v0/4.4），
 * 再三次落地；无方向释放时用 k=omega^2=144、damping=2*omega=24 的临界阻尼。
 */
private class ShelfScrollSimulation(
    private val position: Float,
    velocity: Float,
    private val pitch: Float,
    minVelocity: Float
) {
    private val speed = abs(velocity)
    private val directional = speed >= minVelocity
    private val release = if (directional) velocity else 0f
    val target: Float
    private val coastDuration: Float
    private val handoffPosition: Float
    private val handoffVelocity: Float
    private val landingDuration: Float

    init {
        var destination = ((position + release / SHELF_DRAG_RATE) / pitch).roundToInt() * pitch
        if (directional && (destination - position) * release.sign < speed / SHELF_OMEGA) {
            val runway = position + release / SHELF_OMEGA
            destination = (if (release > 0f) ceil(runway / pitch) else floor(runway / pitch)) * pitch
        }
        target = destination
        val handoffSpeed = pitch * 4f
        coastDuration = if (speed > handoffSpeed && directional) ln(speed / handoffSpeed) / SHELF_DRAG_RATE else 0f
        handoffPosition = coastX(coastDuration)
        handoffVelocity = coastV(coastDuration)
        landingDuration = if (directional) 3f * (target - handoffPosition) / handoffVelocity else 0f
    }

    private fun coastX(time: Float): Float =
        position + (release / SHELF_DRAG_RATE) * (1f - exp(-SHELF_DRAG_RATE * time))

    private fun coastV(time: Float): Float = release * exp(-SHELF_DRAG_RATE * time)

    fun x(time: Float): Float {
        if (landingDuration == 0f) return springX(time)
        if (time < coastDuration) return coastX(time)
        val remaining = (1f - (time - coastDuration) / landingDuration).coerceIn(0f, 1f)
        return target - (target - handoffPosition) * remaining * remaining * remaining
    }

    private fun springX(time: Float): Float {
        val delta = position - target
        if (delta == 0f) return target
        return target + (delta + SHELF_OMEGA * delta * time) * exp(-SHELF_OMEGA * time)
    }

    private fun springV(time: Float): Float {
        val delta = position - target
        return -SHELF_OMEGA * SHELF_OMEGA * delta * time * exp(-SHELF_OMEGA * time)
    }

    fun isDone(time: Float): Boolean {
        if (landingDuration == 0f) {
            return abs(x(time) - target) < .01f && abs(springV(time)) < .1f
        }
        return time >= coastDuration + landingDuration
    }

    fun durationSeconds(): Float {
        val step = 1f / 240f
        var time = step
        while (time < 2f) {
            if (isDone(time)) return time
            time += step
        }
        return 2f
    }
}

// ---------------------------------------------------------------------------
// volume data — archive_spine_title.dart / archive_design.dart
// ---------------------------------------------------------------------------

/** archive_spine_title.dart L5：拉丁连排、CJK 单字。 */
private fun archiveSpineRuns(title: String): List<SpineRun> {
    val runs = ArrayList<SpineRun>(title.length.coerceAtMost(16))
    val latin = StringBuilder()
    fun flush() {
        val text = latin.toString().trim()
        if (text.isNotEmpty()) runs += SpineRun(text, true)
        latin.setLength(0)
    }
    var start = 0
    while (start < title.length) {
        val code = title.codePointAt(start)
        val end = start + Character.charCount(code)
        if (code in 0x20..0x7e) latin.append(title[start]) else {
            flush()
            runs += SpineRun(title.substring(start, end), false)
        }
        start = end
    }
    flush()
    return runs
}

internal class ShelfVolume private constructor(
    val id: Int,
    val title: String,
    val number: String,
    val coverCode: String,
    val coverUri: String?,
    val fileCode: String,
    val runs: List<SpineRun>,
    val truncated: Boolean,
    /** 全书章数：厚度映射的唯一真实来源（0 = 不知道，按 id 稳定兜底）。 */
    val chapters: Int
) {
    companion object {
        fun of(index: Int, book: Book): ShelfVolume {
            val ordinal = index + 1
            val all = archiveSpineRuns(book.title)
            val runs = all.take(7).map { run ->
                if (run.latin && run.text.length > 24) SpineRun(run.text.take(23) + "…", true) else run
            }
            return ShelfVolume(
                id = book.id,
                title = book.title,
                number = ordinal.toString().padStart(2, '0'),
                coverCode = "NO." + ordinal.toString().padStart(3, '0'),
                coverUri = book.effectiveCoverUri,
                // 负 id = 「我喜欢的」映射条目（见 HomeScreen 的 favShelfBooks），书脊编号用 FAV-。
                fileCode = (if (book.id < 0) "FAV-" else "WK-") + kotlin.math.abs(book.id).toString().padStart(5, '0'),
                runs = runs,
                truncated = all.size > 7,
                chapters = book.totalChapters
            )
        }
    }
}

// ---------------------------------------------------------------------------
// cover bitmaps
// ---------------------------------------------------------------------------

/**
 * 每本书一张"封面面像素"：真实封面按封面比例中心裁切，或由 [generateShelfCover]
 * 生成。3D 书、飞行贴图、阅读器落点共用同一张，颜色与纸质不会三处不一致。
 */
private data class ShelfCoverSource(
    val uri: String?, val valid: Boolean, val title: String, val author: String, val dark: Boolean,
)

private data class ShelfCoverTarget(
    val book: Book, val source: ShelfCoverSource, val pixels: ShelfCoverPixels, val drawable: android.graphics.drawable.Drawable?,
)

private class ShelfCoverStore {
    private data class Entry(val source: ShelfCoverSource, val image: ImageBitmap, val tint: Int, val placeholder: Boolean)
    private val entries = HashMap<Int, Entry>()
    // Main thread only. Publish alongside each mutation: another Coil result can
    // cancel the producer at the next suspension after a successful put.
    var generation by mutableIntStateOf(0)
        private set

    fun get(bookId: Int): ImageBitmap? = entries[bookId]?.image
    // A tap or draw can race the asynchronous retain/decode pass after a Room update.
    // Never offer the preceding version's image or spine, even for that first frame.
    fun imageOf(volume: ShelfVolume): ImageBitmap? =
        entries[volume.id]?.takeIf { it.source.uri == volume.coverUri }?.image
    fun tintOf(volume: ShelfVolume): Int? =
        entries[volume.id]?.takeIf { it.source.uri == volume.coverUri }?.tint

    fun ready(id: Int, source: ShelfCoverSource, pixels: ShelfCoverPixels): Boolean {
        val entry = entries[id] ?: return false
        return !entry.placeholder && entry.source == source &&
            entry.image.width >= pixels.width && entry.image.height >= pixels.height
    }

    fun placeholderNeedsResize(id: Int, pixels: ShelfCoverPixels): Boolean =
        entries[id]?.let { it.placeholder && (it.image.width < pixels.width || it.image.height < pixels.height) } == true

    fun retain(targets: List<ShelfCoverTarget>) {
        val visible = targets.associateBy { it.book.id }
        val oldSize = entries.size
        val iterator = entries.iterator()
        while (iterator.hasNext()) {
            val (id, entry) = iterator.next()
            val target = visible[id]
            if (target == null || entry.source != target.source) {
                iterator.remove()
            }
        }
        if (entries.size != oldSize) generation++
    }

    fun put(bookId: Int, source: ShelfCoverSource, image: ImageBitmap, tint: Int, placeholder: Boolean) {
        entries[bookId] = Entry(source, image, tint, placeholder)
        generation++
    }
}

/**
 * **会被真正画到屏幕上的书号**，按"离焦点由近到远"排序，用于预光栅化封面。
 *
 * 之前这里是死板的 `active ± 5`：而一行里真正画出来的是 `focus ± (edgeSlots + 2)` 个槽位
 * （411dp 屏上是 18 个槽位、屏幕上同时能看到 18 本），12 本书会**全部**出现在屏幕里。
 * 于是落在 ±5 之外的那本永远拿不到封面贴图，`drawVolume` 只能填 `fallbackTint`，
 * 其中 1/3 的 id 会拿到深蓝灰 —— 用户看到的就是"中间书右边某一本变成了黑封面"。
 * 退出阅读器再回来时最明显：那时以刚读完的那本为中心，±5 的窗口刚好把某一本挤出去。
 */
private fun shelfWarmWindow(active: Int, count: Int, metrics: ShelfMetrics): List<Int> {
    if (count <= 0) return emptyList()
    val result = LinkedHashSet<Int>(count.coerceAtMost(24))
    val reach = metrics.edgeSlots + 2
    val cull = metrics.coverPx * 1.8f
    // 由近到远：0、+1、-1、+2、-2 …（近处的书先补，远处即使这一轮没补到也看不出）
    for (step in 0..reach) {
        for (d in if (step == 0) intArrayOf(0) else intArrayOf(step, -step)) {
            val x = metrics.startXPx + d * metrics.pitchPx + metrics.originX(d.toFloat())
            if (x > metrics.viewportPx + cull) continue
            if (x + metrics.footprintPx < -cull) continue
            result.add(floorMod(active + d, count))
            if (result.size >= count) return result.toList()
        }
    }
    return result.toList()
}

/** 每轮组合最多光栅化几本封面：18 本一次画完会在切书那一帧掉十几毫秒。 */
private const val COVER_RASTER_BUDGET = 6

// ---------------------------------------------------------------------------
// painting
// ---------------------------------------------------------------------------

/**
 * 没有封面贴图时的兜底书脊/封面色。**必须是纸色系**：
 * 以前这里会给 1/3 的书 `#3F4A56` 深蓝灰，只要那本书的贴图晚到一帧，
 * 画出来就是一整块"黑封面"。宁可像一本空白纸书，也不要像一块黑砖。
 */
private fun fallbackTint(volume: ShelfVolume): Int = when (abs(volume.id) % 4) {
    0 -> 0xFFEFE9DC.toInt()
    1 -> 0xFFD9C9AE.toInt()
    2 -> 0xFFC9C2B4.toInt()
    else -> 0xFFDCD3C2.toInt()
}

/** 打开一本书之后，回到书架要停在它身上 —— 按作用域记住最后停下的那本。 */
internal object ArchiveShelfMemory {
    private val focus = HashMap<String, Int>()

    fun remember(scope: String, bookId: Int) {
        focus[scope] = bookId
    }

    fun indexFor(scope: String, books: List<Book>): Int? {
        val id = focus[scope] ?: return null
        val index = books.indexOfFirst { it.id == id }
        return if (index >= 0) index else null
    }
}

/** 某一本书"离焦点最近的那个副本"的槽位号（无限轮播里同一本有多份）。 */
private fun shelfSlotOf(metrics: ShelfMetrics, logicalFocus: Float, count: Int, index: Int): Float {
    if (count <= 1) return 0f
    val focus = metrics.focusOf(logicalFocus, count)
    val base = metrics.edgeSlots + index
    val k = ((focus - base) / count.toFloat()).roundToInt()
    return (base + k * count).toFloat()
}

/** The elevated book must own its overlap before it moves to the root overlay. Both
 * candidates have zero foreground contribution at the drag midpoint; no z-order pop. */
internal fun shelfFrontFraction(distance: Float): Float =
    smoothStep((.5f - abs(distance)) / .25f)

private fun shelfDepthDim(distance: Float): Float =
    ((abs(distance) - 1.2f) / 4f).coerceIn(0f, 1f) * .08f

private fun shelfOcclusion(lift: Float, nextLift: Float): Float =
    (1f - max(lift, nextLift)).coerceIn(0f, 1f)

/** Freeze exactly the slot geometry and light seen on the rail. The circular rail
 * continues past the five near-field books, so even its last captured book has a neighbour. */
private fun ShelfMetrics.capture(
    index: Int, focus: Float, count: Int, art: ShelfVolumeArt, sceneOrigin: FloatArray,
): ShelfFoldVolume {
    val distance = shelfSlotOf(this, focus, count, index) - focusOf(focus, count)
    val lift = liftAt(distance)
    return ShelfFoldVolume(
        index, distance, art,
        x = sceneOrigin[0] + (startXPx + distance * pitchPx + originX(distance)),
        y = sceneOrigin[1] + (railY(distance, lift) + originY(distance, lift)),
        restLift = lift,
        restOcclusion = shelfOcclusion(lift, liftAt(distance + 1f)),
        restDim = shelfDepthDim(distance),
    )
}

/** Mutable only for the duration of one synchronous artist.draw; never escapes to a flight. */
private class RailDrawPose : ShelfDrawPose by RESTING_VOLUME_POSE {
    override var ox = 0f
    override var oy = 0f
    override var alpha = 1f
    override var lift = 0f
    override var shadowStrength = 0f
    override var rightOcclusion = 0f
    override var dim = 0f
}

private class ShelfScene {
    private var metrics: ShelfMetrics? = null
    private var volumes: List<ShelfVolume>? = null
    lateinit var painter: ShelfScenePainter
        private set
    var arts: List<ShelfVolumeArt> = emptyList()
        private set
    private var artGeneration: Int = -1

    fun bind(
        metrics: ShelfMetrics,
        volumes: List<ShelfVolume>,
        covers: ShelfCoverStore,
        colors: WenkuColors,
    ) {
        val generation = covers.generation
        val reusePainter = this.metrics === metrics && painter.palette.isDark == colors.isDark
        if (reusePainter && this.volumes === volumes && this.artGeneration == generation) return
        this.metrics = metrics
        this.volumes = volumes
        this.artGeneration = generation
        if (!reusePainter) painter = ShelfScenePainter(metrics, ShelfPalette(colors, metrics.density))
        // 每本书的绘制素材（封面贴图 / 主色 / 厚度 / 材质）在 bind 时定下来：
        // 书架每帧只做矩阵变换，覆盖层拿到的是同一份 art 去画飞行中的那一本。
        arts = volumes.map { volume -> artFor(volume, metrics, covers, painter.palette) }
    }

    /** 覆盖层起飞时用：把某一本的绘制素材交出去（和书架上画的那份是同一份数据）。 */
    fun artAt(bookIndex: Int): ShelfVolumeArt? = arts.getOrNull(bookIndex)

    private fun artFor(
        volume: ShelfVolume,
        metrics: ShelfMetrics,
        covers: ShelfCoverStore,
        palette: ShelfPalette
    ): ShelfVolumeArt {
        val heightScale = volumeHeightScale(volume.id)
        return ShelfVolumeArt(
            id = volume.id,
            coverWidth = metrics.coverPx,
            body = metrics.bodyPx * heightScale,
            thickness = volumeThicknessPx(volume.chapters, volume.id, metrics.density),
            topInset = metrics.bodyPx * (1f - heightScale),
            tint = covers.tintOf(volume) ?: fallbackTint(volume),
            material = volumeMaterial(volume.id, volume.title.length),
            cover = covers.imageOf(volume),
            number = volume.number,
            fileCode = volume.fileCode,
            runs = volume.runs,
            truncated = volume.truncated,
            palette = palette,
            unit = metrics.density
        )
    }
}

/** Geometry and paint live across cover revisions, but no book or decoded bitmap is retained here. */
internal class ShelfScenePainter(private val metrics: ShelfMetrics, val palette: ShelfPalette) {
    private val artist = ShelfVolumeArtist()
    private val contact = ShelfContactShadow()
    private val table = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pose = RailDrawPose()

    // floor(focus - edges - 2) through ceil(focus + edges + 2), both inclusive.
    private val slots = metrics.edgeSlots * 2 + 6
    private val slotIndices = IntArray(slots)
    private val slotX = FloatArray(slots)
    private val slotY = FloatArray(slots)
    private val slotInk = FloatArray(slots)
    private val slotLift = FloatArray(slots)

    init {
        val baseline = metrics.baseYPx + metrics.bodyPx
        val clear = withAlpha(palette.shadow, 0f)
        table.shader = LinearGradient(
            0f, baseline + metrics.coverPx * METRICS_DEPTH_Y - 6f * metrics.density,
            0f, baseline + 12f * metrics.density,
            intArrayOf(clear, withAlpha(palette.shadow, if (palette.isDark) .14f else .035f), clear),
            floatArrayOf(0f, .69f, 1f), Shader.TileMode.CLAMP
        )
    }

    fun draw(
        scope: DrawScope,
        arts: List<ShelfVolumeArt>,
        logicalFocus: Float,
        entrance: Float,
        frameNanos: Long,
        reduceMotion: Boolean,
        /** 正在被"拿起来"的那本：它的**最近副本**不在书架上画（覆盖层在同一个坐标上画它）。 */
        flyingBookId: Int?,
        flyingProgress: Float
    ) {
        val count = arts.size
        if (count <= 0) return
        val width = scope.size.width
        val focus = metrics.focusOf(logicalFocus, count)
        val first = floor(focus - metrics.edgeSlots - 2f).toInt()
        val last = ceil(focus + metrics.edgeSlots + 2f).toInt()
        if (last < first) return
        val cull = metrics.coverPx * 1.8f
        val entranceValue = if (reduceMotion) 1f else entrance
        // The shelf owns p=0; after that the overlay alone draws the floating book.
        val hideFlying = flyingBookId != null &&
            flyingProgress > com.example.ui.wenku.WenkuVolumeFlightBridge.HANDOFF_P

        scope.drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            var n = 0
            // Pass 1. Stage, then footprints at their fixed positions on the rail.
            table.alpha = (255f * entranceValue.coerceIn(0f, 1f)).roundToInt()
            native.drawRect(0f, 0f, width, scope.size.height, table)
            for (slot in first..last) {
                val distance = slot - focus
                // 注意：参考的 _floor 用的是 _offset（x_i - focus*pitch, railY），
                // 不含 _origin —— 影子固定在地面，书被拉出/抬起时不动。
                val restX = metrics.startXPx + distance * metrics.pitchPx
                val ox = restX + metrics.originX(distance)
                if (ox > width + cull || ox + metrics.footprintPx < -cull) continue
                val lift = metrics.liftAt(distance)
                val restY = metrics.railY(distance, lift)
                val oy = restY + metrics.originY(distance, lift)
                val ink = if (reduceMotion) 1f else {
                    inkProgressOf(entranceValue, inkStartOf(distance))
                }
                if (ink <= .01f) continue
                val art = arts[metrics.bookIndexOf(slot, count)]
                slotLift[n] = lift
                slotIndices[n] = slot
                slotX[n] = ox
                slotInk[n] = ink
                slotY[n] = oy + if (reduceMotion) 0f else {
                    loadingLiftPx(frameNanos, distance, 1f - ink, metrics.density)
                }
                n++
                contact.draw(
                    native, palette, restX, restY + metrics.baseYPx + metrics.bodyPx,
                    art.thickness, pose.skew, art.coverWidth * METRICS_DEPTH_X,
                    art.coverWidth * METRICS_DEPTH_Y, lift, ink,
                )
            }
            // ---- 实体：按槽位升序（左邻在后、右邻在前），这是静止时的遮挡关系 ----
            // 被拿起来的那本由覆盖层画，并且画在所有书之上 —— 它已经被"拿出手"了。
            var hiddenEntry = -1
            if (hideFlying) {
                var bestDistance = Float.MAX_VALUE
                for (index in 0 until n) {
                    val bookIndex = metrics.bookIndexOf(slotIndices[index], count)
                    if (arts[bookIndex].id != flyingBookId) continue
                    val slotDistance = abs(slotIndices[index] - focus)
                    if (slotDistance < bestDistance) {
                        bestDistance = slotDistance
                        hiddenEntry = index
                    }
                }
            }
            var front = -1
            var fraction = 0f
            for (index in 0 until n) {
                if (index == hiddenEntry) continue
                val promote = shelfFrontFraction(slotIndices[index] - focus)
                if (promote > 0f) {
                    front = index
                    fraction = promote
                    if (promote == 1f) continue
                }
                drawSlot(native, arts, focus, index, n, hiddenEntry, 1f, 1f - promote)
            }
            // Lifted volumes clear their neighbours. Outside a narrow drag transition
            // the selected volume is drawn just once, with exactly the flight's z order.
            if (front >= 0) drawSlot(native, arts, focus, front, n, hiddenEntry, fraction, 1f)
        }
    }

    private fun drawSlot(
        canvas: android.graphics.Canvas, arts: List<ShelfVolumeArt>, focus: Float,
        index: Int, n: Int, hiddenEntry: Int, opacity: Float, cast: Float,
    ) {
        val next = index + 1
        pose.ox = slotX[index]
        pose.oy = slotY[index]
        pose.alpha = slotInk[index] * opacity
        pose.lift = slotLift[index]
        pose.shadowStrength = pose.lift * cast
        pose.dim = shelfDepthDim(slotIndices[index] - focus)
        pose.rightOcclusion = if (next < n && next != hiddenEntry &&
            slotIndices[next] == slotIndices[index] + 1
        ) shelfOcclusion(pose.lift, slotLift[next]) else 0f
        artist.draw(canvas, arts[metrics.bookIndexOf(slotIndices[index], arts.size)], pose)
    }
}

private fun withAlpha(color: Int, alpha: Float): Int {
    val a = (android.graphics.Color.alpha(color) * alpha).roundToInt().coerceIn(0, 255)
    return (color and 0x00ffffff) or (a shl 24)
}

private fun Modifier.shelfSemanticBox(
    index: Int,
    logicalFocus: Animatable<Float, androidx.compose.animation.core.AnimationVector1D>,
    metrics: ShelfMetrics,
    count: Int
): Modifier = layout { measurable, constraints ->
    val widthPx = metrics.footprintPx.roundToInt()
    val heightPx = (metrics.bodyPx + metrics.coverPx * (-METRICS_DEPTH_Y)).roundToInt()
    val placeable = measurable.measure(
        constraints.copy(
            minWidth = widthPx,
            maxWidth = widthPx,
            minHeight = heightPx,
            maxHeight = heightPx
        )
    )
    layout(widthPx, heightPx) {
        val focus = metrics.focusOf(logicalFocus.value, count)
        // 无限轮播：同号书在前后各有一份，取离焦点最近的那一份当语义盒。
        val base = metrics.edgeSlots + index
        val slot = if (count <= 1) 0 else {
            val k = ((focus - base) / count.toFloat()).roundToInt()
            base + k * count
        }
        val distance = slot - focus
        val left = (metrics.startXPx + distance * metrics.pitchPx + metrics.originX(distance)).roundToInt()
        val top = (metrics.railY(distance) + metrics.originY(distance) + metrics.coverPx * METRICS_DEPTH_Y).roundToInt()
        placeable.place(left, top)
    }
}
