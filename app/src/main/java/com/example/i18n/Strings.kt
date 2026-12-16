package com.example.i18n

import com.example.i18n.tr

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 中英双语支持。
 *
 * 设计取舍：**以中文原文作为 key**。
 *
 * - 全项目 5000+ 条中文串，逐个起英文 key 既容易错位，也让 diff 不可读；
 * - 用原文当 key 时，翻译缺失只会退回中文——永远不会出现 "settings.title" 这种
 *   半成品符串跑到界面上；
 * - 迁移是渐进的：新页面直接写 `str.t("原文")`，旧页面保持原样也能跑。
 *
 * 只覆盖界面文案。**数据键不参与翻译**：分类名、书源 id、数据库里的
 * `DEFAULT_CATEGORY` 等都是持久化数据，翻译它们会直接把用户的分类改掉。
 */
enum class AppLanguage(val tag: String) {
    ZH("zh"),
    EN("en");

    companion object {
        fun of(tag: String?): AppLanguage =
            if (tag != null && tag.startsWith("en", ignoreCase = true)) EN else ZH
    }
}

/**
 * 全局语言状态。设置页改它 → 根组合读到 state 变化 → 整个界面立刻换语言，
 * 不需要重建 Activity，也不会把正在读的页面顶掉。
 */
object AppLocale {
    var language by mutableStateOf(AppLanguage.ZH)

    /** 非 Compose 上下文（Toast、通知、日志）取文案用。 */
    fun t(source: String): String = if (language == AppLanguage.EN) EN[source] ?: source else source
}

/**
 * 翻译入口（普通函数，读同一个可观察状态）。
 *
 * 与 `str.t(…)` 的区别只有一个：不用在 Composable 里先取 `val str = rememberStrings()`。
 * 在组合期调用时读的是 `AppLocale.language` 这个快照状态，切语言会正常触发重组。
 *
 * **词表是白名单**：没有条目的字符串原样返回，所以它可以安全地包住"可能是数据"的位置
 * （书名、分类名、文件名），不会把用户数据翻译掉。
 */
fun tr(source: String): String = AppLocale.t(source)

/** 一个语言的文案表。 */
class StringTable(private val language: AppLanguage) {

    fun t(source: String): String = if (language == AppLanguage.EN) EN[source] ?: source else source

    val isEnglish: Boolean get() = language == AppLanguage.EN

    /**
     * 带数字的短句。英文要区分单复数，中文不用，所以这类句子统一走函数，
     * 而不是把 `"$n 本"` 塞进字典。
     */
    fun books(count: Int): String =
        if (!isEnglish) "$count 本" else if (count == 1) "1 book" else "$count books"

    fun chapters(index: Int, total: Int): String =
        if (!isEnglish) "第 $index / $total 章" else "Ch. $index / $total"

    fun downloadedChapterCount(count: Int): String =
        if (!isEnglish) "已下载 $count 章" else if (count == 1) "1 chapter downloaded" else "$count chapters downloaded"

    fun removeDownloadedChapter(title: String): String =
        if (!isEnglish) "删除「$title」的下载" else "Remove download for $title"

    fun readPercent(percent: Int): String =
        if (!isEnglish) "已读 $percent%" else "Read $percent%"

    fun byAuthor(author: String): String = if (!isEnglish) "著  $author" else "by $author"

    fun version(name: String): String = if (!isEnglish) "版本 $name" else "Version $name"

    fun streak(days: Int): String =
        if (!isEnglish) "连续 $days 天" else if (days == 1) "1 day streak" else "$days day streak"

    fun todayMinutes(minutes: Int): String =
        if (!isEnglish) "今日已阅读 $minutes 分钟" else "Read $minutes min today"

    // ── 带插值的界面短句 ────────────────────────────────────────
    // 这些句子不能进字典（`"第 3/140 章"` 这种运行时字符串永远匹配不到 key），
    // 所以统一做成函数：中文拼原样，英文按英文语序拼。

    /** 书架上/详情里的「3/140 章」。 */
    fun chapterCounter(index: Int, total: Int): String =
        if (!isEnglish) "$index/$total 章" else "Ch. $index/$total"

    /** 阅读器顶部「第 3 章」。 */
    fun chapterLabel(index: Int): String = if (!isEnglish) "第 $index 章" else "Chapter $index"

    /** 「第 3 页」/「第 3 / 20 页」。 */
    fun pageLabel(index: Int): String = if (!isEnglish) "第 $index 页" else "Page $index"

    fun pageCounter(index: Int, total: Int): String =
        if (!isEnglish) "第 $index / $total 页" else "Page $index / $total"

    /** 新手引导「第 2 步，共 6 步」。 */
    fun stepCounter(step: Int, total: Int): String =
        if (!isEnglish) "第 $step 步，共 $total 步" else "Step $step of $total"

    /** 图表标题「周一阅读记录：」。 */
    fun dayReadLog(day: String): String = if (!isEnglish) "${day}阅读记录：" else "$day reading log:"

    /** 「本周共 120 分钟」。 */
    fun weekMinutes(minutes: Int): String =
        if (!isEnglish) "本周共 $minutes 分钟" else if (minutes == 1) "1 min this week" else "$minutes min this week"

    /** 休息提醒「已持续阅读 30 分钟，建议远眺片刻！」。 */
    fun restReminder(minutes: Int): String =
        if (!isEnglish) "已持续阅读 $minutes 分钟，建议远眺片刻！"
        else "You've been reading for $minutes min — look into the distance for a moment!"

    /** 「展开全部 12 条」。 */
    fun expandAll(count: Int): String =
        if (!isEnglish) "展开全部 $count 条" else if (count == 1) "Show 1 more" else "Show all $count"

    /** 清空搜索历史确认文案。 */
    fun clearSearchHistory(count: Int): String =
        if (!isEnglish) "将删除全部 $count 条历史搜索词，此操作不可撤销。"
        else if (count == 1) "This deletes your 1 saved search and cannot be undone."
        else "This deletes all $count saved searches and cannot be undone."

    /** 统计页「共 12 小时」。 */
    fun totalOf(value: String): String = if (!isEnglish) "共 $value" else "Total $value"

    /** 「12 项 · 共 34 MB」。 */
    fun itemsOfTotal(items: Int, total: String): String =
        if (!isEnglish) "$items 项 · 共 $total" else "$items items · $total"

    /** 「剩余 3 MB / 共 12 MB」。 */
    fun remainingOfTotal(remaining: String, total: String): String =
        if (!isEnglish) "剩余 $remaining / 共 $total" else "$remaining left of $total"

    /** 「共 240 页」。 */
    fun pagesTotal(count: Int): String =
        if (!isEnglish) "共 $count 页" else if (count == 1) "1 page" else "$count pages"

    // ── 带插值的状态/提示句（第四轮参数化） ─────────────────────

    fun sourcesReadable(count: Int): String =
        if (!isEnglish) "$count 个源可读" else if (count == 1) "1 source" else "$count sources"

    fun filterCount(count: Int): String =
        if (!isEnglish) "当前筛选 $count 本"
        else if (count == 1) "1 filtered result" else "$count filtered results"

    fun titleDisabled(title: String): String =
        if (!isEnglish) "$title · 已停用" else "$title · disabled"

    fun sourcesSubmitted(count: Int): String =
        if (!isEnglish) "已提交 $count 个书源"
        else if (count == 1) "1 source submitted" else "$count sources submitted"

    fun filesTotal(count: Int): String =
        if (!isEnglish) "共 $count 个文件" else if (count == 1) "1 file" else "$count files"

    fun downloadChapters(count: Int, sizeMb: String): String =
        if (!isEnglish) "下载 $count 话 · 约 $sizeMb MB"
        else if (count == 1) "Download 1 chapter · about $sizeMb MB"
        else "Download $count chapters · about $sizeMb MB"

    fun categoryName(name: String): String = if (!isEnglish) "分类 $name" else "Category $name"

    fun categorySelected(name: String): String =
        if (!isEnglish) "分类 $name，已选中" else "Category $name, selected"

    fun categoryLocked(name: String): String =
        if (!isEnglish) "分类『$name』已锁定" else "The \"$name\" category is locked"

    fun categoryCreated(name: String): String =
        if (!isEnglish) "已创建分类「$name」" else "Category \"$name\" created"

    fun categoryEmpty(name: String): String =
        if (!isEnglish) "在分类『$name』下还没有任何图书哦。您可以点击下方按钮导入新书到该分类！"
        else "Nothing in \"$name\" yet. Tap the button below to import a book here!"

    fun favouritesAdded(count: Int): String =
        if (!isEnglish) "已加入我喜欢的 $count 本"
        else if (count == 1) "Added 1 book to favourites" else "Added $count books to favourites"

    fun favouritesAddedPartial(added: Int, skipped: Int): String =
        if (!isEnglish) "已喜欢 $added 本，$skipped 本无来源已跳过"
        else "Liked $added, skipped $skipped without a source"

    fun comicIdLabel(id: String): String = if (!isEnglish) "编号：$id" else "ID: $id"

    fun highlightOf(name: String): String = if (!isEnglish) "神回 · $name" else "Highlight · $name"

    fun closeNamed(title: String): String = if (!isEnglish) "关闭$title" else "Close $title"

    fun yearLabel(year: String): String = if (!isEnglish) "${year}年" else year

    fun minutesValue(value: String): String =
        if (!isEnglish) "$value 分钟" else if (value == "1") "1 min" else "$value min"

    fun dailyAverage(average: String, previousName: String, previousText: String): String =
        if (!isEnglish) "日均 $average · 较$previousName $previousText"
        else "Daily $average · $previousText vs $previousName"

    fun migrateIntro(title: String): String =
        if (!isEnglish) "《$title》\n选择来源后，收藏、阅读进度与已读状态会按章节顺序迁移过去。"
        else "$title\nPick a source — favourites, progress and read state migrate chapter by chapter."

    fun expandRest(count: Int): String =
        if (!isEnglish) "展开其余 $count 个" else if (count == 1) "Show 1 more" else "Show $count more"

    fun switchedTo(node: String): String = if (!isEnglish) "已切换到 $node" else "Switched to $node"

    fun homeHttpCode(code: Int): String =
        if (!isEnglish) "首页返回 HTTP $code" else "Home page returned HTTP $code"
}

val LocalStrings = compositionLocalOf { StringTable(AppLanguage.ZH) }

/**
 * 带插值短句的顶层入口：内部按当前语言临时取一张表，调用方不需要 `str`。
 * 组合期调用会读到 `AppLocale.language`，切语言会正常触发重组。
 */
private fun table(): StringTable = StringTable(AppLocale.language)

fun chapterCounter(index: Int, total: Int): String = table().chapterCounter(index, total)
fun chapterLabel(index: Int): String = table().chapterLabel(index)
fun pageLabel(index: Int): String = table().pageLabel(index)
fun pageCounter(index: Int, total: Int): String = table().pageCounter(index, total)
fun stepCounter(step: Int, total: Int): String = table().stepCounter(step, total)
fun dayReadLog(day: String): String = table().dayReadLog(day)
fun weekMinutes(minutes: Int): String = table().weekMinutes(minutes)
fun restReminder(minutes: Int): String = table().restReminder(minutes)
fun expandAll(count: Int): String = table().expandAll(count)
fun clearSearchHistory(count: Int): String = table().clearSearchHistory(count)
fun totalOf(value: String): String = table().totalOf(value)
fun itemsOfTotal(items: Int, total: String): String = table().itemsOfTotal(items, total)
fun remainingOfTotal(remaining: String, total: String): String = table().remainingOfTotal(remaining, total)
fun pagesTotal(count: Int): String = table().pagesTotal(count)

// 第四轮：状态/提示类插值短句
fun sourcesReadable(count: Int): String = table().sourcesReadable(count)
fun filterCount(count: Int): String = table().filterCount(count)
fun titleDisabled(title: String): String = table().titleDisabled(title)
fun sourcesSubmitted(count: Int): String = table().sourcesSubmitted(count)
fun filesTotal(count: Int): String = table().filesTotal(count)
fun downloadChapters(count: Int, sizeMb: String): String = table().downloadChapters(count, sizeMb)
fun categoryName(name: String): String = table().categoryName(name)
fun categorySelected(name: String): String = table().categorySelected(name)
fun categoryLocked(name: String): String = table().categoryLocked(name)
fun categoryCreated(name: String): String = table().categoryCreated(name)
fun categoryEmpty(name: String): String = table().categoryEmpty(name)
fun favouritesAdded(count: Int): String = table().favouritesAdded(count)
fun favouritesAddedPartial(added: Int, skipped: Int): String = table().favouritesAddedPartial(added, skipped)
fun comicIdLabel(id: String): String = table().comicIdLabel(id)
fun highlightOf(name: String): String = table().highlightOf(name)
fun closeNamed(title: String): String = table().closeNamed(title)
fun yearLabel(year: String): String = table().yearLabel(year)
fun minutesValue(value: String): String = table().minutesValue(value)
fun dailyAverage(average: String, previousName: String, previousText: String): String =
    table().dailyAverage(average, previousName, previousText)
fun migrateIntro(title: String): String = table().migrateIntro(title)
fun expandRest(count: Int): String = table().expandRest(count)
fun switchedTo(node: String): String = table().switchedTo(node)
fun homeHttpCode(code: Int): String = table().homeHttpCode(code)

/** 便捷入口：Composable 里 `val str = LocalStrings.current`，随后 `str.t("…")`。 */
@Composable
fun rememberStrings(): StringTable = LocalStrings.current

/**
 * 英文文案。长度控制得比中文短——中文 4 字在 12sp 的药丸按钮里刚好，
 * 换成 "Continue Reading" 就会把按钮撑破，所以这里统一用短词。
 */
private val EN by lazy { englishDictionary() + coverEnglishDictionary() }

// Keep these out of the large English mapping method (JVM bytecode size limit).
private fun coverEnglishDictionary(): Map<String, String> = mapOf(
    "更换封面" to "Change cover",
    "选择封面应用位置" to "Choose where to apply",
    "微调当前封面" to "Adjust current cover",
    "从相册选择图片" to "Choose a photo",
    "从书内插图选取" to "Choose an illustration",
    "从漫画页选取" to "Choose a comic page",
    "查看插图" to "View illustration",
    "选择章节" to "Choose a chapter",
    "没有可用的图片" to "No images available",
    "将当前页设为封面" to "Use this page as cover",
    "设为书架封面" to "Use as shelf cover",
    "无法打开图片选择器" to "Cannot open the photo picker",
    "无法打开封面，请重试" to "Could not open this cover. Try again.",
    "图片无法解析，请更换其他图片" to "Cannot read this image. Choose another.",
    "2D 书卡预览" to "Show 2D cover",
    "3D 书脊预览" to "Show 3D spine",
    "2D 书卡" to "2D cover",
    "3D 书脊" to "3D spine",
    "封面预览" to "Cover preview",
    "书脊色预览" to "Spine color",
    "自定义封面" to "Custom",
    "原书自带" to "Original",
    "自动排版封面" to "Generated",
    "氛围留白" to "Soft frame",
    "满版裁剪" to "Full bleed",
    "水平镜像" to "Flip horizontally",
    "重置构图" to "Reset crop",
    "横图推荐使用氛围留白" to "Try Soft frame for wide images",
    "封面已更新" to "Cover updated",
    "恢复默认封面" to "Restore default cover",
    "已恢复默认封面" to "Default cover restored",
    "封面已变更，无法撤销" to "Cover changed. Cannot undo.",
    "恢复失败，请重试" to "Could not restore. Try again.",
    "自定义书封" to "Custom covers",
    "书架与收藏的自定义封面，不随缓存清理" to "Shelf and favorite covers are kept when clearing the cache.",
    "将移除书架和收藏的全部自定义封面并恢复默认封面。此操作无法撤销。" to "Remove all custom covers from your shelf and favorites and restore defaults? This cannot be undone.",
    "%d 张" to "Images: %d",
    "清理失败，请确认已解锁相关分类和收藏后重试" to "Unlock the affected categories and favorites, then try again.",
    "无法恢复自定义书封" to "Could not restore custom covers",
    "无法恢复书内插图" to "Could not restore illustrations",
    "部分自定义书封缺失，将使用默认封面" to "Some custom covers are missing. Their defaults will be used.",
)


