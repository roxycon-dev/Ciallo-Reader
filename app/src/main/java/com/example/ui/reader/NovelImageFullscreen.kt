package com.example.ui.reader

import com.example.i18n.tr
import com.example.data.Book
import com.example.data.CoverTarget
import com.example.ui.cover.CoverSource
import com.example.ui.cover.LocalBookCoverEditor
import com.example.ui.cover.artworkSource

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onGloballyPositioned
import com.example.ui.components.GalleryFlight
import com.example.ui.components.LocalCatalogFlights
import com.example.ui.components.fullCoverBounds
import com.example.ui.components.liveCover
import com.example.ui.wenku.fitWenkuCover
import kotlin.math.abs
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.core.graphics.drawable.toBitmap
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.navArgument
import coil.ImageLoader
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.example.ui.components.AppToast
import com.example.ui.components.dismissPaperPage
import com.example.ui.components.openPaperPage
import com.example.ui.components.paperComposable
import com.example.ui.components.PullOutDialog
import com.example.ui.components.PullOutVisibility
import com.example.ui.components.rememberPaperClose
import com.example.ui.wenku.WenkuIconButton
import com.example.ui.wenku.WenkuMotion
import com.example.ui.wenku.WenkuSymbol
import com.example.ui.wenku.WenkuTextButton
import com.example.ui.wenku.rememberWenkuAccessibility
import com.example.ui.wenku.wenkuColors
import com.example.ui.wenku.wenkuPagePart
import java.io.File
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

internal fun NavController.openCoverGallery(cover: String, bookTitle: String, title: String) {
    openPaperPage("cover_gallery/${Uri.encode(cover)}/${Uri.encode(bookTitle)}/${Uri.encode(title)}")
}

internal fun NavGraphBuilder.coverGalleryDestination(navController: NavController) {
    paperComposable(
        "cover_gallery/{cover}/{bookTitle}/{title}",
        navController,
        arguments = listOf("cover", "bookTitle", "title").map { key ->
            navArgument(key) { type = NavType.StringType }
        },
        revealContent = true,
    ) { entry ->
        val context = LocalContext.current
        val request = remember(entry, context) {
            ImageRequest.Builder(context).data(entry.arguments?.getString("cover")).build()
        }
        val host = LocalCatalogFlights.current
        val gallery = host?.gallery?.takeIf { it.url == entry.arguments?.getString("cover") }
        DisposableEffect(host, gallery) {
            onDispose {
                if (gallery != null && !gallery.returning) host?.discardGallery(gallery)
            }
        }
        val close: () -> Unit = {
            if (navController.currentBackStackEntry == entry && navController.previousBackStackEntry != null) {
                if (gallery != null && host?.gallery === gallery && gallery.beginReturn()) {
                    navController.popBackStack()
                } else {
                    if (gallery != null) host?.discardGallery(gallery)
                    navController.dismissPaperPage()
                }
            }
        }
        androidx.activity.compose.BackHandler(onBack = close)
        CoverImageGallery(
            title = entry.arguments?.getString("title").orEmpty(),
            bookTitle = entry.arguments?.getString("bookTitle").orEmpty(),
            request = request,
            onBack = close,
            gallery = gallery,
        )
    }
}

