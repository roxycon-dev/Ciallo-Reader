package com.example.ui.theme

import android.graphics.Typeface
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.example.R

/**
 * UI and reader use bundled Noto SC. Each subset covers the same 4,357 code points;
 * Android provides fallback glyphs. OFL notices for both variable fonts are in assets/fonts.
 */
object AppFonts {

    // ------------------------------------------------------------------
    // 〇、打包字体装配（内部，必须最先声明：下面的公开字族都引用它们）
    // ------------------------------------------------------------------

    // Do not change UI weight matching when adding the reader's optical weights. Both reuse
    // the very same OFL files and only resolve the requested axis at render time.
    private val uiWeights = listOf(300, 365, 400, 500, 600, 700, 800)
    private val readerWeights = ((300..600 step 25).flatMap { listOf(it, (it - 35).coerceAtLeast(300)) }
        + uiWeights).distinct().sorted()

    @OptIn(ExperimentalTextApi::class)
    private fun bundled(
        regular: Int, variable: Int, fallback: FontFamily, weights: List<Int> = uiWeights,
    ): FontFamily = runCatching {
        require(regular != 0 && variable != 0)
        if (Build.VERSION.SDK_INT < 26) FontFamily(Font(regular)) else FontFamily(
            weights.map { weight ->
                Font(
                    resId = variable,
                    weight = FontWeight(weight),
                    variationSettings = FontVariation.Settings(FontVariation.weight(weight))
                )
            }
        )
    }.getOrDefault(fallback)

    private val uiSans = bundled(R.font.noto_sans_sc_regular, R.font.noto_sans_sc_variable, FontFamily.SansSerif)
    private val uiSerif = bundled(R.font.noto_serif_sc_regular, R.font.noto_serif_sc_variable, FontFamily.Serif)

    /** 界面默认体（正文、按钮、列表等一切 chrome）= Noto Sans SC。 */
    val Default: FontFamily = uiSans

    /** 衬线体：书籍标题、封面书名、四 Tab 页大标题 = Noto Serif SC。 */
    val Serif: FontFamily = uiSerif

    /** 黑体 / 无衬线 = Noto Sans SC（与 [Default] 同族）。 */
    val SansSerif: FontFamily = uiSans

    /** 等宽体：JSON 书源示例、代码、对齐要求高的数值。保持系统等宽族（跨机型差异小、省体积）。 */
    val Monospace: FontFamily = FontFamily.Monospace

    // ------------------------------------------------------------------
    // 二、阅读正文字族：与界面同源的 Noto CJK 子集
    // ------------------------------------------------------------------

    /** Resolve once in composition; native drawing and worker rasterization use the same face. */
    @Composable
    internal fun canvasTypeface(family: FontFamily, weight: FontWeight): Typeface {
        val resolver = LocalFontFamilyResolver.current
        val result = remember(resolver, family, weight) {
            runCatching { resolver.resolve(family, weight) }.getOrNull()
        }
        return result?.value as? Typeface ?: remember(family, weight) {
            Typeface.create(
                if (family == Serif || family == ReadingSerif) Typeface.SERIF else Typeface.SANS_SERIF,
                if (weight >= FontWeight.SemiBold) Typeface.BOLD else Typeface.NORMAL
            )
        }
    }

    /** 阅读用衬线体：`res/font/noto_serif_sc_regular.otf`。加载失败退回系统衬线族。 */
    val ReadingSerif: FontFamily by lazy {
        bundled(R.font.noto_serif_sc_regular, R.font.noto_serif_sc_variable, FontFamily.Serif, readerWeights)
    }

    /** 阅读用黑体：`res/font/noto_sans_sc_regular.otf`。加载失败退回系统无衬线族。 */
    val ReadingSansSerif: FontFamily by lazy {
        bundled(R.font.noto_sans_sc_regular, R.font.noto_sans_sc_variable, FontFamily.SansSerif, readerWeights)
    }

    // ------------------------------------------------------------------
    // 三、阅读器「字体」设置档位表
    // ------------------------------------------------------------------

    /**
     * 阅读器「字体」设置里的**内置档位**表（id 与 `prefs.fontFamilyIndex` 一一对应，
     * **不可重排**）。
     *
     * 注意：`Triple.first` 是写进 SharedPreferences 的存档值，已有用户的
     * `fontFamilyIndex` 就靠它解读 —— 只准往后追加，绝不能调整顺序或改名。
     * 「自定义字体」档（id = 4）在 ReaderScreen 里单独渲染（要带「+导入」按钮），
     * 不在此表中。
     *
     * 档位映射（0 跟随系统，1 / 2 走打包字体，3 等宽保留系统通用族）：
     *  - 0 系统字体 → 系统默认字族，有别于打包黑体
     *  - 1 衬线体   → Noto Serif SC
     *  - 2 黑体     → Noto Sans SC
     *  - 3 等宽体   → 系统等宽族（等宽场景对字形一致性要求低，且省体积）
     */
    fun readingFontFamilies(): List<Triple<Int, String, FontFamily>> =
        listOf(
            Triple(0, "系统字体", FontFamily.Default),
            Triple(1, "衬线体", ReadingSerif),
            Triple(2, "黑体", ReadingSansSerif),
            Triple(3, "等宽体", Monospace)
        )

    /**
     * 按 `prefs.fontFamilyIndex` 取实际字体族。
     *
     * @param index 用户选择的档位 id
     * @param custom 用户自定义字体；index == 4 时使用（原样走 `Typeface.createFromFile`）
     */
    fun readingFontFamily(index: Int, custom: FontFamily?): FontFamily =
        when (index) {
            1 -> ReadingSerif
            2 -> ReadingSansSerif
            3 -> Monospace
            4 -> custom ?: FontFamily.Default
            else -> FontFamily.Default
        }
}