private fun englishDictionary(): Map<String, String> = mapOf(
    // Tablet and foldable reading controls
    "全部暂停" to "Pause all",
    "始终单页" to "Single page",
    "始终双页" to "Two pages",
    "排版列数" to "Page layout",
    "智能双页" to "Smart spread",
    "侧边翻页，底部两角打开控制栏，避免手势误退出" to "Tap the sides to turn pages or a bottom corner for controls. Exit gestures are disabled.",
    "平板双手握持" to "Two-handed grip",
    "条漫横屏宽度" to "Strip width in landscape",
    "横屏平板或双页优先完整显示" to "Fit whole pages in tablet landscape and spread mode.",
    "竖屏单页，横屏自动双页。" to "One page in portrait, two in landscape.",
    "自动适配" to "Auto fit",
    "搜索与书源" to "Search and sources",
    "浏览筛选" to "Browse filters",
    "未找到与“%s”匹配的内容，请尝试更换关键词或书源" to "No matches for “%s”. Try another keyword or source.",
    "扩展名称" to "Alternate title",
    "查看详情 · 在线目录" to "View details · Online chapters",
    "准备下载" to "Preparing download",
    "项" to "items",
    "取消选择" to "Deselect",
    "选择" to "Select",
    "所有%s都没有匹配“%s”的内容" to "No matches in %s for “%s”.",
    "平面" to "Flat",
    "立体" to "Deep",
    "减少1分钟" to "Decrease by 1 min",
    "增加1分钟" to "Increase by 1 min",
    "查看搜索、目录与正文请求。需要反馈时可以复制日志。" to "Review requests for search, chapters and text. Copy the log to include it in feedback.",
    "复制全部" to "Copy all",
    "（已清空）" to "(Cleared)",
    "粘贴 JSON 配置" to "Paste JSON configuration",
    "确定导入" to "Confirm import",
    "输入「阅读」书源合集的 JSON 地址。导入时会跳过不兼容的书源。" to "Enter the JSON URL of a Legado source collection. Incompatible sources will be skipped.",
    "开始导入" to "Start import",
    "书源管理" to "Manage sources",
    "调试日志" to "Debug log",
    "Venera 源" to "Venera sources",
    "已验证" to "Verified",
    "可登录" to "Sign-in available",
    "需验证" to "Verification required",
    "启用状态：%s" to "Status · %s",
    "脚本版本：%s" to "Script version · %s",
    "站内搜索：%s" to "Site search · %s",
    "章节阅读：%s" to "Chapter reading · %s",
    "章节下载：%s" to "Chapter downloads · %s",
    "搜索登录：%s" to "Sign-in for search · %s",
    "阅读 / 下载登录：%s" to "Sign-in for reading or downloads · %s",
    "作品资料以源站实际返回为准。启用状态表示是否参与搜索。" to "Book details come from the source. Only enabled sources are included in searches.",
    "Roxy 捧着魔法书等你翻开第一页～" to "Roxy is waiting for you to turn the first page.",
    "Ciallo Reader · Roxy 陪伴 ✨" to "Ciallo Reader · With Roxy ✨",
    "⏱ %s阅读 %s（日均 %s）" to "⏱ %s · %s read (%s a day)",
    "⏱ %s暂无阅读记录，从一页开始 ✨" to "⏱ %s · No reading yet. Start with one page ✨",
    "🎯 每日目标 %d 分钟 · 完成 %d%%" to "🎯 Daily goal %d min · %d%% complete",
    "分享%s阅读报告" to "Share reading report for %s",
    "%d 本藏书 · %d 本读完" to "%d books · %d finished",
    "%s 阅读明细" to "Reading details for %s",
    "%s 起" to "From %s",
    "共 %d 个目录" to "%d folders",
    "清理可再生缓存 · 约 %s" to "Clear rebuildable cache · About %s",
    "清理%s" to "Clear %s",
    "删除「%s」" to "Delete “%s”",
    "%s，" to "%s, ",
    "将删除「%s」%s约 %s。" to "Deleting “%s” will remove %sabout %s.",
    "已释放 %s" to "Freed %s",
    "附近设备" to "Nearby device",
    "无法写入所选目录，请换一个文件夹" to "Cannot write to this folder. Choose another one.",
    "自动备份" to "Automatic backups",
    "关闭后不会自动备份；卸载重装会丢掉书源和下载的书" to "Without automatic backups, reinstalling the app removes sources and downloaded books.",
    "已开启，还需要选择一个备份目录" to "Enabled · Choose a backup folder",
    "立即备份" to "Back up now",
    "备份内容与「保存本地备份」相同，保留最近 3 份。" to "Includes the same data as a local backup. Keeps the three most recent copies.",
    "选择备份目录" to "Choose backup folder",
    "更换目录" to "Change folder",
    "\n请修复资源后重试，或使用本地备份保存当前可用内容。" to "\nFix these items and retry, or save the available content as a local backup.",
    "%s / %s 项数据" to "%s / %s items",
    "%s/s  ·  约剩 %s 秒" to "%s/s  ·  About %s s left",
    "新增 %s 项 · 合并 %s 项 · 跳过 %s 项" to "%s added · %s merged · %s skipped",
    "已选 %d 类 · " to "%d categories selected · ",
    "%s 本书 · %s 项收藏 · 内容约 %s" to "%s books · %s favorites · About %s",
    "已开启 · %s · %s" to "Enabled · %s · %s",
    "已开启，尚未备份 · %s" to "Enabled, no backup yet · %s",
    "%s 本书 · %s 项收藏\n%s 条数据 · 解包约 %s" to "%s books · %s favorites\n%s items · About %s unpacked",
    "未测试" to "Not tested",
    "测试中…" to "Testing…",
    "排队中…" to "Queued…",
    "检测完成：%d/%d 个节点可用" to "Checked %d/%d available nodes",
    "可用（搜索到 %s 本）" to "Available (%s results)",
    "站点可达，搜索服务暂不可用（官网故障）" to "Site reachable, search service unavailable",
    "不可用（搜索被重定向到主页，非真实镜像）" to "Unavailable (search redirected to the home page)",
    "不可用（%s）" to "Unavailable (%s)",
    "连接失败" to "Connection failed",
    "保存失败，请重试" to "Could not save. Please try again.",
    "源仓库刷新完成，共 %d 个漫画源" to "Refreshed %d comic sources",
    "已加载 %d 个漫画源（含内置与缓存），部分更新失败，可重试" to
        "Loaded %d comic sources, including bundled and cached sources. Some updates failed. Try again.",
    "源仓库刷新失败或仓库为空，请检查网络后重试" to "Refresh failed or repository empty. Check your connection and retry.",
    "共 %s 项" to "%s items",
    "没有匹配的音色" to "No matching voices",
    "在线音色列表加载失败" to "Could not load the online voice list",

    "网页登录" to "Web sign-in",
    "登录成功会自动返回；页面可上下滑动" to "Signs in and returns automatically; the page scrolls normally",
    "没有找到登录表单，请在网页中手动登录" to "No sign-in form found; please sign in manually on the page",
    "登录表单的结构已变化，请在网页中手动登录" to "The sign-in form has changed; please sign in manually on the page",
    "页面已加载，可以上下滑动操作；登录成功后窗口会自动关闭" to "Page loaded. You can scroll and interact; this window closes automatically after sign-in.",

    "密码箱" to "Password vault",
    "加密保存在本机，升级 App 不会丢；不随备份迁移到新设备" to "Encrypted on this device. Survives app updates, but is not included in backups.",
    "系统安全存储不可用，密码箱暂时无法读写。请在设备解锁后重试，或检查系统安全设置。" to "Secure storage is unavailable, so the password vault cannot be read or written. Unlock the device and try again, or check the system security settings.",
    "还没有保存的账号" to "No saved accounts yet",
    "登录书源时勾选「保存到密码箱」，或点下面的按钮手动添加。" to "Tick \"Save to password vault\" when signing in to a source, or add one manually below.",
    "添加账号" to "Add account",
    "已保存到密码箱" to "Saved to password vault",
    "保存失败：系统安全存储不可用或字段为空" to "Save failed: secure storage unavailable or fields are empty",
    "删除密码箱账号" to "Delete vault account",
    "将删除「%s」保存的账号密码，书源本身的登录状态不受影响。" to "The saved account for \"%s\" will be deleted. The source sign-in state itself is not affected.",
    "复制账号" to "Copy username",
    "复制密码" to "Copy password",
    "已复制账号" to "Username copied",
    "已复制密码" to "Password copied",
    "书源：%s" to "Source: %s",
    "只保存在本机（加密），不会上传；升级 App 后仍然可用。" to "Stored encrypted on this device only and never uploaded; still available after app updates.",
    "删除这条账号" to "Delete this account",
    "保存到密码箱" to "Save to password vault",
    "加密保存在本机，升级 App 不会丢" to "Encrypted on this device; survives app updates",
    "已从密码箱自动填入账号；登录成功后会自动更新密码箱" to "Filled from the password vault; the vault is updated after a successful sign-in",
    "改用内置网页登录（可过人机验证）" to "Use in-app web sign-in (passes human checks)",
    "返回账号密码登录" to "Back to username and password",
    "内置接口登录没有成功，已自动改用站点网页登录。账号密码会自动填入；如果页面出现人机验证，按页面提示点一下即可。" to "The built-in sign-in failed, so the site web sign-in was opened. Credentials are filled automatically; if a human check appears, follow the prompt on the page.",
    "网页登录成功，正在同步登录状态…" to "Web sign-in succeeded; syncing the session…",
    "网页登录成功但会话同步失败，请重试" to "Web sign-in succeeded but the session could not be synced. Try again.",
    "正在打开站点登录页…" to "Opening the site sign-in page…",
    "已自动填写账号密码并提交，等待站点响应…" to "Credentials filled and submitted; waiting for the site…",
    "没有找到登录表单，请在下方网页中手动登录" to "No sign-in form found; please sign in manually in the page below",
    "登录表单的结构已变化，请在下方网页中手动登录" to "The sign-in form has changed; please sign in manually in the page below",
    "站点在做人机验证，正在尝试自动通过；若页面出现复选框请点一下" to "The site is running a human check. Trying to pass it automatically; tap the checkbox if one appears.",
    "已提交账号，等待站点建立会话…" to "Credentials submitted; waiting for the site to establish a session…",
    "页面已加载，请在下方网页中完成登录（成功后自动返回）" to "Page loaded. Complete the sign-in below; this window closes automatically on success.",
    "已建立站点会话，正在同步登录状态…" to "Session established; syncing sign-in state…",
    "长时间没有检测到登录会话：若页面一直停在验证，请稍后再试" to "No session detected for a while. If the page is stuck on a check, try again later.",
    "正在用内置接口登录…" to "Signing in with the built-in API…",
    "邮箱或密码未通过站点校验" to "The site rejected the email or password",
    "站点要求人机验证，内置登录无法通过，可改用内置网页登录" to "The site requires a human check that the built-in sign-in cannot pass; use in-app web sign-in",
    "站点要求人机验证，内置登录无法通过" to "The site requires a human check that the built-in sign-in cannot pass",
    "请求过于频繁，请稍后再试（HTTP 429）" to "Too many requests. Try again later (HTTP 429).",
    "登录接口未按预期响应，站点可能已改版" to "The sign-in endpoint responded unexpectedly; the site may have changed",
    "正在同步登录状态…" to "Syncing sign-in state…",

    "后退 15 秒" to "Back 15 seconds",
    "前进 15 秒" to "Forward 15 seconds",
    "语音来源" to "Voice source",
    "系统语音" to "System voice",
    "Edge 语音" to "Edge voices",
    "自定义语音" to "Custom voice",
    "联网朗读会将当前语段发送给所选语音服务。" to "Online speech sends the current text segment to the selected voice service.",
    "配置自定义语音" to "Configure custom voice",
    "收起音色" to "Hide voices",
    "选择音色" to "Choose voice",
    "重试在线音色" to "Retry online voice list",
    "语音接口地址" to "Speech endpoint",
    "访问密钥（可选）" to "API token (optional)",
    "语音模型" to "Voice model",
    "音色名称" to "Voice name",
    "接口接受 JSON 格式的朗读请求，并返回音频。" to "The service accepts a JSON speech request and returns audio.",
    "在线语音连接超时" to "The online voice service timed out",
    "Edge 语音连接失败" to "Could not connect to Edge voices",
    "自定义语音请求失败" to "Custom voice request failed",
    "无法播放语音音频" to "Could not play generated speech",
    "下一章加载失败" to "Could not load the next chapter",
    "正文方向" to "Writing direction",
    "随书籍" to "Book default",
    "横排" to "Horizontal",
    "竖排" to "Vertical",
    "范围批注" to "Passage annotations",
    "书签与批注" to "Bookmarks and annotations",
    "还没有这类记录" to "No entries here yet",
    "正文选段" to "Text selection",
    "查看阅读进度" to "Show reading progress",
    "电量" to "Battery",
    "全书" to "Book",
    "本章约剩" to "To chapter end: ≈",
    "分钟" to "min",
    "左手 L" to "Left-hand L",
    "右手 L" to "Right-hand L",
    "错页微调" to "Page offset",
    "批注" to "Note",
    "摘录卡" to "Quote card",
    "选段起点" to "Selection start",
    "选段终点" to "Selection end",
    "向前一个字" to "Previous character",
    "向后一个字" to "Next character",
    "无法复制选段" to "Could not copy selection",
    "暂停听书" to "Pause narration",
    "开始听书" to "Start narration",
    "听书设置" to "Audio settings",
    "停止自动翻页" to "Stop auto-turn",
    "秒" to "s",
    "选中文字" to "Selected text",
    "查词" to "Look up",
    "查词与批注" to "Look up or annotate",
    "添加批注" to "Add annotation",
    "笔记（可选）" to "Note (optional)",
    "下划线" to "Underline",
    "高亮" to "Highlight",
    "导出阅读时刻" to "Export reading moment",
    "分享摘录图片" to "Share excerpt image",
    "已复制选段" to "Selection copied",
    "摘录预览" to "Excerpt preview",
    "保存摘录图片" to "Save excerpt image",
    "无法生成摘录图片" to "Could not generate the excerpt image",
    "导入 StarDict、MDX 或 MOBI 词典后即可离线查看释义。" to "Import a StarDict, MDX or MOBI dictionary to look up definitions offline.",
    "可选 MDX、MOBI、PRC 或 ZIP；StarDict 请同时选择同名的 .ifo、.idx 和 .dict。MDX 可和配套 MDD 同选，但只导入文字释义。" to "Choose MDX, MOBI, PRC or ZIP. For StarDict, select the matching .ifo, .idx and .dict files together. You can select matching MDD files with an MDX, but only text definitions are imported.",
    "段" to "paragraphs",
    "正在准备语音" to "Preparing speech",
    "本章没有可朗读的正文" to "No readable text in this chapter",
    "可续听" to "Ready to resume",
    "继续听书" to "Resume listening",
    "从阅读位置听起" to "Listen from reading position",
    "停止听书" to "Stop listening",
    "收起播放设置" to "Hide playback settings",
    "播放设置" to "Playback settings",
    "语速" to "Voice speed",
    "音调" to "Pitch",
    "书源排序" to "Source order",
    "自定义排序" to "Custom order",
    "按加载速度" to "By load speed",
    "调整顺序" to "Reorder sources",
    "保存顺序" to "Save order",
    "向上移动" to "Move up",
    "向下移动" to "Move down",
    "按实际搜索的成功响应耗时排序，未测量的书源排在后面。" to "Ranks successful search times. Sources without a measurement appear last.",
    "用箭头移动书源，保存后立即生效。" to "Use the arrows to move sources, then save.",
    "条下载记录" to "download records",
    "校验入库…" to "Checking and saving…",
    "正在加载下一章" to "Loading the next chapter",
    "未完成的任务会停止，已存入书架的书籍保留。" to "Unfinished downloads will stop. Books on the shelf will stay.",
    "优先使用已配置的 AI，其次系统翻译与免 Key 在线翻译" to "Uses configured AI, then system translation or free online translation",
    "阿里百炼 Qwen Flash 需要中国内地地区的 API Key" to "Alibaba Cloud Qwen Flash requires a mainland China API key",
    "已切换备用翻译" to "Used a fallback translator",
    "系统翻译对白…" to "Translating with Android…",
    "段落间隔" to "Paragraph pause",
    "跟随朗读段落" to "Follow spoken text",
    "定时停止" to "Sleep timer",
    "本章结束" to "End of chapter",
    "定时关闭" to "Timer off",
    "选择系统音色" to "Choose system voice",
    "收起系统音色" to "Hide system voices",
    "搜索语言或音色" to "Search languages or voices",
    "自动匹配" to "Match language automatically",
    "管理系统语音" to "Manage system voices",
    "朗读引擎初始化失败" to "Could not initialize the speech engine",
    "无法启动后台朗读服务" to "Could not start background playback",
    "音频暂不可用，请重试" to "Audio unavailable. Try again.",
    "请先安装系统朗读语音" to "Install a system speech voice first",
    "朗读请求失败" to "Could not start speech",
    "朗读失败，请检查系统语音引擎" to "Speech failed. Check your system speech engine.",
    "词典查词" to "Dictionary",
    "离线词典" to "Offline dictionaries",
    "从正文选词" to "Select from text",
    "输入单词或短语" to "Enter a word or phrase",
    "管理词典" to "Manage dictionaries",
    "导入 StarDict 后即可离线查看释义。" to "Import a StarDict dictionary to look up definitions offline.",
    "离线词典未找到这个词" to "No offline definitions found",
    "用有道在线查词" to "Look up on Youdao",
    "无法打开浏览器" to "Could not open the browser",
    "长按文字，拖动选区手柄选择单词或短语。" to "Touch and hold the text, then drag the handles to select a word or phrase.",
    "查询选中文字" to "Look up selection",
    "选择一个 StarDict ZIP，或同时选择同名的 .ifo、.idx 和 .dict 文件。也可使用压缩索引和正文。" to "Choose a StarDict ZIP, or select its matching .ifo, .idx and .dict files together. Compressed index and data files are supported.",
    "导入词典" to "Import dictionary",
    "无法打开文件选择器" to "Could not open the file picker",
    "无法导入词典，请检查文件是否齐全或格式是否受支持" to "Could not import. Check that the dictionary files are complete and supported.",
    "StarDict 主词条最多 400 万条，单个索引解压后不能超过 256 MiB。" to "StarDict supports up to 4 million headwords and 256 MiB per uncompressed index.",
    "MDD 是配套资源，请同时选择同名的 MDX；目前只导入文字释义。" to "MDD is a resource file. Select the matching MDX too. Only text definitions are imported.",
    "此 MDX 版本不受支持，目前支持 MDict 1.x 和 2.x。" to "Unsupported MDX version. The reader supports MDict 1.x and 2.x.",
    "此 MDX 使用不受支持的加密方式，请选择无需口令的词典。" to "Unsupported MDX encryption. Choose a dictionary that does not require a password.",
    "此 MDX 使用不受支持的压缩方式，请换用未压缩或 zlib 版本。" to "Unsupported MDX compression. Choose an uncompressed or zlib version.",
    "无法读取词典库" to "Could not read the dictionary library",
    "无法读取词典释义" to "Could not read dictionary definitions",
    "无法更新词典" to "Could not update the dictionary",
    "无法删除词典" to "Could not delete the dictionary",
    "确认删除" to "Confirm deletion",
    "本章已播完" to "Chapter finished",
    "没有匹配的系统音色" to "No matching system voices",
    // ── 底部导航 ────────────────────────────────────────────────
    "统计" to "Stats",
    "设置" to "Settings",

    // ── 书架页 ──────────────────────────────────────────────────
    "未知作者" to "Unknown",
    "正在阅读" to "Continue Reading",
    "继续阅读" to "Continue",
    "我的书架" to "My Shelf",
    "默认排序" to "Default",
    "按字母" to "A–Z",
    "最近阅读" to "Recent",
    "导入新书" to "Import",
    "切换列表" to "List",
    "切换 3D" to "3D",
    "我喜欢的" to "Favorites",
    "已锁定" to "Locked",
    "名称" to "Name",
    "打开" to "Open",
    "移动" to "Move",
    "准备中…" to "Preparing…",
    "删除下载" to "Remove download",
    "删除本章下载" to "Remove chapter download",
    "移动到分类" to "Move to category",
    "标记为已读完" to "Mark finished",
    "新建书架分类" to "New shelf category",
    "新建收藏分类" to "New favorites category",
    "重命名分类" to "Rename category",
    "删除分类" to "Delete category",
    "删除收藏分类" to "Delete favorites category",
    "默认分类不可删除。" to "The default category cannot be deleted.",
    "默认分类不可删除" to "The default category cannot be deleted",
    "无法删除" to "Cannot delete",
    "无法删除分类" to "Cannot delete category",
    "输入书名或作者" to "Title or author",
    "输入书名" to "Title",
    "输入作者" to "Author",
    "「书架空空如也」" to "Your shelf is empty",
    "立即前往在线书库" to "Browse the online library",
    "或者 导入本地 TXT / EPUB / Comic 文件" to "or import a local TXT / EPUB / comic file",
    "验证密码查看" to "Unlock",
    "「分类下没有图书」" to "Nothing in this category",
    "在此分类下导入新书" to "Import into this category",
    "已加入我喜欢的" to "Added to favorites",
    "已读完" to "Finished",
    "点击验证密码后查看" to "Unlock to view",
    "「我喜欢的」已锁定" to "Favorites are locked",
    "在漫画页点一下 ♡，喜欢的漫画都在这里 —— 不下载、不占空间，随时在线接着看。" to
        "Tap ♡ on any comic page. Favorites live here without downloads.",
    "去书库逛逛" to "Browse the library",
    "保持阅读，遇见更好的自己。" to "Keep reading, meet a better you.",
    "密码保护" to "Password",
    "验证密码后显示书籍 · 无痕阅读" to "Unlock to show books · private reading",
    "开启隐私模式后可为分类设置密码。" to "Turn on privacy mode to password-lock categories.",
    "设置密码保护" to "Set a password",
    "上一本" to "Previous",
    "下一本" to "Next",
    "，当前选中" to ", selected",

    // ── 设置页 ──────────────────────────────────────────────────
    "外观与主题" to "Appearance",
    "未标注" to "Unspecified",
    "分类" to "Categories",
    "目录工具" to "Chapter tools",
    "仅显示前 60 本，切换网格查看全部" to "Showing the first 60 · View all in grid",
    "阅读与交互" to "Reading & controls",
    "护眼与隐私" to "Eye care & privacy",
    "网络与数据" to "Network & data",
    "帮助与关于" to "Help & about",
    "日间模式" to "Day mode",
    "预览和调整主色调与强调色" to "Preview and tune the main and accent colors",
    "自定义卡片参数" to "Card tuning",
    "调整玻璃、圆角与按压反馈" to "Glass, corner radius and press feedback",
    "书库与发现" to "Library & discovery",
    "浏览布局、推荐偏好与屏蔽管理" to "Layout, recommendations and blocked sources",
    "开屏海报设置" to "Splash poster",
    "自定义开屏海报" to "Custom splash poster",
    "选择相册图片" to "Choose from gallery",
    "海报预览" to "Poster preview",
    "软件背景设置" to "App background",
    "软件背景" to "Background",
    "背景预览" to "Background preview",
    "背景遮罩强度" to "Background dimming",
    "选择背景图片" to "Choose background",
    "更换图片" to "Replace image",
    "屏幕方向" to "Orientation",
    "方向锁定" to "Orientation lock",
    "锁定竖屏" to "Portrait",
    "锁定横屏" to "Landscape",
    "画面与性能" to "Display & performance",
    "渲染画质" to "Render quality",
    "极简" to "Minimal",
    "流畅" to "Smooth",
    "均衡" to "Balanced",
    "高" to "High",
    "极致" to "Ultra",
    "触控反馈" to "Haptics",
    "翻页效果" to "Page turn",
    "护眼与提醒" to "Eyes & reminders",
    "定时休息" to "Break timer",
    "关" to "Off",
    "15分" to "15m",
    "30分" to "30m",
    "45分" to "45m",
    "60分" to "60m",
    "自定义提醒时间" to "Custom break time",
    "夜间模式" to "Night mode",
    "护眼滤镜" to "Blue-light filter",
    "仅 Wi-Fi 预加载漫画" to "Preload comics on Wi-Fi only",
    "当前强度" to "Strength",
    "隐私与安全" to "Privacy & security",
    "隐私模式" to "Privacy mode",
    "已开启 · 分类密码保护与无痕阅读" to "On · category locks and private reading",
    "设置 6 位密码，为分类加锁" to "Set a 6-digit code to lock categories",
    "管理" to "Manage",
    "存储管理" to "Storage",
    "网络工具箱" to "Network toolbox",
    "代理、DoH 与 IPv4 优先" to "Proxy, DoH and IPv4 preference",
    "代理模式" to "Proxy mode",
    "跟随系统" to "Follow system",
    "直连" to "Direct",
    "代理地址" to "Proxy host",
    "端口" to "Port",
    "用户名（可选）" to "Username (optional)",
    "密码（加密保存）" to "Password (stored encrypted)",
    "保存代理" to "Save proxy",
    "测试代理" to "Test proxy",
    "请填写有效代理地址和端口" to "Enter a valid proxy host and port",
    "系统安全存储不可用，代理密码未保存" to "Secure storage is unavailable; proxy password was not saved",
    "DNS over HTTPS" to "DNS over HTTPS",
    "改善污染与解析失败；新建客户端时生效" to "Bypass DNS pollution; applies to newly created clients",
    "DoH 服务" to "DoH provider",
    "IPv4 优先" to "Prefer IPv4",
    "避免无 IPv6 路由时反复连接超时" to "Avoid repeated IPv6 timeouts without a working route",
    "更改会清理 DNS 缓存，并应用于之后新建的网络客户端；重启应用可让已有客户端全部采用新设置。" to "Changes clear the DNS cache and apply to newly created clients. Restart the app to update existing clients.",
    "使用说明" to "Guide",
    "网络工具箱使用说明" to "Network toolbox guide",
    "这里统一设置所有书源、下载和图片请求的网络方式。" to "These settings apply to every book source, download and image request.",
    "功能简介" to "What it does",
    "代理模式：跟随系统、直连、HTTP、SOCKS5。用电脑代理时选 HTTP 或 SOCKS5，并填写地址和端口。" to "Proxy mode: Follow system, Direct, HTTP or SOCKS5. For a computer proxy, choose HTTP or SOCKS5 and enter its host and port.",
    "DNS over HTTPS：域名解析失败或被污染时打开，解析会更稳定。" to "DNS over HTTPS: turn on when domains fail to resolve or look polluted.",
    "IPv4 优先：网络没有 IPv6 时打开，减少反复连接超时。" to "Prefer IPv4: turn on when the network has no IPv6 route, to avoid repeated connect timeouts.",
    "测试代理：保存后点“测试代理”，能连上就说明代理可用。" to "Test proxy: after saving, tap Test proxy; a successful check means the proxy works.",
    "常见报错怎么办" to "Common errors",
    "无法解析服务器地址：打开 DoH；仍然失败就切换代理模式。" to "Cannot resolve server address: turn on DoH; if it still fails, switch proxy mode.",
    "连接超时或无法连接：检查代理地址和端口；不用代理时切到“直连”或“跟随系统”。" to "Timeout or cannot connect: check the proxy host and port; without a proxy, switch to Direct or Follow system.",
    "代理认证失败（407）：检查代理用户名和密码，或更换代理模式。" to "Proxy authentication failed (407): check the proxy username and password, or switch proxy mode.",
    "安全连接失败（证书）：切换直连或更换代理，并确认手机日期和时间正确。" to "Secure connection failed (certificate): switch to Direct or another proxy, and make sure the phone date and time are correct.",
    "连接被重置或提前中断：开关 DoH、切换代理模式，或换一个网络。" to "Connection reset or interrupted: toggle DoH, switch proxy mode, or try another network.",
    "只有某个书源失败：多半是该站点暂时不可用，换源或稍后再试。" to "Only one source fails: the site is probably temporarily unavailable; switch sources or try again later.",
    "修改设置后重启应用，已建立的连接也会使用新设置。" to "Restart the app after changes so existing connections also use the new settings.",
    "无法解析服务器地址。请到设置 → 网络工具箱打开 DoH，或切换代理模式后重试。" to "Cannot resolve the server address. Open DoH in Settings → Network toolbox, or switch proxy mode and try again.",
    "代理认证失败（407）。请检查代理用户名和密码，或更换代理模式。" to "Proxy authentication failed (407). Check the proxy username and password, or switch proxy mode.",
    "安全连接失败（证书校验）。请切换代理或直连模式，并确认设备日期和时间正确。" to "Secure connection failed (certificate check). Switch to Direct or another proxy, and make sure the device date and time are correct.",
    "连接超时。请尝试切换直连、跟随系统或代理模式；使用代理时请检查地址和端口。" to "Connection timed out. Try Direct, Follow system or another proxy mode; if using a proxy, check its host and port.",
    "代理连接失败。请检查代理地址、端口和账号，或更换代理模式。" to "Proxy connection failed. Check the proxy host, port and credentials, or switch proxy mode.",
    "无法连接到服务器。请切换代理模式；使用 HTTP/SOCKS5 时请检查地址、端口和账号。" to "Cannot reach the server. Switch proxy mode; with HTTP/SOCKS5, check the host, port and credentials.",
    "连接被重置或提前中断。请更换代理模式，或尝试开关 DoH 后重试。" to "The connection was reset or interrupted. Switch proxy mode, or toggle DoH and try again.",
    "网络连接异常。请切换网络或代理模式后重试。" to "Network connection error. Switch network or proxy mode and try again.",
    "网络请求失败，请到设置 → 网络工具箱检查代理和 DNS 设置。" to "Network request failed. Check the proxy and DNS settings in Settings → Network toolbox.",
    "查看存储占用与离线文件" to "Storage use and offline files",
    "数据管理" to "Data",
    "设备互传与备份" to "Transfer & backup",
    "帮助手册" to "Help",
    "关于" to "About",
    "最新版本" to "Up to date",
    "GitHub 发布页" to "GitHub releases",
    "更新目录" to "Changelog",
    "导出启动诊断" to "Export startup diagnostics",
    "启动诊断" to "Startup diagnostics",
    "语言" to "Language",
    "界面语言" to "App language",
    "切换后立即生效，无需重启。" to "Applies instantly. No restart needed.",
    "English" to "English",
    "简约" to "Simple",
    "跟随主题" to "Follow theme",
    "↓ 已到本章开头 · 继续下拉返回上一章" to "↓ Start of chapter · pull down for the previous one",
    "搜索章节..." to "Search chapters…",
    "关闭阅读排版" to "Close typography",
    "自定义触控功能分区" to "Custom touch zones",
    "输入关键词..." to "Enter a keyword…",
    "未找到匹配" to "No matches",
    "定时休息提醒" to "Break reminder",
    "好的" to "OK",
    "在线小说" to "Online novel",
    "正在加载正文" to "Loading text",
    "本章没有内容" to "No content in this chapter",
    "缩小字号" to "Smaller text",
    "放大字号" to "Larger text",
    "正在准备章节，当前正文仍可阅读" to "Preparing the chapter — current text is still readable",
    "切换阅读控件" to "Toggle reading controls",
    "收藏预设" to "Saved presets",
    "临时合页 / 取消" to "Fold / cancel",
    "阅读进度" to "Progress",
    "最近收藏" to "Recently added",
    "最近更新" to "Recently updated",
    "来源失效" to "Source expired",
    "按需下载" to "On demand",
    "清理后漫画翻译将不可用，直到重新下载模型。" to "Comic translation stays off until the model is re-downloaded.",
    "封面" to "Covers",
    "书籍文件" to "Book files",
    "网页登录信息" to "Web logins",
    "网页本地数据" to "Web local data",
    "登录与浏览记录" to "Logins & history",
    "网页浏览资料" to "Browsing data",
    "浏览器数据" to "Browser data",
    "启动海报" to "Splash poster",
    "设置备份" to "Settings backup",
    "已安装书源" to "Installed sources",
    "书架与阅读数据" to "Shelf & reading data",
    "应用设置" to "App settings",
    "应用状态数据" to "App state",
    "封面与图片缓存" to "Cover & image cache",
    "漫画图片缓存" to "Comic image cache",
    "临时文件" to "Temp files",
    "缓存文件" to "Cache files",
    "全部清理" to "Clear all",
    "删除所选" to "Delete selected",
    "安装包已不存在，请重新下载" to "The package is gone. Download again",
    "无法写入选择的位置" to "Couldn't write to that location",
    "正在下载更新" to "Downloading update",
    "正在校验安装包" to "Verifying package",
    "选择安装方式" to "Choose install method",
    "更新已就绪" to "Update ready",
    "更新下载未完成" to "Download incomplete",
    "发现新版本" to "New version available",
    "关闭更新窗口" to "Close update window",
    "书库" to "Library",
    "返回上一层" to "Back",
    "下载任务" to "Downloads",
    "全部小说" to "All novels",
    "全部漫画" to "All comics",
    "书源" to "Sources",
    "去管理/登录" to "Manage / Sign in",
    "漫画正在下载" to "Downloading comics",
    "查看进度" to "View progress",
    "未找到结果" to "No results",
    "小说源" to "Novel sources",
    "漫画源" to "Comic sources",
    "管理与导入书源" to "Manage & import sources",
    "回到顶部" to "Back to top",
    "无网络连接" to "No network",
    "请检查网络设置后重试" to "Check your network and retry",
    "请求失败" to "Request failed",
    "服务无响应" to "No response",
    "当前书源站点暂无响应，请稍后重试或切换书源" to "Source isn't responding. Retry or switch sources",
    "当前书源需要账号身份验证" to "This source needs an account",
    "去登录" to "Sign in",
    "安全验证拦截" to "Blocked by security check",
    "目标站点已启用安全防护，请稍后重试" to "The site blocked the request. Try later",
    "数据解析失败" to "Couldn't parse the response",
    "返回数据格式异常，无法解析内容" to "Unexpected response format",
    "请求超时" to "Timed out",
    "网络请求超时，请重试" to "Network timed out. Retry",
    "检索图书" to "Search books",
    "在上方输入书名、作者或关键词" to "Enter a title, author or keyword above",
    "登录中…" to "Signing in…",
    "登录失败，请检查账号密码" to "Sign-in failed. Check your account",
    "搜索书名或作者" to "Search title or author",
    "搜索" to "Search",
    "搜索历史" to "Search history",
    "清空搜索历史？" to "Clear search history?",
    "管理书源" to "Manage sources",
    "关闭书源选择" to "Close source picker",
    "聚合搜索" to "All sources",
    "聚合漫画（全部）" to "All comic sources",
    "同时搜索所有已启用的漫画源" to "Search every enabled comic source",
    "聚合小说（全部）" to "All novel sources",
    "同时搜索所有已启用的小说源（网文/电子书）" to "Search every enabled novel source",
    "当前选择" to "Selected",
    "欢迎使用书库" to "Welcome to the library",
    "本地图书" to "Local books",
    "本地阅读" to "Read locally",
    "在线搜索" to "Online search",
    "高级设置" to "Advanced",
    "阅读" to "Read",
    "正在准备..." to "Preparing…",
    "已暂停" to "Paused",
    "已完成" to "Done",
    "已存入书架" to "Added to shelf",
    "打开源组跳转面板" to "Open source groups",
    "跳转到源组" to "Jump to source group",
    "回到搜索顶部" to "Back to search top",
    "无结果" to "No results",
    "当前位置" to "Current",
    "超时" to "Timed out",
    "链接超时" to "Link timed out",
    "详情暂时无法加载" to "Details unavailable",
    "源不可用" to "Source unavailable",
    "发现" to "Discover",
    "推荐" to "For you",
    "连载" to "Ongoing",
    "停更" to "Hiatus",
    "状态未知" to "Unknown",
    "聚合书源" to "All sources",
    "来源" to "Source",
    "浏览结果" to "Results",
    "查看详情" to "Details",
    "已加载作品暂无匹配" to "No matches yet",
    "换个分类，遇见新故事" to "Try another category",
    "这个书源暂时没有数据" to "This source has no data yet",
    "还有更多原站内容，可以继续查找" to "More available on the source",
    "试试其他分类，或清除筛选继续浏览" to "Try another category or clear filters",
    "下拉刷新，或换个书源继续发现" to "Pull to refresh or switch sources",
    "继续查找" to "Load more",
    "清除筛选" to "Clear filters",
    "原站推荐" to "Source picks",
    "不感兴趣" to "Not interested",
    "分享" to "Share",
    "暂停更新" to "Paused",
    "发现设置" to "Discovery settings",
    "连接中断，已保留上次内容" to "Disconnected. Showing the last results",
    "阅读统计" to "Reading stats",
    "「暂无阅读统计记录」" to "No reading stats yet",
    "本周阅读明细" to "This week",
    "本月" to "This month",
    "今年" to "This year",
    "上周" to "Last week",
    "上月" to "Last month",
    "去年" to "Last year",
    "年" to "Year",
    "分享阅读报告" to "Share report",
    "阅读总览" to "Overview",
    "每日目标" to "Daily goal",
    "当前连续" to "Current streak",
    "本周点亮" to "Days this week",
    "阅读时段" to "Sessions",
    "减少目标15分钟" to "−15 min",
    "增加目标15分钟" to "+15 min",
    "立即前往书架阅读" to "Go to the shelf",
    "不足1分钟" to "Under a minute",
    "首次记录" to "First record",
    "本周阅读天数" to "Days this week",
    "周期阅读天数" to "Days in period",
    "这一天没有阅读记录" to "No reading on this day",
    "阅读时长" to "Time read",
    "书签" to "Bookmarks",
    "更多" to "More",
    "上一章" to "Previous chapter",
    "下一章" to "Next chapter",
    "排版设置" to "Typography",
    "全文搜索" to "Search in book",
    "书签列表" to "Bookmarks",
    "自动滚屏" to "Auto-scroll",
    "停止自动滚屏" to "Stop auto-scroll",
    "已开启语音听书" to "Text-to-speech on",
    "朗读播放器" to "Speech player",
    "上一段" to "Previous",
    "下一段" to "Next",
    "播放暂停" to "Play / pause",
    "播放" to "Play",
    "停止朗读" to "Stop narration",
    "返回阅读" to "Return to reading",
    "查看在线目录" to "Open online catalog",
    "返回上次处" to "Back to last position",
    "本章暂无正文" to "No text in this chapter",
    "重试加载" to "Retry",
    "已经是最后一页了" to "Last page",
    "已经是第一页了" to "First page",
    "松开切换下一章" to "Release for the next chapter",
    "松开返回上一章" to "Release for the previous chapter",
    "继续上滑进入下一章" to "Swipe up for the next chapter",
    "继续下拉返回上一章" to "Pull down for the previous chapter",
    "朗读中" to "Reading aloud",
    "听书模式" to "Speech mode",

    // ── 帮助 / 手册 ────────────────────────────────────────────
    "书库使用手册" to "Library handbook",
    "书库使用手册已更新：快速掌握搜索、下载与书源管理。" to "Library handbook updated: search, downloads and source management in a nutshell.",
    "1. 快速上手" to "1. Getting started",
    "2. 搜索与搜索历史" to "2. Search and history",
    "3. 下载与进度" to "3. Downloads and progress",
    "4. 书源管理" to "4. Source management",
    "5. 漫画阅读" to "5. Reading comics",
    "6. 常见问题" to "6. FAQ",
    "在这里，您可以轻松导入本地电子书，或开启云端在线书源自由搜索。" to
        "Import local e-books here, or turn on cloud sources to search online.",
    "书库右上角下载按钮可打开下载面板查看任务进度、速度与剩余大小；支持小说整本下载和漫画章节下载，完成后可离线阅读。漫画下载支持暂停后续传；Z-Library 下载前可能需要登录，按提示进入登录窗口即可。" to
        "The download button at the top right opens the download panel with progress, speed and remaining size. Whole novels and comic chapters can be downloaded for offline reading, and comic downloads resume after pausing. Z-Library may require sign-in first — follow the prompt.",
    "在线阅读优先加载当前页并渐进显示后续图片，支持单页、滚动和仿真翻页等模式。章节可添加书签；作品详情可查看标签、神回入口及神回排行榜。站外链接章节一般只能在线阅读，推荐优先选择站内章节下载。" to
        "Online reading loads the current page first and fills in the rest, with single-page, scroll and curl modes. Chapters can be bookmarked; details show tags, highlight entries and the highlight ranking. Off-site chapters are online-only — prefer on-site chapters for downloads.",
    "什么是 JSON 书源？" to "What is a JSON source?",
    "JSON 书源是一种不需要修改 APP 代码即可扩展站点检索的配置文件，兼容「开源阅读 Legado」社区规则。您只需用选择器描述搜索、目录和图片规则：" to
        "A JSON source is a config file that adds new site search without touching app code. It follows the Legado rule format: describe search, catalog and image rules with selectors.",
    "查看JSON模板" to "View JSON template",
    "漫画/图集站 JSON 模板（可直接复制修改）：" to "JSON template for comic / gallery sites (copy and edit):",
    "管理书源：可启用或停用来源、导入自定义 JSON 书源、更新 Venera 漫画源，也可删除失效源。成人漫画源已固定开启，无需连续点击解锁或打开专用开关；等待 Venera 源列表更新后，返回书库并在漫画书源选择器中选择对应来源。自定义源兼容 Legado 规则与 JSON API。" to
        "Manage sources: enable or disable them, import custom JSON sources, update Venera comic sources, or delete broken ones. Adult comic sources are always on — no repeated taps or dedicated switch. After the Venera list refreshes, go back to the library and pick the source in the comic source selector. Custom sources support Legado rules and JSON APIs.",
    "点击搜索框且输入为空时，会显示最近 10 条搜索历史；点历史词直接搜索，点“清空”删除全部历史。漫画聚合搜索会优先显示先返回的结果，再补齐其他源和标题变体；个别源失败不会阻塞其他源。" to
        "Tapping the empty search field shows the last 10 searches; tap one to search again, or Clear to wipe them. Comic search shows the fastest results first, then fills in other sources and title variants — one failing source never blocks the rest。",

    // ── 通用按钮 / 状态 ────────────────────────────────────────
    "关闭书源窗口" to "Close source window",
    "关闭分类窗口" to "Close category window",
    "关闭帮助" to "Close help",
    "关闭来源详情" to "Close source details",
    "关闭阅读设置" to "Close reading settings",
    "取消编辑" to "Stop editing",
    "删除一位" to "Remove one",
    "删除书源" to "Delete source",
    "删除分区" to "Delete section",
    "删除节点" to "Delete node",
    "新建" to "New",
    "新建预设" to "New preset",
    "添加" to "Add",
    "编辑" to "Edit",
    "返回" to "Back",
    "重试" to "Retry",
    "错误" to "Error",
    "检测" to "Check",
    "收起 ⌃" to "Collapse ⌃",
    "更多 ⌄" to "More ⌄",
    "还原默认" to "Reset to default",
    "保存自定义缩放" to "Save custom zoom",
    "重命名预设" to "Rename preset",
    "用当前设置更新预设" to "Update preset with current settings",
    "阅读预设" to "Reading presets",
    "本漫画独立设置" to "Per-comic settings",
    "工具移到另一侧" to "Move tools to the other side",
    "左右滑动选页 · 点击进入" to "Swipe to browse · tap to open",
    "旋转 90°" to "Rotate 90°",
    "裁剪" to "Crop",
    "裁剪选区" to "Crop selection",
    "查看封面" to "View cover",
    "查看日志" to "View log",
    "复制日志" to "Copy log",
    "整理所选数据" to "Organise selection",
    "打包所选内容" to "Bundle selection",
    "放所选内容" to "Bundle selection",
    "放入「我喜欢的」哪个分类？" to "Which favourites category?",
    "整理得整整齐齐啦~" to "All tidy now~",
    "藏书整理得整整齐齐啦~" to "Your shelf is all tidy now~",
    "留下它的名字" to "Keep its name",
    "这一刻的想法" to "A thought for this moment",
    "操作出错" to "Something went wrong",
    "未知页面" to "Unknown page",

    // ── 书架 / 下载 ────────────────────────────────────────────
    "书架" to "Shelf",
    "打开书架" to "Open shelf",
    "打开书源管理" to "Open source management",
    "搜索书架" to "Search shelf",
    "搜索图书" to "Search books",
    "清空搜索" to "Clear search",
    "收起搜索" to "Collapse search",
    "刷新发现" to "Refresh discover",
    "下载" to "Download",
    "下载与阅读" to "Download and read",
    "下载本章" to "Download this chapter",
    "下载管理中心" to "Download manager",
    "选择下载格式" to "Choose download format",
    "选择书源" to "Choose source",
    "清除下载临时文件" to "Clear download temp files",
    "暂无进行中的下载任务" to "No downloads in progress",
    "安装包已下载，可继续安装" to "Package downloaded — continue installing",
    "安装包已保留。如果尚未完成安装，可以重试或导出安装包" to
        "The package was kept. If installing did not finish, retry or export it",
    "已下载" to "Downloaded",
    "已加密" to "Encrypted",
    "已选中" to "Selected",
    "需登录" to "Sign-in required",
    "来源暂不可用（已保留缓存信息与阅读进度）" to "Source unavailable (cache and progress kept)",
    "换个书源继续看" to "Try another source",
    "迁移到该来源" to "Migrate to this source",
    "其它书源里没找到同名作品，可先在书库搜索确认。" to
        "No same-title work in other sources — search the library to confirm first.",
    "部分资源无法带走，请查看提示后确认继续" to "Some resources cannot be carried over — review the notice and continue",
    "检查数据完整性" to "Verify data integrity",
    "包含受保护内容，请先设置本机隐私 PIN，再继续导入" to
        "Contains protected content — set a local privacy PIN before importing",
    "验证隐私密码后即可查看其中的书籍" to "Enter the privacy password to view these books",
    "该书已不在书库中" to "This book is no longer in the library",

    // ── 分类 / 神回 ────────────────────────────────────────────
    "章节插图" to "Chapter images",
    "插图" to "Images",
    "本章进度" to "Chapter progress",
    "为这一话打分" to "Rate this chapter",
    "神回" to "Highlight",
    "神回封面预览" to "Highlight cover preview",
    "神回排行榜" to "Highlight ranking",
    "排行榜陀螺仪视差" to "Ranking gyro parallax",

    // ── 外观 / 动效 ────────────────────────────────────────────
    "立体透视强度（越大越立体）" to "3D perspective depth (higher = deeper)",
    "主题色叠加浓度" to "Accent tint strength",
    "卡片不透明度" to "Card opacity",
    "卡片圆角" to "Card corner radius",
    "压力形变半径" to "Press deformation radius",
    "压力形变强度" to "Press deformation strength",
    "壁纸玻璃模糊（自定义壁纸＋高或极致画质）" to "Wallpaper glass blur (custom wallpaper + high/ultra quality)",
    "开屏海报" to "Splash poster",
    "快捷操作" to "Quick actions",
    "帮助中心" to "Help centre",

    // ── 漫画翻译 ───────────────────────────────────────────────
    "整页自动翻译" to "Auto-translate page",
    "免 Key 翻译" to "Key-free translation",
    "开启整页自动翻译即可使用" to "Turn on full-page auto-translation to start",
    "仅将识别到的对白发送给在线翻译服务。" to "Only recognized dialogue is sent to the online translation service.",
    "使用自定义 AI 接口" to "Use custom AI provider",
    "未配置 · 点击设置" to "Not configured · Tap to set up",
    "免 Key 翻译达到服务限额，请稍后重试" to "The key-free translation service reached its limit. Try again later.",
    "免 Key 翻译服务拒绝了请求，请稍后重试" to "The key-free translation service rejected the request. Try again later.",
    "免 Key 翻译服务暂时不可用，请稍后重试" to "Key-free translation is temporarily unavailable. Try again later.",
    "免 Key 翻译请求超时，请检查网络后重试" to "Key-free translation timed out. Check your network and retry.",
    "在线翻译返回的对白格式有误，请重试" to "The translation service returned an invalid dialogue format. Try again.",
    "未获得有效译文，请检查原文语言后重试" to "No usable translation. Check the source language and retry.",
    "Gemini 接口格式" to "Gemini API format",
    "文字检测模型" to "Text detection model",
    "文字识别模型" to "Text recognition model",
    "气泡分割模型" to "Bubble segmentation model",
    "译文字号" to "Translated text size",

    // ── 互传 / 迁移 ────────────────────────────────────────────
    "传输记录" to "Transfer log",
    "继续传输" to "Resume transfer",
    "正在接收数据" to "Receiving data",
    "接收完成，准备导入" to "Received — ready to import",
    "对方已完成导入" to "The other device finished importing",
    "传输已取消，本机原有数据保留" to "Transfer cancelled — local data kept",
    "上次接收尚未完成，请让发送设备继续传输" to
        "The previous transfer did not finish — ask the sender to continue",
    "已识别 Ciallo 数据，请选择合并或整机迁移" to "Ciallo data found — merge or migrate the whole device",
    "附近设备权限已被系统撤回，请重新授权；同 Wi-Fi 互传仍可使用" to
        "Nearby-device permission was revoked — grant it again. Same-Wi-Fi transfer still works",
    "节点" to "Node",
    "自定义节点" to "Custom node",

    // ── 统计 ───────────────────────────────────────────────────
    "本周阅读趋势" to "This week's trend",
    "周一 至 周日" to "Mon – Sun",
    "上个月/年" to "Previous month/year",
    "下个月/年" to "Next month/year",
    "暂无时段数据（更新后开始记录每次阅读的起止时间）" to
        "No time-of-day data yet (sessions are recorded after this update)",
    "还没有阅读时长——去读一页，让曲线开始生长" to "No reading time yet — read a page and let the curve grow",
    "今日已阅读 " to "Read today ",

    // ── 引导 / 彩蛋 ────────────────────────────────────────────
    "点击跳过" to "Tap to skip",
    "从相册选择" to "Choose from gallery",
    "Roxy 庆祝" to "Roxy celebrates",
    "Roxy 为你欢呼 ～✨" to "Roxy cheers for you ~✨",
    "✨ 书签已保存" to "✨ Bookmark saved",
    "🌧️ 成功移出书架" to "🌧️ Removed from the shelf",
    "🎉 恭喜读完这本书！" to "🎉 You finished this book!",
    "📦 已移动到新书架" to "📦 Moved to the new shelf",
    "「还没有喜欢的漫画」" to "\"No favourite comics yet\"",
    "别难过，随时可以在新分类重新找到它~" to "Don't worry — you can find it again in another category~",
    "三体 (The Three-Body Problem)" to "The Three-Body Problem",
    "Ciallo Reader · 书库引擎" to "Ciallo Reader · Library engine",
    "Legado Rule Compatible · Venera JS 兼容" to "Legado rule compatible · Venera JS compatible",
    "3D 倾斜最大角度" to "Max 3D tilt angle",
    "真实阅读区域：拖动区域移动，四角缩放；校准时在选中区域滑动" to
        "Actual reading area: drag to move, drag a corner to resize; while calibrating, swipe inside the selection",
    "今天" to "Today",
    "本" to "vol.",

    // ── 漫画阅读设置 / 翻译面板 ────────────────────────────────
    "阅读模式" to "Reading mode",
    "阅读方向" to "Direction",
    "阅读背景" to "Background",
    "双页排列" to "Two-page spread",
    "垂直滚动" to "Vertical scroll",
    "缩放方式" to "Scale mode",
    "自动翻页" to "Auto page turn",
    "自动滚动" to "Auto scroll",
    "自动滚屏需切换到滚动模式" to "Auto-scroll needs scroll mode",
    "触控功能分区" to "Touch zones",
    "手势开关" to "Gesture switches",
    "图片预加载" to "Image preload",
    "画质增强" to "Quality boost",
    "裁边" to "Crop margins",
    "滤镜" to "Filters",
    "场景" to "Scene",
    "间距" to "Spacing",
    "旋转" to "Rotate",
    "旋转本页 +90°" to "Rotate this page +90°",
    "大图拆分" to "Split large images",
    "保存当前组合" to "Save current combo",
    "自定义缩放" to "Custom zoom",
    "背景已设置" to "Background set",
    "背景设置失败" to "Could not set background",
    "已恢复默认背景" to "Default background restored",
    "图片设置失败" to "Could not apply image",
    "未选择图片" to "No image selected",
    "封面尚未就绪" to "Cover not ready yet",
    "该话暂不可读" to "This chapter is not readable yet",
    "译文显示" to "Show translation",
    "译文缓存" to "Translation cache",
    "离线模型" to "Offline models",
    "翻译引擎（点击选择）" to "Translation engine (tap to pick)",
    "免费免 Key 在线机翻" to "Free online machine translation",
    "免费免配置" to "Free, no setup",
    "自定义 AI 接口" to "Custom AI endpoint",
    "上下文翻译" to "Context-aware translation",
    "返回引擎列表" to "Back to engines",
    "功能" to "Features",
    "免费服务拒绝请求，请切换网络或使用自定义 API" to
        "The free service refused — switch networks or use a custom API",
    "连接成功" to "Connected",
    "当前使用" to "In use",
    "点击选用" to "Tap to use",

    // ── 收藏 / 书架文案 ────────────────────────────────────────
    "在漫画页点一下 ♡，喜欢的漫画都在这里。不下载、不占空间，随时在线接着看。" to
        "Tap ♡ on any comic page and it lands here — no downloads, no storage cost.",
    "在漫画页点一下 ♡，喜欢的漫画都在这里。" to "Tap ♡ on a comic page — your favourites live here.",
    "「我喜欢的」中的收藏会保留。" to "Favourites in \"My favourites\" are kept.",
    "只用于「我喜欢的」，不会出现在书架的分类里。" to
        "Only used inside \"My favourites\" — it never shows up as a shelf category.",
    "用于「我的书架」里的本地书籍。" to "Applies to local books on \"My shelf\".",
    "写给自己下次重读的一句" to "A note for your next re-read",
    "写给下次重读的自己" to "A note for your next re-read",
    "半星也能准确表达喜欢的程度" to "Half stars capture how much you liked it",
    "倾斜手机时封面与光环反向位移，形成景深" to
        "Tilt the phone and the cover and halo shift in opposite directions for depth",
    "开屏海报已更新" to "Splash poster updated",
    "已还原默认海报" to "Default poster restored",
    "海报已设置" to "Poster set",

    // ── 提示 / Toast ──────────────────────────────────────────
    "已取消书签" to "Bookmark removed",
    "已更新神回 ✦" to "Highlight updated ✦",
    "已切换到 " to "Switched to ",
    "已合并节点" to "Nodes merged",
    "已添加自定义节点" to "Custom node added",
    "已创建分类「" to "Category created: \"",
    "已复制 JSON 示例模板到剪贴板" to "Sample JSON template copied",
    "新建成功" to "Created",
    "密码已更新" to "Password updated",
    "注册成功，已自动登录" to "Registered and signed in",
    "备份已保存" to "Backup saved",
    "排版参数已重置" to "Typography reset to defaults",
    "自定义字体已导入" to "Custom font imported",
    "字体导入失败" to "Font import failed",
    "日志已复制到剪贴板" to "Log copied",
    "错误日志已复制到剪贴板" to "Error log copied",
    "无法导出诊断，请稍后重试" to "Could not export diagnostics — try again",
    "无法打开 GitHub" to "Could not open GitHub",
    "无法打开发布页，请检查浏览器。" to "Could not open the release page — check your browser.",
    "无法打开注册页面" to "Could not open the sign-up page",
    "无法打开相册" to "Could not open the gallery",
    "无法打开浏览器，可先导出安装包后用文件管理器安装" to
        "No browser — export the package and install it from a file manager",
    "安装包已导出，可用文件管理器打开安装" to "Package exported — open it from a file manager to install",
    "隐私模式已关闭" to "Privacy mode off",
    "已请求整本下载，可在下载管理查看进度" to "Whole-book download requested — see Download manager",
    "站外链接章节暂不支持下载" to "Off-site chapters cannot be downloaded yet",
    "站外链接章节暂不支持在线阅读" to "Off-site chapters cannot be read online yet",
    "扒取失败，请检查网络后重试" to "Fetch failed — check your network and retry",
    "请输入有效的域名" to "Enter a valid domain",

    // ── 帮助段落 ──────────────────────────────────────────────
    "下载完成的书籍会出现在书架，点击即可打开阅读器，支持离线阅读。" to
        "Downloaded books land on the shelf — tap to open the reader, fully offline.",
    "在书库中搜索图书并点击“下载”，离线书籍将自动同步存入本地书架。" to
        "Search the library and tap Download — offline books sync onto your local shelf.",
    "结果卡片点击“下载/阅读”：小说自动后台下载到书架，漫画先进章节页，选择章节在线阅读或下载。" to
        "On a result card, Download/Read sends novels to the shelf in the background; comics open the chapter list to read or download chapter by chapter.",
    "输入书名或作者后点击搜索 / 回车；可按小说或漫画查看分类结果。点击搜索框会显示搜索历史，点历史词可直接再次搜索，也可一键清空。" to
        "Type a title or author, then tap search or press enter; filter results by novel or comic. Focusing the empty field shows recent searches — tap one to search again, or clear them all.",
    "顶部书源选择器可切换小说源或漫画源；选择“聚合漫画（全部）”可并行搜索已启用的漫画源。Venera 源可在书源管理中更新。" to
        "The source picker at the top switches between novel and comic sources; \"Aggregated comics (all)\" searches every enabled comic source in parallel. Venera sources can be updated in source management.",
    "中文网文，TXT 下载到书架阅读。原站下载包可能缺章或更新滞后。\n" to
        "Chinese web novel, TXT — download to your shelf. The original site package may miss chapters or lag behind.\n",
    "中文网文，TXT 下载到书架阅读；原站下载包可能缺章或更新滞后。\n" to
        "Chinese web novel, TXT — download to your shelf; the original package may miss chapters or lag behind.\n",
    "中文轻小说文库版 EPUB，含插图，下载入书架后阅读。译本信息以书内注明为准。\n" to
        "Chinese light-novel EPUB with illustrations — download to your shelf. Translation credits are as printed in the book.\n",
    "日本轻小说 Web 版，正文为中文机器翻译；缺译章节会提示等待译文。\n\n" to
        "Japanese light-novel web edition with machine-translated Chinese text; untranslated chapters ask you to wait.\n\n",
    "您最近还没有在本软件中阅读过小说哦。Roxy 已经乖乖为您备好了专属书签，快去读一章，开启您的阅读旅程并点亮统计图表吧！" to
        "You haven't read anything here recently. Roxy has a bookmark ready — read one chapter to start your journey and light up the stats!",
    "您的书架还没有任何书哦！Roxy 觉得有点寂寞。您可以点击下方按钮导入本地电子书，或者直接去在线书库挑选精彩的小说！" to
        "Your shelf is empty and Roxy feels lonely. Import a local e-book below, or browse the online library for something great!",
    "你的书架还没有任何书哦" to "Your shelf is empty",
    "在分类『" to "Nothing under \"",
    "下还没有任何图书哦。您可以点击下方按钮导入新书到该分类！" to
        "\" yet. Tap the button below to import a book into this category!",
    "留空时自动使用书名和章节号" to "Leave empty to use the title and chapter number",
    // ── 通用动作 / 状态（第三轮批量） ────────────────────────────
    "+导入" to "＋Import",
    "下一步" to "Next",
    "使用" to "Use",
    "使用中" to "In use",
    "倒序" to "Newest first",
    "正序" to "Oldest first",
    "全选" to "Select all",
    "取消全选" to "Deselect all",
    "全部" to "All",
    "全部 · 调整" to "All · Adjust",
    "完成" to "Done",
    "展开" to "Expand",
    "收起" to "Collapse",
    "已展开" to "Expanded",
    "已收起" to "Collapsed",
    "确认" to "Confirm",
    "稍后" to "Later",
    "找到" to "Found",
    "支持" to "Supported",
    "不支持" to "Not supported",
    "验证" to "Verify",
    "加载中" to "Loading",
    "处理中…" to "Working…",
    "检查中…" to "Checking…",
    "正在检查…" to "Checking…",
    "正在验证…" to "Verifying…",
    "扫描中…" to "Scanning…",
    "导出中…" to "Exporting…",
    "扒取中…" to "Fetching…",
    "正在准备图片…" to "Preparing image…",
    "正在保存图片" to "Saving image",
    "正在读取存储内容…" to "Reading storage…",
    "准备整本文件…" to "Preparing book file…",
    "校验完整性、版本和签名…" to "Checking integrity, version and signature…",
    "校验文件并存入书架…" to "Verifying and adding to shelf…",
    "未知大小" to "Unknown size",
    "未找到" to "Not found",
    "未声明" to "Unspecified",
    "未选中" to "Not selected",
    "未选择" to "Nothing selected",
    "已选择" to "Selected",
    "已停用" to "Disabled",
    "已启用" to "Enabled",
    "尚未开启" to "Not started yet",
    "尚未开始阅读" to "Not started",
    "立即开启阅读之旅" to "Start reading now",
    "继续滑动" to "Keep swiping",
    "0 分钟" to "0 min",
    " · 今" to " · today",
    "EPUB2 示例图书" to "EPUB2 sample book",
    "EPUB3 示例图书" to "EPUB3 sample book",

    // ── 书 / 分类 / 题材 ────────────────────────────────────────
    "书名" to "Title",
    "书名相似，作者相同" to "Same title, same author",
    "书名相似，请核对作品" to "Similar title — check the work",
    "小说" to "Novel",
    "漫画" to "Comic",
    "小说封面" to "Novel cover",
    "漫画封面" to "Comic cover",
    "小说详情" to "Novel details",
    "漫画详情" to "Comic details",
    "漫画名" to "Comic title",
    "前言" to "Preface",
    "第 1 部分" to "Part 1",
    "标签" to "Tags",
    "题材" to "Genre",
    "流派" to "Style",
    "女频" to "Female lead",
    "男频" to "Male lead",
    "新书" to "New",
    "完结" to "Completed",
    "已完结" to "Completed",
    "连载中" to "Ongoing",
    "章节更新" to "Chapter updates",
    "收藏" to "Favourite",
    "喜欢" to "Like",
    "取消喜欢" to "Unlike",
    "取消收藏" to "Remove from favourites",
    "已喜欢" to "Liked",
    "已喜欢，点击取消喜欢" to "Liked — tap to unlike",
    "加入我喜欢的" to "Add to favourites",
    "喜欢，加入我喜欢的" to "Like and add to favourites",
    "分类推荐" to "Category picks",
    "新建分类" to "New category",
    "收起新建分类" to "Close new category",

    // ── 书架 / 阅读 ────────────────────────────────────────────
    "已在书架 · 离线阅读" to "On your shelf · offline",
    "打开书架里的小说" to "Open a novel from your shelf",
    "长图分屏翻页" to "Page through tall images",
    "选择“适应宽度”或“铺满”时，长图逐屏翻动，相邻两屏略有重叠。" to "With Fit width or Fill, turn through tall images one screen at a time with a small overlap.",
    "连续阅读可上下滑动。使用翻页动画时，请切到单页并开启长图分屏翻页。" to "Scroll vertically here. For page animations, switch to single page and enable paging through tall images.",
    "按章号排序" to "Sort by chapter number",
    "下次下载时，同卷内按章号排列，无章号的章节保留原位" to "Next download sorts numbered chapters within each volume and keeps other chapters in place.",
    "下次下载时沿用源站目录顺序" to "Next download follows the source order.",
    "书架目录按同卷章号排列，无章号的章节保留原位" to "Sort numbered chapters within each volume and keep other chapters in place.",
    "书架目录沿用源站顺序" to "The bookshelf follows the source order.",
    "仅下载缺少的章节，跳过已下载、下载中、已暂停和站外章节。" to "Downloads missing chapters only. Skips completed, active, paused and external chapters.",
    "整本下载到书架" to "Download the whole book",
    "查看详情 · 整本下载" to "View details · download all",
    "跟随全局设置" to "Follow global settings",
    "仅当前漫画生效" to "This comic only",
    "自动阅读中" to "Auto-reading",
    "开始自动阅读" to "Start auto-read",
    "暂停自动阅读" to "Pause auto-read",
    "自定义字体" to "Custom font",
    "自定义字体（未导入）" to "Custom font (not imported)",
    "换字体" to "Change font",
    "展开字体列表" to "Show font list",
    "收起字体列表" to "Hide font list",
    "已导入字体效果预览 Aa" to "Imported font preview Aa",
    "选择 TTF 文件后可在此预览" to "Pick a TTF file to preview it here",
    "手动裁边 · 已设置" to "Crop set by hand",
    "手动调整" to "Adjust manually",
    "调整" to "Adjust",
    "展开完整简介" to "Show full summary",
    "收起简介" to "Hide summary",
    "展开全部资料" to "Show all details",
    "收起资料" to "Hide details",
    "展开分组" to "Expand group",
    "折叠分组" to "Collapse group",
    "正在真实试读" to "Loading a real preview",
    "试着用自己最舒适的方式滑动一页" to "Swipe a page the way that feels natural",
    "按住卡片边缘，查看倾斜与压力反馈" to "Press a card edge to feel the tilt and pressure",
    "✓ 已记住你的手势 · 可继续微调" to "✓ Gesture saved · fine-tune anytime",
    "圆角、色调与不透明度即时更新" to "Corner radius, tint and opacity update live",
    "原尺寸阅读画面 · 拖动移动 / 四角缩放" to "Full-size view · drag to move, corners to resize",
    "自定义触控分区" to "Custom touch zones",
    "分区动作" to "Zone actions",
    "全屏调整" to "Resize full screen",
    "完成调整" to "Done resizing",
    "拖动分区移动，拉动边或角缩放。空白处沿用当前模式的手势。" to
        "Drag to move, or pull an edge or corner to resize. Uncovered areas use the current reading gestures.",
    "跟随阅读模式" to "Use reading mode gesture",
    "禁用此区滑动" to "Disable swipes here",
    "重置当前模式" to "Reset current mode",
    "校准滑动" to "Calibrate swipe",
    "使用默认距离" to "Use default distance",
    "当前模式单独保存。拖动调整位置，四角缩放。空白区域沿用默认手势。" to
        "Saved for this mode. Drag to move and use the corners to resize. Uncovered areas use default gestures.",
    "当前模式单独保存点按分区，滑动始终沿用原生滚动。" to
        "This mode saves tap zones separately and keeps native scrolling.",
    "导入漫画源 JS 文件" to "Import comic source JS files",
    "导入小说书源 JSON 文件" to "Import novel source JSON files",
    "导入漫画源" to "Import comic sources",
    "自定义漫画源" to "Custom comic sources",
    "自定义小说源" to "Custom novel sources",
    "仅安装你信任的 Venera 兼容脚本。" to "Install Venera-compatible scripts that you trust.",
    "正在识别 JS 文件…" to "Checking JS files…",
    "正在导入漫画源…" to "Installing comic sources…",
    "替换现有版本" to "Replace installed version",
    "每次最多导入 20 个，另有 %d 个未检查" to "Up to 20 files per batch. %d additional files were skipped.",
    "导入所选（%d）" to "Import selected (%d)",
    "已导入 %d 个漫画源" to "Imported %d comic sources",
    "已导入 %d 个漫画源，%d 个失败" to "Imported %d comic sources. %d failed.",
    "漫画源导入失败" to "Comic source import failed",
    "删除漫画源失败" to "Couldn't delete comic source",
    "同一批次已包含这个源" to "This source is already in the batch",
    "这个源已安装" to "This source is already installed",
    "请选择 UTF-8 编码的 JS 文件" to "Choose a UTF-8 encoded JavaScript file",
    "无法读取此文件" to "Couldn't read this file",
    "JS 文件为空或超过 512 KB" to "The JS file is empty or larger than 512 KB",
    "JS 文件语法无效或内容过于复杂" to "The JS file has invalid syntax or is too complex",
    "每个文件须声明一个继承 ComicSource 的类" to "Each file must define one class extending ComicSource",
    "漫画源须声明有效的 name 和 key" to "A comic source must declare a valid name and key",
    "已达到本地漫画源数量上限" to "Local comic source limit reached",
    "已解锁受保护内容 · 点击排除" to "Protected content unlocked · tap to exclude",
    "解锁受保护内容" to "Unlock protected content",
    "解锁并加入受保护内容" to "Unlock and include protected content",
    "验证密码后显示 · 无痕阅读" to "Hidden until unlocked · private reading",
    "设置本机隐私 PIN" to "Set a local privacy PIN",
    "先设置本机隐私保护" to "Set up local privacy first",
    "设置功能" to "Settings",
    "数据已合并到本机" to "Data merged into this device",
    "合并到本机" to "Merge into this device",
    "已使用缓存" to "Using cache",
    "已使用本地名称" to "Using local name",
    "本地" to "Local",
    "缓存" to "Cache",
    "本地 / 缓存" to "Local / cache",
    "在线" to "Online",
    "来源暂不可用" to "Source unavailable",
    "当前书源不可用" to "This source is unavailable",
    "源站未提供作者" to "The source lists no author",
    "源站返回网页而非接口数据，请稍后重试或切换该源线路" to
        "The source returned a web page instead of API data — retry or switch its route",
    "该书源未提供当前榜单或时间范围" to "This source has no ranking for that period",
    "全本小说网未公开更新榜或热度榜，可查看原站推荐和分类目录" to
        "Quanben exposes neither an update nor a popularity ranking — see its recommendations and categories instead",
    "文库更新日期" to "Library update date",
    "文库热度等级" to "Library popularity tier",
    "文库热度上升等级" to "Library rising tier",
    "文库热度与上升等级推荐" to "Popularity and rising-tier picks",
    "按文库公开更新日期整理" to "Sorted by the library's public update date",
    "按文库公开热度及上升等级整理；同等级不代表精确点击名次" to
        "Sorted by public popularity and rising tier; the same tier is not an exact click rank",
    "七日点击榜" to "7-day click ranking",
    "成为小说家" to "Syosetu",
    "连接 Z-Library 云端书源检索图书" to "Search books through the Z-Library cloud source",
    "开启云端搜索，检索图书资源" to "Turn on cloud search to look up books",
    "当前网络无法连接可登录的 Z-Library 节点，已尝试备用入口" to
        "No reachable Z-Library node on this network — a fallback was already tried",
    "非 Z-Library 站点（可能是停放域名）" to "Not a Z-Library site (possibly a parked domain)",
    "适配器未要求登录" to "This adapter does not need sign-in",

    // ── 登录 / 账号 ────────────────────────────────────────────
    "登录" to "Sign in",
    "登录中" to "Signing in",
    "登录成功" to "Signed in",
    "确认登录" to "Confirm sign-in",
    "需要登录" to "Sign-in required",
    "显示密码" to "Show password",
    "隐藏密码" to "Hide password",
    "显示密钥" to "Show key",
    "隐藏密钥" to "Hide key",
    "两次输入不一致，请重新设置" to "The entries do not match — try again",
    "两次输入不一致，请重新输入新密码" to "The entries do not match — re-enter the new password",
    "验证成功" to "Verified",

    // ── 下载 / 更新 ────────────────────────────────────────────
    "下载中 · 总大小未知" to "Downloading · total unknown",
    "下载失败 · 点开重试" to "Download failed · tap to retry",
    "下载已取消" to "Download cancelled",
    "下载并安装" to "Download and install",
    "下载整本新版" to "Download the new edition",
    "下载模型" to "Download model",
    "取消下载" to "Cancel download",
    "重新下载" to "Download again",
    "重新下载整本" to "Download the whole book again",
    "重试下载" to "Retry download",
    "重试整本下载" to "Retry whole-book download",
    "查看下载进度" to "View download progress",
    "查看更新" to "View update",
    "检查更新" to "Check for updates",
    "国内镜像下载（gh-proxy.com）" to "Download via mirror (gh-proxy.com)",
    "继续安装更新" to "Continue installing the update",
    "导出安装包" to "Export package",
    "可读离线版本 · 更新下载失败" to "Offline copy readable · update download failed",
    "没有可清理的下载临时文件" to "No download temp files to clear",
    "已扫描占用 · 含安装包" to "Scanned usage · includes packages",
    "应用总占用 · 系统统计" to "App total · system stats",
    "暂无可管理的内容" to "Nothing to manage yet",
    "选择要下载的章节" to "Choose chapters to download",
    "完整增强失败，点击重试" to "Enhancement failed — tap to retry",
    "点按重试" to "Tap to retry",
    "点按检查设置" to "Tap to check settings",
    "封面加载失败，请返回重试" to "Cover failed to load — go back and retry",
    "保存图片" to "Save image",
    "保存图片失败" to "Could not save image",
    "已保存到相册" to "Saved to gallery",
    "没有找到匹配的书籍" to "No matching books",
    "当前筛选无结果" to "Nothing matches this filter",

    // ── 神回 / 排行 ────────────────────────────────────────────
    "收藏这一刻 ✦" to "Save this moment ✦",
    "松手，收藏这一刻" to "Release to save this moment",
    "重写这一刻 ✦" to "Rewrite this moment ✦",
    "标记为神回" to "Mark as a highlight",
    "添加到神回排行榜" to "Add to the highlight ranking",
    "神回已就绪" to "Highlight ready",

    // ── 互传 / 校验 ────────────────────────────────────────────
    "同 Wi-Fi · 加密连接" to "Same Wi-Fi · encrypted",
    "附近直连 · 无需网络" to "Direct nearby · no network needed",
    "或改用附近直连" to "Or use a direct nearby link",
    "校验码一致，发送" to "Codes match — send",
    "校验码一致，合并接收" to "Codes match — merge and receive",
    "核对两台设备上的校验码，确认发送" to "Compare the codes on both devices, then send",
    "核对校验码，选择接收方式" to "Check the code and choose how to receive",
    "确认提示，继续发送" to "Confirm the prompt to keep sending",
    "等待提交" to "Waiting to submit",
    "正在等待接收" to "Waiting to receive",
    "附近网络已建立，正在连接对方" to "Nearby link up — connecting to the other device",
    "附近网络已建立，等待对方连接" to "Nearby link up — waiting for the other device",
    "受保护内容需要本机独立的 6 位 PIN。发送机的 PIN 不会迁移。" to
        "Protected content needs its own 6-digit PIN on this device. The sender's PIN is never migrated.",
    "验证本机 6 位 PIN 后，受保护内容才会加入本次发送。" to
        "Protected content joins this transfer only after the local 6-digit PIN is entered.",
    "迁移完成，重新打开后应用所有设置" to "Migration done — reopen the app to apply every setting",
    "迁移完成，重新打开后应用设置" to "Migration done — reopen the app to apply settings",

    // ── 翻译 / 模型 ────────────────────────────────────────────
    "API 地址（支持完整 chat/completions 地址）" to "API URL (full chat/completions URL supported)",
    "Gemini 接口" to "Gemini API",
    "OpenAI 兼容接口" to "OpenAI-compatible API",
    "模型名（如 deepseek-chat）" to "Model name (e.g. deepseek-chat)",
    "测试 AI 翻译" to "Test AI translation",
    "测试在线翻译" to "Test online translation",
    "在线查询失败，使用已有关键词" to "Online lookup failed — using the keywords you have",
    "在线补充超时，使用已有关键词" to "Online lookup timed out — using the keywords you have",
    "已在线补充" to "Filled in online",
    "已在线补充并缓存" to "Filled in online and cached",
    "已补充并缓存，部分在线查询失败" to "Filled in and cached; some online lookups failed",
    "已补充并缓存，部分在线查询超时" to "Filled in and cached; some online lookups timed out",
    "已补充部分名称，部分在线查询失败" to "Some names filled in; some online lookups failed",
    "正在在线补充名称" to "Filling in names online",
    "正在查找本地名称" to "Looking up local names",
    "开启：扩展常用词、作品、角色和作者别名" to "On: expands common words, works, characters and author aliases",
    "关闭：仅使用输入的原始关键词" to "Off: uses only the keywords you typed",
    "查看搜索用词" to "Show search keywords",
    "收起搜索用词" to "Hide search keywords",
    "另一种译名？手动选旧收藏" to "Another title? Pick an older favourite",
    "返回相似作品" to "Back to similar works",
    "返回编辑" to "Back to editing",
    "沿用原有阅读器判定 · 校准快速完成距离" to "Keeps the reader's own decision · calibrates the quick-swipe distance",
    "原有判定 · 可拖动范围条端点" to "Original decision · drag the range endpoints",
    "与下一页临时合页" to "Temporarily paired with the next page",
    "取消临时合页" to "Unpair pages",
    "拆分后生效" to "Applies after splitting",
    "使用未保存的分区，可直接翻页" to "Uses unsaved zones — page turning still works",
    // ── 漫画阅读设置：枚举标签（读取时翻译） ────────────────────
    "单页" to "Single",
    "双页" to "Spread",
    "条漫" to "Webtoon",
    "无缝滚动" to "Seamless scroll",
    "磁吸" to "Magnetic",
    "左 → 右" to "Left → right",
    "右 → 左" to "Right → left",
    "上 → 下" to "Top → bottom",
    "原始大小" to "Original size",
    "铺满裁切" to "Fill & crop",
    "拉伸铺满" to "Stretch",
    "适应高度" to "Fit height",
    "顶部对齐" to "Top",
    "居中对齐" to "Centre",
    "底部对齐" to "Bottom",
    "裁白边" to "Trim white",
    "裁黑边" to "Trim black",
    "线条" to "Lines",
    "旧版超分" to "Legacy upscale",
    "超分" to "Upscale",
    "JaNai 极速" to "JaNai fast",
    "完整版 · 首次下载 76 MB" to "Full · 76 MB first download",
    "线条更清晰" to "Crisper lines",
    "轻量修复" to "Light restore",
    "轻量修复 · 预生成" to "Light restore · pre-generated",
    "兼容旧设置" to "Keeps old settings",
    "轻量放大" to "Light upscale",
    "纸张纹理" to "Paper texture",
    "沉浸动态" to "Immersive",
    "无动画" to "None",
    "仿真翻页" to "Page curl",
    "无操作" to "Nothing",
    "上一页" to "Previous page",
    "下一页" to "Next page",
    "呼出/隐藏控制" to "Toggle controls",
    "退出" to "Exit",
    // ── 阅读器排版 / 主题 ──────────────────────────────────────
    "阅读排版" to "Typography",
    "阅读主题" to "Reading theme",
    "亮度" to "Brightness",
    "字体" to "Font",
    "字号" to "Text size",
    "行间距" to "Line spacing",
    "雅致纸书" to "Book",
    "紧凑连读" to "Compact",
    "大字护眼" to "Large type",
    "左右边距" to "Side margins",
    "上下边距" to "Top & bottom",
    "段间距" to "Paragraph spacing",
    "字间距" to "Letter spacing",
    "字重" to "Weight",
    "两端对齐" to "Justified",
    "左对齐" to "Align left",
    "中西文自动间距" to "Space Chinese and Latin text",
    "显示注音" to "Show ruby readings",
    "简繁转换" to "Chinese script",
    "原样" to "Original",
    "转简体" to "Simplified",
    "转繁体" to "Traditional",
    "系统字体" to "System font",
    "已安装字体" to "Installed fonts",
    "导入字体" to "Import font",
    "开源字库" to "Open fonts",
    "霞鹜文楷" to "LXGW WenKai",
    "思源宋体" to "Source Han Serif",
    "思源黑体" to "Source Han Sans",
    "朱雀仿宋" to "Zhuque Fangsong",
    "从官方源下载，采用 SIL OFL 1.1 许可" to "Official downloads · SIL OFL 1.1",
    "正在导入" to "Importing…",
    "正在下载" to "Downloading…",
    "导入失败，请选择有效的 TTF、OTF 或 TTC 字体（最大 64 MB）" to "Choose a valid TTF, OTF or TTC font up to 64 MB.",
    "字体下载失败，请检查网络或稍后重试" to "Couldn't download the font. Check your connection or try again later.",
    "移除字体？" to "Remove font?",
    "仅删除应用内的副本" to "Only the in-app copy will be removed",
    "移除失败" to "Couldn't remove font",
    "字体不可用，请重新导入" to "Font unavailable. Import it again.",
    "已选用" to "Selected",
    "选用" to "Use",
    "旧版自定义字体" to "Previous custom font",
    "页边距" to "Margins",
    "首行缩进" to "First-line indent",
    "段落首行自动空两格" to "Indent the first line of each paragraph",
    "默认字体" to "Default font",
    "衬线体" to "Serif",
    "黑体" to "Sans",
    "等宽体" to "Monospace",
    "夜间" to "Night",
    "护眼" to "Sepia",
    "白底" to "White",
    "羊皮" to "Parchment",
    "翻 页" to "Page turn",
    "显 示" to "Display",
    "文 字" to "Text",
    "卷页" to "Curl",
    "查找" to "Find",
    "整书查找" to "Find in book",
    "章内查找" to "Find in chapter",
    "关闭查找" to "Close find",
    "目录" to "Contents",
    "关闭面板" to "Close panel",
    "无书签" to "No bookmarks",
    "书签记录 (" to "Bookmarks (",
    "自动滚屏中 · 点击停止" to "Auto-scrolling · tap to stop",
    "永字八法，安静阅读 Aa 123" to "Aa 123 · a quiet reading sample",
    "永远相信美好的\n事情正在发生" to "Something good\nis always on its way",
    "—— 全书完 ——" to "— The end —",
    "—— 本章完 · 继续上滑进入下一章 ——" to "— Chapter end · swipe up for the next one —",
    "章节加载失败：" to "Chapter failed to load: ",
    "书内插图" to "Inline images",
    "打开语音听书：" to "Text-to-speech: ",
    "收起，后台继续" to "Collapse and keep running in background",
    "取消本次任务" to "Cancel this task",

    // ── 缓存管理 ──────────────────────────────────────────────
    "可清理缓存" to "Clearable cache",
    "可直接清理" to "Safe to clear",
    "清理可再生缓存" to "Clear rebuildable cache",
    "清理完成" to "Cleared",
    "检测到下载正在进行，已取消删除" to "A download is running — deletion cancelled",
    "正在清理…" to "Clearing…",
    "正在计算数量与体积…" to "Measuring size…",
    "没有可释放的内容" to "Nothing to free up",
    "书籍与漫画的封面图，删除后无法自动恢复" to "Book and comic covers — they cannot be rebuilt after deletion",
    "封面与在线图片的通用缓存，自动重建" to "Shared cover and online image cache — rebuilt automatically",
    "封面图片" to "Cover images",
    "在线书源图片，删除后浏览时自动重新加载" to "Online source images — reloaded when you browse",
    "网页图片缓存" to "Web image cache",
    "漫画原图缓存" to "Comic page cache",
    "在线漫画图片，删除后阅读时重新下载" to "Online comic pages — downloaded again when you read",
    "画质增强后的页面，删除后重新处理" to "Enhanced pages — processed again after deletion",
    "漫画增强缓存" to "Comic enhancement cache",
    "漫画译文缓存" to "Comic translation cache",
    "已翻译页面；清理后需要重新翻译" to "Translated pages — cleared pages need translating again",
    "清理后漫画翻译将不可用，直到重新下载模型" to "Comic translation stays off until the model is downloaded again",
    "离线模型；清理后需要重新下载" to "Offline models — downloaded again after clearing",
    "MangaJaNai 模型" to "MangaJaNai model",
    "再次增强时会重新下载模型。" to "The model is downloaded again the next time you enhance.",
    "本地书籍源文件" to "Local book files",
    "下载的书籍原文件，属于你的离线内容" to "Downloaded book files — your offline content",
    "本地书籍解析出的图片" to "Images extracted from local books",
    "书架封面将显示为空白，重新导入对应书籍后才能恢复。" to
        "Shelf covers show blank until the book is imported again.",
    "书源与备份" to "Sources and backups",
    "已安装的书源脚本与设置备份" to "Installed source scripts and settings backups",
    "网页浏览数据" to "Web browsing data",
    "网页书源的登录状态与浏览数据将被清除，之后需要重新登录。" to
        "Source-site sign-ins and browsing data are cleared — you will need to sign in again.",
    "网页书源的浏览器数据，删除后需重新登录书源网站" to "Source-site browser data — deleting it means signing in again",
    "导入的原文件" to "Imported originals",
    "导入的字体、启动海报与软件背景，可在设置中更换" to "Imported fonts, splash poster and background — changeable in settings",
    "个性化文件" to "Personalised files",
    "应用专用外部文件" to "App-specific external files",
    "应用专用外部缓存，删除后按需重建" to "App-specific external cache — rebuilt on demand",
    "外部缓存" to "External cache",
    "外部应用文件" to "External app files",
    "导入、分享和模型副本；正在使用的文件会保留" to "Import, share and model copies — files in use are kept",
    "其他临时文件" to "Other temp files",
    "安装包与系统文件" to "Packages and system files",
    "应用安装及系统编译文件" to "App install and compiled system files",
    "运行代码缓存等内部文件，应用运行时不提供清理" to
        "Internal runtime files — not clearable while the app is running",
    "应用数据与设置" to "App data and settings",
    "应用与设置" to "App and settings",
    "其他应用数据" to "Other app data",
    "书籍数据与设置" to "Book data and settings",
    "书架、阅读进度与全部设置，不可在此清理" to "Shelf, progress and all settings — not clearable here",
    "离线内容与个人文件" to "Offline content and personal files",
    "按需管理与离线内容" to "Manage on demand and offline content",
    "暂时不可清理" to "Not clearable right now",
    "删除后可能无法重新解析或恢复书内图片；书架记录仍会保留。" to
        "Re-parsing and inline images may be lost; the shelf entry stays.",
    "书架记录仍保留，但删除原文件后无法重新解析；若书源失效，也无法重新下载。" to
        "The shelf entry stays, but without the file it cannot be re-parsed — and if the source is gone, it cannot be re-downloaded.",
    "已下载的漫画页会被删除，之后无法离线阅读。" to "Downloaded comic pages are deleted and cannot be read offline afterwards.",
    "已下载的漫画页面与封面，属于你的离线内容" to "Downloaded comic pages and covers — your offline content",
    "清理后再次阅读这些页面需要重新翻译。" to "Cleared pages must be translated again.",
    "共 " to "Total ",
    " 个目录" to " folders",
    "撤销失败" to "Could not undo",
    "恢复默认" to "Restore defaults",
    "空间" to "Storage",
    "缓存管理" to "Cache management",

    // ── 互传 ──────────────────────────────────────────────────
    "设备互传" to "Device transfer",
    "传输内容" to "What to send",
    "传输未完成" to "Transfer incomplete",
    "传输未完成，请重试" to "Transfer incomplete — try again",
    "传输确认异常" to "Transfer confirmation failed",
    "上次传输尚未完成，点击继续" to "The last transfer did not finish — tap to continue",
    "两台设备显示相同的校验码" to "Both devices show the same code",
    "发送设备" to "Sending device",
    "发送数据" to "Send data",
    "发送数据已改变，请重新准备" to "The data changed — prepare it again",
    "可发送到" to "Can send to",
    "接收数据" to "Receive data",
    "接收完成" to "Received",
    "接收设备存储空间不足" to "The receiving device is low on space",
    "接收设备有未完成任务，请先继续或取消该任务" to
        "The receiving device has an unfinished task — continue or cancel it first",
    "已准备接收，请在发送设备继续传输" to "Ready to receive — continue on the sending device",
    "已取消发送" to "Sending cancelled",
    "取消传输" to "Cancel transfer",
    "允许接收" to "Allow receiving",
    "拒绝" to "Decline",
    "查看并接收" to "Review and receive",
    "校验" to "Verify",
    "校验完整数据包" to "Verify the whole package",
    "正在建立加密连接" to "Setting up an encrypted link",
    "正在检查内容" to "Checking content",
    "正在识别分享的数据" to "Reading the shared data",
    "正在导入已接收的数据" to "Importing received data",
    "正在发送给 " to "Sending to ",
    "等待对方校验数据" to "Waiting for the other device to verify",
    "对方已收到 ✓   对方已导入 ✓" to "Received ✓   Imported ✓",
    "对方已收到，等待导入结果" to "Received — waiting for the import result",
    "对方已收到，但导入未完成：" to "Received, but the import did not finish: ",
    "对方拒绝或确认已超时" to "The other device declined or timed out",
    "对方无法继续传输" to "The other device cannot continue",
    "双方都在发送或都在等待，请让一台设备选择发送" to
        "Both devices are sending (or both waiting) — pick one device to send",
    "当前已有连接" to "Already connected",
    "连接中断，正在尝试继续（" to "Link dropped — resuming (",
    "连接的设备与所选设备不一致，请重新发现" to "Connected to a different device — discover again",
    "设备地址已失效，请重新发现设备" to "The device address expired — discover again",
    "设备身份已改变，请取消后重新发送" to "The device identity changed — cancel and send again",
    "重新发现设备" to "Discover devices again",
    "改用附近直连" to "Use a direct nearby link",
    "未发现设备。请打开对方的设备互传，或连接同一 Wi-Fi / 热点。" to
        "No devices found. Open device transfer on the other phone, or join the same Wi-Fi / hotspot.",
    "请核对两台设备的校验码一致，再接收。" to "Check that both devices show the same code, then receive.",
    "请让另一台设备打开 Ciallo Reader" to "Ask the other device to open Ciallo Reader",
    "附近直连未获授权，仍可使用同 Wi-Fi 互传或分享文件。" to
        "Direct nearby was not authorised — same-Wi-Fi transfer and file sharing still work.",
    "附近网络已建立，但未能连接到对方的互传服务。请确认双方均已更新附近连接版本后重试" to
        "The nearby link is up but the other device's transfer service did not answer. Update both apps and retry.",
    "附近网络未建立，连接请求已超时。可重新连接" to "Nearby link never came up — the request timed out. Try again",
    "附近连接启动失败" to "Could not start the nearby link",
    "附近服务连接失败" to "Could not reach the nearby service",
    "附近握手设备身份不一致" to "Nearby handshake identity mismatch",
    "续传数据已改变" to "The resumed data changed",
    "续传缓存缺失，请重新发送" to "Resume cache missing — send again",
    "续传身份不匹配" to "Resume identity mismatch",
    "完整文件校验失败，请重新发送" to "Whole-file verification failed — send again",
    "导入失败" to "Import failed",
    "文件导入完成" to "File imported",
    "已识别的内容" to "Recognised content",
    "最近传输" to "Recent transfers",
    "还没有传输记录" to "No transfers yet",
    "保存本地备份" to "Save a local backup",
    "打开已有备份或分享文件" to "Open an existing backup or shared file",
    "无法打开分享文件" to "Could not open the shared file",
    "无法保存到所选位置" to "Could not save to that location",
    "分享 Ciallo 数据" to "Share Ciallo data",
    "分享数据包" to "Share package",
    "分享文件" to "Share file",
    "Ciallo 数据包" to "Ciallo package",
    "备份与分享文件" to "Backups and shared files",
    "将所选书籍、阅读记录和偏好保存为 Ciallo 备份。打开已有文件后可先查看内容。" to
        "Save the selected books, reading progress and preferences as a Ciallo backup. You can preview a file before importing it.",
    "将恢复最近一次整机迁移前保存的快照，并重新打开应用。" to
        "Restore the snapshot taken before the last full migration, then reopen the app.",
    "将替换所选类别的本机内容，并暂停下载。替换书籍时也会替换其关联的标注与阅读记录。迁移前会保存回退快照。" to
        "Replaces this device's data for the chosen categories and pauses downloads. Replacing books also replaces their notes and progress. A rollback snapshot is saved first.",
    "合并会保留本机已有内容。替换所选数据需要再次确认。" to
        "Merging keeps what is already here. Replacing the selected data needs a second confirmation.",
    "默认合并，保留本机设置和已有内容。" to "Merges by default, keeping local settings and content.",
    "撤销整机迁移" to "Undo the full migration",
    "撤销最近一次整机迁移" to "Undo the last full migration",
    "确认撤销" to "Confirm undo",
    "确认整机迁移" to "Confirm full migration",
    "确认迁移" to "Confirm migration",
    "取消恢复" to "Cancel restore",
    "整机迁移，替换所选数据" to "Full migration — replace the selected data",
    "完成并重新打开" to "Finish and reopen",
    "版本" to "Version",
    "已安装版本" to "Installed version",
    "操作提示" to "Tip",
    "6 位 PIN" to "6-digit PIN",
    "PIN 设置失败" to "Could not set the PIN",
    "两次 PIN 不一致" to "The PINs do not match",
    "再次输入 PIN" to "Enter the PIN again",
    "验证失败" to "Verification failed",
    "知道了" to "Got it",
    "其他" to "Other",
    "清除" to "Clear",
    "清理" to "Clear",
    "版本记录" to "Release notes",
    // ── 漫画阅读设置（面板全文案） ──────────────────────────────
    "漫画阅读设置" to "Comic reading settings",
    "阅读设置" to "Reading settings",
    "阅读特效" to "Reading effects",
    "图像" to "Image",
    "手势" to "Gestures",
    "显示" to "Display",
    "动画" to "Animation",
    "主题" to "Theme",
    "预设管理" to "Presets",
    "我的预设" to "My presets",
    "预设名称" to "Preset name",
    "从当前设置新建预设" to "New preset from current settings",
    "已更新预设" to "Preset updated",
    "删除预设" to "Delete preset",
    "设为默认" to "Set as default",
    "重命名" to "Rename",
    "内置" to "Built-in",
    "独立设置" to "Per-comic settings",
    "适配" to "Fit",
    "基础适配" to "Base fit",
    "原始细节" to "Original detail",
    "缩放系数" to "Zoom factor",
    "增强引擎" to "Enhancement engine",
    "增强强度" to "Enhancement strength",
    "自动裁边" to "Auto crop",
    "手动裁边" to "Crop by hand",
    "清除手动裁边" to "Clear manual crop",
    "白边" to "White edge",
    "黑边" to "Black edge",
    "自动" to "Auto",
    "宽页自动拆分" to "Split wide pages",
    "拆分位置" to "Split position",
    "拆分左右反转" to "Reverse split order",
    "对齐" to "Align",
    "居中" to "Centre",
    "顶部" to "Top",
    "底部" to "Bottom",
    "位置修正 X" to "Offset X",
    "位置修正 Y" to "Offset Y",
    "恢复双页排版默认值" to "Restore spread defaults",
    "双页间距" to "Spread gap",
    "首页单独显示" to "Cover alone on first page",
    "双页模式生效" to "Applies in spread mode",
    "页面间距" to "Page gap",
    "无缝模式无间距" to "No gap in seamless mode",
    "无缝滚动 · 零间距" to "Seamless scroll · no gap",
    "磁吸到页边界" to "Snap to page edges",
    "滚动速度" to "Scroll speed",
    "翻页间隔" to "Page interval",
    "翻页动画" to "Page animation",
    "翻页动画仅用于分页" to "Page animation applies to paged mode only",
    "仿真" to "Page curl",
    "仿真翻页需横向分页" to "Page curl needs horizontal paging",
    "平移" to "Slide",
    "渐变" to "Fade",
    "无" to "None",
    "整本旋转" to "Rotate book",
    "还原本页旋转" to "Reset this page's rotation",
    "提前加载图片数" to "Preload pages",
    "翻页和滚动共用。关闭后只加载当前图片，预加载仍受设备内存限制。" to
        "Shared by paged and scroll modes. When off, only the current image loads; preloading still depends on device memory.",
    "底栏启停；后台自动暂停" to "Starts and stops with the bottom bar; pauses in background",
    "拖动跟手，松手按距离与速度吸附到相邻页。" to
        "Follows your finger; releasing snaps by distance and speed.",
    "单指滑动翻页" to "One-finger page turn",
    "音量键翻页" to "Volume keys turn pages",
    "双击放大" to "Double-tap zoom",
    "长按放大" to "Long-press zoom",
    "长按呼出控制层" to "Long-press for controls",
    "双指合拢退出" to "Pinch in to exit",
    "放大状态翻页" to "Turn pages while zoomed",
    "侧边滑动关闭" to "Swipe from the side to close",
    "可视化编辑功能分区" to "Edit touch zones visually",
    "在当前漫画上直接调整分区，画面保持原尺寸。点击与滑动独立配置，双指缩放与放大后拖图优先。" to
        "Adjust zones on this comic at full size. Taps and swipes are configured independently; pinch zoom and panning after zoom take priority.",
    "低于" to "Below",
    "自动识别跨页" to "Detect spreads",
    "页面文字" to "Page language",
    "翻译" to "Translate",
    "手机 OCR · 腾讯机翻 · 免 Key" to "On-device OCR · Tencent MT · no key",
    "仅发送识别文字；额度由服务商决定" to "Only recognised text is sent; quota is set by the provider",
    "硅基流动" to "SiliconFlow",
    "阿里百炼" to "Alibaba Bailian",
    "需要下载 OCR 与气泡识别模型（约 34 MB，仅一次）" to
        "Needs the OCR and bubble detection models (about 34 MB, one time)",
    "OCR 与气泡识别模型已就绪 · 约 34 MB" to "OCR and bubble models ready · about 34 MB",
    "正在下载模型" to "Downloading models",
    "清空全部已翻译页面" to "Clear all translated pages",
    "已缓存译文 %.1f MB / 64 MB" to "Cached translations %.1f MB / 64 MB",
    "请求超时，请检查网络和接口设置" to "Request timed out — check the network and API settings",
    "配置未保存：系统安全存储不可用，请重新打开应用后再试" to
        "Not saved: secure storage is unavailable. Reopen the app and try again",
    "预览失败 · 重试" to "Preview failed · retry",
    "预览解码失败" to "Preview could not be decoded",
    "连接成功 · " to "Connected · ",
    "下载失败：" to "Download failed: ",
    "删除「" to "Delete \"",
    "」？当前阅读配置仍会保留。" to "\"? The current reading config is kept.",
    "当前效果" to "Current look",
    "对比范围" to "Contrast range",
    "对比度" to "Contrast",
    "饱和度" to "Saturation",
    "色调" to "Hue",
    "锐化" to "Sharpen",
    "阴影" to "Shadows",
    "纸纹强度" to "Paper grain",
    "黑白模式" to "Monochrome",
    "重置全部滤镜" to "Reset all filters",
    "环境声音" to "Ambience",
    "音量" to "Volume",
    "沉浸" to "Immersive",
    "沉浸式" to "Immersive",
    "纸张" to "Paper",
    "纯黑" to "Black",
    "纯白" to "White",
    "深灰" to "Dark grey",
    "进度缩略图" to "Progress thumbnails",
    "清空" to "Clear",
    "复制" to "Copy",
    "应用" to "Apply",
    "取消" to "Cancel",
    "删除" to "Delete",
    "关闭" to "Close",
    "保存" to "Save",
    "确定" to "OK",
    "重置" to "Reset",
    "高度" to "Height",
    "翻页" to "Page turn",
    "滚动" to "Scroll",
    "铺满" to "Fill",
    "拉伸" to "Stretch",
    "原始" to "Original",
    "原图" to "Original",
    "整页" to "Whole page",
    "适应宽度" to "Fit width",
    "自定义" to "Custom",
    "自动识别" to "Auto detect",
    "日文" to "Japanese",
    "英文" to "English",
    "韩文" to "Korean",
    "已收藏" to "Saved",
    "未获得有效译文，请检查网络" to "No valid translation — check your network",
    "未配置 · 点击选用并配置" to "Not configured · tap to set up",
    "已配置 · 点击选用并配置" to "Configured · tap to use and edit",
    "当前使用 · 已配置" to "In use · configured",
    "保持比例铺满，多余部分居中裁切。" to "Fills while keeping the ratio; overflow is centre-cropped.",
    "填满宽度，超出高度的内容可拖动查看。" to "Fills the width; taller content can be dragged.",
    "填满高度，超出宽度的内容可左右拖动查看。" to "Fills the height; wider content can be dragged sideways.",
    "按图像像素显示，大图可平移查看。" to "Shows at pixel size; large images can be panned.",
    "完整显示页面，保留比例与留白。" to "Shows the whole page with its ratio and margins.",
    "横向配对显示；跨页扫描图保持独占，封面可单独显示。" to
        "Pairs pages side by side; spread scans stay single, and the cover can stand alone.",
    "纵向无缝拼接，保持自由滚动。" to "Stitches pages vertically for free scrolling.",
    "纵向阅读长图，可保留页间距并选择磁吸。" to
        "Reads long images vertically, with optional page gaps and snapping.",
    "每次显示一页，轻触或滑动翻页。" to "Show one page at a time. Tap or swipe to turn the page.",
    "滚动模式固定适应宽度" to "Scroll mode always fits the width",
    "铺满显示区域，图像比例会改变。" to "Fills the viewport; the aspect ratio changes.",
    "在基础适配上叠加缩放系数，可保存常用档位。" to
        "Adds a zoom factor on top of the base fit; save the levels you use.",
    "拖动角与边调整范围，拖动框内移动选区。" to
        "Drag a corner or edge to resize, drag inside to move the selection.",
    "夏夜" to "Summer night",
    "雨夜" to "Rainy night",
    "落雪" to "Snowfall",
    "樱花" to "Sakura",
    "萤火" to "Fireflies",
    "海边" to "Seaside",
    "篝火" to "Campfire",
    "12 张" to "12 images",
    "8 张" to "8 images",
    "4 张" to "4 images",
    "2 张" to "2 images",
    " / 秒" to " /s",
    " 秒" to " s",
    // ── 收尾：已包裹但缺条目 ────────────────────────────────────
    "导入 JSON 书源" to "Import JSON source",
    "已加书签" to "Bookmarked",
    "已添加书签" to "Bookmark added",
    "扒取节点" to "Fetch nodes",
    "支持图片漫画" to "Supports image comics",
    "收起工具" to "Hide tools",
    "缩放" to "Zoom",
    "重新校准" to "Recalibrate",
    "该文件格式暂不支持阅读（KFX / DJVU / DOC / RTF / CHM 等）\n请导入 EPUB、PDF、TXT 或漫画格式" to
        "This format cannot be read yet (KFX / DJVU / DOC / RTF / CHM). Import EPUB, PDF, TXT or a comic format instead",
    // ── 第四轮：Text() 内联文案补齐 ─────────────────────────────
    "6 位数字密码" to "6-digit passcode",
    "Ciallo 阅览室" to "Ciallo reading room",
    "JSON 配置" to "JSON config",
    "THE MOMENTS / 精选记录" to "THE MOMENTS / highlights",
    "书架分类" to "Shelf categories",
    "书源加载详情" to "Source load details",
    "书源地址" to "Source URL",
    "仅含设备版本和错误堆栈，不含书籍、账号或阅读记录。由你选择是否分享。" to
        "Contains only the device build and error stack — no books, accounts or reading history. Sharing is your choice.",
    "仅调整快速翻页的完成距离；慢速拖角、卷起与回退保持原样，滑动不限方向。" to
        "Only adjusts how far a quick swipe must travel; slow corner drags, curls and rewinds stay unchanged, and swiping works in any direction.",
    "今" to "Today",
    "从书库或漫画章节开始下载。" to "Start a download from the library or a comic chapter list.",
    "从头重读" to "Read from the start",
    "任务在后台继续，完成后可在书架阅读。" to "The task continues in the background — read it on the shelf when done.",
    "优先查本地资料；在线查询名称后缓存，无痕时暂停" to
        "Prefers local data; online lookups are cached, and paused in private mode",
    "会保留旧收藏的分类，按话号 / 卷号 / 标题迁移已读和书签。页码从对应话的第一页开始；未匹配记录保留在旧来源。" to
        "Keeps the old favourite's category and migrates read state and bookmarks by chapter / volume / title. Progress restarts at the first page of the matching chapter; unmatched records stay with the old source.",
    "依然添加 · 两本并存" to "Add anyway · keep both",
    "倾斜与按压" to "Tilt and press",
    "写下这一话为什么是神回……" to "Why is this chapter a highlight…",
    "分类名称" to "Category name",
    "删除阅读历史" to "Delete reading history",
    "前往阅读" to "Open reader",
    "加载全部分类" to "Load all categories",
    "加载失败·重试" to "Load failed · retry",
    "可收起窗口继续使用。下载完成后，在前台自动打开安装页面。" to
        "You can collapse this window and keep using the app. The installer opens automatically when the download finishes.",
    "可能重复的作品" to "Possible duplicates",
    "后添加 / 置顶区域优先；空白区域不操作。点击和滑动独立，双指缩放优先。" to
        "Newest / pinned zones win; blank areas do nothing. Taps and swipes are independent, and pinch zoom takes priority.",
    "喜欢里有名称相似的作品。选一本替换并迁移阅读标记，或让两个来源并存。" to
        "Favourites already contain a similar title. Replace one and migrate the marks, or keep both sources.",
    "回到今天" to "Back to today",
    "图片读取失败" to "Could not read the image",
    "多" to "More",
    "多语言搜索" to "Multilingual search",
    "字段名称" to "Field name",
    "完成，继续阅读" to "Done, keep reading",
    "实时预览" to "Live preview",
    "密码" to "Password",
    "密码保护与无痕阅读" to "Password lock and private reading",
    "对应描述与作用说明" to "Description and what it does",
    "少" to "Less",
    "屏蔽管理" to "Blocked works",
    "已提交表示交给书源处理，结果由书源返回。长按名称可复制。" to
        "Submitted means the source is handling it; the result comes back from the source. Long-press a name to copy it.",
    "已看完当前书源的可用内容 · 换个维度继续发现" to
        "You have seen everything this source offers · try another angle",
    "已经改过的内容不会保存。" to "Edits you already made will not be saved.",
    "快速选择社区源" to "Pick community sources",
    "恢复原有默认" to "Restore original defaults",
    "搜喜欢里的书名或作者" to "Search titles or authors in favourites",
    "搜索分类" to "Search categories",
    "搜索用词" to "Search terms",
    "支持「阅读」书源 JSON 文件、粘贴配置和社区合集。" to
        "Supports Legado source JSON files, pasted configs and community collections.",
    "放弃" to "Discard",
    "放弃这次编辑？" to "Discard these edits?",
    "整本新版验证成功后替换，保留阅读位置、书签和笔记。" to
        "Replaces the book once the new edition verifies, keeping progress, bookmarks and notes.",
    "新" to "New",
    "新版已存入书架" to "New edition added to the shelf",
    "时长走势与高峰时段" to "Time trend and peak hours",
    "是否合并以下节点？内置已验证节点会保留。" to
        "Merge these nodes? Built-in verified nodes are kept.",
    "暂停" to "Pause",
    "暂无下载任务" to "No download tasks",
    "暂无已翻译页面" to "No translated pages yet",
    "替换这一本并迁移阅读记录" to "Replace this book and migrate progress",
    "未找到漫画内容" to "No comic content found",
    "本页加载失败" to "This page failed to load",
    "极致在实时玻璃上增加边缘折射" to "Ultra adds edge refraction to the live glass",
    "查看全部" to "View all",
    "检查小说更新" to "Check for novel updates",
    "正在保存与迁移…" to "Saving and migrating…",
    "正在准备整本新版…" to "Preparing the new edition…",
    "正在加载图片…" to "Loading image…",
    "正在获取源站最新信息…" to "Fetching the latest from the source…",
    "没有匹配的旧收藏，换个关键词试试" to "No matching favourites — try another keyword",
    "没有可显示的图片" to "No image to show",
    "浏览布局" to "Browse layout",
    "添加分区" to "Add section",
    "清除离线缓存" to "Clear offline cache",
    "源站暂未提供简介" to "The source has no summary yet",
    "滑动行为" to "Swipe behaviour",
    "漫画源 · 查看资料" to "Comic source · details",
    "点击行为" to "Tap behaviour",
    "点击重试" to "Tap to retry",
    "状态" to "Status",
    "直接导入手机中的 EPUB / TXT 电子书开始阅读" to
        "Import an EPUB / TXT from your phone and start reading",
    "确定移除这个神回吗？" to "Remove this highlight?",
    "离线任务" to "Offline tasks",
    "移除" to "Remove",
    "管理书源或导入自定义 JSON 配置" to "Manage sources or import a custom JSON config",
    "系统仍需你确认安装。升级成功后自动清理应用内安装包；导出的副本由你保留。" to
        "The system still asks you to confirm the install. The in-app package is cleaned up after a successful upgrade; exported copies are yours to keep.",
    "纯净模式" to "Minimal mode",
    "组内多选，跨组组合 · 本数仅统计已加载作品" to
        "Multi-select within a group, combine across groups · counts include loaded works only",
    "继续下载新版" to "Continue downloading the new edition",
    "继续编辑" to "Keep editing",
    "缺词时在线补充" to "Fill missing words online",
    "置顶" to "Pin",
    "自定义休息时间" to "Custom break length",
    "自定义节点域名" to "Custom node domain",
    "表面与色调" to "Surface and tone",
    "译文缓存明细" to "Translation cache details",
    "试读" to "Preview",
    "输入分钟数" to "Enter minutes",
    "还没有屏蔽作品" to "No blocked works yet",
    "这个书源暂未提供独立分类，可使用上方标准分类。" to
        "This source has no categories of its own — use the standard ones above.",
    "连载进度" to "Serialisation progress",
    "适配方式：Venera / JS 漫画源" to "Adapter: Venera / JS comic source",
    "适配方式：应用内漫画源" to "Adapter: in-app comic source",
    "邮箱 / 账号" to "Email / account",
    "重新加载" to "Reload",
    "重新查词" to "Look up words again",
    "重试失败书源" to "Retry failed sources",
    "重试检查" to "Retry check",
    "阅读日历" to "Reading calendar",
    "阅读详情" to "Reading details",
    "阅读趋势" to "Reading trend",
    "阅读高峰时段" to "Peak reading hours",
    "陈列方式" to "Display style",
    "随笔和评分将一并删除" to "The note and rating are deleted too",
    "高清图加载失败 · 重试" to "HD image failed to load · retry",
    // ── 第四轮：状态 / 网络 / 语言名 ────────────────────────────
    "下载中" to "Downloading",
    "下载失败" to "Download failed",
    "下载完成" to "Downloaded",
    "等待下载" to "Waiting to download",
    "等待下载…" to "Waiting to download…",
    "准备下载 · 获取文件与可用线路" to "Preparing · resolving files and routes",
    "继续下载" to "Continue download",
    "整本下载已暂停" to "Whole-book download paused",
    "正在准备整本下载" to "Preparing the whole-book download",
    "已完成 · 已存入书架" to "Done · added to the shelf",
    "今日下载额度已用尽，请等待额度重置" to "Today's download quota is used up — wait for it to reset",
    "书籍" to "Book",
    "书架封面" to "Shelf covers",
    "用户数据" to "User data",
    "默认节点" to "Default node",
    "导航站节点" to "Directory nodes",
    "未内置" to "Not built in",
    "未提供" to "Not provided",
    "已中止" to "Stopped",
    "已加载" to "Loaded",
    "已更新" to "Updated",
    "已登录" to "Signed in",
    "未登录" to "Not signed in",
    "已读" to "Read",
    "未读" to "Unread",
    "已读到最新" to "Up to date",
    "阅读中" to "Reading",
    "阅读记录" to "Reading history",
    "开始阅读" to "Start reading",
    "已验证可用" to "Verified working",
    "已获取源站当前信息" to "Fetched the source's current state",
    "源站信息有更新" to "The source has updates",
    "源站信息未变化" to "The source is unchanged",
    "更新中…" to "Updating…",
    "点击更新" to "Tap to update",
    "已找到名称" to "Name found",
    "名称查询" to "Name lookup",
    "再次输入以确认" to "Type it again to confirm",
    "输入当前密码" to "Current password",
    "输入新密码" to "New password",
    "输入隐私密码" to "Privacy password",
    "设置隐私密码" to "Set a privacy password",
    "空译文" to "Empty translation",
    "检查 OCR 模型…" to "Checking OCR models…",
    "OCR 模型下载失败 · 点按检查翻译设置" to "OCR model download failed · tap to check translation settings",
    "正在保存…" to "Saving…",
    "正在加载页面…" to "Loading page…",
    "正在展开页面…" to "Expanding page…",
    "连接较慢，正在加载…" to "Slow connection — loading…",
    "加载失败，点按重试" to "Load failed — tap to retry",
    "图片列表" to "Image list",
    "离线漫画页面" to "Offline comic pages",
    "名称存在歧义，未自动扩展不确定名称" to "Ambiguous name — uncertain aliases were not added",
    "存在同名，未自动采用" to "A duplicate title — not applied automatically",
    "未找到扩展名称，仅使用原词" to "No alias found — using your words only",
    "未找到更多可靠名称，使用已有关键词" to "No further reliable aliases — using the keywords you have",
    "未收录匹配名称" to "No matching name indexed",
    "本地资料暂不可用，未找到扩展名称，本次仅使用原词" to
        "Local data unavailable and no alias found — using your words only this time",
    "在线补充已关闭，使用本地关键词" to "Online lookup is off — using local keywords",
    "多语言搜索已关闭，仅使用原词" to "Multilingual search is off — using the original words",
    "无痕浏览中，在线补充暂停，使用本地关键词" to "In private mode — online lookup paused, using local keywords",
    "使用已有关键词" to "Use the keywords you have",
    "仅显示已确认完结的作品" to "Only confirmed completed works",
    "按原站新上架排序，作品可能仍在连载" to "Sorted by the source's newest listings — some may still be ongoing",
    "休刊中" to "On hiatus",
    "搜索列表" to "Search results",
    "下拉添加书签" to "Pull down to bookmark",
    "下拉取消书签" to "Pull down to remove bookmark",
    "松开即可保存书签" to "Release to save the bookmark",
    "松开即可取消书签" to "Release to remove the bookmark",
    "备份恢复失败，请选择正确的备份包" to "Restore failed — pick the right backup file",
    "域名解析失败" to "DNS lookup failed",
    "安全连接失败" to "Secure connection failed",
    "安全连接失败，服务器证书可能不受信任" to "Secure connection failed — the certificate may be untrusted",
    "无法解析服务器地址，请检查网络或书源" to "Could not resolve the server — check the network or source",
    "无法连接到服务器" to "Could not reach the server",
    "连接超时，请检查网络后重试" to "Connection timed out — check the network and retry",
    "网络连接超时" to "Network timed out",
    "网络连接超时，请检查网络设置" to "Network timed out — check your settings",
    "请求过于频繁，服务器暂时拒绝了请求（429）" to "Too many requests — the server refused (429)",
    "请求过于频繁，请稍后重试（HTTP 429）" to "Too many requests — retry shortly (HTTP 429)",
    "远程服务器内部错误 (500/502)，请稍后再试" to "Remote server error (500/502) — try again later",
    "服务器上没有这个内容（404）" to "Not found on the server (404)",
    "Wi-Fi 正忙，请稍后重试" to "Wi-Fi is busy — try again shortly",
    "系统未提供 Wi-Fi Direct 连接能力" to "This system offers no Wi-Fi Direct capability",
    "设备不支持 Wi-Fi Direct，请连接同一 Wi-Fi 或热点" to
        "This device does not support Wi-Fi Direct — join the same Wi-Fi or hotspot",
    "附近连接请求被系统拒绝：连接服务正忙。可重新连接" to
        "The system refused the nearby request: the service is busy. Try connecting again",
    "资料服务连接失败" to "Metadata service unreachable",
    "资料服务返回了异常数据" to "Metadata service returned unexpected data",
    "无法连接资料服务，请检查网络或系统代理" to "Could not reach the metadata service — check the network or proxy",
    "站外链接" to "Off-site link",
    "该源需要登录：请在书源管理中登录" to "This source needs sign-in — sign in from source management",
    "登录已过期：请在书源管理中重新登录" to "Sign-in expired — sign in again from source management",
    "登录失败：账号或密码错误" to "Sign-in failed: wrong account or password",
    "书源接口未找到 (404)，该书源可能已失效" to "Source endpoint returned 404 — the source may be dead",
    "书源文件解析失败：JSON 格式非法" to "Could not parse the source file: invalid JSON",
    "打开站点验证" to "Open site verification",
    "站点验证" to "Site verification",
    "等待站点验证" to "Waiting for site verification",
    "需验证（无法自动搜索）" to "Needs verification (search unavailable)",
    "可用（站点可达）" to "Usable (site reachable)",
    "可用（页面可打开）" to "Usable (page opens)",
    "不可用（无搜索结果）" to "Unusable (no results)",
    "不可用（结果与关键词无关，疑似主页充数）" to "Unusable (results unrelated — looks like a placeholder home page)",
    "搜索结果与关键词无关（疑似主页充数）" to "Results unrelated to the keywords (placeholder home page)",
    "搜索被重定向到主页（入口跳转域，非真实镜像）" to
        "Search redirects to the home page (a redirect domain, not a real mirror)",
    "搜索服务暂不可用（官网故障）" to "Search service unavailable (upstream outage)",
    "站点可达，但 API 与搜索均异常" to "Site reachable, but both the API and search are broken",
    "硬挑战·留池" to "Hard challenge · kept pool",
    "源站返回空响应，重新连接后仍未收到页面" to "The source returned an empty response twice — no page received",
    "尚未找到正式发布版本（HTTP 404）" to "No official release found yet (HTTP 404)",
    "GitHub 域名解析失败" to "GitHub DNS lookup failed",
    "GitHub 安全连接失败" to "GitHub secure connection failed",
    "GitHub 版本资料格式异常" to "GitHub release metadata is malformed",
    "无法读取 GitHub 更新信息" to "Could not read GitHub update info",
    "无法连接 GitHub，请检查网络或系统代理" to "Could not reach GitHub — check the network or proxy",
    "连接 GitHub 超时" to "GitHub connection timed out",
    "JS 执行失败" to "JS execution failed",
    "Bangumi 作品" to "Bangumi subject",
    "Bangumi 角色" to "Bangumi character",
    "Bangumi 人物" to "Bangumi person",
    "中文" to "Chinese",
    "日语" to "Japanese",
    "英语" to "English",
    "俄语" to "Russian",
    "法语" to "French",
    "德语" to "German",
    "意大利语" to "Italian",
    "西班牙语" to "Spanish",
    "葡萄牙语" to "Portuguese",
    "土耳其语" to "Turkish",
    "泰语" to "Thai",
    "越南语" to "Vietnamese",
    "印尼语" to "Indonesian",
    "阿拉伯语" to "Arabic",
    "加泰罗尼亚语" to "Catalan",
    "依赖" to "Dependency",
    "默认" to "Default",
    // ── 第四轮：缓存清单 / 互传剩余 ─────────────────────────────
    "\n\n注意：检测到有下载正在进行，暂不能删除；请完成或取消下载后再试。" to
        "\n\nA download is running, so this cannot be deleted yet — finish or cancel it and try again.",
    "\n\n注意：检测到有漫画下载正在进行，暂不能删除；请完成或取消下载后再试。" to
        "\n\nA comic download is running, so this cannot be deleted yet — finish or cancel it and try again.",
    "图片加载缓存" to "Image cache",
    "漫画翻译模型" to "Comic translation models",
    "离线书籍" to "Offline books",
    "离线漫画" to "Offline comics",
    "设备" to "Device",
    "发送完成" to "Sent",
    // ── 漫画翻译失败原因 ────────────────────────────────────────
    "隐私模式禁止在线翻译，请关闭隐私模式后再试" to "Private mode blocks online translation — turn it off and try again",
    "OCR 模型未就绪，请到翻译设置检查下载" to "OCR models are not ready — check downloads in translation settings",
    "文字识别未成功，请检查清晰度或选择原文语言" to
        "Text recognition failed — check the image quality or pick the source language",
    "OCR 引擎加载失败，请关闭翻译后重新开启" to "OCR engine failed to load — turn translation off and on again",
    "未获得有效译文，请检查原文语言或切换翻译引擎" to
        "No valid translation — check the source language or switch engines",
    "请先配置 AI 地址和模型名" to "Set the AI endpoint and model name first",
    "服务返回的译文格式不正确，请更换模型或重试" to
        "The service returned a malformed translation — switch models or retry",
    "翻译请求超时，请检查网络或换用更快的模型" to
        "Translation timed out — check the network or use a faster model",
    "无法连接翻译服务，请检查网络和代理设置" to
        "Could not reach the translation service — check the network and proxy",
    "服务额度不足，请检查账户额度或切换引擎" to "Service quota exhausted — check your balance or switch engines",
    "接口或模型不存在（404），请检查地址和模型名" to
        "Endpoint or model not found (404) — check the URL and model name",
    "翻译服务繁忙或限流，请稍后重试" to "Translation service is busy or rate-limited — retry shortly",
    "页面过大，请降低图片清晰度后翻译" to "Page too large — lower the image quality and translate again",
    "页面或接口参数无效，请检查清晰度和翻译设置" to
        "Invalid page or API parameters — check image quality and translation settings",
    "翻译处理失败，请切换引擎或重新进入阅读器" to
        "Translation failed — switch engines or reopen the reader",
    // ── 发现页维度 / 日期范围 ───────────────────────────────────
    "更新" to "Updated",
    "热议" to "Buzzing",
    "榜单" to "Rankings",
    "点击" to "Clicks",
    "列表" to "List",
    "双列网格" to "Two-column grid",
    "大图" to "Large covers",
    "最新" to "Newest",
    "今日" to "Today",
    "近 3 天" to "Last 3 days",
    "本周" to "This week",
    "热门" to "Hot",
    "飙升" to "Rising",
    "新作" to "New",
    "日" to "Day",
    "周" to "Week",
    "月" to "Month",
    "总" to "All time",
    // ── 书库加载 / 搜索错误 ────────────────────────────────────
    "章节加载失败" to "Chapter failed to load",
    "该漫画的书源已停用或不支持漫画" to "This comic's source is disabled or does not support comics",
    "该漫画的书源已停用" to "This comic's source is disabled",
    "暂无可用章节" to "No chapters available",
    "没有可用的搜索书源" to "No searchable sources",
    "没有找到相关结果" to "No matching results",
    "解析失败" to "Parsing failed",
    "未知错误" to "Unknown error",
    "发生错误" to "Something went wrong",
    "获取下载信息失败" to "Could not get download info",
    "准备下载失败，请重试" to "Could not prepare the download — try again",
    "此小说源已停用" to "This novel source is disabled",
    "检查失败，请重试" to "Check failed — try again",
    "当前书源不支持漫画" to "This source does not support comics",
    "该书文件为 " to "This book is ",
    " 格式，App 内暂不支持阅读，请换其他版本" to " — this format cannot be read in the app yet; try another edition",
    // ── 引导页 ──────────────────────────────────────────────────
    "欢迎来到 Ciallo Reader" to "Welcome to Ciallo Reader",
    "把喜欢的小说和漫画收进书架，按自己的节奏阅读。" to
        "Collect the novels and comics you love and read at your own pace.",
    "阅读空间" to "Reading space",
    "书库与自定义书源" to "Library and custom sources",
    "通过书库搜索在线作品，也可以导入自定义书源，或将本地文件加入书架。" to
        "Search online works from the library, import custom sources, or add local files to your shelf.",
    "找书与导入" to "Finding and importing",
    "按你的方式阅读" to "Read your way",
    "选择仿真翻页或连续滚动，调整配色、夜间模式和护眼设置。" to
        "Pick page curl or continuous scroll, and tune colours, night mode and the eye-care theme.",
    // ── 漫画章节页 ──────────────────────────────────────────────
    "退出多选" to "Exit multi-select",
    "换源" to "Switch source",
    "标记神回" to "Mark highlight",
    "全部章节" to "All chapters",
    "已缓存" to "Cached",
    // ── 漫画增强引擎 ────────────────────────────────────────────
    "完整模型为空" to "The model file is empty",
    "完整模型大小不符" to "The model size does not match",
    "完整模型包无效" to "The model package is invalid",
    "完整模型包过大" to "The model package is too large",
    "完整模型包不完整" to "The model package is incomplete",
    "完整模型校验失败" to "Model verification failed",
    "无法替换完整模型" to "Could not replace the model",
    "无法保存完整模型" to "Could not save the model",
    "完整增强尚未初始化" to "Full enhancement is not initialised yet",
    "完整增强输出无效" to "Full enhancement produced invalid output",
    "当前设备无法加载完整增强" to "This device cannot load full enhancement",
    "完整模型首次下载…" to "Downloading the full model for the first time…",
    "模型校验中…" to "Verifying the model…",
    "完整引擎准备中…" to "Preparing the full engine…",
    "增强超时，已保留原图" to "Enhancement timed out — the original is kept",
    "增强引擎尚未初始化" to "The enhancement engine is not initialised yet",
    "增强模型校验失败" to "Enhancement model verification failed",
    "无法替换增强模型" to "Could not replace the enhancement model",
    "无法保存增强模型" to "Could not save the enhancement model",
    "增强内存不足" to "Not enough memory for enhancement",
    "当前设备无法加载增强引擎" to "This device cannot load the enhancement engine",
    "引擎准备中…" to "Preparing the engine…",
    "增强超时 · 已保留原图" to "Enhancement timed out · original kept",
    "内存不足 · 已保留原图" to "Out of memory · original kept",
    "增强不可用 · 已保留原图" to "Enhancement unavailable · original kept",
    "增强失败 · 已保留原图" to "Enhancement failed · original kept",
    // ── 解析器 / 书源错误（第一批） ─────────────────────────────
    "API 地址须以 http(s):// 开头" to "The API URL must start with http(s)://",
    "DOCX 文件中未找到有效正文内容" to "No readable text found in the DOCX file",
    "EPUB 使用远程正文或插图，离线内容不完整" to "This EPUB pulls text or images remotely — offline content is incomplete",
    "EPUB 插图损坏" to "EPUB illustration is damaged",
    "EPUB 文件中未找到有效的正文内容" to "No readable text found in the EPUB file",
    "EPUB 文件大小异常" to "The EPUB file size is unexpected",
    "EPUB 缺少 META-INF/container.xml" to "EPUB is missing META-INF/container.xml",
    "EPUB 解压体积异常" to "The EPUB expands to an unexpected size",
    "FB2 文件中未找到有效正文内容" to "No readable text found in the FB2 file",
    "MOBI 文件中未找到有效正文内容" to "No readable text found in the MOBI file",
    "PDF页数超过安全上限" to "The PDF has more pages than the safety limit",
    "不是有效的 FB2 文件" to "Not a valid FB2 file",
    "不是有效的 MOBI/AZW3 文件" to "Not a valid MOBI/AZW3 file",
    "文件中没有可阅读的正文" to "The file contains no readable text",
    "无法解压 EPUB 文件" to "Could not unpack the EPUB file",
    "无法解压漫画文件" to "Could not unpack the comic file",
    "无法解析 EPUB container.xml 中的 OPF 路径" to "Could not resolve the OPF path in EPUB container.xml",
    "无法读取 DOCX 文件（缺少 word/document.xml）" to "Could not read the DOCX file (word/document.xml is missing)",
    "无法读取 FB2 文件" to "Could not read the FB2 file",
    "无法读取 MOBI 文件" to "Could not read the MOBI file",
    "未提取到内嵌图片" to "No inline images were extracted",
    "内嵌图片引用超过章节长度上限" to "An inline image reference exceeds the chapter size limit",
    "未发现足够的中文正文，未导入空书或错误语言文件" to
        "Not enough Chinese text was found — an empty or wrong-language book was not imported",
    "插图损坏，未生成缺图电子书" to "The illustration is damaged — no image-less e-book was generated",
    "该章仅包含空白图片" to "This chapter contains only blank images",
    "该书源不支持文字章节" to "This source does not support text chapters",
    "该书源未配置正文规则" to "This source has no content rule configured",
    "该书源未配置漫画图片规则" to "This source has no comic image rule configured",
    "该书源未配置漫画目录规则" to "This source has no comic chapter-list rule configured",
    "本书未提供 TXT 下载" to "This book has no TXT download",
    "此源整本下载格式为 EPUB" to "This source downloads whole books as EPUB",
    "正文缺失" to "Text missing",
    "本章内容为空（正文规则可能失效）" to "This chapter is empty (the content rule may be broken)",
    "本章正文为空，可能已下架或需要登录" to "This chapter is empty — it may be removed or need sign-in",
    "无可用界面（请回到 App 后重试）" to "No UI available — return to the app and retry",
    "请使用小说文字阅读器" to "Use the text novel reader",
    "请使用小说阅读器" to "Use the novel reader",
    "书阁是文字小说源，请使用小说阅读器" to "Shuge is a text novel source — use the novel reader",
    "漫画源按章节在线阅读/下载，不支持单文件下载" to
        "Comic sources read or download chapter by chapter — single-file download is not supported",
    "阅读已下载版本" to "Read the downloaded copy",
    "重解析失败" to "Re-parsing failed",

    // ── 二进制 / 压缩包校验 ────────────────────────────────────
    "CDIC 切片越界" to "CDIC slice out of range",
    "HUFF 表偏移越界" to "HUFF table offset out of range",
    "HUFF字典膨胀过大" to "HUFF dictionary grew too large",
    "HUFF短语递归过深" to "HUFF phrase recursion too deep",
    "无效的 CDIC 头" to "Invalid CDIC header",
    "无效的 HUFF codelen" to "Invalid HUFF codelen",
    "无效的 HUFF term" to "Invalid HUFF term",
    "无效的 HUFF 头" to "Invalid HUFF header",
    "压缩包条目过多" to "Too many entries in the archive",
    "压缩包解压体积超过安全上限" to "The archive expands beyond the safety limit",
    "下载数据超过声明长度" to "Downloaded data exceeds the declared length",
    "下载请求头过大" to "The download request headers are too large",
    "下载跳转次数过多，请使用浏览器下载" to "Too many redirects — download in a browser instead",
    "下载文件损坏，请重新下载" to "The downloaded file is damaged — download it again",
    "下载内容不是文字小说" to "The download is not a text novel",
    "下载链接为空" to "The download link is empty",
    "解析下载链接为空" to "The parsed download link is empty",
    "未找到下载链接" to "No download link found",
    "未找到移动端下载按钮" to "No mobile download button found",
    "未找到通用下载链接" to "No generic download link found",
    "没有可用的下载节点" to "No download node is available",
    "未获取到下载链接，请稍后重试或切换节点" to "No download link was obtained — retry later or switch nodes",
    "小说下载标识无效" to "Invalid novel download id",
    "小说地址不属于当前源" to "The novel URL does not belong to this source",
    "小说内容截断" to "The novel content is truncated",
    "小说压缩包不完整，请重新下载" to "The novel archive is incomplete — download it again",
    "小说压缩包条目异常" to "Unexpected entry in the novel archive",
    "小说文本体积超出限制" to "The novel text exceeds the size limit",
    "小说目录过大" to "The novel's chapter list is too large",
    "小说解压体积超出限制" to "The unpacked novel exceeds the size limit",
    "未返回完整目录" to "The full chapter list was not returned",
    "未返回小说列表" to "The novel list was not returned",
    "文件下载不完整，请恢复下载" to "The download is incomplete — resume it",
    "服务器意外返回部分文件" to "The server returned only part of the file",
    "服务器未返回完整文件" to "The server did not return the complete file",
    "服务器返回的续传位置不一致" to "The server reported a different resume offset",
    "续传响应长度不一致" to "The resume response length is inconsistent",
    "续传文件大小发生变化" to "The resumed file changed size",
    "续传文件版本发生变化，请重新下载" to "The file changed version while resuming — download it again",
    "下载期间源站目录变化，请重试；未导入旧目录的残缺书籍" to
        "The chapter list changed during download — retry; the incomplete book from the old list was not imported",
    "仅允许 https 下载源" to "Only https download sources are allowed",
    "仅支持 HTTP/HTTPS 书源" to "Only HTTP/HTTPS sources are supported",
    "不安全 TLS 书源不能发送登录凭据，请启用证书验证" to
        "Credentials cannot be sent to a source with unsafe TLS — enable certificate validation",
    "触发 Cloudflare 人机验证，请更换节点或检查网页访问状态" to
        "Cloudflare challenge triggered — switch nodes or check the web page",
    "Cloudflare 验证未通过，请更新 cf_clearance 后重试" to
        "Cloudflare verification failed — refresh cf_clearance and retry",
    "站点验证尚未完成" to "Site verification is not finished yet",
    "需要浏览器验证，暂时无法自动搜索" to "Browser verification is required — automatic search is unavailable",
    "该书源需要浏览器验证，请稍后重试" to "This source needs browser verification — retry later",
    "请回到应用后打开站点验证" to "Return to the app and open site verification",
    "该源不支持此验证入口" to "This source does not support that verification entry",
    "请输入用户名和密码，或提供有效的 Cookie" to "Enter a username and password, or a valid cookie",
    "修改密码" to "Change password",
    "关闭隐私模式" to "Turn off private mode",
    "允许安装" to "Allow install",
    "安装" to "Install",
    "安装包不属于 Ciallo Reader" to "This package is not Ciallo Reader",
    "安装包大小与发布信息不符" to "The package size does not match the release info",
    "安装包大小异常" to "The package size is unexpected",
    "安装包版本与更新信息不符" to "The package version does not match the update info",
    "打开发布页" to "Open the release page",
    "查看完整更新说明" to "View full release notes",
    "知道啦" to "Got it",
    "继续" to "Continue",
    "打开书籍详情" to "Open book details",
    "编辑神回" to "Edit highlight",
    "编辑或删除神回" to "Edit or delete the highlight",
    "当前书源" to "Current source",
    "书源分类" to "Source category",
    "多选" to "Multi-select",
    "反选" to "Invert selection",
    "选未读" to "Select unread",
    "选后 10 话" to "Last 10 chapters",
    "全部解除" to "Clear all",
    "删除记录" to "Delete record",
    "个性化推荐" to "Personalised picks",
    "绿涨红跌" to "Green up, red down",
    "离线缓存" to "Offline cache",
    "多语言关键词" to "Multilingual keywords",
    "查看完整搜索用词" to "Show all search terms",
    "● 未读" to "● Unread",
    // ── 书源 / 搜索 / 网络错误（第二批） ────────────────────────
    "书源 HTML 解析内存预算不足" to "Not enough memory budget to parse the source HTML",
    "书源 HTML 超过 2Mi 字符" to "The source HTML exceeds 2M characters",
    "书源无响应" to "The source did not respond",
    "书源正则回溯过深" to "The source regex backtracked too deeply",
    "书源没有轻量元数据接口" to "This source has no lightweight metadata endpoint",
    "书源目录无响应" to "The source's chapter list did not respond",
    "书源规则嵌套过多" to "The source rules are nested too deeply",
    "书源规则过长" to "The source rule is too long",
    "规则输入超过 2MiB" to "Rule input exceeds 2 MiB",
    "缺少 htmlSearch 规则" to "The htmlSearch rule is missing",
    "缺少 search 或 htmlSearch 节点规则" to "A search or htmlSearch node rule is missing",
    "search/htmlSearch 规则中缺少 url 字段" to "The search/htmlSearch rule is missing the url field",
    "JSON 嵌套过深" to "JSON is nested too deeply",
    "JSON 超过 2MiB" to "JSON exceeds 2 MiB",
    "JSONPath 嵌套过深" to "JSONPath is nested too deeply",
    "JSONPath 结果过多" to "JSONPath returned too many results",
    "JSONPath 遍历节点过多" to "JSONPath walked too many nodes",
    "接口数据不完整或 JSON 格式异常，请稍后重试" to
        "The API data is incomplete or the JSON is malformed — retry later",
    "接口数据结构异常，预期为 JSON 对象" to "Unexpected API shape — a JSON object was expected",
    "接口数据结构异常，预期为 JSON 对象或数组" to "Unexpected API shape — a JSON object or array was expected",
    "控制消息过大" to "The control message is too large",
    "无效传输消息" to "Invalid transfer message",
    "无效章节 ID" to "Invalid chapter id",
    "无效设备证书" to "Invalid device certificate",
    "无效附近握手" to "Invalid nearby handshake",
    "无效附近设备信息" to "Invalid nearby device info",
    "设备证书强度不足" to "The device certificate is too weak",
    "附近连接指向了本机" to "The nearby link points at this device",
    "双方都选择了发送，请让一台设备选择接收" to "Both devices chose to send — let one receive instead",
    "该任务或对方使用旧版附近连接。请双方更新至 1.4.5 或更新版本，取消旧任务后重新发现设备" to
        "This task or the other device uses an older nearby-link version. Update both to 1.4.5+, cancel the old task and rediscover devices",
    "JS 书源未找到 ComicSource 类" to "The JS source has no ComicSource class",
    "JS 源无响应" to "The JS source did not respond",
    "JS 源无数据" to "The JS source returned no data",
    "JS 漫画源请通过章节下载" to "Download JS comic sources chapter by chapter",
    "脚本创建的图片过多" to "The script created too many images",
    "脚本图片尺寸过大" to "A script image is too large",
    "翻译会话已释放，请重新开启翻译" to "The translation session was released — turn translation on again",
    "翻译请求过大" to "The translation request is too large",
    "单个对白过长" to "A dialogue bubble is too long",
    "搜索超时" to "Search timed out",
    "搜索失败" to "Search failed",
    "连接较慢，请稍后重试" to "The connection is slow — try again shortly",
    "连接失败，请稍后重试" to "Connection failed — try again shortly",
    "网络异常" to "Network error",
    "请求已取消" to "Request cancelled",
    "加载失败" to "Load failed",
    "作品不存在" to "This work does not exist",
    "未返回作品标题，页面可能已变化" to "No title returned — the page may have changed",
    "未返回正文，页面可能已变化" to "No text returned — the page may have changed",
    "章节序号无效" to "Invalid chapter number",
    "章节标识无效" to "Invalid chapter id",
    "章节图片过多" to "Too many images in this chapter",
    "章节没有图片" to "This chapter has no images",
    "图片请求失败" to "Image request failed",
    "图片响应为空" to "The image response was empty",
    "图片加载失败" to "Image failed to load",
    "图片文件过大" to "The image file is too large",
    "图片保存失败" to "Could not save the image",
    "图片解压体积过大" to "The image expands to an unexpected size",
    "图片处理内存不足，请重试或关闭画质增强" to "Not enough memory to process the image — retry or disable quality boost",
    "图片加载或画质增强超时，请重试" to "Image load or enhancement timed out — retry",
    "增强预览内存不足，请重试" to "Not enough memory for the enhancement preview — retry",
    "页面过大，内存不足，请重试" to "The page is too large and memory ran out — retry",
    "浏览器下载" to "Download in browser",
    "存储空间不足" to "Not enough storage",
    "存储空间不足，请清理后重试" to "Not enough storage — free some space and retry",
    "磁盘空间不足" to "Not enough disk space",
    "当前章节数据缺失，请重试加载" to "Chapter data is missing — retry loading",
    "整本下载" to "Download the whole book",
    "章节下载失败" to "Chapter download failed",
    "旧图片清理失败" to "Could not clean up the old image",
    "本地缓存图片无效，请重新打开章节后重试" to "The cached image is invalid — reopen the chapter and retry",
    "部分漫画页面缺失，请重新下载后分享" to "Some comic pages are missing — download again before sharing",
    "漫画页面文件缺失，无法分享" to "Comic page files are missing — cannot share",
    "书籍内容为空，无法分享" to "The book is empty — cannot share",
    "源文件为空，无法分享" to "The source file is empty — cannot share",
    "源文件为空或无法读取" to "The source file is empty or unreadable",
    "源文件已不存在，无法分享（原文件可能已被移动或删除）" to
        "The source file is gone (it may have been moved or deleted) — cannot share",
    "无法读取源文件，可能已被移动或删除" to "Could not read the source file — it may have been moved or deleted",
    "没有找到可分享的应用" to "No app available to share with",
    "分享失败" to "Sharing failed",
    "请先选择要分享的书籍" to "Choose books to share first",
    "请先选择要分享的作品" to "Choose works to share first",
    "书籍原文件" to "Book file",
    "分享作品详情链接" to "Share the work's detail link",
    "获取详情链接超时，请检查网络后重试" to "Timed out fetching the detail link — check the network and retry",
    "无法获取作品详情链接" to "Could not get the work's detail link",
    "书源详情链接无效" to "The source's detail link is invalid",
    "分享的作品" to "Shared work",
    "请在书源管理中安装并启用对应书源，再打开此链接" to
        "Install and enable the matching source in source management, then open this link",
    "这本书已不在书库中" to "This book is no longer in the library",
    "已加入神回排行榜 ✦" to "Added to the highlight ranking ✦",
    "这本书没有来源信息，无法加入「我喜欢的」" to "This book has no source info — cannot add it to favourites",
    "这本书没有来源信息，无法换源" to "This book has no source info — cannot switch source",
    "撤销" to "Undo",
    "在线漫画" to "Online comic",
    "在线阅读" to "Online reading",
    "收藏失败，请重试" to "Could not add to favourites — try again",
    "已收进「我喜欢的」♡" to "Added to favourites ♡",
    "新来源暂不可用，请稍后重试" to "The new source is unavailable — retry later",
    "来源响应超时，旧收藏已保留，可重试或选择并存" to
        "The source timed out; the old favourite is kept — retry or choose to keep both",
    "操作失败，旧收藏已保留" to "The action failed; the old favourite is kept",
    "没有可读取的章节" to "No readable chapters",
    "这本书没有可读取的章节" to "This book has no readable chapters",
    "书籍加载失败" to "Could not load the book",
    "旧收藏已移除，请重新选择" to "The old favourite was removed — choose again",
    "备用节点未找到唯一匹配的书籍版本，请稍后重试" to
        "The fallback node found no single matching edition — retry later",
    "文库标签已变化，请重新选择" to "The library tags changed — choose again",
    "文库目录规模已变化，请更新书源适配" to "The library catalogue changed size — update the source adapter",
    "番茄分类已变化，请重新选择" to "Fanqie categories changed — choose again",
    "番茄发现接口暂时不可用" to "The Fanqie discovery API is unavailable right now",
    "番茄当前返回字形编码，未展示乱码作品" to "Fanqie returned glyph codes — garbled works were hidden",
    "番茄接口暂时无法提供此内容，请稍后重试或换源" to
        "Fanqie cannot serve this right now — retry later or switch sources",
    "番茄接口暂时返回空响应" to "The Fanqie API returned an empty response",
    "番茄接口跳转地址异常" to "The Fanqie API redirected to an unexpected address",
    "轻小说分类已变化，请重新选择" to "Light-novel categories changed — choose again",
    "轻小说源连接失败，请稍后重试" to "The light-novel source failed to connect — retry later",
    "中文文库连接失败，请稍后重试" to "The Chinese library failed to connect — retry later",
    "网文源连接失败，请稍后重试" to "The web-novel source failed to connect — retry later",
    "书阁连接失败，请稍后重试" to "Shuge failed to connect — retry later",
    "书阁请求失败" to "Shuge request failed",
    "书阁返回空页面" to "Shuge returned an empty page",
    "书阁跳转到了站外地址" to "Shuge redirected off-site",
    "源站跳转到了其他网站" to "The source redirected to another site",
    "源站页面地址异常" to "The source page URL is unexpected",
    "源站未返回作品详情" to "The source did not return work details",
    "源站未返回有效作品详情，请更新书源或稍后重试" to
        "The source returned no valid details — update the source or retry",
    "源站未返回规则所需的搜索列表，请检查或更新书源规则" to
        "The source did not return the search list the rule needs — check or update the source rules",
    "源站搜索列表条目格式异常，请更新书源规则" to
        "Search results have an unexpected shape — update the source rules",
    "源站搜索条目缺少作品编号或标题，请更新书源后重试" to
        "Search results lack a work id or title — update the source and retry",
    "源站条目无法匹配书名或编号，请检查书源字段规则" to
        "Results do not match by title or id — check the source field rules",
    "源站目录包含缺失或异常的章节，请更新书源或稍后重试" to
        "The chapter list has missing or broken entries — update the source or retry",
    "源站图片列表包含缺失或异常的页面，请稍后重试" to "The image list has missing or broken pages — retry later",
    "源站当前未提供这部作品的在线章节" to "The source has no online chapters for this work",
    "该章节未完整公开，书源无法读取" to "This chapter is not fully public — the source cannot read it",
    "该章节没有可读取的图片" to "This chapter has no readable images",
    "该章节没有可读取的图片（若为文本书源，请前往详情页下载原文件）" to
        "This chapter has no readable images (for text sources, download the file from the details page)",
    "该章节官方图片不可用，镜像站也未找到同作品、同章节的图片" to
        "Official images are unavailable and no mirror has this work and chapter",
    "继续滑动 · 标记神回" to "Keep swiping · mark a highlight",
    "还没有神回，读完一话向后滑试试" to "No highlights yet — finish a chapter and swipe back",
    "值得重读的，\n都在这里。" to "Worth re-reading —\nall of it, here.",
    "封面不可用" to "Cover unavailable",
    "神回排行榜展示风格" to "Highlight ranking style",
    "查看神回排行榜 ✦" to "Open the highlight ranking ✦",
    "领奖台" to "Podium",
    "唱片架" to "Vinyl shelf",
    "照片墙" to "Polaroid wall",
    "前三名登台，其余卡牌流" to "Top three on the podium, the rest as cards",
    "黑胶 Cover Flow 翻阅" to "Flip through like vinyl Cover Flow",
    "拍立得挂在麻绳上" to "Polaroids on a rope",
    "评分" to "Rating",
    "最近添加" to "Recently added",
    "计算速度…" to "Calculating speed…",
    "已加入书架" to "Added to the shelf",
    "正在获取可用格式…" to "Fetching available formats…",
    "查询失败，请稍后重试" to "Lookup failed — retry later",
    "裁剪封面" to "Crop cover",
    "轻量元数据加载失败" to "Could not load lightweight metadata",
    "轻量元数据暂时不可用" to "Lightweight metadata is unavailable right now",
    "阅读会话时间范围异常" to "The reading session range is invalid",
    "未返回文库书籍列表" to "The library book list was not returned",
    "模型下载不完整" to "The model download is incomplete",
    "模型文件过大" to "The model file is too large",
    "所选数据超过 4GiB 或文件过多" to "The selection exceeds 4 GiB or has too many files",
    "数据条目过多" to "Too many data entries",
    "数据行过大" to "A data row is too large",
    "数据包含缺失的关联书籍" to "The data references books that are missing",
    "备份包含孤立的书籍关联" to "The backup has orphaned book links",
    "备份必填字段为空" to "A required backup field is empty",
    "备份行过大" to "A backup row is too large",
    "包含未知数据表" to "Contains an unknown table",
    "必填数据为空" to "Required data is empty",
    "无效数据传输" to "Invalid data transfer",
    // ── 站点专属错误（第三批） ─────────────────────────────────
    "MYCOMIC 页面超过读取上限" to "The MYCOMIC page exceeds the read limit",
    "MangaDex 作品信息加载失败" to "Could not load MangaDex work info",
    "MangaDex 官方 API 不可达" to "The MangaDex API is unreachable",
    "MangaDex 更新接口不可达" to "The MangaDex updates endpoint is unreachable",
    "MangaDex 榜单接口不可达" to "The MangaDex ranking endpoint is unreachable",
    "Novelia 下载地址异常" to "Unexpected Novelia download address",
    "Novelia 当前未开放免登录访问（HTTP 401），请稍后重试或换源" to
        "Novelia is not open for anonymous access right now (HTTP 401) — retry later or switch sources",
    "Z-Library 当前节点不可用，正在寻找可用入口" to "The Z-Library node is down — looking for a working entry",
    "Z-Library 搜索服务暂时不可用（官网故障），请稍后重试" to
        "Z-Library search is unavailable (upstream outage) — retry later",
    "书阁下载标识无效" to "Invalid Shuge download id",
    "书阁作品标识无效" to "Invalid Shuge work id",
    "书阁未返回作品标题，页面可能已变化" to "Shuge returned no title — the page may have changed",
    "书阁未返回正文，页面可能已变化" to "Shuge returned no text — the page may have changed",
    "书阁章节序号无效" to "Invalid Shuge chapter number",
    "书阁章节标识无效" to "Invalid Shuge chapter id",
    "搜索结果与关键词无关（节点返回了无关推荐），请更换节点后重试" to
        "Results are unrelated to the keywords (the node returned recommendations) — switch nodes and retry",
    "搜索被重定向（节点为入口跳转域，非真实镜像），请更换节点后重试" to
        "Search redirects (the node is a redirect domain, not a real mirror) — switch nodes and retry",
    "无法打开选择的文件" to "Could not open the selected file",
    "未知的聚合搜索类型" to "Unknown aggregated search type",
    "重新获取并重试" to "Fetch it again and retry",
    // ── 导入 / 备份 / 校验（第四批） ───────────────────────────
    "API 地址缺少主机名" to "The API URL has no host name",
    "AVIF 图片过大" to "The AVIF image is too large",
    "EPUB 含空白章节" to "The EPUB has empty chapters",
    "EPUB 条目缺失或重复" to "EPUB entries are missing or duplicated",
    "EPUB 正文包含乱码" to "The EPUB text contains garbled characters",
    "EPUB 没有可读正文" to "The EPUB has no readable text",
    "EPUB正文路径越界" to "An EPUB text path escapes the archive",
    "HUFF短语循环引用" to "Circular HUFF phrase reference",
    "HUFF记录膨胀过大" to "HUFF record tables grew too large",
    "MOBI正文过大" to "The MOBI text is too large",
    "JS 网络响应超过 16MiB" to "The JS network response exceeds 16 MiB",
    "资源路径越界" to "Resource path escapes its root",
    "书源内部路径无效" to "Invalid path inside the source",
    "书源含认证字段" to "The source contains credentials",
    "书源定义无效" to "The source definition is invalid",
    "书源脚本无效" to "The source script is invalid",
    "书源规则尝试访问未配置的内网地址" to "The source rule tried to reach an unconfigured private address",
    "书源跳转或 DNS 指向未配置的内网地址" to
        "The source redirects or resolves to an unconfigured private address",
    "书源配置超过 2MiB" to "The source config exceeds 2 MiB",
    "书源仓库条目过多" to "The source repository has too many entries",
    "一次最多导入 1000 个书源" to "Import at most 1000 sources at a time",
    "导入书源" to "Import source",
    "网络导入书源" to "Import source from a URL",
    "粘贴 JSON 书源配置" to "Paste a JSON source config",
    "书源调试日志" to "Source debug log",
    "不支持的备份版本" to "Unsupported backup version",
    "不支持的数据版本，请升级应用" to "Unsupported data version — update the app",
    "不是 Ciallo 数据包" to "Not a Ciallo package",
    "包含不可迁移设置" to "Contains settings that cannot be migrated",
    "传输分块校验失败" to "A transfer chunk failed verification",
    "分块次序不正确" to "Chunks arrived out of order",
    "分块长度不正确" to "A chunk has the wrong length",
    "备份内容超过容量限制" to "The backup exceeds the size limit",
    "备份列与数据库不一致" to "Backup columns do not match the database",
    "备份包含重复条目" to "The backup contains duplicate entries",
    "备份数据库字段类型错误" to "A backup field has the wrong type",
    "备份章节超过存储安全限制" to "Backup chapters exceed the storage safety limit",
    "备份超过 JSON 容量，请使用 ZIP 备份接口" to "The backup exceeds JSON capacity — use the ZIP backup",
    "数据包标识错误" to "Wrong package id",
    "数据包清单不完整" to "The package manifest is incomplete",
    "数据字段与当前版本不兼容" to "Data fields are incompatible with this version",
    "数据数量与清单不符" to "The item count does not match the manifest",
    "设置文件缺失或过大" to "The settings file is missing or too large",
    "设置类型不符" to "The settings type does not match",
    "清单过大" to "The manifest is too large",
    "文件为空" to "The file is empty",
    "压缩包包含重复或过多条目" to "The archive has duplicate or too many entries",
    "空间不足以创建恢复快照" to "Not enough space for a rollback snapshot",
    "图片过大" to "The image is too large",
    "重复书籍标识" to "Duplicate book id",
    "阅读时长超出合理范围" to "Reading time is out of a plausible range",
    "隐私 PIN 不正确或暂时处于冷却期" to "The privacy PIN is wrong, or cooling down",
    "请先在接收设备设置隐私 PIN" to "Set a privacy PIN on the receiving device first",
    "请先在接收设备设置隐私 PIN，再导入受保护内容" to
        "Set a privacy PIN on the receiving device, then import protected content",
    "请先授权附近设备" to "Grant the nearby-devices permission first",
    "请至少选择一类数据" to "Choose at least one kind of data",
    "请转换为CBZ、ZIP或PDF格式后导入。" to "Convert it to CBZ, ZIP or PDF, then import.",
    "附近互传协议不兼容，请更新双方应用" to "Incompatible transfer protocol — update both apps",
    "正在建立附近网络" to "Setting up the nearby link",
    "正在通过验证…" to "Verifying…",
    "系统 WebView 不可用" to "System WebView unavailable",
    "系统 WebView 不可用，请更新 Android System WebView" to
        "System WebView is unavailable — update Android System WebView",
    "会话未就绪，请重试" to "The session is not ready — retry",
    "登录超时，请检查网络后重试" to "Sign-in timed out — check the network and retry",
    "登录 Z-Library" to "Sign in to Z-Library",
    "Z-Library 源不可用" to "The Z-Library source is unavailable",
    "检测到未登录，登录后可正常下载（搜索无需登录）" to
        "You are not signed in — sign in to download (search works without it)",
    "未能获取下载链接（可能需要登录），可稍后重试" to
        "Could not get a download link (sign-in may be needed) — retry later",
    "已完成 · 漫画章节可离线阅读" to "Done · comic chapters are readable offline",
    "删除下载记录？" to "Delete the download record?",
    "更多操作" to "More actions",
    "在线翻译对白…" to "Translating dialogue online…",
    "大模型翻译对白…" to "Translating dialogue with the model…",
    "大模型暂不可用 · 正在用免 Key 机翻…" to
        "The model is unavailable · falling back to free machine translation…",
    "本章中文译文为空" to "This chapter's Chinese translation is empty",
    "安装包不是比当前更新的版本" to "The package is not newer than the installed version",
    "安装包为空或过大" to "The package is empty or too large",
    "安装包地址不属于此版本的官方发布" to "The package URL is not this release's official one",
    "安装包大小校验失败" to "Package size verification failed",
    "安装包完整性校验失败，请重新下载" to "Package integrity check failed — download it again",
    "新版本不支持当前 Android 系统" to "The new version does not support this Android release",
    "新版没有可读正文，保留旧书" to "The new edition has no readable text — the old book is kept",
    "新版缺少原有章节，已保留旧书；请等待源站补齐下载包" to
        "The new edition is missing chapters; the old book is kept — wait for the source to complete its package",
    "作品来源或编号缺失" to "The work's source or id is missing",
    "作品链接包含账号信息，无法分享" to "The work link contains account info — cannot share",
    "文件为空或超过容量限制" to "The file is empty or exceeds the size limit",
    "小说标识无效" to "Invalid novel id",
    "小说目录为空" to "The novel's chapter list is empty",
    "小说目录为空或存在重复章节地址" to "The chapter list is empty or has duplicate URLs",
    "小说章节整理失败" to "Could not organise the novel's chapters",
    "文库书名为空" to "The library title is empty",
    "文库目录在加载时发生变化，请刷新后重试" to "The catalogue changed while loading — refresh and retry",
    "无效的文库书籍标识" to "Invalid library book id",
    "无效的网文书籍标识" to "Invalid web-novel book id",
    "未在文件中找到有效漫画页面" to "No valid comic pages found in the file",
    "未找到小说标题" to "Novel title not found",
    "未找到小说详情，站点可能暂时不可用" to "Novel details not found — the site may be down",
    "本源的压缩包未包含唯一的 TXT 小说" to "The archive does not contain a single unambiguous TXT novel",
    "此书含非公开章节，不能免登录整本下载" to
        "This book has non-public chapters and cannot be downloaded whole without signing in",
    "源站 EPUB 含缺失正文或缺译章节" to "The source EPUB has missing text or untranslated chapters",
    "源站 TXT 包含乱码" to "The source TXT contains garbled characters",
    "源站 TXT 包含缺章占位内容" to "The source TXT contains placeholder chapters",
    "源站 TXT 缺少开头章节" to "The source TXT is missing the opening chapters",
    "源站文字编码异常，未导入不完整文本" to "The source text encoding is broken — incomplete text was not imported",
    "源站未返回可识别的小说列表" to "The source returned no recognisable novel list",
    "源站未返回小说页面" to "The source returned no novel page",
    "源站目录为空" to "The source chapter list is empty",
    "源站章节为空" to "The source chapter is empty",
    "书阁目录为空，未生成电子书" to "Shuge's catalogue is empty — no e-book was generated",
    "番茄未返回可用书名，作品可能已下架" to "Fanqie returned no usable title — the work may be removed",
    "番茄未返回当前栏目" to "Fanqie did not return the current section",
    "番茄正文接口暂时不可用" to "The Fanqie content API is unavailable right now",
    "番茄正文接口暂时无法提供此内容，请稍后重试或换源" to "The Fanqie content API cannot serve this chapter right now — retry later or switch source",
    "番茄章节暂时需要登录或购买，未保存不完整正文" to "This Fanqie chapter currently needs a login or a purchase; the incomplete text was not saved",
    "番茄目录为空、重复或不完整" to "The Fanqie chapter list is empty, duplicated or incomplete",
    "番茄章节标题缺失" to "A Fanqie chapter title is missing",
    "番茄详情归属异常" to "Fanqie details belong to a different work",
    "番茄章节为空、缺失或未完整公开，未保存不完整正文" to "The Fanqie chapter is empty, missing or not fully public; the incomplete text was not saved",
    "番茄返回了不支持的正文格式" to "Fanqie returned an unsupported text format",
    "番茄小说标识无效" to "Invalid Fanqie novel id",
    "话本未返回公开目录" to "Huaben returned no public catalogue",
    "话本目录为空或过大" to "The Huaben catalogue is empty or too large",
    "话本目录归属异常" to "The Huaben catalogue belongs to a different work",
    "话本目录有重复章节地址" to "The Huaben catalogue has duplicate chapter URLs",
    "轻之文库未返回完整分卷目录" to "Qingzhi Wenku returned no complete volume list",
    "轻之文库目录为空或重复" to "The Qingzhi Wenku catalogue is empty or duplicated",
    "轻之文库章节归属异常" to "A Qingzhi Wenku chapter belongs to a different work",
    "SF 未返回完整目录" to "SF returned no complete catalogue",
    "SF 目录异常" to "The SF catalogue is unexpected",
    "SF 目录结构变化" to "The SF catalogue structure changed",
    "MYCOMIC 返回了站外地址" to "MYCOMIC returned an off-site address",
    "该书源不使用小说更新流程" to "This source does not use the novel update flow",
    "新来源暂无可用章节，暂时无法迁移" to "The new source has no chapters yet — migration is not possible",
    "下载格式无效" to "Invalid download format",
    "分卷编号重复，无法确认顺序" to "Duplicate volume numbers — the order cannot be confirmed",
    "插图地址不可用" to "The illustration URL is unavailable",
    "插图地址异常" to "The illustration URL is unexpected",
    "章节包含尚不支持的正文格式，未生成残缺下载" to
        "This chapter uses an unsupported text format — no partial download was generated",
    "章节标识或标题为空" to "The chapter id or title is empty",
    // ── 收尾：书籍详情 / 下载 / Z-Library ───────────────────────
    "24小时" to "24 hours",
    "6小时" to "6 hours",
    "72小时" to "72 hours",
    "下载任务记录读取失败，原记录已保留" to "Could not read the download record; the old one is kept",
    "下载大小" to "Download size",
    "书" to "B",
    "书源未安装，请重新启用该书源后重试" to "The source is not installed — enable it again and retry",
    "作品状态尚未提供或待补全" to "The work's status is not available yet",
    "作品简介" to "Synopsis",
    "简介" to "Summary",
    "保留" to "Keep",
    "关闭小说详情" to "Close novel details",
    "出版社" to "Publisher",
    "原词" to "Original words",
    "后台任务恢复失败，请手动继续" to "Could not resume the background task — continue manually",
    "字数" to "Words",
    "排版译文…" to "Laying out the translation…",
    "搜索超时，请重试或切换节点" to "Search timed out — retry or switch nodes",
    "收录卷数" to "Volumes",
    "未找到相关书籍" to "No matching books found",
    "未解析到书籍（可能结构变化或需要登录）" to "Could not parse any books (the layout changed or sign-in is needed)",
    "正在下载漫画章节" to "Downloading comic chapters",
    "没有账号？去注册" to "No account? Sign up",
    "注册失败" to "Sign-up failed",
    "源站目录" to "Source chapters",
    "漫画下载" to "Comic downloads",
    "等待识别…" to "Waiting to recognise…",
    "粘贴 Cookie" to "Paste cookie",
    "继续整本下载" to "Resume the whole-book download",
    "聚合 · 全部已启用书源" to "Aggregated · every enabled source",
    "识别漫画文字…" to "Recognising comic text…",
    "该书仅有 " to "This book only has ",
    "该站当前条件没有作品" to "This source has nothing for the current filters",
    "该站未提供当前榜单或时间范围" to "This source has no ranking for that period",
    "账号密码" to "Account password",
    "阅读版本" to "Edition",
    "页面无响应，请重试或切换节点" to "The page did not respond — retry or switch nodes",
    "验证未通过，请重试或切换节点" to "Verification failed — retry or switch nodes",
    // ── 翻页方式 / 触控动作 ────────────────────────────────────
    "仿真3D卷页" to "3D page curl",
    "覆盖翻页" to "Cover flip",
    "平移翻页" to "Slide",
    "渐变淡出" to "Fade",
    "上下滚动" to "Vertical scroll",
    "真实书本折角弯曲与纸张阴影" to "Real paper bends with a soft shadow",
    "无缝推开上页，经典质感" to "Pushes the page away — the classic feel",
    "左右双页平滑滑移" to "Smooth two-page slide",
    "优雅透明度切换" to "A gentle cross-fade",
    "连续纵向滚动阅读" to "Continuous vertical reading",
    "不执行操作" to "Do nothing",
    "呼出 / 收起状态栏" to "Toggle the status bar",
    "打开设置" to "Open settings",
    "打开目录" to "Open contents",
    "听书" to "Text-to-speech",
    "退出阅读" to "Exit reader",
    "滑动翻页" to "Swipe to turn",
    "呼出状态栏" to "Show the status bar",
    // ── 图表 / 主题 / 隐私 / 书源帮助 ──────────────────────────
    "自选阅读" to "Selected reading",
    "无阅读记录" to "No reading records",
    "主题配色方案" to "Theme palette",
    "主色调" to "Primary colour",
    "强调色" to "Accent colour",
    "配色会即时应用到页面、玻璃卡片和控件。" to
        "The palette applies to pages, glass cards and controls immediately.",
    "蓝" to "Blue",
    "紫" to "Purple",
    "绿" to "Green",
    "粉" to "Pink",
    "橙" to "Orange",
    "密码保存失败，请重试" to "Could not save the password — try again",
    "密码错误，请重试" to "Wrong password — try again",
    "输入隐私密码以取消保护" to "Enter your privacy PIN to remove protection",
    "请先取消密码保护" to "Remove password protection first",
    "无痕浏览" to "Private browsing",
    "所有阅读不计入统计，阅读进度继续保存" to
        "Reading is not counted in stats, but progress is still saved",
    "「我喜欢的」需要密码" to "Lock favourites with the password",
    "验证密码后显示收藏" to "Favourites stay hidden until the password is entered",
    "唯一英文字符标识，保证书源独立性" to "A unique ASCII id that keeps the source distinct",
    "在书源列表中显示的友好名称" to "The friendly name shown in the source list",
    "站点主站域名，用于拼合相对路径" to "The site's main domain, used to resolve relative paths",
    "搜索地址，{keyword} 替换关键词，{page} 替换页码" to
        "Search URL — {keyword} is the query, {page} the page number",
    "结果列表项规则（支持 Legado 语法与 @css:）" to "Result item rule (Legado syntax and @css: supported)",
    "目录页地址，{id} 为搜索结果详情链接" to "Catalogue URL — {id} is the result's detail link",
    "章节图片规则，支持 @src / @data-src / JSONPath" to
        "Chapter image rule — supports @src / @data-src / JSONPath",
    // ── 收尾：发现设置 / 模型 / 互传 ───────────────────────────
    "结合喜欢的作品与阅读记录" to "Uses your favourite works and reading history",
    "关闭时为红涨绿跌" to "When off, red means up and green means down",
    "下次打开立即显示上次内容" to "Shows the last content immediately next time",
    "模型完整性验证失败，请重新下载" to "Model verification failed — download it again",
    "模型文件保存失败，请重试" to "Could not save the model file — try again",
    "空响应体" to "Empty response body",
    "部分对白未获得译文" to "Some dialogue bubbles were not translated",
    "这份数据已导入，无需重复接收" to "This data is already imported — no need to receive it again",
    "不支持的数据库类型" to "Unsupported database type",
    "无效数据库字段" to "Invalid database field",
    "缺少数据头" to "The data header is missing",
    "上一次导入需要先恢复" to "The previous import must be restored first",
    "无法清理上次未开始提交的临时快照" to "Could not clean up the temporary snapshot from the last attempt",
    "无法保留迁移回退快照" to "Could not keep the migration rollback snapshot",
    "没有可用的回退快照" to "No rollback snapshot available",
    "附近连接状态读取失败" to "Could not read the nearby-link state",
    "附近网络未建立，系统连接请求已超时。可重新连接" to
        "The nearby link never came up and the system request timed out. Try again",
    "附近连接未能建立" to "The nearby link could not be established",
    "附近网络清理失败" to "Could not clean up the nearby link",
    "旧的附近网络尚未断开，请稍后重新连接" to "The old nearby link is still open — reconnect a moment later",
    // ── 帮助中心问答 ────────────────────────────────────────────
    "为什么搜索没有结果？" to "Why does a search return nothing?",
    "确认当前书源已启用且网络正常；可尝试切换“聚合漫画（全部）”或更换关键词。个别源因站点维护 / 网络波动失败时，不影响其他源继续搜索。" to
        "Check that the source is enabled and the network works; try \"Aggregated comics (all)\" or different keywords. One source failing never stops the others.",
    "下载后书架没有书？" to "Nothing on the shelf after downloading?",
    "下载完成后系统需要解析 / 打包，稍等片刻再进入书架刷新。漫画需要先在章节页下载章节，才会出现在书架。" to
        "Downloads are parsed and packaged first — wait a moment, then refresh the shelf. Comics only appear after you download chapters.",
    "成人漫画源不显示？" to "Adult comic sources missing?",
    "成人漫画源已固定开启，无需点击解锁或使用开关。请在书源管理中更新 Venera 源列表，更新完成后回到书库，在漫画书源选择器中选择需要的来源。" to
        "Adult comic sources are always on — no tapping to unlock, no switch. Update the Venera list in source management, then pick the source in the comic source selector.",
    "自定义 JSON 源搜不到？" to "Custom JSON source finds nothing?",
    "先确认 listSelector / detailUrl 与站点当前 HTML 匹配，推荐先用 @css: 规则，并用浏览器开发者工具核对元素类名；需要登录或 JS 渲染的站点暂不支持。" to
        "Check that listSelector / detailUrl match the site's current HTML. Prefer @css: rules and verify class names in the browser dev tools. Sites that need sign-in or JS rendering are not supported yet.",
    // ── 互传 / 附近连接（收尾） ─────────────────────────────────
    "URL 缺少 host" to "The URL has no host",
    "不支持的设置类型" to "Unsupported settings type",
    "加密握手未完成或已取消" to "The encrypted handshake did not finish or was cancelled",
    "局域网发现不可用" to "LAN discovery is unavailable",
    "局域网广播失败，可使用附近直连或分享文件" to
        "LAN broadcast failed — use a direct nearby link or share a file",
    "授权附近设备后，还可启用离线直连" to "Grant the nearby-devices permission to also enable a direct offline link",
    "无法读取" to "Could not read",
    "未发现对方的附近连接地址，请重新发现" to "The other device's nearby address was not found — discover again",
    "未能开始局域网发现，请重试或使用附近直连" to
        "Could not start LAN discovery — retry or use a direct nearby link",
    "正在连接设备" to "Connecting to the device",
    "设备不支持附近直连，可使用同 Wi-Fi 互传" to
        "This device does not support direct nearby links — same-Wi-Fi transfer still works",
    "连接已取消" to "Connection cancelled",
    "部分原文件或封面已缺失，将在发送前列出" to "Some originals or covers are missing; they will be listed before sending",
    "部分外部资源体积将在打包时确认" to "Some external sizes are confirmed while packaging",
    "部分外部资源暂时无法读取" to "Some external resources cannot be read right now",
    "附近广播更新失败，请重新开启接收" to "Could not update the nearby broadcast — turn receiving off and on",
    "附近网络中的设备与所选设备不一致" to "The device on the nearby link is not the one selected",
    "附近连接服务尚未就绪，请重新发现" to "The nearby service is not ready — discover again",
    "附近连接监听服务未就绪，同 Wi-Fi 互传仍可使用" to
        "The nearby listener is not ready; same-Wi-Fi transfer still works",
    "数据包保存失败" to "Could not save the package",
    "设置保存失败" to "Could not save settings",
    // ── 版本记录（发布摘要） ────────────────────────────────────
    "平板与折叠屏适配、漫画源与离线阅读修复、纯净模式启动修正" to "Tablet and foldable layouts, manga source and offline reading fixes, and Pure Mode startup",
    "修复滑块跟手、封面退场与小说翻页闪帧" to "Fix slider tracking, cover return transitions, and novel page-turn flashes",
    "发现画报、书库聚合轨、设置调校与晶体交互升级" to "Discovery showcases, a live multi-source library rail, and interactive settings previews",
    "小说目录多选、单章下载与补下缺章" to "Select chapters, download individually and fill in missing chapters",
        "在线阅读器、小说目录搜索与换源" to "Online reader, chapter search and source switching",
        "修复一些已知bug" to "Fixed some known bugs",
    "首次发布" to "First release",
    "串珠翻页 · 漫画加载" to "Bead page turn · comic loading",
    "书源与界面修复" to "Source and UI fixes",
    "书源与键盘交互" to "Source and keyboard interaction",
    "互传合并书籍去重 · 原文件缺失与漫画路径识别" to
        "Transfer merge dedupe · missing originals and comic path detection",
    "互传毛玻璃界面统一 · 连接与 TLS 握手修复" to
        "Unified frosted transfer UI · connection and TLS handshake fixes",
    "分享与原归档" to "Sharing and original archives",
    "动效与玻璃 · 导航修复" to "Motion and glass · navigation fixes",
    "动效计算与缓冲复用 · 折叠分页保持 · 成人源固定启用" to
        "Cheaper motion and reused buffers · fold paging kept · adult sources always on",
    "原尺寸触控分区与滑动校准 · 统一纸面动效与液体玻璃滑条 · 书源修复" to
        "Full-size touch zones and swipe calibration · unified paper motion and liquid sliders · source fixes",
    "发布签名 · 书源响应与线路容错" to "Release signing · source response and route resilience",
    "发现收藏与刷新 · 原站排序 · 元数据补全" to
        "Discover favourites and refresh · native sorting · metadata fill-in",
    "发现板块 · 爱漫画与 MYCOMIC 阅读链路" to "Discover · Aimanhua and MYCOMIC reading paths",
    "发现筛选与列表重构 · 分类窗口 · 栏目缓存" to
        "Discover filters and rebuilt lists · category sheet · section cache",
    "发现聚合与状态筛选 · Hitomi 与爱漫画修复" to
        "Discover aggregation and status filters · Hitomi and Aimanhua fixes",
    "发现设置与分类 · 共用顶栏 · 渐进加载" to
        "Discover settings and categories · shared top bar · progressive loading",
    "在线小说 · 聚合搜索" to "Online novels · aggregated search",
    "增强加速 · 设置卡片统一" to "Faster enhancement · unified settings cards",
    "增强细线与小字" to "Enhancement for thin lines and small text",
    "增强翻页无空白" to "No gaps when turning enhanced pages",
    "完整增强 · GPU 加速" to "Full enhancement · GPU acceleration",
    "小说与漫画独立发现 · 完整页面统一抽纸 · 阅读设置退出优化" to
        "Separate novel and comic discover · unified paper pages · faster reader-settings exit",
    "小说与漫画阅读升级" to "Novel and comic reading upgrade",
    "小说多源推荐更新榜单 · 原站分类精准适配 · 卡片参数排版修复" to
        "Multi-source novel updates and rankings · precise native categories · card parameter layout fix",
    "小说插图引用与下载修复 · 失效节点恢复" to "Novel illustration references and downloads · dead-node recovery",
    "平板性能优化 · 滚动与章节复用 · 缓存预算" to
        "Tablet performance · scrolling and chapter reuse · cache budget",
    "快速滚动与连续点击稳定性修复 · 抽纸简化为统一轻量过渡" to
        "Fast-scroll and rapid-tap stability · paper pages simplified to one light transition",
    "抽纸加速 · 弹层生命周期修复" to "Faster paper pages · sheet lifecycle fixes",
    "按钮直达完整界面 · 弹层交接统一 · 抽纸平稳落定" to
        "Buttons open full pages directly · unified sheet handoff · paper pages settle smoothly",
    "新增书阁小说源 · 完整目录、在线文字与 EPUB 下载" to
        "New Shuge novel source · full chapters, online text and EPUB download",
    "新增免登录漫画源 · 源站动态分类与筛选" to
        "New no-login comic source · native dynamic categories and filters",
    "极速增强 · 后续预生成" to "Fast enhancement · pre-generated afterwards",
    "毛玻璃抽纸稳定性与性能打磨 · 滑动条触控修复" to
        "Frosted paper stability and performance · slider touch fixes",
    "漫画增强 · 精确续读 · 极简渲染" to "Comic enhancement · precise resume · minimal rendering",
    "漫画增强提速" to "Faster comic enhancement",
    "漫画阅读 · 整页翻译" to "Comic reading · whole-page translation",
    "画质增强重构" to "Quality enhancement rebuilt",
    "界面适配 · 安装包瘦身" to "UI adaptation · smaller package",
    "神回封面 · 应用更新" to "Highlight covers · app update",
    "禁漫连接与线路恢复 · 移除热议 · 更新目录补齐" to
        "18comic connection and route recovery · trending removed · update catalogue completed",
    "移除内置阅读指南 · 书架多选不再触发抽纸" to
        "Built-in reading guide removed · shelf multi-select no longer pulls the paper",
    "章节顺序修复" to "Chapter order fixed",
    "翻页与导航修复" to "Page turn and navigation fixes",
    "聚合搜索 · 连续搜索" to "Aggregated search · consecutive searches",
    "设备互传与便携备份 · 卡片流转动效 · 精简文案" to
        "Device transfer and portable backup · card flow motion · leaner copy",
    "轻量柔性抽纸 · 修复底栏跳动 · 移除弹层角落白光" to
        "Light flexible paper · bottom bar jump fixed · sheet corner glow removed",
    "阅读体验与翻译" to "Reading experience and translation",
    "附近连接建组与角色修复 · 独立直连握手" to
        "Nearby group and role fixes · standalone direct handshake",
    "顶部留白压缩 · 发现榜单与状态分类联动" to
        "Tighter top spacing · discover rankings tied to status filters",
    // ── 发现页分类（题材 / 情感 / 设定 / 受众 / 来源 / 成人） ──────
    "热血冒险" to "Action & adventure",
    "战斗" to "Battles",
    "冒险" to "Adventure",
    "运动" to "Sports",
    "武侠" to "Wuxia",
    "生存" to "Survival",
    "奇幻科幻" to "Fantasy & sci-fi",
    "魔法" to "Magic",
    "科幻" to "Sci-fi",
    "机战" to "Mecha",
    "修仙" to "Cultivation",
    "日常成长" to "Everyday & growth",
    "日常" to "Slice of life",
    "搞笑" to "Comedy",
    "校园" to "School",
    "职场" to "Workplace",
    "美食" to "Food",
    "音乐舞蹈" to "Music & dance",
    "社会现实" to "Society",
    "医疗" to "Medical",
    "青春成长" to "Coming of age",
    "悬疑惊险" to "Mystery & thriller",
    "推理" to "Detective",
    "悬疑" to "Suspense",
    "恐怖" to "Horror",
    "犯罪" to "Crime",
    "历史战争" to "History & war",
    "历史" to "Historical",
    "战争" to "War",
    "宫廷" to "Court intrigue",
    "情感" to "Romance & feelings",
    "恋爱关系" to "Romance",
    "恋爱" to "Love",
    "纯爱" to "Pure romance",
    "男生之间" to "Boys' love",
    "女生之间" to "Girls' love",
    "陪伴羁绊" to "Bonds",
    "友情" to "Friendship",
    "亲情" to "Family",
    "治愈" to "Healing",
    "情绪口味" to "Mood",
    "甜宠" to "Sweet",
    "虐心" to "Heartbreak",
    "剧情纠葛" to "Drama",
    "心理" to "Psychological",
    "励志" to "Inspirational",
    "复仇" to "Revenge",
    "设定" to "Setting",
    "故事世界" to "World",
    "现代" to "Modern",
    "古风" to "Ancient",
    "异世界" to "Isekai",
    "末世" to "Post-apocalyptic",
    "灵异" to "Supernatural",
    "架空" to "Fictional world",
    "主角与机制" to "Protagonist & premise",
    "重生" to "Rebirth",
    "穿越" to "Time travel",
    "系统" to "System",
    "异能" to "Superpowers",
    "游戏" to "Games",
    "反派" to "Villain",
    "逆袭" to "Underdog rise",
    "角色类型" to "Cast",
    "女主视角" to "Female lead",
    "群像" to "Ensemble",
    "妖怪" to "Monsters",
    "动物" to "Animals",
    "后宫" to "Harem",
    "性转" to "Gender bender",
    "反串" to "Cross-dressing",
    "霸总" to "CEO romance",
    "受众" to "Audience",
    "阅读群体" to "Readership",
    "少年" to "Shounen",
    "少女" to "Shoujo",
    "青年" to "Seinen",
    "女性" to "Josei",
    "儿童" to "Kids",
    "全年龄" to "All ages",
    "阅读形式" to "Format",
    "页漫" to "Page manga",
    "全彩" to "Full colour",
    "短篇" to "One shot",
    "合集" to "Anthology",
    "同人" to "Doujinshi",
    "改编" to "Adaptation",
    "四格" to "4-koma",
    "杂志" to "Magazine",
    "轻小说相关" to "Light novel",
    "网络连载" to "Web comic",
    "地区风格" to "Region",
    "日漫" to "Japanese",
    "国漫" to "Chinese",
    "韩漫" to "Korean",
    "港台" to "HK & Taiwan",
    "欧美" to "Western",
    "阅读偏好" to "Taste",
    "萌系" to "Moe",
    "宅系" to "Otaku",
    "获奖" to "Award winning",
    "形式与来源" to "Format & origin",
    "内容形式" to "Media",
    "画集 / CG" to "Artbook / CG",
    "3D作品" to "3D works",
    "写真 / Cosplay" to "Photography / cosplay",
    "长篇" to "Long-running",
    "版本信息" to "Edition",
    "汉化" to "Translated",
    "无修正" to "Uncensored",
    "出版年份" to "Year",
    "作品系列" to "Series",
    "其他原站分类" to "Other native tags",
    "内容分级" to "Rating",
    "限制级" to "Explicit",
    "成人内容" to "Adult",
    "轻度成人" to "Mildly adult",
    "原站偏好" to "Native tags",
    "制服装扮" to "Costumes",
    "成人关系" to "Adult relationships",
    "特殊偏好" to "Special interests",
    "英文界面补齐 · 分类与统计文案 · 仓库清理" to
        "English coverage · category and statistics copy · repo cleanup",
    "3D 书架单时间轴 · 黑封面修复 · 可覆盖安装的正式签名" to
        "Single-timeline 3D shelf · black-cover fix · installable release signing",
    "平板布局适配 · 应用内更新检查" to "Tablet layout adaptation · in-app update check",
    "Wenku 界面迁移 · 3D 书架与抽纸动效" to "Wenku UI migration · 3D shelf and paper motion",
    "恢复原正式版包名与固定签名 · 覆盖升级修正" to
        "Restored the release package name and fixed signing · in-place upgrade fix",
    "动效分档 · 启动异常保护与诊断导出" to "Motion quality tiers · startup guard and diagnostic export",
    "当前版本" to "Current version",
)


