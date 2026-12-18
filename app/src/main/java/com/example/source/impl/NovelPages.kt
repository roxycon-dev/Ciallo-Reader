package com.example.source.impl

import okhttp3.HttpUrl
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

internal val continuationNotice = Regex("""^[（(【\[]?本章未完.{0,26}(?:下一[頁页]|[继繼][续續][阅閱][读讀]).{0,5}$""")
private val nextLabel = Regex("""^(?:下[一壹]?[页頁]|[继繼][续續][阅閱][读讀])[>》»→]*$""")
private val invisible = Regex("""(?:^|;)\s*(?:display\s*:\s*none|visibility\s*:\s*hidden)\s*(?:!important\s*)?(?:;|$)""", RegexOption.IGNORE_CASE)
private val numberedPage = Regex("""^(.+?)_(\d+)(\.html?)$""")
private val pageCount = Regex("""^(?:第)?[（(]?\s*(\d+)\s*/\s*(\d+)\s*[)）]?[页頁]$""")

internal fun cleanNovelMarkup(root: Element) {
    root.select("[hidden], [aria-hidden=true], .iconfont, .fa, .layui-icon").forEach {
        // Keep a text-bearing wrapper if a site uses an icon class on its content.
        if (it !== root && (it.hasAttr("hidden") || it.attr("aria-hidden") == "true" ||
                it.text().none(Char::isLetterOrDigit) && it.selectFirst("img") == null)) it.remove()
    }
    root.select("[style]").filter { it !== root && invisible.containsMatchIn(it.attr("style")) }.forEach { it.remove() }
    root.select("a[href]").filter {
        nextLabel.matches(it.text().trim()) || it.text().trim() in listOf("下一章","上一章","上一页","上一頁")
    }.forEach { it.remove() }
}

private val queryPage = Regex("""(?:page|p)=(\d+)""")

internal fun HttpUrl.novelPageNumber(): Int? =
    queryPage.matchEntire(encodedQuery.orEmpty())?.groupValues?.get(1)?.toIntOrNull()

/** Follow only contiguous subpages of the selected chapter. Never guess URLs or follow another book. */
internal fun nextNovelPage(
    doc: Document, current: HttpUrl, first: HttpUrl, number: Int, selector: String? = null,
): HttpUrl? = nextNovelPage(doc, current, first, number, selector, requireVisibleScope = false)

internal fun nextNovelPage(
    doc: Document, current: HttpUrl, first: HttpUrl, number: Int, selector: String?,
    requireVisibleScope: Boolean,
): HttpUrl? {
    val scoped = selector?.let { doc.select(it).toList() }.orEmpty()
    val links = if (requireVisibleScope) {
        require(selector != null)
        scoped.filter { managedNovelVisible(it) && nextLabel.matches(it.text().trim()) }
    } else (scoped + doc.select("a[href]").filter { nextLabel.matches(it.text().trim()) }).distinct()
    val firstPath = first.encodedPath.replace(Regex("""_1(?=\.html?$)"""), "")
    val dir = firstPath.substringBeforeLast('/')
    var broken = false
    val expected = doc.select(".page, .pageinfo, .pages, .prenext span, #page, .showpage span, .readpage, .pager span")
        .any { e -> pageCount.matchEntire(e.text().trim())?.let {
            it.groupValues[1].toIntOrNull() == number && (it.groupValues[2].toIntOrNull() ?: 0) > number
        } == true }
    for (link in links) {
        val href = link.attr("href").trim()
        if (href.isEmpty() || href.startsWith("#") || href.startsWith("javascript:", true) ||
            link.hasClass("disabled") || link.attr("aria-disabled") == "true") continue
        val next = current.resolve(href)?.newBuilder()?.fragment(null)?.build()
        if (next == null || !next.isHttps || next.host != first.host || next.port != first.port ||
            next.username.isNotEmpty() || next.password.isNotEmpty()) {
            if (selector != null && nextLabel.matches(link.text().trim())) broken = true
            continue
        }
        if (next.encodedPath == first.encodedPath && first.encodedQuery == null &&
            next.novelPageNumber() == number + 1 && number < 128) return next
        val match = numberedPage.matchEntire(next.encodedPath)
        if (match != null && match.groupValues[1] + match.groupValues[3] == firstPath) {
            if (match.groupValues[2].toIntOrNull() == number + 1 && next.novelPageNumber() == null && number < 128) return next
            broken = true
        } else if (next.encodedPath == current.encodedPath || next.encodedPath == firstPath ||
            (selector != null && nextLabel.matches(link.text().trim()) &&
                (next.encodedPath.substringBeforeLast('/') != dir || match != null))) {
            broken = true
        }
        // Several sites label the link to the first page of the next chapter “下一页”.
    }
    require(!expected && !broken) { "第 $number 页之后的分页链接不连续，请重试或查看源站" }
    if (requireVisibleScope) {
        // An actual continuation outside the rule means the rule needs repair. Detect it
        // without issuing a request or silently exporting an incomplete chapter.
        require(nextNovelPage(doc, current, first, number) == null) {
            "The selected Sudugu next-page scope would omit a chapter page"
        }
    }
    return null
}
