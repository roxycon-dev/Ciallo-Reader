package com.example.god

import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.graphics.SolidColor
import com.example.ui.theme.AppFonts
import androidx.compose.ui.graphics.drawscope.withTransform
import com.example.i18n.tr


import com.example.ui.components.PullOutButton
import com.example.ui.components.PullOutTextButton
import com.example.ui.components.PullOutIconButton
import com.example.ui.components.PullOutAlertDialog
import com.example.ui.components.pullOutClickable
import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.InfiniteTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.ImageLoader
import com.example.ui.components.BottomSheetEntrance
import com.example.ui.components.ScrimEntrance
import com.example.ui.components.filmGrain
import com.example.ui.components.iridescentBorder
import com.example.ui.components.radialGlassScrim
import me.trishiraj.shadowglow.consistentShadow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/* ══════════════ 亚克力面板（与全 App 弹层同一套视觉词汇） ══════════════ */

/**
 * 神回的虹彩棱镜描边配色：由金调三色 + 珍珠白高光组成。
 *
 * 用 `rememberCrystalPrismColors` 那套「主色调相 ±32°」的算法会算出绿/紫，
 * 与神回的金色身份冲突；这里改为在金调内部做色散（浅金→金→深金→珍珠白），
 * 既保留亚克力折光质感，又不引入无关色相。
 */
@Composable
fun rememberGodPrismColors(darkTheme: Boolean): List<Color> {
    val gold = GodGold.goldGradient(darkTheme)
    return remember(gold) {
        listOf(gold[0], gold[1], Color(0xFFEAF5F8), gold[2], gold[1], gold[0])
    }
}

/**
 * 神回亚克力面板。
 *
 * **为什么不继续用 Haze 真毛玻璃**：
 * 1. 默认预设是 CURL，阅读页主体是 GLSurfaceView —— Haze 的 `haze()` 会把这层
 *    内容录进 Compose GraphicsLayer 采样，正是项目明令禁止的「Surface 合成异常」
 *    （神回窗口一弹出就开始采样 → 闪退，2026-09-29 已修过一次）；
 * 2. 视觉上也不搭：全 App 的弹层/面板是 `acrylicPanel` 那套亚克力词汇，
 *    单独一块 Haze 玻璃像是另一个 App 里搬来的。
 *
 * 这里逐层复刻 `acrylicPanel`：双层 consistentShadow（金调环境光 + 黑色接触影）
 * → 裁剪 → 半透明基底 → 顶棱抛光聚光带 → 金调对角光束 → 噪点 → 虹彩描边
 * → 水晶倒角。金调用作环境光/光束的着色，保留神回身份。
 */
@Composable
fun Modifier.godAcrylicPanel(
    shape: Shape,
    darkTheme: Boolean,
    surfaceAlpha: Float = 0.74f,
): Modifier {
    val gold = GodGold.goldGradient(darkTheme)
    val prism = rememberGodPrismColors(darkTheme)
    val surface = MaterialTheme.colorScheme.surface
    // 不用"一块平铺半透明面"：上实下虚的微渐变 + 底部一丝金调，
    // 面板才有从光源方向被照到的层次，否则在浅背景上是一块发灰的板
    val opacity = surfaceAlpha.coerceIn(.94f, 1f)
    val bodyGradient = Brush.verticalGradient(
        listOf(
            surface.copy(alpha = (opacity + 0.03f).coerceAtMost(1f)),
            surface.copy(alpha = opacity),
            surface.copy(alpha = opacity - 0.02f),
        ),
    )
    return this
        .consistentShadow(
            elevation = 34.dp,
            shape = shape,
            ambientColor = gold[1].copy(alpha = 0.16f),
            spotColor = gold[2].copy(alpha = 0.20f),
        )
        .consistentShadow(
            elevation = 10.dp,
            shape = shape,
            ambientColor = Color.Black.copy(alpha = 0.16f),
            spotColor = Color.Black.copy(alpha = 0.22f),
        )
        .clip(shape)
        .background(bodyGradient)
        .drawBehind {
            // 125° 对角镜面光束 + 底部金调微晕染
            drawRect(
                brush = Brush.linearGradient(
                    listOf(
                        Color.White.copy(alpha = 0.16f),
                        Color.White.copy(alpha = 0.04f),
                        Color.Transparent,
                        gold[0].copy(alpha = 0.05f),
                        gold[1].copy(alpha = 0.07f),
                    ),
                    start = Offset(0f, 0f),
                    end = Offset(size.width, size.height),
                )
            )
        }
        .filmGrain(alpha = 0.03f)
        .iridescentBorder(shape = shape, colors = prism, width = 0.8.dp, alpha = 0.30f)
}

/* ══════════════ 神回窗口 ══════════════ */

private const val TITLE_MAX = 30
private const val NOTE_MAX = 500
private const val SHEET_HEIGHT_FRACTION = 0.92f