/**
 * 大数字的紧凑写法：中文用 亿 / 万，英文用 M / k。
 * 这类单位后缀是语言相关的，不能当成普通词条塞进字典（`%.1f亿` 含有格式符）。
 */
fun compactCount(value: Long?): String {
    if (value == null) return table().t("未提供")
    return if (AppLocale.language == AppLanguage.EN) {
        when {
            value >= 1_000_000 -> "%.1fM".format(java.util.Locale.US, value / 1_000_000.0)
            value >= 1_000 -> "%.1fk".format(java.util.Locale.US, value / 1_000.0)
            else -> value.toString()
        }
    } else {
        when {
            value >= 100_000_000 -> "%.1f亿".format(java.util.Locale.CHINA, value / 100_000_000.0)
            value >= 10_000 -> "%.1f万".format(java.util.Locale.CHINA, value / 10_000.0)
            else -> value.toString()
        }
    }
}
/** 「完整模型下载失败：HTTP 404」。 */
fun modelDownloadFailed(code: Int): String =
    if (AppLocale.language == AppLanguage.EN) "Model download failed: HTTP $code"
    else "完整模型下载失败：HTTP $code"

/** 「完整模型 42 MB」。 */
fun modelSizeMb(mb: Long): String =
    if (AppLocale.language == AppLanguage.EN) "Full model $mb MB" else "完整模型 $mb MB"

