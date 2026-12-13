/*
 * MAX 画质专属特效集：
 *  - Modifier.glassSheen()：卡面周期性掠过的高光带
 *  - Modifier.maxCardAura(primary, secondary)：卡片内缘的虹彩呼吸细边（1 圈 sweep 描边）
 *
 * 仅在 RenderQuality.MAX 时生效，其余档位零开销。
 */
package com.example.ui.components

import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.geometry.center
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.sin

/**
 * 高光带的四个色标：与 phase 无关，组合期常量化。
 * 原实现写在 `drawBehind` 里 → 每帧新建一次 `listOf` + 三次 `Color.copy`（纯浪费）。
 */
private val GLASS_SHEEN_COLORS = listOf(
    Color.Transparent,
    Color.White.copy(alpha = 0.14f),
    Color.White.copy(alpha = 0.22f),
    Color.Transparent
)

// A single animation runs only while a visible MAX card uses it. The state is read in draw.
internal class GlassClock {
    var users by androidx.compose.runtime.mutableIntStateOf(0)
    val elapsed = androidx.compose.runtime.mutableFloatStateOf(0f)
}

internal val LocalGlassClock = androidx.compose.runtime.staticCompositionLocalOf<GlassClock?> { null }

@Composable
internal fun rememberGlassClock(): GlassClock {
    val clock = androidx.compose.runtime.remember { GlassClock() }
    val running by androidx.compose.runtime.remember { androidx.compose.runtime.derivedStateOf { clock.users > 0 } }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.LaunchedEffect(running, lifecycle) {
        if (!running) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            val start = androidx.compose.animation.core.withInfiniteAnimationFrameMillis { it }
            val elapsed = clock.elapsed.floatValue.toLong()
            // Common period for the 3/3.5/6/8 second default effects.
            while (true) androidx.compose.animation.core.withInfiniteAnimationFrameMillis {
                clock.elapsed.floatValue = ((elapsed + it - start) % 168_000L).toFloat()
            }
        }
    }
    return clock
}

@Composable
internal fun glassTime(): androidx.compose.runtime.State<Float>? {
    if (LocalRenderQuality.current != RenderQuality.MAX || com.example.ui.feedback.LocalReduceMotion.current) return null
    val clock = LocalGlassClock.current ?: return null
    androidx.compose.runtime.DisposableEffect(clock) {
        clock.users++
        onDispose { clock.users-- }
    }
    return clock.elapsed
}

@Composable
fun Modifier.glassSheen(): Modifier {
    val time = glassTime() ?: return this
    return drawWithCache {
        val travel = size.width * 2f + size.height
        val width = size.width * .55f
        val brush = Brush.horizontalGradient(GLASS_SHEEN_COLORS, 0f, width)
        onDrawBehind {
            val x = -size.width * .75f + time.value % 6000f / 6000f * travel
            rotate(-24f, center) {
                translate(x, -size.height) { drawRect(brush, size = Size(width, size.height * 3f)) }
            }
        }
    }
}

/* ═══════════════════════════════════════════════════════════════════════════
 * 【装包后一眼可调】maxCardAura 的三个观感参数
 *
 * 这台机器没法截图验收（screencap 会把 App 打成 Segmentation fault），
 * 所以把「位置 / 粗细 / 浓淡」抽成常量放在这里，用户装包后直接改这三个数即可。
 *
 *  ┌─ 卡片边界 ─────────────────────────────────┐
 *  │ ▓▓ ← 虹彩细边（inset − width/2 … inset + width/2）│
 *  │                                            │
 *  └────────────────────────────────────────────┘
 *    ↑ 距边界 inset                    宽度 width
 *
 * ⚠️ 约束：`inset − width/2 > 0`，否则细边会被卡片边界裁到（见下方几何推导）。
 *    当前 1.0 − 0.9 = 0.1dp > 0 ✅
 */
/** 虹彩细边中心相对卡片边界**向内**缩进的距离（dp）。越大越靠内。 */
private const val AURA_INSET_DP = 1.0f

/** 虹彩细边宽度（dp）。 */
private const val AURA_WIDTH_DP = 1.8f

/** 呼吸区间的最淡端（alpha 0..1）。 */
private const val AURA_ALPHA_MIN = 0.22f

/** 呼吸区间的最浓端（alpha 0..1）。 */
private const val AURA_ALPHA_MAX = 0.34f

