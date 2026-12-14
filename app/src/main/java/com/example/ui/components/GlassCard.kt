package com.example.ui.components

import com.example.ui.wenku.PaperCrystal
import com.example.ui.wenku.rememberCrystalSurface
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.min

/** 按比例缩放某个圆角尺寸（支持 dp/px/percent 三种来源）。 */
private class ScaledCornerSize(private val base: CornerSize, private val factor: Float) : CornerSize {
    override fun toPx(shapeSize: Size, density: androidx.compose.ui.unit.Density): Float =
        base.toPx(shapeSize, density) * factor
}

/**
 * 压痕轮廓（单位域）—— 指腹接触斑形态：
 *  低频瓣状起伏（2/3 次谐波 ±6%/±4%，皮肤软组织形变的主频成分）
 *  + 高频微扰白噪声 ±3%，能量集中低频、贴近真实接触边界的扰动谱；
 *  再做长短轴比 0.87 的椭圆各向异性（轴向每次按压弱随机），消除"圆规圆"。
 * 24 点极坐标采样，相邻点以「顶点作控制点、中点作锚点」的二次贝塞尔衔接，
 * 视觉等价于 View 方案建议的 CornerPathEffect 圆角化，且不需要额外 Paint。
 * 每次按下（DOWN）传入新 seed 重建一次并缓存，同一次按压内形状固定不变。
 */
internal fun buildIndentUnitPath(seed: Long): Path {
    val points = 24
    val random = kotlin.random.Random(seed)
    val phaseLobe1 = random.nextFloat() * 2f * PI_F
    val phaseLobe2 = random.nextFloat() * 2f * PI_F
    val microAmplitude = 0.03f
    // 各向异性：指腹接触斑近似椭圆（短/长轴 ≈ 0.87），轴向 ±0.4rad 弱随机
    val axisAngle = (random.nextFloat() - 0.5f) * 0.8f
    val cosA = kotlin.math.cos(axisAngle)
    val sinA = kotlin.math.sin(axisAngle)
    val px = FloatArray(points)
    val py = FloatArray(points)
    for (i in 0 until points) {
        val angle = (i.toFloat() / points.toFloat()) * 2f * PI_F
        val r = 1f +
            0.06f * kotlin.math.sin(2f * angle + phaseLobe1) +
            0.04f * kotlin.math.sin(3f * angle + phaseLobe2) +
            (random.nextFloat() - 0.5f) * 2f * microAmplitude
        val xr = kotlin.math.cos(angle) * r
        val yr = kotlin.math.sin(angle) * r
        // 绕原点旋转轴向并对一根轴压扁成椭圆
        px[i] = xr * cosA - yr * sinA
        py[i] = (xr * sinA + yr * cosA) * 0.87f
    }
    fun midX(i: Int) = (px[i] + px[(i + 1) % points]) / 2f
    fun midY(i: Int) = (py[i] + py[(i + 1) % points]) / 2f
    val path = Path()
    path.moveTo(midX(points - 1), midY(points - 1))
    for (i in 0 until points) {
        val j = (i + 1) % points
        path.quadraticBezierTo(px[j], py[j], midX(i), midY(i))
    }
    path.close()
    return path
}

/** π 的浮点常量（避免引 kotlin.math.PI 全限定名的重复书写）。 */
private const val PI_F = Math.PI.toFloat()

/** 环境光底（任务书建议 0.75~0.85 取中）：把整体明暗压缩到 ~8% 以内的克制观感。 */
internal const val DENT_AMBIENT = 0.8f

/**
 * AGSL 着色器（仅 API 33+ 挂载，任务书「光源固定修正」实现）：
 * 明暗 = 固定光源 × 倾斜后表面法线（整卡）＋ 坑壁法线扰动（局部），纯数学、无分支无循环；
 * CPU 每帧只传原始角度弧度，不重复算法线。卡片不倾斜、坑外区域明暗退化为 <1% 常量底噪。
 */