/** 「增强 42%」/「完整增强 42%」。 */
fun enhanceProgress(percent: Int): String =
    if (AppLocale.language == AppLanguage.EN) "Enhancing $percent%" else "增强 $percent%"

fun fullEnhanceProgress(percent: Int): String =
    if (AppLocale.language == AppLanguage.EN) "Full enhance $percent%" else "完整增强 $percent%"
/** 图表里的星期名：`周一` → `Mon`。 */
fun weekdayName(zh: String): String = when (zh) {
    "周一" -> if (AppLocale.language == AppLanguage.EN) "Mon" else zh
    "周二" -> if (AppLocale.language == AppLanguage.EN) "Tue" else zh
    "周三" -> if (AppLocale.language == AppLanguage.EN) "Wed" else zh
    "周四" -> if (AppLocale.language == AppLanguage.EN) "Thu" else zh
    "周五" -> if (AppLocale.language == AppLanguage.EN) "Fri" else zh
    "周六" -> if (AppLocale.language == AppLanguage.EN) "Sat" else zh
    "周日" -> if (AppLocale.language == AppLanguage.EN) "Sun" else zh
    else -> zh
}

fun dayRecordSummary(count: Int): String =
    if (AppLanguage.ZH == AppLocale.language) "共 $count 本 · 详情见下方封面"
    else if (count == 1) "1 book · see the cover below" else "$count books · see the covers below"