/**
 * 神回窗口（占屏约 90%）。
 *
 * 做成**自定义 Sheet**而不是 ModalBottomSheet：ModalBottomSheet 走 Popup 子窗口，
 * 背后内容不受控；自绘 Sheet 与阅读页同处一棵图层树，转场与遮罩节奏才能和
 * 全 App 的弹层一致。表面材质用 [godAcrylicPanel]（与 AcrylicDialog /
 * AcrylicBottomOverlay 同一套亚克力词汇），不再单独依赖 Haze 采样。
 */
@Composable
fun GodMomentSheet(
    request: GodMomentRequest,
    existing: GodMomentEntity?,
    viewModel: GodMomentViewModel,
    remoteLoader: ImageLoader? = null,
    onDismiss: () -> Unit,
    onSaved: (GodMomentEntity) -> Unit,
) {
    com.example.ui.feedback.ProvideMotionIfUnhosted {
        com.example.ui.components.PullOutInlineOverlay(onDismiss) { dismissPaper ->
            GodEditor(request, existing, viewModel, remoteLoader, dismissPaper, onSaved)
        }
    }
}

@Composable
private fun GodEditor(
    request: GodMomentRequest,
    existing: GodMomentEntity?,
    viewModel: GodMomentViewModel,
    remoteLoader: ImageLoader?,
    dismissPaper: () -> Unit,
    onSaved: (GodMomentEntity) -> Unit,
) {
    val finishPaper = com.example.ui.components.LocalOverlayClose.current
    val savedAfterPaper: (GodMomentEntity) -> Unit = { entity -> finishPaper { onSaved(entity) } }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val reduce = rememberReduceMotion()
    val dark = godIsDark()
    val editing = existing != null

    /* ── 表单状态（旋转/进程重建不丢） ──
       coverSource / crop 是自定义对象，rememberSaveable 无法直接存 —— 用它们的
       序列化 tag 作为唯一真值（String 可存），读取时解析回来。 */
    var coverSourceTag by rememberSaveable {
        mutableStateOf(
            (existing?.source ?: CoverSource.ComicPage(request.initialPageIndex.coerceAtLeast(0))).toTag(),
        )
    }
    // 局部变量不能带 getter —— 直接每次重组时从 tag 解析（解析是纯函数、成本可忽略）
    val coverSource: CoverSource = parseCoverSource(coverSourceTag)
    fun setCoverSource(s: CoverSource) { coverSourceTag = s.toTag() }

    var cropTag by rememberSaveable { mutableStateOf((existing?.crop ?: CropParams.DEFAULT).toTag()) }
    val crop: CropParams = CropParams.parse(cropTag)
    fun setCrop(c: CropParams) { cropTag = c.toTag() }

    var rating by rememberSaveable {
        mutableFloatStateOf((existing?.rating ?: 5f).coerceIn(GOD_RATING_MIN, GOD_RATING_MAX))
    }
    var titleCustom by rememberSaveable { mutableStateOf(existing?.titleIsCustom ?: false) }
    var titleText by rememberSaveable {
        mutableStateOf(if (titleCustom) (existing?.title ?: "") else "")
    }
    var note by rememberSaveable { mutableStateOf(existing?.note ?: "") }

    val defaultTitle = "${request.bookTitle} 第${request.chapterNumber}话"
    val shownTitle = if (titleCustom && titleText.isNotBlank()) titleText else defaultTitle

    // 来源变化的同一帧就换掉状态容器，旧请求/旧合成结果不能冒充新页。
    var coverRetry by remember(coverSourceTag) { mutableIntStateOf(0) }
    var sourceBitmap by remember(coverSourceTag, coverRetry, request.pages, existing?.coverPath) { mutableStateOf<Bitmap?>(null) }
    var preview by remember(coverSourceTag, sourceBitmap, crop) { mutableStateOf<Bitmap?>(null) }
    var previewPending by remember(coverSourceTag, sourceBitmap, crop) { mutableStateOf(sourceBitmap != null) }
    var loadingCover by remember(coverSourceTag, coverRetry, request.pages, existing?.coverPath) { mutableStateOf(true) }
    var showCrop by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var burst by remember { mutableStateOf(false) }
    var confirmClose by remember { mutableStateOf(false) }

    /* ── 载入当前封面来源（后台线程解码） ──
       从详情页编辑时没有页列表（图片未加载）→ 退化为直接以已合成封面作为底图，
       仍可"从相册选择"与裁剪（裁剪的是已合成封面，尺寸恒定不会错）。 */
    LaunchedEffect(coverSource, coverRetry, request.pages, existing?.coverPath, remoteLoader) {
        loadingCover = true
        val bmp = withContext(Dispatchers.Default) {
            when (val s = coverSource) {
                is CoverSource.ComicPage -> {
                    val ref = request.pages.getOrNull(s.pageIndex)
                        ?: request.pages.firstOrNull()
                    if (ref != null) GodCoverEngine.loadPage(context, ref, GodCoverEngine.DECODE_MAX_EDGE, remoteLoader)
                    else existing?.coverPath?.let {
                        GodCoverEngine.loadPage(context, GodPageRef(id = "saved", source = it, remote = false))
                    }
                }
                is CoverSource.Album -> GodCoverEngine.loadUri(context, android.net.Uri.parse(s.uri))
                is CoverSource.NovelExcerpt -> null
            }
        }
        sourceBitmap = bmp
        loadingCover = false
    }

    /* ── 预览合成（450×600，保证拖动裁剪时流畅） ── */
    LaunchedEffect(coverSourceTag, sourceBitmap, crop) {
        val src = sourceBitmap ?: return@LaunchedEffect
        preview = try {
            withContext(Dispatchers.Default) {
                val cropped = GodCoverEngine.applyCrop(src, crop)
                try {
                    GodCoverEngine.compose(cropped, GodCoverEngine.PREVIEW_W, GodCoverEngine.PREVIEW_H)
                } finally {
                    if (cropped !== src) cropped.recycle()
                }
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        previewPending = false
    }

    /* ── 相册（Photo Picker，无需权限） ── */
    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri == null) {
            Toast.makeText(context, tr("未选择图片"), Toast.LENGTH_SHORT).show()
        } else {
            setCoverSource(CoverSource.Album(uri.toString()))
            setCrop(CropParams.DEFAULT)
        }
    }

    val dirty = remember(existing, request.initialPageIndex, rating, titleCustom, titleText, note, coverSource, crop) {
        val base = existing
        if (base == null) {
            rating != 5f || titleCustom || note.isNotBlank() || crop != CropParams.DEFAULT ||
                coverSource != CoverSource.ComicPage(request.initialPageIndex.coerceAtLeast(0))
        } else {
            rating != base.rating || titleCustom != base.titleIsCustom ||
                titleText != (if (base.titleIsCustom) base.title else "") ||
                note != base.note || coverSource.toTag() != base.coverSource || crop.toTag() != base.cropParams
        }
    }

    androidx.activity.compose.BackHandler(enabled = dirty || saving) {
        if (!saving) confirmClose = true
    }
    fun doSave() {
        val source = sourceBitmap ?: return
        if (saving || loadingCover) return
        saving = true
        // Snapshot all editor fields before yielding. The same crop must be
        // reflected in the image and its persisted metadata.
        val now = System.currentTimeMillis()
        val entity = GodMomentEntity(
            id = existing?.id ?: 0L,
            contentType = request.contentType.code,
            bookId = request.bookId,
            chapterId = request.chapterId,
            bookTitle = request.bookTitle,
            chapterTitle = request.chapterTitle,
            chapterNumber = request.chapterNumber,
            title = if (titleCustom) titleText else defaultTitle,
            titleIsCustom = titleCustom,
            rating = rating,
            note = note,
            coverSource = coverSource.toTag(),
            cropParams = crop.toTag(),
            createdAt = existing?.createdAt ?: now,
            updatedAt = now,
        )
        scope.launch {
            val saved = try {
                viewModel.repository.saveWithCover(entity, source)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                saving = false
                throw cancelled
            } catch (_: Exception) {
                saving = false
                Toast.makeText(context, tr("保存失败，请重试"), Toast.LENGTH_SHORT).show()
                return@launch
            }
            burst = true
            try {
                if (!reduce) kotlinx.coroutines.delay(620)
                savedAfterPaper(saved)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                burst = false
                saving = false
                throw cancelled
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // 背景遮罩：改用全 App 弹层同款的径向聚光遮罩（中心亮四周暗），
        // 不再是"一块均匀的黑布"，面板像被聚光灯打在立牌上
        ScrimEntrance {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .radialGlassScrim()
                    .pullOutClickable(
                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                        indication = null,
                    ) {
                        if (!saving) {
                            if (dirty) confirmClose = true else dismissPaper()
                        }
                    },
            )
        }

        // Sheet 表面：底部面板入场（淡入 + iOS 弹簧上推），面板走亚克力词汇
        val shape = RoundedCornerShape(
            topStart = GodMotion.SHEET_CORNER.dp,
            topEnd = GodMotion.SHEET_CORNER.dp,
        )
        BottomSheetEntrance(modifier = Modifier.align(Alignment.BottomCenter)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(SHEET_HEIGHT_FRACTION)
                // 键盘弹出：整张 Sheet 平滑上移，输入框与吸底栏都不被遮挡
                .imePadding()
                .godAcrylicPanel(shape = shape, darkTheme = dark),
        ) {
            // 下拉把手：与底部弹层同规格（44×5 胶囊），拖拽时轻微变金
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(width = 44.dp, height = 5.dp)
                        .clip(RoundedCornerShape(50))
                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.24f)),
                )
            }

            Box(modifier = Modifier.weight(1f)) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp),
            ) {
                // ① 标题
                GodSheetBlock(index = 0, reduce = reduce) {
                    GodSheetTitle(
                        editing = editing,
                        reduce = reduce,
                        dark = dark,
                        bookTitle = request.bookTitle,
                        chapterTitle = request.chapterTitle,
                    )
                }

                Spacer(Modifier.height(14.dp))
                // ② 封面
                GodSheetBlock(index = 1, reduce = reduce) {
                    GodCoverSection(
                        preview = preview,
                        loading = loadingCover || previewPending,
                        pages = request.pages,
                        selected = (coverSource as? CoverSource.ComicPage)?.pageIndex ?: -1,
                        albumSelected = coverSource is CoverSource.Album,
                        initialPage = request.initialPageIndex,
                        remoteLoader = remoteLoader,
                        reduce = reduce,
                        onPickPage = page@ { idx ->
                            if (saving) return@page
                            if (coverSource == CoverSource.ComicPage(idx) && !loadingCover && sourceBitmap == null) coverRetry++
                            setCoverSource(CoverSource.ComicPage(idx))
                            setCrop(CropParams.DEFAULT)
                        },
                        onPickAlbum = album@ {
                            if (saving) return@album
                            runCatching {
                                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            }.onFailure {
                                Toast.makeText(context, tr("无法打开相册"), Toast.LENGTH_SHORT).show()
                            }
                        },
                        onCrop = {
                            if (!saving && sourceBitmap != null) showCrop = true
                            else Toast.makeText(context, tr("封面尚未就绪"), Toast.LENGTH_SHORT).show()
                        },
                    )
                }

                Spacer(Modifier.height(18.dp))
                // ③ 评分
                GodSheetBlock(index = 2, reduce = reduce) {
                    GodFormSection(number = "01", title = tr("为这一话打分"), caption = tr("半星也能准确表达喜欢的程度")) {
                        GodStarRating(
                            rating = rating,
                            onRatingChange = { if (!saving) rating = it },
                            reduceMotion = reduce,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                Spacer(Modifier.height(18.dp))
                // ④ 名称
                GodSheetBlock(index = 3, reduce = reduce) {
                    GodFormSection(number = "02", title = tr("留下它的名字"), caption = tr("留空时自动使用书名和章节号")) {
                        GodTitleField(
                            value = if (titleCustom) titleText else "",
                            placeholder = defaultTitle,
                            custom = titleCustom,
                            onValueChange = change@ { raw ->
                                if (saving) return@change
                                val v = raw.take(TITLE_MAX)
                                titleText = v
                                // 清空 = 放弃自定义 → 自动回退默认标题
                                titleCustom = v.isNotBlank()
                            },
                            onResetDefault = reset@ {
                                if (saving) return@reset
                                titleCustom = false
                                titleText = ""
                            },
                        )
                    }
                }

                Spacer(Modifier.height(18.dp))
                // ⑤ 随笔
                GodSheetBlock(index = 4, reduce = reduce) {
                    GodFormSection(number = "03", title = tr("这一刻的想法"), caption = tr("写给下次重读的自己")) {
                        GodNoteField(
                            value = note,
                            onValueChange = { if (!saving) note = it.take(NOTE_MAX) },
                            dark = dark,
                        )
                    }
                }

                // 底部多留一段：滚到底时内容不被渐隐带吃掉
                Spacer(Modifier.height(34.dp))
            }
            }

            // ⑥ 吸底操作栏
            GodActionBar(
                editing = editing,
                saving = saving,
                enabled = !saving,
                coverReady = !loadingCover && sourceBitmap != null,
                reduce = reduce,
                dark = dark,
                title = shownTitle,
                rating = rating,
                onCancel = { if (dirty) confirmClose = true else dismissPaper() },
                onConfirm = ::doSave,
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
            )
        }
        }

        // 保存成功：星光/礼花 + 封面上浮
        if (burst) {
            GodBurstOverlay(preview = preview, reduce = reduce)
        }

        // 未保存修改二次确认
        if (confirmClose) {
            GodConfirmCloseDialog(
                onKeep = { confirmClose = false },
                onDiscard = { confirmClose = false; dismissPaper() },
            )
        }
    }

    if (showCrop) {
        GodCoverCropScreen(
            source = sourceBitmap,
            initialCrop = crop,
            onCancel = { showCrop = false },
            onConfirm = { newCrop ->
                setCrop(newCrop)
                showCrop = false
            },
        )
    }

}