@Composable
fun NovelImageFullscreenViewer(
    path: String,
    onDismiss: () -> Unit,
    request: ImageRequest? = null,
    book: Book? = null,
    sourceId: String? = null,
    comicId: String? = null,
) {
    val context = LocalContext.current
    val imageLoader = LocalContext.current.imageLoader
    var bitmap by remember(path, request) { mutableStateOf<Bitmap?>(null) }
    var loading by remember(path, request) { mutableStateOf(true) }
    var retry by remember(path, request) { mutableIntStateOf(0) }
    LaunchedEffect(path, request, retry) {
        if (request != null) {
            val result = imageLoader.execute(request.newBuilder().size(2048).allowHardware(false).build())
            bitmap = (result as? SuccessResult)?.drawable?.toBitmap()
        } else {
            bitmap = withContext(Dispatchers.IO) {
                runCatching {
                    if (path.startsWith("epzip:")) {
                        NovelInlineImages.NovelImageCache.decodeEpubImage(path, 2048)
                    } else {
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeFile(path, bounds)
                        var sample = 1
                        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 2048) sample *= 2
                        BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
                    }
                }.getOrNull()
            }
        }
        loading = false
    }

    val editor = LocalBookCoverEditor.current
    val target = book?.takeIf { it.id > 0 }?.let { CoverTarget.Shelf(it) }
    val remote = request?.data?.toString()?.let { Uri.parse(it).scheme in setOf("https", "http") } == true
    val authorized = target != null && request == null && editor.canOpen(target)
    val source by com.example.ui.components.rememberKeyedAsyncState<CoverSource?>(
        null, path, book?.id, book?.filePath, authorized,
    ) {
        if (book != null && authorized) {
            value = withContext(Dispatchers.IO) { artworkSource(context.filesDir, book, path) }
        }
    }
    val local = source
    val displayed = bitmap
    val applyCover: (() -> Unit)? = when {
        displayed == null -> null
        local != null && target != null && editor.canOpen(target) -> ({
            onDismiss()
            editor.open(target, local)
        })
        remote && !sourceId.isNullOrBlank() && !comicId.isNullOrBlank() &&
            editor.canOpenOnline(sourceId, comicId) -> ({
            // Keep the already decoded illustration; do not issue a second authenticated request.
            onDismiss()
            editor.openOnline(sourceId, comicId, CoverSource.image { displayed })
        })
        else -> null
    }
    ImageGalleryDialog(onDismiss) { close ->
        ArchiveImageGallery(
            title = tr("章节插图"),
            bitmap = bitmap,
            loading = loading,
            onBack = close,
            onSetCover = applyCover,
            onRetry = { retry++ },
            onSave = {
                if (request != null) {
                    val image = (imageLoader.execute(
                        request.newBuilder().size(coil.size.Size.ORIGINAL).allowHardware(false).build()
                    ) as? SuccessResult)?.drawable?.toBitmap()
                    image != null && writeGalleryImage(context, "novel_img", "image/png") {
                        image.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                } else {
                    val bytes = if (path.startsWith("epzip:")) {
                        NovelInlineImages.NovelImageCache.readEpubImageBytes(path)
                    } else {
                        File(path).readBytes()
                    }
                    bytes != null && writeGalleryImage(context, "novel_img", "image/jpeg") {
                        it.write(bytes)
                        true
                    }
                }
            },
        )
    }
}