fun minutesTotal(minutes: Int): String =
    if (AppLanguage.ZH == AppLocale.language) "共 $minutes 分钟"
    else if (minutes == 1) "1 min in total" else "$minutes min in total"

fun readDateOf(date: String): String =
    if (AppLanguage.ZH == AppLocale.language) "阅读日期：$date" else "Read on $date"

fun durationOf(duration: String): String =
    if (AppLanguage.ZH == AppLocale.language) "时长：$duration" else "Duration: $duration"

fun pinFilled(filled: Int): String =
    if (AppLanguage.ZH == AppLocale.language) "已输入 $filled 位，共 6 位" else "$filled of 6 digits entered"

/** 月份名：中文 `3月`，英文 `Mar`。 */
fun monthName(month: Int): String =
    if (AppLocale.language == AppLanguage.ZH) "${month}月"
    else listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
        .getOrElse((month - 1).coerceIn(0, 11)) { "$month" }

/** 年月：中文 `2026年3月`，英文 `Mar 2026`。 */
fun yearMonthLabel(year: String, month: Int): String =
    if (AppLocale.language == AppLanguage.ZH) "${year}年${month}月" else "${monthName(month)} $year"

/** 日历表头：中文 `一`，英文 `M`。 */
fun weekdayShort(zh: String): String = when (zh) {
    "一" -> if (AppLocale.language == AppLanguage.EN) "M" else zh
    "二" -> if (AppLocale.language == AppLanguage.EN) "T" else zh
    "三" -> if (AppLocale.language == AppLanguage.EN) "W" else zh
    "四" -> if (AppLocale.language == AppLanguage.EN) "T" else zh
    "五" -> if (AppLocale.language == AppLanguage.EN) "F" else zh
    "六" -> if (AppLocale.language == AppLanguage.EN) "S" else zh
    "日" -> if (AppLocale.language == AppLanguage.EN) "S" else zh
    else -> zh
}