/* ══════════════ ① 标题区 ══════════════ */

@Composable
private fun GodSheetTitle(
    editing: Boolean,
    reduce: Boolean,
    dark: Boolean,
    bookTitle: String,
    chapterTitle: String,
) {
    val gold = GodGold.goldGradient(dark)
    val glow = remember(gold) {
        Brush.radialGradient(listOf(gold.first().copy(alpha = 0.13f), Color.Transparent), Offset.Zero, 1f)
    }
    val driftState = if (reduce) null else rememberInfiniteTransition(label = "godTitle").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(9000, easing = LinearEasing)),
        label = "glowDrift",
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 110.dp)
            .drawBehind {
            val drift = driftState?.value ?: return@drawBehind
                // 缓慢漂移的渐变光斑（比原来更淡：0.20 → 0.13，不与金色标题抢焦点）
                val cx = size.width * (0.25f + 0.5f * drift)
                val cy = size.height * (0.3f + 0.4f * (1f - drift))
            val radius = size.width * 0.55f
            withTransform({
                translate(cx, cy)
                scale(radius, radius, Offset.Zero)
            }) { drawCircle(glow, 1f, Offset.Zero) }
                // 几颗闪烁星点（收在标题右侧空区，不压到文字上）
                for (i in 0 until 4) {
                    val a = (drift * 2f * Math.PI + i * 1.7f).toFloat()
                    val alpha = (0.22f + 0.22f * sin(a)).coerceIn(0.04f, 0.44f)
                    val x = size.width * (0.62f + i * 0.11f)
                    val y = size.height * (0.22f + 0.5f * abs(cos(a)))
                    drawCircle(gold.first().copy(alpha = alpha), radius = 2.2.dp.toPx(), center = Offset(x, y))
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        // 流光：金色渐变沿水平方向缓慢平移（reduce 时退化为静态渐变）
        val brush = remember(gold) { Brush.linearGradient(gold) }
        Column {
            Text(
                text = if (editing) "MOMENT / EDIT" else "MOMENT / NEW",
                color = gold[1],
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 2.sp,
            )
            Spacer(Modifier.height(7.dp))
            Text(
                text = if (editing) tr("重写这一刻 ✦") else tr("收藏这一刻 ✦"),
                // 字号 40 → 32，字距 +1 → -0.6：跟随全 App 的 iOS 字阶
                //（字号越大字距越紧），40sp 配正字距在中文上显松散
                style = MaterialTheme.typography.displayMedium.copy(
                    brush = brush,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.6).sp,
                ),
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "$bookTitle  /  $chapterTitle",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
            )
        }
    }
}