internal const val DENT_LIGHT_AGLS = """
    uniform shader inputShader;
    uniform float2 pressCenter;
    uniform float pressRadius;
    uniform float pressIntensity;
    uniform float cardRotationX;
    uniform float cardRotationY;
    uniform float2 lightDir;
    uniform float ambientStrength;

    half4 main(float2 coord) {
        float4 base = float4(inputShader.eval(coord));

        // ① 整卡倾斜后的表面法线：Z 轴单位法线绕 X / Y 旋转（小角模型）。
        //    符号与 Compose 旋转矩阵严格对齐：rotationX>0 = 顶缘向屏幕里倒 → 法线向屏幕上方
        //    （−y）偏，故 X 分量取负 sin；rotationY>0 = 右缘向里倒 → 法线 +x，取正 sin
        float3 tiltNormal = normalize(float3(
            sin(cardRotationY),
            -sin(cardRotationX),
            cos(cardRotationX) * cos(cardRotationY)
        ));

        // ② 压痕局部法线扰动：径向距离 t，坑壁斜率 sin(t·π)×intensity×0.6（任务书公式）；
        //    step 做坑外裁剪，保持无分支
        float2 rel = (coord - pressCenter) / max(pressRadius, 1.0);
        float t = length(rel);
        float inside = 1.0 - step(1.0, t);
        float wall = sin(t * 3.14159265) * pressIntensity * 0.6 * inside;
        float2 radialDir = rel / max(t, 0.0001);
        float3 surfaceNormal = normalize(tiltNormal + float3(radialDir * wall, 0.0));

        // ③ Lambert：固定光源 × 表面法线
        float3 L = normalize(float3(lightDir.x, lightDir.y, ${PaperCrystal.LightZ}));
        float lighting = max(dot(surfaceNormal, L), 0.0);

        // ④ 明暗合成（任务书系数）：全局倾斜 ×0.08、局部坑壁 ×0.6，环境光底压缩抬底
        float shade = 1.0 - lighting;
        float darken = clamp(shade * 0.08 + max(1.0 - t, 0.0) * shade * 0.6, 0.0, 0.35);
        float lit = 1.0 - darken * (1.0 - ambientStrength);
        return half4(base.rgb * lit, base.a);
    }
"""

/**
 * 「卡片圆角」滑条语义 = 全局圆角缩放：
 * 默认锚点 16dp，滑到 2dp 所有卡片趋近直角，48dp 明显圆润；
 * 显式传 shape 的调用方（如 24dp 顶栏）按同比例缩放，保证整页联动。
 */
internal fun CornerBasedShape.scaledCardCorners(cornerRadiusDp: Float): CornerBasedShape {
    val factor = cornerRadiusDp / 16f
    return if (factor == 1f) this else copy(
        topStart = ScaledCornerSize(topStart, factor),
        topEnd = ScaledCornerSize(topEnd, factor),
        bottomEnd = ScaledCornerSize(bottomEnd, factor),
        bottomStart = ScaledCornerSize(bottomStart, factor)
    )
}

private fun rescaleCorners(shape: Shape?, cornerRadiusDp: Float): Shape = when (shape) {
    null -> PaperCrystal.Panel.scaledCardCorners(cornerRadiusDp)
    is RoundedCornerShape, is com.example.ui.glasskit.SquircleShape ->
        (shape as CornerBasedShape).scaledCardCorners(cornerRadiusDp)
    else -> shape
}