fun archiveMissingBook(title: String): String =
    if (AppLocale.language == AppLanguage.ZH) "《$title》未在本机找到，相关标注和记录已跳过；选择书籍类别可完整传送"
    else "\"$title\" was not found on this device; its notes and records were skipped — select the book categories for a complete transfer"
/** 图表里的「12分」/「12m」。 */
fun minutesShort(minutes: Int): String =
    if (AppLocale.language == AppLanguage.ZH) "${minutes}分" else "${minutes}m"

// ── 互传 / 关键词状态 / 漫画预设 / 章节状态（收尾） ───────────────
fun peerWantsToSend(peer: String): String =
    if (AppLocale.language == AppLanguage.ZH) "${peer} 想发送数据" else "$peer wants to send data"

/** 关键词补充状态里的"正在…"：中英都要认，否则英文模式下重试按钮不会出现。 */
fun isBusyStatus(status: String): Boolean =
    status.startsWith("正在") || status.startsWith("Filling") || status.startsWith("Looking") ||
        status.startsWith("Translating") || status.startsWith("Checking") || status.startsWith("Saving")

fun isFailureStatus(status: String): Boolean =
    status.contains("失败") || status.contains("超时") || status.startsWith("未找到更多") ||
        status.contains("failed", true) || status.contains("timed out", true) ||
        status.startsWith("No further", true)