/**
 * Sheet 内部区块的错峰入场：淡入 + 上浮 26dp，每块延迟 [GodMotion.STAGGER_MS]。
 * 「减少动态效果」时不启动错峰或浮动时钟。
 */
@Composable
private fun GodSheetBlock(
    index: Int,
    reduce: Boolean,
    content: @Composable () -> Unit,
) {
    if (reduce) {
        content()
        return
    }
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(index) {
        delay(staggerDelay(index, 60).toLong())
        visible = true
    }
    val f by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(320),
        label = "sheetBlock",
    )
    val density = LocalDensity.current
    Box(
        modifier = Modifier.graphicsLayer {
            alpha = f
            translationY = (1f - f) * with(density) { 26.dp.toPx() }
        },
    ) { content() }
}

/* ══════════════ ② 封面区 ══════════════ */

@Composable
internal fun GodCoverSection(
    preview: Bitmap?,
    loading: Boolean,
    pages: List<GodPageRef>,
    selected: Int,
    albumSelected: Boolean,
    initialPage: Int,
    remoteLoader: ImageLoader?,
    reduce: Boolean,
    onPickPage: (Int) -> Unit,
    onPickAlbum: () -> Unit,
    onCrop: () -> Unit,
) {
    // 只在打开时定位，点按可见候选不会把整排图片横向推走。
    val initialIndex = (selected.takeIf { it >= 0 } ?: initialPage).coerceIn(0, (pages.size - 1).coerceAtLeast(0))
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex)

    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
        // 封面预览（3D 倾斜）
        GodTiltCover(
            bitmap = preview,
            loading = loading,
            reduce = reduce,
            modifier = Modifier.width(158.dp),
        )

        Spacer(Modifier.height(12.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GodChipButton(text = tr("裁剪"), icon = {
                Icon(Icons.Filled.Crop, contentDescription = null, modifier = Modifier.size(16.dp))
            }, onClick = onCrop)
            GodChipButton(text = tr("从相册选择"), icon = {
                Icon(Icons.Filled.PhotoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
            }, onClick = onPickAlbum)
        }

        if (pages.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            LazyRow(
                state = listState,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                itemsIndexed(pages, key = { index, ref -> "$index:${ref.id}" }) { index, ref ->
                    GodPageThumb(
                        ref = ref,
                        selected = !albumSelected && index == selected,
                        remoteLoader = remoteLoader,
                        indexLabel = "${index + 1}",
                        onClick = { onPickPage(index) },
                    )
                }
            }
        }
    }
}