@Composable
internal fun CoverImageGallery(
    title: String,
    bookTitle: String,
    request: ImageRequest,
    imageLoader: ImageLoader = LocalContext.current.imageLoader,
    onBack: () -> Unit,
    gallery: GalleryFlight? = null,
) {
    val context = LocalContext.current
    var retry by remember(request) { mutableIntStateOf(0) }
    var bitmap by remember(request, retry) { mutableStateOf<Bitmap?>(null) }
    var loading by remember(request, retry) { mutableStateOf(true) }
    LaunchedEffect(request, imageLoader, retry) {
        val preview = request.newBuilder().size(2048).allowHardware(false).build()
        val result = imageLoader.execute(preview)
        bitmap = (result as? SuccessResult)?.drawable?.toBitmap()
        loading = false
    }
    ArchiveImageGallery(
        title = title,
        bitmap = bitmap,
        loading = loading,
        onBack = onBack,
        onRetry = { retry++ },
        onSave = {
            val full = request.newBuilder().size(coil.size.Size.ORIGINAL).allowHardware(false).build()
            val image = (imageLoader.execute(full) as? SuccessResult)?.drawable?.toBitmap()
            image != null && writeGalleryImage(context, bookTitle, "image/png") {
                image.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        },
        cover = true,
        gallery = gallery,
    )
}

@Composable
internal fun ImageGalleryDialog(
    onDismiss: () -> Unit,
    content: @Composable (onBack: () -> Unit) -> Unit,
) {
    val visibility = remember { MutableTransitionState(false).apply { targetState = true } }
    val dismiss = rememberPaperClose(visibility, onDismiss)
    val close = { dismiss {} }
    PullOutDialog(
        animateContent = false,
        lifecycleState = visibility,
        onDismissRequest = close,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        PullOutVisibility(visibleState = visibility) { content(close) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ArchiveImageGallery(
    title: String,
    bitmap: Bitmap?,
    loading: Boolean,
    onBack: () -> Unit,
    onSave: suspend () -> Boolean,
    onSetCover: (() -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
    cover: Boolean = false,
    gallery: GalleryFlight? = null,
) {
    val colors = wenkuColors()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var showTools by remember { mutableStateOf(true) }
    Scaffold(
        containerColor = colors.paper,
        bottomBar = {
            if (showTools && onSetCover != null) {
                Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp), contentAlignment = Alignment.Center) {
                    WenkuTextButton(
                        tr("设为书架封面"), onSetCover, enabled = !saving,
                        wenkuSymbol = WenkuSymbol.Book,
                    )
                }
            }
        },
        topBar = {
            if (showTools) CenterAlignedTopAppBar(
                expandedHeight = 52.dp,
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.paper),
                navigationIcon = {
                    WenkuIconButton(Icons.AutoMirrored.Filled.ArrowBack, "返回", onBack, tint = colors.ink)
                },
                title = {
                    Column(Modifier.wenkuPagePart(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(title, style = MaterialTheme.typography.titleSmall, color = colors.ink)
                        Text("IMAGE / 1 OF 1", style = MaterialTheme.typography.labelSmall, color = colors.inkSecondary)
                    }
                },
                actions = {
                    WenkuIconButton(
                        Icons.Filled.Download,
                        if (saving) tr("正在保存图片") else tr("保存图片"),
                        onClick = {
                            if (!saving && bitmap != null) {
                                saving = true
                                scope.launch {
                                    try {
                                        val saved = withContext(Dispatchers.IO) {
                                            try { onSave() } catch (error: Exception) {
                                                if (error is kotlinx.coroutines.CancellationException) throw error
                                                false
                                            }
                                        }
                                        AppToast.makeText(context, if (saved) tr("已保存到相册") else tr("保存图片失败"), Toast.LENGTH_SHORT).show()
                                    } finally {
                                        saving = false
                                    }
                                }
                            }
                        },
                        tint = colors.ink,
                        enabled = bitmap != null && !saving,
                        wenkuSymbol = WenkuSymbol.Download,
                    )
                },
            )
        },
    ) { padding ->
        Box(
            Modifier.fillMaxSize().then(if (cover) Modifier.padding(padding) else Modifier.safeDrawingPadding()),
            contentAlignment = Alignment.Center
        ) {
            // Keep the original decoded face under the flight. Replacing it must neither reset
            // a live pinch nor reveal a second stationary copy beneath a moving cover.
            val preview = gallery?.source?.image.liveCover()?.asAndroidBitmap()
            val display = if (preview != null && (loading || gallery?.moving == true)) preview else bitmap
            when {
                display != null -> ZoomableGalleryImage(
                    display,
                    contentDescription = title,
                    initialScale = if (cover) .9f else 1f,
                    maxScale = if (cover) 5f else 6f,
                    doubleTapScale = if (cover) 2f else 2.5f,
                    onTap = if (cover) onBack else ({ showTools = !showTools }),
                    onSwipeClose = onBack,
                    gallery = gallery,
                )
                loading -> CircularProgressIndicator(color = colors.ink)
                else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(tr("图片读取失败"), color = colors.inkSecondary)
                    if (onRetry != null) WenkuTextButton(tr("重试"), onRetry, wenkuSymbol = WenkuSymbol.Refresh)
                }
            }
        }
    }
}

/** Downward distance alone must not defeat a deliberate flick back into the page. */
internal fun galleryShouldClose(distance: Float, speed: Float, height: Float, density: Float): Boolean {
    if (!distance.isFinite() || !speed.isFinite() || height <= 0f || density <= 0f) return false
    return speed > -900f * density && (
        distance >= min(height * .20f, 132f * density) ||
            distance >= 24f * density && speed >= 900f * density
        )
}

internal fun galleryDragScale(drag: Float, height: Float): Float =
    1f - .26f * (drag / height.coerceAtLeast(1f)).coerceIn(0f, 1f)

internal fun galleryImageBounds(
    viewport: Rect, bitmap: Size, scale: Float, offset: Offset, drag: Float,
): Rect {
    val fit = fitWenkuCover(viewport, bitmap)
    val size = fit.size * (scale * galleryDragScale(drag, viewport.height))
    val center = viewport.center + offset + Offset(0f, drag)
    return Rect(center - Offset(size.width / 2f, size.height / 2f), size)
}

@Composable
private fun ZoomableGalleryImage(
    bitmap: Bitmap,
    contentDescription: String,
    initialScale: Float,
    maxScale: Float,
    doubleTapScale: Float,
    onTap: (() -> Unit)?,
    onSwipeClose: (() -> Unit)?,
    gallery: GalleryFlight?,
) {
    val reduceMotion = rememberWenkuAccessibility().reduceMotion
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val tap by rememberUpdatedState(onTap)
    val close by rememberUpdatedState(onSwipeClose)
    val scale = remember(gallery ?: bitmap) { mutableFloatStateOf(initialScale) }
    val translation = remember(gallery ?: bitmap) { mutableStateOf(Offset.Zero) }
    val drag = remember(gallery) { mutableFloatStateOf(0f) }
    var springBack by remember(gallery) { mutableStateOf<Job?>(null) }
    var viewportBounds by remember(gallery) { mutableStateOf<Rect?>(null) }
    val latestBitmap by rememberUpdatedState(bitmap)
    fun publishBounds() {
        val frame = viewportBounds ?: return
        if (gallery == null || gallery.returning || latestBitmap.isRecycled) return
        gallery.target = galleryImageBounds(
            frame, Size(latestBitmap.width.toFloat(), latestBitmap.height.toFloat()),
            scale.floatValue, translation.value, drag.floatValue
        )
        if (!gallery.moving && gallery.image?.asAndroidBitmap() !== latestBitmap) {
            gallery.image = latestBitmap.asImageBitmap()
        }
    }
    // The toolbar, system Back and a tap must reverse from the *actual* panned/zoomed rectangle.
    LaunchedEffect(gallery, gallery?.moving, bitmap, viewportBounds) {
        if (gallery != null) snapshotFlow {
            Triple(scale.floatValue, translation.value, drag.floatValue)
        }.collect { publishBounds() }
    }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var settle by remember { mutableStateOf<Job?>(null) }
    fun bound(offset: Offset, atScale: Float): Offset {
        val fit = min(viewport.width.toFloat() / bitmap.width, viewport.height.toFloat() / bitmap.height)
        val maxX = max(0f, (bitmap.width * fit * atScale - viewport.width) / 2f)
        val maxY = max(0f, (bitmap.height * fit * atScale - viewport.height) / 2f)
        return Offset(offset.x.coerceIn(-maxX, maxX), offset.y.coerceIn(-maxY, maxY))
    }
    Box(
        Modifier.fillMaxSize().clipToBounds()
            .onSizeChanged {
                viewport = it
                translation.value = bound(translation.value, scale.floatValue)
            }
            .onGloballyPositioned { if (gallery != null) viewportBounds = it.fullCoverBounds() }
            .then(if (onSwipeClose == null) Modifier else Modifier.pointerInput(gallery, reduceMotion) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    if (scale.floatValue > initialScale + .01f || gallery?.moving == true) return@awaitEachGesture
                    val tracker = VelocityTracker()
                    tracker.addPosition(down.uptimeMillis, down.position)
                    var owning = false
                    var released = false
                    var travel = 0f
                    var velocity = 0f
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val point = event.changes.singleOrNull() ?: break // pinch belongs to transform
                        if (point.id != down.id || point.isConsumed) break
                        tracker.addPosition(point.uptimeMillis, point.position)
                        val delta = point.position - down.position
                        if (!owning) {
                            if (!point.pressed) break
                            if (delta.getDistance() < viewConfiguration.touchSlop) continue
                            if (delta.y <= abs(delta.x) || scale.floatValue > initialScale + .01f) break
                            springBack?.cancel()
                            settle?.cancel()
                            owning = true
                        }
                        point.consume()
                        travel = (delta.y - viewConfiguration.touchSlop).coerceIn(0f, size.height.toFloat())
                        if (!reduceMotion) drag.floatValue = travel
                        if (!point.pressed) {
                            released = true
                            velocity = tracker.calculateVelocity().y
                            break
                        }
                    }
                    if (!owning) return@awaitEachGesture
                    if (released && galleryShouldClose(travel, velocity, size.height.toFloat(), density)) {
                        publishBounds()
                        gallery?.velocity = (velocity / size.height.coerceAtLeast(1)).coerceIn(-4f, 12f)
                        close?.invoke()
                    } else if (!reduceMotion) {
                        springBack = scope.launch {
                            Animatable(drag.floatValue).animateTo(
                                0f, spring(dampingRatio = .88f, stiffness = 390f), initialVelocity = velocity
                            ) { drag.floatValue = value.coerceAtLeast(0f) }
                            drag.floatValue = 0f
                        }
                    }
                }
            })
            .pointerInput(bitmap) {
                detectTransformGestures { centroid, pan, zoom, _ ->
                    settle?.cancel()
                    val current = scale.floatValue
                    val next = (current * zoom).coerceIn(if (initialScale < 1f) .25f else 1f, maxScale)
                    val focal = centroid - Offset(size.width / 2f, size.height / 2f)
                    translation.value = bound(focal - (focal - translation.value) * (next / current) + pan, next)
                    scale.floatValue = next
                }
            }
            .pointerInput(bitmap, reduceMotion, onTap != null) {
                detectTapGestures(
                    onTap = if (onTap != null) ({ tap?.invoke() }) else null,
                    onDoubleTap = { point ->
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        settle?.cancel()
                        val fromScale = scale.floatValue
                        val fromOffset = translation.value
                        val toScale = if (kotlin.math.abs(fromScale - initialScale) > .05f) initialScale else doubleTapScale
                        val focal = point - Offset(size.width / 2f, size.height / 2f)
                        val toOffset = bound(focal - (focal - fromOffset) * (toScale / fromScale), toScale)
                        if (reduceMotion) {
                            scale.floatValue = toScale
                            translation.value = toOffset
                        } else {
                            settle = scope.launch {
                                Animatable(0f).animateTo(1f, tween(140, easing = WenkuMotion.ease)) {
                                    scale.floatValue = fromScale + (toScale - fromScale) * value
                                    translation.value = fromOffset + (toOffset - fromOffset) * value
                                }
                            }
                        }
                    },
                )
            },
    ) {
        Image(
            bitmap = remember(bitmap) { bitmap.asImageBitmap() },
            contentDescription = contentDescription,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                val dy = if (reduceMotion) 0f else drag.floatValue
                val zoom = scale.floatValue * galleryDragScale(dy, size.height)
                scaleX = zoom
                scaleY = zoom
                translationX = translation.value.x
                translationY = translation.value.y + dy
                alpha = if (gallery?.moving == true) 0f else 1f
            },
            contentScale = ContentScale.Fit,
        )
    }
}

private fun writeGalleryImage(
    context: Context,
    title: String,
    mimeType: String,
    write: (OutputStream) -> Boolean,
): Boolean {
    val prefix = title.map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '_' }
        .joinToString("").take(70).ifBlank { "ciallo" }
    val extension = if (mimeType == "image/png") "png" else "jpg"
    val name = "${prefix}_${System.currentTimeMillis()}.$extension"
    val album = "Ciallo Reader"
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, mimeType)
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$album")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }) ?: return false
        var saved = false
        try {
            if (resolver.openOutputStream(uri)?.use(write) != true) return false
            saved = resolver.update(uri, ContentValues().apply {
                put(MediaStore.Images.Media.IS_PENDING, 0)
            }, null, null) > 0
            return saved
        } finally {
            if (!saved) resolver.delete(uri, null, null)
        }
    }
    val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), album)
    if (!dir.isDirectory && !dir.mkdirs()) return false
    val file = File(dir, name)
    var saved = false
    try {
        saved = file.outputStream().use(write)
        if (saved) android.media.MediaScannerConnection.scanFile(context, arrayOf(file.path), arrayOf(mimeType), null)
        return saved
    } finally {
        if (!saved) file.delete()
    }
}