fun scalePresetName(percent: Int): String =
    if (AppLocale.language == AppLanguage.ZH) "缩放 $percent%" else "Zoom $percent%"

fun lastPageRead(page: Int, total: Int): String =
    if (AppLocale.language == AppLanguage.ZH) "上次读到第 $page 页 · 共 $total 页"
    else "Last read page $page of $total"
// ── 统计 / 发现 / 分类窗口（1.6.3） ──────────────────────────────
fun readDurationOf(period: String): String =
    if (AppLocale.language == AppLanguage.ZH) "$period" + "阅读时长" else "$period reading time"

fun daysCount(days: Int): String =
    if (AppLocale.language == AppLanguage.ZH) "$days" + " 天" else if (days == 1) "1 day" else "$days days"

fun streakLine(days: Int): String =
    if (AppLocale.language == AppLanguage.ZH) "连续阅读 $days" + " 天" else if (days == 1) "1-day streak" else "$days-day streak"

fun periodDaysLine(period: String, days: Int, finished: Int): String =
    if (AppLocale.language == AppLanguage.ZH) "$period" + "阅读 $days 天 · 读完 $finished 本"
    else "$period: $days" + if (days == 1) " day" else " days" + " · $finished finished"

fun periodReadOnly(period: String, duration: String): String =
    if (AppLocale.language == AppLanguage.ZH) "$period" + "只读了 $duration" else "$period: only $duration so far"