/** 按压拖动 → 轻微 3D 倾斜，松手弹簧回正。 */
@Composable
private fun GodTiltCover(
    bitmap: Bitmap?,
    loading: Boolean,
    reduce: Boolean,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val rotX = remember { Animatable(0f) }
    val rotY = remember { Animatable(0f) }
    val press = remember { Animatable(1f) }
    val density = LocalDensity.current

    Box(
        modifier = modifier
            .aspectRatio(GodCoverEngine.COVER_RATIO)
            .then(
                if (reduce) Modifier else Modifier.pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = {
                            scope.launch { press.animateTo(0.97f, GodMotion.springLight()) }
                        },
                        onDragEnd = {
                            scope.launch {
                                press.animateTo(1f, GodMotion.springMain())
                                rotX.animateTo(0f, GodMotion.springMain())
                                rotY.animateTo(0f, GodMotion.springMain())
                            }
                        },
                        onDragCancel = {
                            scope.launch {
                                press.animateTo(1f, GodMotion.springMain())
                                rotX.animateTo(0f, GodMotion.springMain())
                                rotY.animateTo(0f, GodMotion.springMain())
                            }
                        },
                    ) { _, drag ->
                        val maxTilt = 12f
                        scope.launch {
                            rotY.snapTo((drag.x / with(density) { 4.dp.toPx() }).coerceIn(-maxTilt, maxTilt))
                            rotX.snapTo((-drag.y / with(density) { 6.dp.toPx() }).coerceIn(-maxTilt, maxTilt))
                        }
                    }
                },
            )
            .graphicsLayer {
                rotationX = rotX.value
                rotationY = rotY.value
                cameraDistance = 16f * density.density * 100f
                scaleX = press.value
                scaleY = press.value
            }
            .shadow(elevation = 14.dp, shape = RoundedCornerShape(16.dp))
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            // 金调细描边：神回封面是"被装裱的高光时刻"，一圈金边把它从面板上
            // 抬起来，同时与下方星标/标题的金色呼应（用低 alpha，不喧宾夺主）
            .border(
                width = 1.2.dp,
                brush = Brush.linearGradient(GodGold.goldGradient(godIsDark())),
                shape = RoundedCornerShape(16.dp),
            ),
        contentAlignment = Alignment.Center,
    ) {
        // 切换来源/裁剪结果时封面交叉淡入（不硬切）
        if (reduce) {
            GodCoverPreview(bitmap, loading)
        } else {
            androidx.compose.animation.Crossfade(
                targetState = bitmap,
                animationSpec = GodMotion.normal(),
                label = "coverCrossfade",
            ) { bmp -> GodCoverPreview(bmp, loading) }
        }
    }
}