/**
 * The reader keeps its touch dent, parallax, scroll tilt and pull-out anchor.
 * Optics are shared with the main surface; there is no animated glow at rest.
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    /** 显式传入时按调用方的形状；不传时使用「自定义卡片参数」里的圆角值（默认 16dp）。 */
    shape: Shape? = null,
    tint: Color = MaterialTheme.colorScheme.surface.copy(alpha = 0.82f),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val paperSource = if (onClick != null) rememberPaperTrigger() else null
    val anchoredModifier = if (paperSource != null) modifier.pullOutAnchor(paperSource) else modifier
    val paperAction: () -> Unit = if (paperSource != null) ({ PullOutSources.activate(paperSource); onClick?.invoke() }) else ({})
    val tweaks = LocalCardTweaks.current
    val primary = MaterialTheme.colorScheme.primary
    val effectiveShape = remember(shape, tweaks.cornerRadiusDp) { rescaleCorners(shape, tweaks.cornerRadiusDp) }
    val access = com.example.ui.wenku.rememberWenkuAccessibility()
    if (LocalRenderQuality.current.minimal || access.highContrast) {
        val flatTint = if (access.highContrast) MaterialTheme.colorScheme.surface
            else lerp(MaterialTheme.colorScheme.surface, primary, tweaks.tintMix).copy(alpha = tweaks.cardAlpha)
        Column(anchoredModifier.clip(effectiveShape).background(flatTint)
            .then(if (onClick != null) Modifier.clickable(onClick = paperAction) else Modifier)
            .padding(contentPadding), content = content)
        return
    }
    if (com.example.ui.wenku.LocalWenkuMainSurface.current) {
        val themedTint = lerp(tint, primary, tweaks.tintMix)
        com.example.ui.wenku.WenkuGlassSurface(
            modifier = anchoredModifier,
            shape = effectiveShape,
            tint = themedTint.copy(alpha = themedTint.alpha * tweaks.cardAlpha),
            blur = tweaks.blurRadiusDp.dp,
            cardTweaks = tweaks,
            contentPadding = contentPadding,
            onClick = if (onClick != null) paperAction else null,
            content = content
        )
        return
    }
    val themedTint = remember(tint, primary, tweaks.tintMix) {
        lerp(tint, primary, tweaks.tintMix.coerceIn(0f, 1f))
    }
    val quality = LocalRenderQuality.current
    val reduceMotion = access.reduceMotion
    val material = rememberCrystalSurface(
        shape = effectiveShape,
        source = LocalPreBlurredGlass.current ?: LocalGlassBackdrop.current,
        tint = themedTint.copy(alpha = .70f),
        fallback = themedTint,
        blur = tweaks.blurRadiusDp.dp,
        lensHeight = 10.dp,
        lensAmount = if (quality == RenderQuality.MAX) 18.dp else 0.dp
    )

    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by if (onClick != null) interactionSource.collectIsPressedAsState() else remember { mutableStateOf(false) }

    // 极致档专属：按压凝胶弹性缩放（其余档位恒为 1，无任何开销）
    val pressScale by animateFloatAsState(
        targetValue = if (!reduceMotion && isPressed) 0.98f else 1f,
        animationSpec = com.example.ui.feedback.AppMotion.press(),
        label = "glassPressScale"
    )

    val isMax = quality == RenderQuality.MAX && !reduceMotion

    // B1/压力形变：触点追踪（按下位置 + 归一化偏移 −1..1）
    var pressPos by remember { mutableStateOf(Offset.Zero) }
    var pressNorm by remember { mutableStateOf(Offset.Zero) }

    // 按压门控：触点观察器仅在 MAX 档挂载，handDown 天然只在 MAX 为真。
    // 落卡即响应（压痕/倾斜/顶棱高光），松手后各自动画缓慢收尾 —— 划过卡片也是一次真实的轻按。
    var handDown by remember { mutableStateOf(false) }
    // 按压起始时刻：松手时按保持时长衰减回弹刚度（应力松弛的廉价模拟）
    var pressStartAt by remember { mutableStateOf(0L) }

    // 压力形变量 = 「深度强度」（任务书 §5）：驱动的是凹陷深浅，绝不是半径。
    // 按下硬弹簧（高刚度、无回弹）干脆落底；松手软弹簧缓慢原地回弹，
    // 且按住越久刚度越低（应力松弛：持久压痕恢复更慢的粘弹性特征）。
    val pressAnim = remember { Animatable(0f) }
    LaunchedEffect(handDown) {
        if (handDown) {
            pressAnim.animateTo(
                1f,
                spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessHigh)
            )
        } else if (pressAnim.value > 0f) {
            val heldMs = (System.currentTimeMillis() - pressStartAt).coerceAtLeast(0L)
            val relaxT = ((heldMs - 300L).coerceAtLeast(0L) / 600f).coerceIn(0f, 1f)
            val relaxStiffness = 200f - 110f * relaxT   // StiffnessLow(200) → 短按不变、久压降至 ~90
            pressAnim.animateTo(
                0f,
                spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = relaxStiffness)
            )
        }
    }

    // B1：倾斜角经 spring 追踪触点 —— 跷跷板模型（任务书「整卡倾斜」§1）：
    // 触点归一化偏移 × tiltMaxDeg 绕对应轴倾斜（按偏左 → 整卡向左下沉、按正中 → 倾角≈0），
    // 手感规格 STIFFNESS_MEDIUM + LOW_BOUNCY：响应快、松手回正带轻微回弹不生硬
    val tiltSpec = spring<Float>(
        dampingRatio = Spring.DampingRatioLowBouncy,
        stiffness = Spring.StiffnessMedium
    )
    val tiltX by animateFloatAsState(
        targetValue = if (isMax && handDown) -pressNorm.y * tweaks.tiltMaxDeg else 0f,
        animationSpec = tiltSpec,
        label = "cardTiltX"
    )
    val tiltY by animateFloatAsState(
        targetValue = if (isMax && handDown) pressNorm.x * tweaks.tiltMaxDeg else 0f,
        animationSpec = tiltSpec,
        label = "cardTiltY"
    )

    // 滚动惯性倾斜信号（任务书「整卡倾斜」§2）：全局共享实例，graphicsLayer 内延迟读取
    val scrollTilt = LocalScrollTilt.current

    // AGSL 着色器（仅 MAX 档 + API 33+）：「固定光源 × 倾斜后法线」逐像素光照，
    // 组合期构造一次，按压期间仅更新 uniform（CPU 不重复算法线）。
    // runCatching：个别 OEM ROM 的 SkSL 编译器若拒绝该源码，静默回退到 Canvas 压痕方案，
    // 绝不让着色器构造失败炸掉整棵组合树（启动看门狗也无法救组合期崩溃）
    val indentShader = remember(isMax) {
        if (isMax) createCardDentEffect(
            DENT_LIGHT_AGLS, PaperCrystal.LightX, PaperCrystal.LightY, DENT_AMBIENT
        ) else null
    }

    // 压痕状态：seed 仅在手指落下（DOWN）时刷新 → 轮廓每按一次重建一次并缓存，
    // 同一次按压过程中 Path 固定不变，绘制期零重建（任务书 §3/§6.1）。
    // 注意：此随机仅用于视觉扰动噪声，与安全无关。
    var indentSeed by remember { mutableStateOf(System.currentTimeMillis()) }
    val dentOutline = if (isMax) remember(indentSeed) { buildIndentUnitPath(indentSeed) } else null
    // HSL 转换缓冲：组合期分配一次，绘制期每帧复用（避免按压动画期间逐帧小分配）
    val hslBuf = remember { FloatArray(3) }

    Column(
        modifier = anchoredModifier
            // Only the card and its contents move, never the shared source.
            .graphicsLayer {
                alpha = tweaks.cardAlpha
                scaleX = pressScale
                scaleY = pressScale
                if (isMax) {
                    // 按压倾斜 + 滚动惯性叠加，总和钳制（任务书 §3）：
                    // 上限 = 滑条按压上限 + 滚动惯性上限，保证「3D 倾斜最大角度」滑条
                    // 拉满时 15° 本身不被静默削顶，只钳两路叠加的超出部分。
                    // 按压优先：手指按在卡上时滚动信号不参与，两路动效不打架
                    val scrollTiltDeg = if (handDown) 0f else scrollTilt.tiltDeg.floatValue
                    val maxTotal = tweaks.tiltMaxDeg + ScrollTiltController.SCROLL_TILT_MAX_DEG
                    rotationX = (tiltX + scrollTiltDeg).coerceIn(-maxTotal, maxTotal)
                    rotationY = tiltY.coerceIn(-maxTotal, maxTotal)
                    // 相机距离与卡体尺寸绑定（设备无关的物理光学基准）：
                    // 「平面↔立体」滑条把距离从 4.2×短边 收紧到 0.42×短边 ——
                    // 近端卡片随倾斜产生明显的近大远小，远端几乎无透视畸变。
                    // 整卡倾斜与 AGSL 光照共用这一套透视（任务书 §5.4，不另造相机）
                    val shortSide = min(size.width, size.height).coerceAtLeast(1f)
                    cameraDistance = shortSide *
                        (0.42f + 3.8f * ((tweaks.cameraDistMult - 3f) / 9f).coerceIn(0f, 1f))

                    // 固定光源法线光照（任务书「光源固定修正」）：API 33+ 挂 AGSL RuntimeShader，
                    // 由「固定光源 × 倾斜后表面法线」实时算明暗。仅按压深度可见期间挂载，
                    // 松手收尾后立即卸载，无按压时零 GPU 开销。
                    // 本块读的 pressAnim/tiltX/tiltY/handDown 均为延迟读取：只重建图层参数不触发重组
                    val indentVal = pressAnim.value.coerceIn(0f, 1f)
                    val strengthMult = tweaks.pressStrength.coerceIn(0f, 2f)
                    val shader = indentShader
                    if (shader?.available == true && strengthMult > 0f && indentVal > 0.004f) {
                        val cx = if (pressPos == Offset.Zero) size.width / 2f
                                 else pressPos.x.coerceIn(0f, size.width)
                        val cy = if (pressPos == Offset.Zero) size.height / 2f
                                 else pressPos.y.coerceIn(0f, size.height)
                        val rSafe = tweaks.pressRadius.coerceIn(0.25f, 2.5f)
                        val rPx = min(shortSide * 0.52f * rSafe, shortSide * 0.78f)
                        // 任务书：传原始角度换算弧度即可，法线在 shader 内计算
                        val degToRad = PI_F / 180f
                        renderEffect = shader.effect(cx, cy, rPx, (indentVal * strengthMult).coerceIn(0f, 1f),
                            rotationX * degToRad, rotationY * degToRad)
                    } else {
                        renderEffect = null
                    }
                } else {
                    // 画质档切换残留防线：离开 MAX 档时清掉本图层此前挂上的效果与旋转
                    rotationX = 0f
                    rotationY = 0f
                    renderEffect = null
                }
            }
            // B1/压力形变触点追踪（MAX 档挂载；不消费事件，纯观察）
            .then(
                if (isMax) {
                    Modifier.pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            handDown = true
                            indentSeed = System.currentTimeMillis()
                            pressStartAt = indentSeed
                            pressPos = down.position
                            // 归一化偏移钳制在 ±1：长按拖出卡外时倾斜/视差不随距离无限放大
                            pressNorm = Offset(
                                (((down.position.x / size.width) - 0.5f) * 2f).coerceIn(-1f, 1f),
                                (((down.position.y / size.height) - 0.5f) * 2f).coerceIn(-1f, 1f)
                            )
                            try {
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    // 滚动门控：列表开始消费移动事件（滚动接管）后立即熄灭全套按压
                                    // 特效 —— 划过/拖动列表不再被误判为"按压卡片"
                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!ch.pressed || ev.changes.count { it.pressed } > 1) break
                                    // Relinquish on the first real scroll, not three events later.
                                    // Fast flicks must not keep moving the text/parallax touch point.
                                    if ((ch.position - down.position).getDistance() > viewConfiguration.touchSlop ||
                                        (ch.isConsumed && ch.position != ch.previousPosition)) break
                                    pressPos = ch.position
                                    pressNorm = Offset(
                                        (((ch.position.x / size.width) - 0.5f) * 2f).coerceIn(-1f, 1f),
                                        (((ch.position.y / size.height) - 0.5f) * 2f).coerceIn(-1f, 1f)
                                    )
                                }
                            } finally {
                                // 抬手/指针离场/手势取消/滚动接管/协程异常 → 触点全部归还（特效按各自恢复曲线回落）
                                handDown = false
                            }
                        }
                    }
                } else {
                    Modifier
                }
            )
            .then(material)
            // Fixed-radius contact dent; no expanding wave or moving spotlight.
            .drawWithContent {
                drawContent()

                val minDim = min(size.width, size.height)

                /* ── 四、手指按压"材质压痕"（任务书规格版：静态凹陷 ≠ 水波） ──
                 * ① 范围固定：半径 R 只由「压力形变半径」参数决定，按压全程不变，
                 *    绝不做任何"半径随时间增大"的扩散逻辑；
                 * ② 只有 [pressAnim] 承载的深度 intensity 在动（按下硬弹簧/松手软弹簧），
                 *    手指移动时压痕整体跟随触点平移，按住不动时形状与范围完全静止；
                 * ③ 颜色基于卡片底色 themedTint 做 HSL 明度下移（≤20%），无纯黑纯白端点；
                 * ④ 渐变为单调凹面衰减：中心最深向外连续过渡到透明，无环形波带，
                 *    且在到达轮廓前已衰减至 ~4%，等值线随扰动轮廓走，肉眼无分界线。 */
                // 松手软弹簧带轻微低弹过冲，钳制防止出现负强度（负 alpha / 反向提亮）
                val indentIntensity = pressAnim.value.coerceIn(0f, 1f)
                val strengthMult = tweaks.pressStrength.coerceIn(0f, 2f)
                if (dentOutline != null && indentIntensity > 0.004f && strengthMult > 0f) {
                    val cx = if (pressPos == Offset.Zero) size.width / 2f
                             else pressPos.x.coerceIn(0f, size.width)
                    val cy = if (pressPos == Offset.Zero) size.height / 2f
                             else pressPos.y.coerceIn(0f, size.height)
                    // 静态物理基准半径（任务书 §2）：整个按压过程保持不变；本地防线防脏数据致 R≤0
                    val pressRadiusSafe = tweaks.pressRadius.coerceIn(0.25f, 2.5f)
                    val R = min(minDim * 0.52f * pressRadiusSafe, minDim * 0.78f)

                    // 任务书 §4：HSL 明度位移公式 lightnessDelta = −0.12 × intensity × 强度倍率；
                    // 位移总量钳制在 −20% 以内（任务书口径），滑条拉满也不越界；
                    // 转换缓冲组合期分配一次、绘制期每帧复用，零逐帧分配
                    val lightnessDelta = (-0.12f * indentIntensity * strengthMult).coerceAtLeast(-0.20f)
                    androidx.core.graphics.ColorUtils.colorToHSL(themedTint.toArgb(), hslBuf)
                    hslBuf[2] = (hslBuf[2] + lightnessDelta).coerceIn(0f, 1f)
                    val dentColor = Color(androidx.core.graphics.ColorUtils.HSLToColor(hslBuf))
                    // View 方案画在实心底上可直接用不透明色；玻璃卡是半透明材质，
                    // 需把同等深度换算为叠加 alpha（这是平台差异的必要移植，非新增视觉语义）
                    val peakAlpha = (0.21f * indentIntensity * strengthMult).coerceAtMost(0.46f)

                    withTransform({
                        translate(cx, cy)
                        scale(R, R, pivot = Offset.Zero)
                    }) {
                        drawPath(
                            path = dentOutline,
                            brush = Brush.radialGradient(
                                // 单调凹面衰减 + 向心收缩：能量集中到被指尖遮挡的核心，
                                // 晕环淡而窄，靠近轮廓处已 <2%，肉眼无任何分界线（清单 #3）
                                colorStops = arrayOf(
                                    0f to dentColor.copy(alpha = peakAlpha),
                                    0.42f to dentColor.copy(alpha = peakAlpha * 0.36f),
                                    0.72f to dentColor.copy(alpha = peakAlpha * 0.12f),
                                    0.92f to dentColor.copy(alpha = peakAlpha * 0.02f),
                                    1f to Color.Transparent
                                ),
                                // Bias the dent away from the same lamp on both renderers.
                                center = Offset(-PaperCrystal.LightX, -PaperCrystal.LightY) * .10f +
                                    if (indentShader?.available == true) Offset.Zero else Offset(
                                        (tiltY / tweaks.tiltMaxDeg.coerceAtLeast(.01f)).coerceIn(-1f, 1f) * .10f,
                                        (-tiltX / tweaks.tiltMaxDeg.coerceAtLeast(.01f)).coerceIn(-1f, 1f) * .10f
                                    ),
                                radius = 1.06f
                            )
                        )
                    }
                }

                // API < 33: one Lambert-like response rather than eight gradients per tilt frame.
                if (isMax && indentShader?.available != true) {
                    val gain = ((tiltY * PaperCrystal.LightX - tiltX * PaperCrystal.LightY) / 15f)
                        .coerceIn(-1f, 1f)
                    if (abs(gain) > .01f) drawRect(
                        if (gain > 0f) PaperCrystal.WarmWhite else PaperCrystal.WarmShadow,
                        alpha = abs(gain) * .08f
                    )
                }
            }
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        onClick = paperAction
                    )
                } else {
                    Modifier
                }
            )
            .padding(contentPadding)
            // 性能优化（视觉零变化）：内容包一层独立 RenderNode。
            // C1 内容视差：卡内内容像悬浮在玻璃下的字膜 —— 跟随触点向内沉降，
            // 并以更近的相机反向轻旋，与外层倾斜构成双层视差景深。
            .graphicsLayer {
                if (isMax) {
                    val k = pressAnim.value.coerceIn(0f, 1f)   // 低弹过冲为负时防止视差反向
                    translationX = pressNorm.x * 3.dp.toPx() * k
                    translationY = pressNorm.y * 3.dp.toPx() * k
                    rotationX = -tiltX * 0.22f
                    rotationY = -tiltY * 0.22f
                    val shortSide = min(size.width, size.height).coerceAtLeast(1f)
                    cameraDistance = shortSide *
                        (0.42f + 3.8f * ((tweaks.cameraDistMult - 3f) / 9f).coerceIn(0f, 1f)) * 0.5f
                } else {
                    // 画质降档残留防线：与外层 else 对称，清掉视差与反向旋转
                    translationX = 0f
                    translationY = 0f
                    rotationX = 0f
                    rotationY = 0f
                }
            }
    ) {
        content()
    }
}