fun shareReportTitle(period: String): String =
    if (AppLocale.language == AppLanguage.ZH) "我的阅读${period}报 · Ciallo Reader" else "My $period" + " reading report · Ciallo Reader"

fun findWhatYouWant(kind: String): String =
    if (AppLocale.language == AppLanguage.ZH) "找你想看的$kind" else "Find $kind to read"

fun allOf(label: String): String =
    if (AppLocale.language == AppLanguage.ZH) "全部$label" else "All $label"

fun itemsCount(count: Int): String =
    if (AppLocale.language == AppLanguage.ZH) " · $count" + "本" else " · $count"

fun applyFilters(count: Int): String =
    if (AppLocale.language == AppLanguage.ZH) "应用 $count 项" else "Apply $count"

fun sourcesOf(active: Int, total: Int): String =
    if (AppLocale.language == AppLanguage.ZH) "来源 $active / $total" else "Sources $active / $total"

// ── 漫画阅读器（1.6.3） ────────────────────────────────────────
fun pageOf(page: String): String =
    if (AppLocale.language == AppLanguage.ZH) "第 $page 页" else "Page $page"

fun loadingPercent(percent: Int): String =
    if (AppLocale.language == AppLanguage.ZH) "正在加载 · $percent%" else "Loading · $percent%"

fun receivedKb(kb: Long): String =
    if (AppLocale.language == AppLanguage.ZH) "已接收 $kb KB" else "Received $kb KB"

fun preparingOcr(percent: Int): String =
    if (AppLocale.language == AppLanguage.ZH) "准备 OCR 模型 · $percent%" else "Preparing OCR model · $percent%"