@Composable
private fun GodCoverPreview(bitmap: Bitmap?, loading: Boolean) {
    when {
        bitmap != null -> Image(
            bitmap = remember(bitmap) { bitmap.asImageBitmap() },
            contentDescription = tr("神回封面预览"),
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        loading -> com.example.ui.components.AppProgressIndicator(
            modifier = Modifier.size(28.dp),
            strokeWidth = 2.5.dp,
            color = GodGold.LightMid,
        )
        else -> Text(
            tr("封面不可用"), fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 页面缩略图：超长条漫自动截取中段，避免缩略图被压成一条线。 */
private object GodThumbCache {
    private val bitmaps = object : android.util.LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    fun get(key: String): Bitmap? = bitmaps.get(key)
    fun put(key: String, bitmap: Bitmap) { bitmaps.put(key, bitmap) }
}

@Composable
private fun GodPageThumb(
    ref: GodPageRef,
    selected: Boolean,
    remoteLoader: ImageLoader?,
    indexLabel: String,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val cacheKey = remember(ref) { GodCoverEngine.pageCacheKey(ref) }
    var bmp by remember(cacheKey) { mutableStateOf(GodThumbCache.get(cacheKey)) }
    var failed by remember(cacheKey) { mutableStateOf(false) }
    var retry by remember(cacheKey) { mutableIntStateOf(0) }
    LaunchedEffect(cacheKey, remoteLoader, retry) {
        GodThumbCache.get(cacheKey)?.let { bmp = it; return@LaunchedEffect }
        failed = false
        val effectScope = this
        var complete = false
        val finished = withContext(Dispatchers.Default) {
            val raw = GodCoverEngine.loadPage(context, ref, GodCoverEngine.THUMB_MAX_EDGE, remoteLoader) { partial ->
                // 渐进预览只属于这一个格子，完整图片到达前不写永久缓存。
                val thumbnail = GodCoverEngine.thumbnailOf(partial)
                effectScope.launch(Dispatchers.Main.immediate) {
                    if (!complete) bmp = thumbnail
                }
            } ?: return@withContext null
            GodCoverEngine.thumbnailOf(raw)
        }
        complete = true
        failed = finished == null
        bmp = finished
        finished?.let { GodThumbCache.put(cacheKey, it) }
    }
    val displayBitmap = bmp
    val dark = godIsDark()
    val borderColor = if (selected) GodGold.LightMid else MaterialTheme.colorScheme.outline.copy(alpha = 0.28f)
    Box(
        modifier = Modifier
            .size(width = 52.dp, height = 70.dp)
            .clip(RoundedCornerShape(8.dp))
            // 底色原为 surfaceVariant@55%：在浅色面板上几乎与背景同色，缩略图未就绪时
            // 整排只剩几个黑色数字徽章浮着（看着像渲染坏了）。改成可见的中性底 + 常态描边。
            .background(
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (dark) 0.45f else 0.85f),
            )
            .border(if (selected) 2.dp else 1.dp, borderColor, RoundedCornerShape(8.dp))
            .semantics {
                this.selected = selected
                role = androidx.compose.ui.semantics.Role.Button
                contentDescription = if (com.example.i18n.AppLocale.language == com.example.i18n.AppLanguage.EN)
                    "Page $indexLabel cover" else "第${indexLabel}页封面"
                stateDescription = when {
                    displayBitmap != null -> tr("已加载")
                    failed -> tr("加载失败，点按重试")
                    else -> tr("加载中")
                }
            }
            .pullOutClickable {
                if (failed) retry++
                onClick()
            },
        contentAlignment = Alignment.BottomEnd,
    ) {
        if (displayBitmap != null) {
            Image(
                bitmap = remember(displayBitmap) { displayBitmap.asImageBitmap() },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            // 缩略图未就绪：给一个页码文本占位，明确"这格是在的，只是还没解码"
            Text(
                text = indexLabel,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                modifier = Modifier.align(Alignment.Center),
            )
        }
        if (displayBitmap != null) Text(
            text = indexLabel,
            fontSize = 9.sp,
            color = Color.White,
            modifier = Modifier
                .padding(3.dp)
                .background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(4.dp))
                .padding(horizontal = 3.dp, vertical = 1.dp),
        )
    }
}

/* ══════════════ ③④⑤ 分区标题 / 输入 ══════════════ */

/** 分区小标题：走全 App 的 labelLarge 槽位（14sp / 600 / 负字距），不再手写字号。 */
@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.70f),
    )
}