/**
 * MAX 档专属：卡片**内缘**的虹彩呼吸细边。
 *
 * ── 为什么从「外圈 3 层辉光」改成「内缘 1 圈细边」─────────────────────────
 *
 * 原实现画 3 圈 `Brush.sweepGradient` 描边（i = 3/2/1），`expand = 16dp·i/3`、
 * 描边宽 `16dp/i`（以路径为中心两侧各一半）。以「卡片边界 = 0、向外为正」计：
 *
 *   i=3: expand=16.00dp  宽=5.33dp → 覆盖 [+13.33, +18.67]  整圈在卡外
 *   i=2: expand=10.67dp  宽=8.00dp → 覆盖 [ +6.67, +14.67]  整圈在卡外
 *   i=1: expand= 5.33dp  宽=16.0dp → 覆盖 [ −2.67, +13.33]  仅最内 2.67dp 落在卡内
 *
 * 而本修饰符在 GlassCard 里挂在**第二个 `consistentShadow(4.dp)` 之后**，
 * `consistentShadow` 末尾的 `.clip(shape)` 会把其后所有内容裁到卡片边界
 * （同一个坑在 ShadowGlow.kt 里也记录过）。于是：
 *   · i=3 / i=2 两圈 **整圈被裁掉，一个像素都不可见**，却照付 2 个 sweep shader；
 *   · 唯一可见的是 i=1 那圈**意外**落在卡内的 2.67dp，位置不受控，
 *     还要被后续的 `liquidGlass`（surfaceColor alpha 0.70）再压掉约 70%，
 *     等效 alpha 只剩 ≈0.14 —— 花 3 份钱买到一条几乎看不见的脏边。
 *
 * 现在改为：**只画 1 圈，明确画在卡内**（inset = [AURA_INSET_DP]），
 * 不再被裁、也不再被玻璃压暗，等效 alpha 由 [AURA_ALPHA_MIN]…[AURA_ALPHA_MAX] 直接给定。
 * → sweep shader 数量 3 → 1（成本约 1/3），同时从"看不见的脏边"变成"清晰的虹彩描边"。
 *
 * ── 保留的动效 ────────────────────────────────────────────────────────────
 *  · 呼吸：alpha 在 [AURA_ALPHA_MIN]…[AURA_ALPHA_MAX] 之间 sin 往复，周期 ~3s；
 *  · 色相偏移：颜色沿 primary↔secondary 缓慢旋转，周期 ~8s（"彩虹边缘感"的来源）。
 *
 * ── 挂载位置 ──────────────────────────────────────────────────────────────
 * 原注释写"必须挂在 `.clip(shape)` 之前（光晕要溢出卡片边界）" —— **该说法已不成立**：
 * 卡片外侧的一切都会被 `consistentShadow` 的裁剪吃掉，溢出是拿不到的。
 * 现在这一圈是**故意画在卡内**，挂在哪一侧都能显示；保持现有调用位置即可。
 */
@Composable
fun Modifier.maxCardAura(
    primary: Color,
    secondary: Color,
    shape: androidx.compose.ui.graphics.Shape,
): Modifier {
    val time = glassTime() ?: return this
    return drawWithCache {
        val inset = AURA_INSET_DP.dp.toPx()
        val stroke = Stroke(AURA_WIDTH_DP.dp.toPx())
        val bounds = Size((size.width - inset * 2).coerceAtLeast(0f), (size.height - inset * 2).coerceAtLeast(0f))
        val outline = shape.createOutline(bounds, layoutDirection, this)
        val first = Brush.sweepGradient(listOf(primary, secondary, primary), bounds.center)
        val second = Brush.sweepGradient(listOf(secondary, primary, secondary), bounds.center)
        onDrawBehind {
            val breathe = kotlin.math.abs(sin(time.value / 3000f * PI.toFloat()))
            val glow = AURA_ALPHA_MIN + (AURA_ALPHA_MAX - AURA_ALPHA_MIN) * breathe
            val hue = kotlin.math.abs(time.value % 8000f / 4000f - 1f)
            translate(inset, inset) {
                drawOutline(outline, first, alpha = glow * hue, style = stroke)
                drawOutline(outline, second, alpha = glow * (1f - hue), style = stroke)
            }
        }
    }
}
