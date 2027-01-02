package com.example.data

import android.content.Context
import android.content.SharedPreferences

const val READER_THEME_FOLLOW_APP = 10

class PreferencesManager(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("novel_reader_prefs", Context.MODE_PRIVATE)

    // Pixel offsets are not text offsets. Only reuse an anchor for its exact saved position.
    internal fun saveTxtScrollAnchor(book: Book, chapter: Int, offset: Int, raw: Int, rebuilt: Boolean) {
        prefs.edit().putString("txt_scroll_${book.id}", "${book.addedTime}:$chapter:$offset:$raw:$rebuilt").apply()
    }

    internal fun txtScrollAnchor(book: Book, chapter: Int, rebuiltOnly: Boolean = false): Int? {
        val parts = prefs.getString("txt_scroll_${book.id}", null)?.split(':') ?: return null
        if (parts.size != 5 || parts[0].toLongOrNull() != book.addedTime || parts[1].toIntOrNull() != chapter ||
            parts[2].toIntOrNull() != book.scrollOffset || (rebuiltOnly && parts[4] != "true")) return null
        return parts[3].toIntOrNull()
    }


    /** Structured keyword metadata only, separate from the reading translation engines. */
    var multiLanguageOnlineLookup: Boolean
        get() = prefs.getBoolean("multi_language_online_lookup", true)
        set(value) = prefs.edit().putBoolean("multi_language_online_lookup", value).apply()

    var onlineFontSize: Float
        get() = prefs.getFloat("online_font_size", 17f).coerceIn(12f, 26f)
        set(value) = prefs.edit().putFloat("online_font_size", value).apply()

    var fontSize: Float
        get() = prefs.getFloat("font_size", 18f)
        set(value) {
            if (prefs.contains("line_height") && !prefs.contains("line_height_multiplier")) migrateLineHeight()
            prefs.edit().putFloat("font_size", value).apply()
        }

    var lineHeight: Float
        get() = prefs.getFloat("line_height", 28f)
        set(value) = prefs.edit().putFloat("line_height", value).remove("line_height_multiplier").apply()

    private fun Float.safeRange(min: Float, max: Float, fallback: Float): Float =
        if (isFinite()) coerceIn(min, max) else fallback

    private fun migrateLineHeight() {
        val size = fontSize.takeIf { it.isFinite() && it > 0f } ?: 18f
        lineHeightMultiplier = lineHeight / size
    }

    /** Migrate once, before an edit to the font size can change the denominator. */
    var lineHeightMultiplier: Float
        get() {
            if (!prefs.contains("line_height_multiplier") && prefs.contains("line_height")) {
                migrateLineHeight()
            }
            return prefs.getFloat("line_height_multiplier", 1.75f).safeRange(1.35f, 2.4f, 1.75f)
        }
        set(value) = prefs.edit().putFloat("line_height_multiplier", value.safeRange(1.35f, 2.4f, 1.75f)).apply()

    var paragraphSpacingDp: Float
        get() = prefs.getFloat("paragraph_spacing_dp", 8f).safeRange(0f, 24f, 8f)
        set(value) = prefs.edit().putFloat("paragraph_spacing_dp", value.safeRange(0f, 24f, 8f)).apply()

    var letterSpacingEm: Float
        get() = prefs.getFloat("letter_spacing_em", .02f).safeRange(-.02f, .15f, .02f)
        set(value) = prefs.edit().putFloat("letter_spacing_em", value.safeRange(-.02f, .15f, .02f)).apply()

    var fontWeightValue: Int
        get() = prefs.getInt("font_weight_value", 400).coerceIn(300, 600)
        set(value) = prefs.edit().putInt("font_weight_value", value.coerceIn(300, 600)).apply()

    var textAlignJustify: Boolean
        get() = prefs.getBoolean("text_align_justify", true)
        set(value) = prefs.edit().putBoolean("text_align_justify", value).apply()

    var cjkLatinAutoSpace: Boolean
        get() = prefs.getBoolean("cjk_latin_auto_space", true)
        set(value) = prefs.edit().putBoolean("cjk_latin_auto_space", value).apply()

    var chineseConversion: Int
        get() = prefs.getInt("chinese_conversion", 0).takeIf { it in 0..2 } ?: 0
        set(value) = prefs.edit().putInt("chinese_conversion", value.takeIf { it in 0..2 } ?: 0).apply()

    var showRuby: Boolean
        get() = prefs.getBoolean("show_ruby", true)
        set(value) = prefs.edit().putBoolean("show_ruby", value).apply()

    var marginHorizontal: Int
        get() {
            val stored = prefs.getInt("margin_horizontal", 22)
            if (stored < 12) marginHorizontal = 12
            return stored.coerceIn(12, 48)
        }
        set(value) = prefs.edit().putInt("margin_horizontal", value.coerceIn(12, 48)).apply()

    var marginVertical: Int
        get() = prefs.getInt("margin_vertical", 16).coerceIn(8, 40)
        set(value) = prefs.edit().putInt("margin_vertical", value.coerceIn(8, 40)).apply()

    fun novelWritingMode(bookId: Int): String =
        prefs.getString("novel_writing_mode_$bookId", "auto") ?: "auto"

    fun setNovelWritingMode(bookId: Int, mode: String) {
        prefs.edit().putString("novel_writing_mode_$bookId", mode).apply()
    }

    var firstLineIndent: Boolean
        get() = prefs.getBoolean("first_line_indent", true)
        set(value) = prefs.edit().putBoolean("first_line_indent", value).apply()

    var readerTheme: Int
        get() = prefs.getInt("reader_theme", READER_THEME_FOLLOW_APP)
        set(value) = prefs.edit().putInt("reader_theme", value).apply()

    /** 纸张纹理质感：0=纯色无纹，1=轻柔纸纹，2=标准立体。 */
    var paperTextureStrength: Int
        get() = prefs.getInt("paper_texture_strength", 2).coerceIn(0, 2)
        set(value) = prefs.edit().putInt("paper_texture_strength", value.coerceIn(0, 2)).apply()

    /** 纸张背面透字（透墨感）：0=关闭，1=轻透，2=真实透墨（默认）。 */
    var paperBleedThrough: Int
        get() = prefs.getInt("paper_bleed_through", 2).coerceIn(0, 2)
        set(value) = prefs.edit().putInt("paper_bleed_through", value.coerceIn(0, 2)).apply()

    var customBgColor: Int
        get() = prefs.getInt("custom_bg_color", 0xFFEFE6D5.toInt())
        set(value) = prefs.edit().putInt("custom_bg_color", value).apply()

    var customTextColor: Int
        get() = prefs.getInt("custom_text_color", 0xFF352A1E.toInt())
        set(value) = prefs.edit().putInt("custom_text_color", value).apply()

    var fontFamilyIndex: Int
        get() = prefs.getInt("font_family_index", 0)
        set(value) = prefs.edit().putInt("font_family_index", value).apply()

    /** A zero delay follows the system's long-press accessibility setting. */
    var readerSelectionEnabled: Boolean
        get() = prefs.getBoolean("reader_selection_enabled", true)
        set(value) = prefs.edit().putBoolean("reader_selection_enabled", value).apply()

    var readerSelectionHoldMs: Int
        get() = normalizeSelectionHoldMs(prefs.getInt("reader_selection_hold_ms", 0))
        set(value) = prefs.edit().putInt("reader_selection_hold_ms", normalizeSelectionHoldMs(value)).apply()

    private fun normalizeSelectionHoldMs(value: Int): Int =
        if (value <= 0) 0 else value.coerceIn(250, 2000)

    internal fun observeReaderSelection(onChange: () -> Unit): () -> Unit {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == "reader_selection_enabled" || key == "reader_selection_hold_ms") onChange()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        return { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    var pageTurnMode: Int
        get() = prefs.getInt("page_turn_mode", 0) // 0: 3D仿真, 1: 覆盖, 2: 平移, 3: 渐变, 4: 滚动
        set(value) = prefs.edit().putInt("page_turn_mode", value).apply()

    /** 电子书阅读器音量键翻页开关：默认开启；听书播放时自动放行给系统调音量。 */
    var novelVolumeKeyTurn: Boolean
        get() = prefs.getBoolean("novel_volume_key_turn", true)
        set(value) = prefs.edit().putBoolean("novel_volume_key_turn", value).apply()

    internal fun observeNovelVolumeKeyTurn(onChange: () -> Unit): () -> Unit {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == "novel_volume_key_turn") onChange()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        return { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    var customSplashPosterUri: String?
        get() = prefs.getString("custom_splash_poster_uri", null)
        set(value) = prefs.edit().putString("custom_splash_poster_uri", value).apply()

    var splashPureMode: Boolean
        get() = prefs.getBoolean("splash_pure_mode", false)
        set(value) = prefs.edit().putBoolean("splash_pure_mode", value).apply()

    /** 软件背景：0=默认（主题色），1=自定义图片。 */
    var appBackgroundMode: Int
        get() = prefs.getInt("app_background_mode", 0)
        set(value) = prefs.edit().putInt("app_background_mode", value).apply()

    /** 自定义背景图片本地路径（file://...），横竖屏统一按 Crop 填充。 */
    var customAppBackgroundUri: String?
        get() = prefs.getString("custom_app_background_uri", null)
        set(value) = prefs.edit().putString("custom_app_background_uri", value).apply()

    /** 自定义背景上的深色遮罩强度（0-50，%），保证上层文字/卡片可读。 */
    var appBackgroundDim: Int
        get() = prefs.getInt("app_background_dim", 20)
        set(value) = prefs.edit().putInt("app_background_dim", value.coerceIn(0, 50)).apply()

    var screenOrientationLock: Int
        get() = prefs.getInt("screen_orientation_lock", 0) // 0: 跟随系统, 1: 锁定竖屏, 2: 锁定横屏
        set(value) = prefs.edit().putInt("screen_orientation_lock", value).apply()

    var restReminderMinutes: Int
        get() = prefs.getInt("rest_reminder_minutes", 30)
        set(value) = prefs.edit().putInt("rest_reminder_minutes", value).apply()

    var autoNightMode: Boolean
        get() = darkThemeMode == DARK_MODE_DARK
        set(value) {
            darkThemeMode = if (value) DARK_MODE_DARK else DARK_MODE_LIGHT
        }

    var darkThemeMode: Int
        get() = when {
            prefs.contains(DARK_THEME_MODE) ->
                prefs.getInt(DARK_THEME_MODE, DARK_MODE_FOLLOW_SYSTEM)
                    .coerceIn(DARK_MODE_FOLLOW_SYSTEM, DARK_MODE_DARK)
            prefs.getBoolean("auto_night_mode", false) -> DARK_MODE_DARK
            prefs.contains("auto_night_mode") -> DARK_MODE_LIGHT
            else -> DARK_MODE_FOLLOW_SYSTEM
        }
        set(value) {
            val clamped = value.coerceIn(DARK_MODE_FOLLOW_SYSTEM, DARK_MODE_DARK)
            prefs.edit()
                .putInt(DARK_THEME_MODE, clamped)
                .putBoolean("auto_night_mode", clamped == DARK_MODE_DARK)
                .apply()
        }

    var blueLightFilter: Boolean
        get() = prefs.getBoolean("blue_light_filter", false)
        set(value) = prefs.edit().putBoolean("blue_light_filter", value).apply()

    var blueLightAlpha: Float
        get() = prefs.getFloat("blue_light_alpha", 0.15f)
        set(value) = prefs.edit().putFloat("blue_light_alpha", value).apply()

    /**
     * 在线漫画：仅在 Wi-Fi（或不限量网络）下预加载后续页。
     * 默认 false = 移动网络也预加载；开启后省流量，但弱网首次翻页会等一下。
     * 只影响"提前下载还没看到的页"，当前页始终会加载。
     */
    var preloadWifiOnly: Boolean
        get() = prefs.getBoolean("preload_wifi_only", false)
        set(value) = prefs.edit().putBoolean("preload_wifi_only", value).apply()

    var shelfUses3dView: Boolean
        get() = prefs.getBoolean(SHELF_USES_3D_VIEW, true)
        set(value) = prefs.edit().putBoolean(SHELF_USES_3D_VIEW, value).apply()

    var favoritesUse3dView: Boolean
        get() = prefs.getBoolean(FAVORITES_USE_3D_VIEW, true)
        set(value) = prefs.edit().putBoolean(FAVORITES_USE_3D_VIEW, value).apply()

    /** 界面语言：`zh`（默认）/ `en`。只影响文案，不动数据（分类名、书源 id 等）。 */
    var appLanguage: String
        get() = prefs.getString(APP_LANGUAGE, "zh") ?: "zh"
        set(value) = prefs.edit().putString(APP_LANGUAGE, value).apply()

    /** 书架多选/拖拽的「再次长按可拖动」提示已展示次数（最多 3 次，之后不再打扰）。 */
    var shelfDragHintShown: Int
        get() = prefs.getInt("shelf_drag_hint_shown", 0)
        set(value) = prefs.edit().putInt("shelf_drag_hint_shown", value.coerceIn(0, 3)).apply()

    var keepScreenOn: Boolean
        get() = prefs.getBoolean("keep_screen_on", true)
        set(value) = prefs.edit().putBoolean("keep_screen_on", value).apply()

    companion object {
        internal const val SHELF_USES_3D_VIEW = "shelf_uses_3d_view"
        internal const val FAVORITES_USE_3D_VIEW = "favorites_use_3d_view"
        internal const val APP_LANGUAGE = "app_language"
        internal const val DARK_THEME_MODE = "dark_theme_mode"
        const val DARK_MODE_FOLLOW_SYSTEM = 0
        const val DARK_MODE_LIGHT = 1
        const val DARK_MODE_DARK = 2
    }

    /**
     * 触控反馈（触觉）总开关。此前 LocalHapticsEnabled 在 MainActivity 里被硬编码为 true，
     * 设置项不存在 → 用户想关马达没有任何入口。开启后同时约束两条通路：
     * Compose 的 LocalHapticFeedback（波纹/滑块/底栏等）与 AppHaptics 的语义化震动。
     */
    var hapticsEnabled: Boolean
        get() = prefs.getBoolean("haptics_enabled", true)
        set(value) = prefs.edit().putBoolean("haptics_enabled", value).apply()

    var ttsSpeed: Float
        get() = prefs.getFloat("tts_speed", 1.0f)
        set(value) = prefs.edit().putFloat("tts_speed", value).apply()

    var ttsPitch: Float
        get() = prefs.getFloat("tts_pitch", 1.0f)
        set(value) = prefs.edit().putFloat("tts_pitch", value).apply()

    var totalReadTimeSeconds: Long
        get() = prefs.getLong("total_read_time_seconds", 0L)
        set(value) = prefs.edit().putLong("total_read_time_seconds", value).apply()

    internal var readingTotalsReconciled: Boolean
        get() = prefs.getBoolean("reading_totals_reconciled_v1", false)
        set(value) { check(prefs.edit().putBoolean("reading_totals_reconciled_v1", value).commit()) }
    internal var legacyUnattributedSeconds: Long
        get() = prefs.getLong("legacy_unattributed_read_seconds", 0L).coerceAtLeast(0)
        set(value) { check(prefs.edit().putLong("legacy_unattributed_read_seconds", value.coerceAtLeast(0)).commit()) }
    internal fun legacyDailyTotals(): Map<String,Long> = prefs.all.mapNotNull { (key,value) ->
        val date=key.removePrefix("daily_read_time_")
        if(key.startsWith("daily_read_time_") && Regex("\\d{4}-\\d{2}-\\d{2}").matches(date) && value is Long && value>0) date to value else null
    }.toMap()

    fun getDailyReadTime(dateStr: String): Long {
        return prefs.getLong("daily_read_time_$dateStr", 0L)
    }

    fun setDailyReadTime(dateStr: String, seconds: Long) {
        prefs.edit().putLong("daily_read_time_$dateStr", seconds.coerceAtLeast(0L)).apply()
    }

    /** 第九轮：全局无痕浏览开关（开启后阅读不计入统计；持久化） */
    var incognitoBrowsingEnabled: Boolean
        get() = prefs.getBoolean("incognito_browsing_enabled", false)
        set(value) = prefs.edit().putBoolean("incognito_browsing_enabled", value).apply()

    /** 「我喜欢的」密码保护开关：开启后进入该板块需先验证隐私 PIN（持久化） */
    var favoritesProtected: Boolean
        get() = prefs.getBoolean("favorites_protected", false)
        set(value) = prefs.edit().putBoolean("favorites_protected", value).apply()

    /** 第十一轮第 6 条：多语言搜索开关（开启后搜索词自动扩展各语言标题变体；默认开启，持久化） */
    var multiLanguageSearch: Boolean
        get() = prefs.getBoolean("multi_language_search", true)
        set(value) = prefs.edit().putBoolean("multi_language_search", value).apply()

    fun calculateStreak(): Int {
        val sdf = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault())
        val calendar = java.util.Calendar.getInstance()
        var count = 0
        while (true) {
            val dateStr = sdf.format(calendar.time)
            val duration = getDailyReadTime(dateStr)
            if (duration > 0) {
                count++
                calendar.add(java.util.Calendar.DAY_OF_YEAR, -1)
            } else {
                break
            }
        }
        return count
    }

    var showOverlayHeaderFooter: Boolean
        get() = prefs.getBoolean("show_overlay_header_footer", true)
        set(value) = prefs.edit().putBoolean("show_overlay_header_footer", value).apply()

    var novelCommentsEnabled: Boolean
        get() = prefs.getBoolean("novel_comments_enabled", true)
        set(value) = prefs.edit().putBoolean("novel_comments_enabled", value).apply()

    var showCommentUnderlines: Boolean
        get() = prefs.getBoolean("show_comment_underlines", true)
        set(value) = prefs.edit().putBoolean("show_comment_underlines", value).apply()

    var commentHighlightMinCount: Int
        get() = prefs.getInt("comment_highlight_min_count", 0).coerceIn(0, 100_000)
        set(value) = prefs.edit().putInt("comment_highlight_min_count", value.coerceIn(0, 100_000)).apply()

    var showCommentHeatRail: Boolean
        get() = prefs.getBoolean("show_comment_heat_rail", true)
        set(value) = prefs.edit().putBoolean("show_comment_heat_rail", value).apply()

    var showParagraphCommentBadges: Boolean
        get() = prefs.getBoolean("show_paragraph_comment_badges", true)
        set(value) = prefs.edit().putBoolean("show_paragraph_comment_badges", value).apply()

    var showChapterCommentFooter: Boolean
        get() = prefs.getBoolean("show_chapter_comment_footer", true)
        set(value) = prefs.edit().putBoolean("show_chapter_comment_footer", value).apply()

    var commentAggregateEnabled: Boolean
        get() = prefs.getBoolean("comment_aggregate_enabled", true)
        set(value) = prefs.edit().putBoolean("comment_aggregate_enabled", value).apply()

    var autoMatchCommentsForLocalBooks: Boolean
        get() = prefs.getBoolean("auto_match_comments_for_local_books", true)
        set(value) = prefs.edit().putBoolean("auto_match_comments_for_local_books", value).apply()

    var disabledCommentProviders: Set<String>
        get() = prefs.getStringSet("disabled_comment_providers_v1", null).orEmpty().toSet()
        set(value) = prefs.edit().putStringSet("disabled_comment_providers_v1", value.toSet()).apply()

    fun isCommentProviderEnabled(providerId: String): Boolean = providerId !in disabledCommentProviders

    fun setCommentProviderEnabled(providerId: String, enabled: Boolean) = synchronized(prefs) {
        val disabled = disabledCommentProviders
        disabledCommentProviders = if (enabled) disabled - providerId else disabled + providerId
    }

    internal fun observeCommentAvailability(onChange: () -> Unit): () -> Unit {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == "novel_comments_enabled" || key == "disabled_comment_providers_v1" ||
                key == "comment_aggregate_enabled") onChange()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        return { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    internal fun observeCommentDisplay(onChange: () -> Unit): () -> Unit {
        val keys = setOf("show_comment_underlines", "show_comment_heat_rail", "show_paragraph_comment_badges",
            "show_chapter_comment_footer", "comment_highlight_min_count")
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key in keys) onChange()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        return { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    var clickZoneLeftAction: Int
        get() = prefs.getInt("click_zone_left_action", 0) // 0: prev, 1: toggle bars, 2: next
        set(value) = prefs.edit().putInt("click_zone_left_action", value).apply()

    var clickZoneCenterAction: Int
        get() = prefs.getInt("click_zone_center_action", 1)
        set(value) = prefs.edit().putInt("click_zone_center_action", value).apply()

    var clickZoneRightAction: Int
        get() = prefs.getInt("click_zone_right_action", 2)
        set(value) = prefs.edit().putInt("click_zone_right_action", value).apply()

    var colorPrimaryIndex: Int
        get() = prefs.getInt("color_primary_index", 2)
        set(value) = prefs.edit().putInt("color_primary_index", value).apply()

    var colorSecondaryIndex: Int
        get() = prefs.getInt("color_secondary_index", 2)
        set(value) = prefs.edit().putInt("color_secondary_index", value).apply()

    /** 界面渲染画质：0=流畅 1=均衡 2=高(默认) 3=极致。 */
    var renderQuality: Int
        get() = prefs.getInt("render_quality", 2)
        set(value) = prefs.edit().putInt("render_quality", value.coerceIn(-1, 3)).apply()

    /** 每日阅读目标（分钟）。默认 60 分钟。 */
    var dailyGoalMinutes: Int
        get() = prefs.getInt("daily_goal_minutes", 60)
        set(value) = prefs.edit().putInt("daily_goal_minutes", value.coerceIn(5, 480)).apply()

    /** 阅读器屏幕亮度（0.02~1.0）。配合 readerFollowSystemBrightness 控制窗口真实硬件亮度。 */
    var readerBrightness: Float
        get() = prefs.getFloat("reader_brightness", 1.0f)
        set(value) = prefs.edit().putFloat("reader_brightness", value.coerceIn(0.02f, 1.0f)).apply()

    var readerFollowSystemBrightness: Boolean
        get() = prefs.getBoolean("reader_follow_system_brightness", true)
        set(value) = prefs.edit().putBoolean("reader_follow_system_brightness", value).apply()

    /** 自定义字体文件路径（内部存储）。空字符串表示未导入。 */
    var customFontPath: String
        get() = prefs.getString("custom_font_path", "") ?: ""
        set(value) = prefs.edit().putString("custom_font_path", value).apply()

    /* ── 卡片参数自定义（MAX 毛玻璃卡，设置页折叠栏可调）── */
    var cardBlurRadiusDp: Float
        get() = prefs.getFloat("card_blur_dp", 22f)
        set(value) = prefs.edit().putFloat("card_blur_dp", value.coerceIn(8f, 40f)).apply()

    var cardCornerRadiusDp: Float
        get() = prefs.getFloat("card_corner_dp", 16f)
        set(value) = prefs.edit().putFloat("card_corner_dp", value.coerceIn(2f, 48f)).apply()

    var cardTiltMaxDeg: Float
        get() = prefs.getFloat("card_tilt_deg", 6f)
        set(value) = prefs.edit().putFloat("card_tilt_deg", value.coerceIn(0f, 15f)).apply()

    var cardCameraDistMult: Float
        get() = prefs.getFloat("card_cam_mult", 5f)
        set(value) = prefs.edit().putFloat("card_cam_mult", value.coerceIn(3f, 12f)).apply()

    var cardRippleAlpha: Float
        get() = prefs.getFloat("card_ripple_a", 0.42f)
        set(value) = prefs.edit().putFloat("card_ripple_a", value.coerceIn(0.1f, 0.8f)).apply()

    var cardTintMix: Float
        get() = prefs.getFloat("card_tint_mix", 0.025f)
        set(value) = prefs.edit().putFloat("card_tint_mix", value.coerceIn(0f, 0.3f)).apply()

    var cardPressStrength: Float
        get() = prefs.getFloat("card_press_s", 1.25f)
        set(value) = prefs.edit().putFloat("card_press_s", value.coerceIn(0f, 2f)).apply()

    var cardPressRadius: Float
        get() = prefs.getFloat("card_press_r", 1.1f)
        set(value) = prefs.edit().putFloat("card_press_r", value.coerceIn(0.5f, 2.5f)).apply()

    var cardAlpha: Float
        get() = prefs.getFloat("card_alpha", 1f)
        set(value) = prefs.edit().putFloat("card_alpha", value.coerceIn(0.4f, 1f)).apply()

    /**
     * 一次性迁移：把旧安装里沉淀的 v1 出厂参数升到 v2 更醒目的默认档。
     * 已执行过则幂等跳过；用户手动调过的自定义值会被本次覆盖一次（升级代价，仅此一回）。
     */
    fun migrateCardTweaksDefaultsV2() {
        if (prefs.getBoolean("card_tweaks_migrated_v2", false)) return
        prefs.edit()
            .putFloat("card_tilt_deg", 6f)
            .putFloat("card_cam_mult", 5f)
            .putFloat("card_ripple_a", 0.42f)
            .putFloat("card_press_s", 1.25f)
            .putFloat("card_press_r", 1.1f)
            .putBoolean("card_tweaks_migrated_v2", true)
            .apply()
    }

    /** 一次性迁移 v3：将旧版偏重的 8% 卡片主题色洗底收敛到 2.5% 矿物微釉感。 */
    fun migrateCardTweaksDefaultsV3() {
        if (prefs.getBoolean("card_tweaks_migrated_v3", false)) return
        val current = prefs.getFloat("card_tint_mix", 0.08f)
        val editor = prefs.edit().putBoolean("card_tweaks_migrated_v3", true)
        if (kotlin.math.abs(current - 0.08f) < 0.005f) {
            editor.putFloat("card_tint_mix", 0.025f)
        }
        editor.apply()
    }

    var hasSeenOnboarding: Boolean
        get() = prefs.getBoolean("has_seen_onboarding", false)
        set(value) = prefs.edit().putBoolean("has_seen_onboarding", value).apply()

    var hasSeenWelcome: Boolean
        get() = prefs.getBoolean("has_seen_welcome", false)
        set(value) = prefs.edit().putBoolean("has_seen_welcome", value).apply()

    var hasConfiguredSource: Boolean
        get() = prefs.getBoolean("has_configured_source", false)
        set(value) = prefs.edit().putBoolean("has_configured_source", value).apply()

    var hasImportedLocalBook: Boolean
        get() = prefs.getBoolean("has_imported_local_book", false)
        set(value) = prefs.edit().putBoolean("has_imported_local_book", value).apply()

    var hasImportedCommunityComics: Boolean
        get() = prefs.getBoolean("has_imported_community_comics_v1", false)
        set(value) = prefs.edit().putBoolean("has_imported_community_comics_v1", value).apply()

    var showAdultSources: Boolean
        // Keep the old interface compatible; the former hidden gate is retired.
        get() = true
        @Suppress("UNUSED_PARAMETER")
        set(value) = prefs.edit().putBoolean("show_adult_sources", true).apply()

    var jsSourceRepoUrl: String
        get() = prefs.getString(
            "js_source_repo_url",
            "https://cdn.jsdelivr.net/gh/venera-app/venera-configs@main/index.json"
        ) ?: "https://cdn.jsdelivr.net/gh/venera-app/venera-configs@main/index.json"
        set(value) = prefs.edit().putString("js_source_repo_url", value).apply()

    var unifiedSourceRepoUrl: String
        get() = prefs.getString("unified_source_repo_url_v6", "") ?: ""
        set(value) = prefs.edit().putString("unified_source_repo_url_v6", value.trim()).apply()

    var searchHistory: List<String>
        get() {
            val raw = prefs.getString("search_history_v1", "[]") ?: "[]"
            return runCatching {
                val arr = org.json.JSONArray(raw)
                (0 until arr.length()).map { arr.optString(it) }
            }.getOrDefault(emptyList())
        }
        set(value) {
            val arr = org.json.JSONArray()
            value.take(20).forEach { arr.put(it) }
            prefs.edit().putString("search_history_v1", arr.toString()).apply()
        }

    var jsSourceHealthChecked: Boolean
        get() = prefs.getBoolean("js_source_health_checked_v3", false)
        set(value) = prefs.edit().putBoolean("js_source_health_checked_v3", value).apply()

    var ignoredUpdateVersion: String?
        get() = prefs.getString("update_ignored_version_tag", null)?.trim()?.takeIf { it.isNotEmpty() }
        set(value) {
            val cleaned = value?.trim()?.takeIf { it.isNotEmpty() }
            if (cleaned == null) prefs.edit().remove("update_ignored_version_tag").apply()
            else prefs.edit().putString("update_ignored_version_tag", cleaned).apply()
        }

    var updateMuteUntilMs: Long
        get() = prefs.getLong("update_mute_until_ms", 0L)
        set(value) = prefs.edit().putLong("update_mute_until_ms", value.coerceAtLeast(0L)).apply()

    var updateMuteDays: Int
        get() = prefs.getInt("update_mute_days", 0)
        set(value) = prefs.edit().putInt("update_mute_days", value.coerceIn(0, 365)).apply()
}

fun resolveDarkTheme(mode: Int, systemInDarkTheme: Boolean): Boolean = when (mode) {
    PreferencesManager.DARK_MODE_FOLLOW_SYSTEM -> systemInDarkTheme
    PreferencesManager.DARK_MODE_DARK -> true
    else -> false
}