@Composable
private fun GodFormSection(
    number: String,
    title: String,
    caption: String,
    content: @Composable () -> Unit,
) {
    val dark = godIsDark()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(if (dark) Color.White.copy(alpha = 0.055f) else Color.White.copy(alpha = 0.48f))
            .border(
                1.dp,
                GodGold.LightMid.copy(alpha = if (dark) 0.25f else 0.19f),
                RoundedCornerShape(20.dp),
            )
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                number,
                color = GodGold.LightMid,
                fontSize = 12.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 1.sp,
            )
            Spacer(Modifier.width(9.dp))
            SectionLabel(title)
        }
        Text(
            caption,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 11.sp,
            modifier = Modifier.padding(start = 30.dp, top = 2.dp),
        )
        Spacer(Modifier.height(12.dp))
        content()
    }
}

@Composable
private fun GodTitleField(
    value: String,
    placeholder: String,
    custom: Boolean,
    onValueChange: (String) -> Unit,
    onResetDefault: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            placeholder = { Text(placeholder, fontSize = 14.sp) },
            singleLine = true,
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(14.dp),
            textStyle = TextStyle(fontFamily = AppFonts.Default, fontSize = 15.sp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = GodGold.LightMid,
                unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
            ),
            trailingIcon = {
                if (custom) {
                    PullOutIconButton(
                        icon = Icons.Filled.Refresh,
                        contentDescription = tr("还原默认"),
                        onClick = onResetDefault,
                        glyphSize = 18.dp
                    )
                }
            },
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = "${value.length}/$TITLE_MAX",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 随笔：便签/手账纸质感（轻微纸质底色 + 细横线）。 */
@Composable
private fun GodNoteField(
    value: String,
    onValueChange: (String) -> Unit,
    dark: Boolean,
) {
    val paper = if (dark) Color(0xFF26282E) else Color(0xFFFBF6E9)
    val line = if (dark) Color.White.copy(alpha = 0.06f) else Color(0xFFD9CDB4)
    val layout = remember { mutableStateOf<TextLayoutResult?>(null) }
    val ink = MaterialTheme.colorScheme.onSurface
    val noteStyle = TextStyle(fontFamily = AppFonts.Default, color = ink, fontSize = 14.sp, lineHeight = 22.sp)
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(paper).padding(4.dp)
    ) {
        // Scroll the text and its measured rules together. Keep the counter outside that viewport.
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth().height(140.dp).padding(horizontal = 12.dp)
                .padding(top = 10.dp, bottom = 26.dp)
                .verticalScroll(rememberScrollState())
                .drawBehind {
                    val result = layout.value ?: return@drawBehind
                    for (index in 0 until result.lineCount) {
                        val y = result.getLineBaseline(index) + 3.dp.toPx()
                        drawLine(line, Offset(0f, y), Offset(size.width, y), .6.dp.toPx())
                    }
                },
            textStyle = noteStyle,
            cursorBrush = SolidColor(ink),
            onTextLayout = { layout.value = it },
            decorationBox = { inner ->
                Box {
                    if (value.isEmpty()) Text(tr("写下这一话为什么是神回……"), style = noteStyle, color = ink.copy(alpha = .66f))
                    inner()
                }
            }
        )
        Text(
            text = "${value.length}/$NOTE_MAX",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 10.dp, bottom = 6.dp),
        )
    }
}

/* ══════════════ ⑥ 吸底操作栏 ══════════════ */

@Composable
private fun GodActionBar(
    editing: Boolean,
    saving: Boolean,
    enabled: Boolean,
    coverReady: Boolean,
    reduce: Boolean,
    dark: Boolean,
    title: String,
    rating: Float,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            title,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Text("★ $rating", color = GodGold.LightMid, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
    Spacer(Modifier.height(9.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        PullOutTextButton(onClick = onCancel, enabled = enabled) {
            Text(tr("取消"), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        GodShineButton(
            text = if (editing) tr("保存") else tr("添加到神回排行榜"),
            loading = saving,
            enabled = enabled && coverReady,
            reduce = reduce,
            dark = dark,
            onClick = onConfirm,
            modifier = Modifier.weight(1f),
        )
    }
    }
}

/** 金色渐变主按钮 + 定时扫过的光泽。 */
@Composable
fun GodShineButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    loading: Boolean = false,
    enabled: Boolean = true,
    reduce: Boolean = false,
    dark: Boolean = false,
) {
    val sweepState = if (reduce || rememberReduceMotion() || loading || !enabled) null else rememberInfiniteTransition(label = "shine").animateFloat(
        initialValue = -0.4f,
        targetValue = 1.4f,
        animationSpec = infiniteRepeatable(tween(GodMotion.SHINE_MS, easing = LinearEasing)),
        label = "sweep",
    )
    val gold = GodGold.goldGradient(dark)
    val shape = RoundedCornerShape(GodMotion.BUTTON_CORNER.dp)
    val press = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }

    PullOutButton(
        onClick = { if (!loading && enabled) onClick() },
        modifier = modifier
            .heightIn(min = 52.dp)
            .godPress(press, enabled = enabled && !loading),
        shape = shape,
        enabled = enabled && !loading,
        interactionSource = press,
        colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .background(Brush.horizontalGradient(gold), shape)
                .then(
                    if (sweepState == null) Modifier else Modifier.drawWithCache {
                        val shine = Brush.linearGradient(
                            listOf(Color.Transparent, Color.White.copy(alpha = 0.38f), Color.Transparent),
                            start = Offset.Zero,
                            end = Offset(size.width * 0.45f, size.height),
                        )
                        onDrawBehind {
                            val dx = sweepState.value * size.width
                            translate(left = dx) {
                                drawRect(shine, topLeft = Offset(-dx, 0f), size = size)
                            }
                        }
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            // 顶部受光带：金色按钮在玻璃面板上需要一点"凸起"的材质暗示，
            // 否则大面积纯金像一块贴纸
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .drawBehind {
                        drawRect(
                            brush = Brush.verticalGradient(
                                listOf(Color.White.copy(alpha = 0.26f), Color.Transparent),
                                startY = 0f,
                                endY = size.height * 0.5f,
                            )
                        )
                    },
            )
            if (loading) {
                com.example.ui.components.AppProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.5.dp,
                    color = Color(0xFF3B2A08),
                )
            } else {
                Text(
                    text = text,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF3B2A08),
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/**
 * 小胶囊按钮（裁剪 / 相册）。
 *
 * 走全 App 的亚克力小控件观感：半透明填色 + 1dp 描边 + 内侧顶部高光，
 * 不再是"一块实心灰面"，在玻璃面板上才有悬浮层次。
 */
@Composable
private fun GodChipButton(
    text: String,
    icon: @Composable () -> Unit,
    onClick: () -> Unit,
) {
    val press = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val dark = godIsDark()
    val shape = RoundedCornerShape(50)
    Surface(
        onClick = onClick,
        shape = shape,
        color = MaterialTheme.colorScheme.surface.copy(alpha = if (dark) 0.30f else 0.62f),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outline.copy(alpha = 0.22f),
        ),
        modifier = Modifier.godPress(press),
        interactionSource = press,
    ) {
        Box(
            modifier = Modifier.drawBehind {
                // 内侧顶部高光（与 acrylicPanel 顶棱同源，缩到胶囊尺度）
                drawRect(
                    brush = Brush.verticalGradient(
                        listOf(Color.White.copy(alpha = 0.16f), Color.Transparent),
                        startY = 0f,
                        endY = size.height * 0.45f,
                    )
                )
            },
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                icon()
                Text(text, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

/* ══════════════ 保存成功动效 / 二次确认 ══════════════ */

@Composable
private fun GodBurstOverlay(preview: Bitmap?, reduce: Boolean) {
    if (reduce || rememberReduceMotion()) return
    val infinite = rememberInfiniteTransition(label = "burst")
    val p by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(700, easing = LinearEasing)),
        label = "burstP",
    )
    val gold = GodGold.goldGradient(godIsDark())
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height * 0.42f
            val r = size.width * (0.18f + 0.55f * p)
            for (i in 0 until 18) {
                val a = i * (2 * Math.PI / 18)
                val d = r * (0.6f + 0.4f * ((i % 3) / 3f))
                val alpha = ((1f - p) * 0.9f).coerceIn(0f, 1f)
                drawCircle(
                    color = gold[i % gold.size].copy(alpha = alpha),
                    radius = 5f * (1f - p * 0.4f),
                    center = Offset(
                        cx + (cos(a) * d).toFloat(),
                        cy + (sin(a) * d).toFloat(),
                    ),
                )
            }
        }
        preview?.let {
            Image(
                bitmap = it.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier
                    .width(150.dp)
                    .aspectRatio(GodCoverEngine.COVER_RATIO)
                    .graphicsLayer {
                        scaleX = 1f - p * 0.55f
                        scaleY = 1f - p * 0.55f
                        translationY = -p * 220f
                        alpha = (1f - p).coerceIn(0f, 1f)
                    }
                    .clip(RoundedCornerShape(16.dp)),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

@Composable
private fun GodConfirmCloseDialog(onKeep: () -> Unit, onDiscard: () -> Unit) {
    PullOutAlertDialog(
        onDismissRequest = onKeep,
        title = { Text(tr("放弃这次编辑？")) },
        text = { Text(tr("已经改过的内容不会保存。"), fontSize = 14.sp) },
        confirmButton = {
            PullOutTextButton(onClick = onDiscard) { Text(tr("放弃"), color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { PullOutTextButton(onClick = onKeep) { Text(tr("继续编辑")) } },
        shape = RoundedCornerShape(24.dp),
    )
}
