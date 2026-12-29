package com.example.comments

import com.example.source.SharedHttpTransport
import com.example.source.network.GlobalNetworkPolicy
import com.example.source.network.ProxyMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import kotlin.system.measureTimeMillis

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class LiveCommentProbeTest {
    private data class Target(val provider: NovelCommentProvider, val title: String, val id: String? = null)
    private data class Row(val provider: String, val status: String, val latency: Long, val counts: String, val notes: String)

    @Test fun probesAllPublicProviders() = runBlocking {
        assumeTrue(System.getProperty("liveProbe") == "true")
        val proxyHost = System.getProperty("https.proxyHost")
        val proxyPort = System.getProperty("https.proxyPort")?.toIntOrNull()
        val previous = GlobalNetworkPolicy.settings()
        val useProxy = !proxyHost.isNullOrBlank() && proxyPort != null && proxyPort in 1..65535
        val rows = try {
            if (useProxy) GlobalNetworkPolicy.update(previous.copy(proxyMode = ProxyMode.HTTP,
                proxyHost = checkNotNull(proxyHost), proxyPort = checkNotNull(proxyPort)))
            probeAll()
        } finally {
            if (useProxy) GlobalNetworkPolicy.update(previous)
        }
        val file = File(System.getProperty("liveProbe.report") ?: "build/reports/comment-health.md")
        file.parentFile?.mkdirs()
        file.writeText(buildString {
            appendLine("# Live comment provider health")
            appendLine()
            appendLine(if (useProxy) "HTTP proxy: $proxyHost:$proxyPort" else "Connection: system proxy policy")
            appendLine()
            appendLine("| Provider | Status | Latency | Counts | Notes |")
            appendLine("| --- | --- | ---: | --- | --- |")
            for (row in rows) {
                val notes = row.notes.replace("|", "\\|").replace(Regex("\\s+"), " ")
                appendLine("| ${row.provider} | ${row.status} | ${row.latency} ms | ${row.counts} | $notes |")
            }
        })
        val failures = rows.filter { it.status != "PASS" }
        assertTrue("Live probe report ${file.absolutePath}\n" +
            failures.joinToString("\n") { "${it.provider}: ${it.notes}" }, failures.isEmpty())
    }

    private suspend fun probeAll(): List<Row> = kotlinx.coroutines.coroutineScope {
        val secrets = CommentSecretStore({ null }, { _, _ -> }, {})
        val quoteResponses = ConcurrentLinkedQueue<String>()
        val qidianClient = SharedHttpTransport.builder().callTimeout(25, TimeUnit.SECONDS).addInterceptor { chain ->
            val response = chain.proceed(chain.request())
            val path = chain.request().url.encodedPath
            if (path.endsWith("/reviewList")) {
                val json = runCatching { JSONObject(response.peekBody(256_000).string()) }.getOrNull()
                val data = json?.optJSONObject("data")
                val items = data?.optJSONArray("list")?.objects().orEmpty()
                quoteResponses.add("HTTP ${response.code}, code ${json?.optInt("code")}, rows ${items.size}, " +
                    "nonblank quotes ${items.count { it.stringOrNull("quoteContent") != null }}")
            } else if (path.startsWith("/chapter/")) {
                val chapter = path.trimEnd('/').substringAfterLast('/')
                val html = org.jsoup.Jsoup.parse(response.peekBody(512_000).string())
                val paragraphs = html.getElementById("c-$chapter")?.select("p").orEmpty()
                val first = paragraphs.firstOrNull()
                quoteResponses.add("public chapter HTTP ${response.code}, body paragraphs ${paragraphs.size}, " +
                    "paragraph attributes ${first?.attributes()?.map { it.key }?.joinToString("/")}")
            }
            response
        }.build()
        val targets = listOf(
            Target(WeReadCommentProvider(secrets), "三体"),
            Target(QidianCommentProvider(qidianClient, "https://m.qidian.com/".toHttpUrl()), "诡秘之主"),
            Target(ZonghengCommentProvider(), "雪中悍刀行"),
            Target(IhuabenCommentProvider(), "快穿"),
            Target(JjwxcCommentProvider(), "难哄"),
            Target(DoubanCommentProvider(), "三体"),
            Target(K17CommentProvider(), "修罗武神"),
            Target(Wenku8CommentProvider(), "无职转生", "1787"),
            Target(BangumiCommentProvider(), "电锯人"),
            Target(TencentComicCommentProvider(), "一人之下", "531490"),
            Target(AniListCommentProvider(), "Berserk"),
            Target(KitsuCommentProvider(), "Berserk"),
        )
        val permits = Semaphore(6)
        targets.map { async { permits.withPermit { probe(it) } } }.awaitAll().map { row ->
            if (row.provider == "qidian" && row.status != "PASS" && quoteResponses.isNotEmpty()) {
                row.copy(notes = row.notes + " · reviewList: " + quoteResponses.distinct().joinToString("; "))
            } else row
        }
    }

    private suspend fun probe(target: Target): Row {
        val provider = target.provider
        var status = "FAIL"
        var stage = "search"
        var counts = "—"
        var notes = ""
        val latency = measureTimeMillis {
            val completed = withTimeoutOrNull(50_000) {
                try {
                    val books = provider.searchBooks(target.title).commentValue()
                    counts = "Search ${books.size}"
                    val book = (if (target.id != null) books.firstOrNull { it.bookId == target.id }
                        else CommentMatcher.rankBooks(target.title, "", books).firstOrNull()?.book)
                    val bookId = target.id ?: checkNotNull(book) { "No matching book" }.bookId
                    notes = "${book?.title ?: target.title} ($bookId)"
                    stage = "catalogue"
                    val chapters = provider.getChapters(bookId).commentValue()
                    counts += ", chapters ${chapters.size}"
                    val chapter = if (provider is QidianCommentProvider) {
                        chapters.firstOrNull { CommentMatcher.chapterNumber(it.title) == 1 }
                            ?: error("First chapter unavailable")
                    } else chapters.firstOrNull { it.chapterId != WeReadCommentProvider.PUBLIC_CHAPTER_ID }
                        ?: chapters.firstOrNull() ?: error("Empty catalogue")
                    stage = "summary"
                    val summary = provider.getChapterCommentSummary(bookId, chapter.chapterId).commentValue()
                    counts += ", chapter ${summary.chapterCommentCount}, paragraphs ${summary.paragraphSummaries.size}" +
                        ", highlights ${summary.highlights.size}, book ${summary.bookReviewCount}"
                    when (provider) {
                        is QidianCommentProvider -> {
                            stage = "enrichment"
                            val enriched = provider.enrichSummary(summary)
                            val anchors = enriched.paragraphSummaries.count { it.anchorText != null }
                            counts += ", text anchors $anchors"
                            check(summary.paragraphSummaries.size >= 20 && anchors >= 5) {
                                "Expected 20 paragraph summaries and 5 text anchors"
                            }
                        }
                        is TencentComicCommentProvider -> {
                            stage = "all discussions"
                            val topics = provider.topics(bookId, 1, type = 2)
                            counts += ", type=2 topics ${topics.size}"
                            check(topics.size >= 5) { "Expected at least 5 all-discussion topics" }
                        }
                    }
                    check(summary.chapterCommentCount > 0 || summary.paragraphSummaries.isNotEmpty() ||
                        summary.highlights.isNotEmpty() || summary.bookReviewCount > 0) { "Empty comment result" }
                    status = "PASS"
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val detail = listOfNotNull(e.message, e.cause?.message).distinct().joinToString(" · ")
                    notes = listOf(notes, "$stage — ${detail.ifBlank { e.javaClass.simpleName }}")
                        .filter { it.isNotBlank() }.joinToString(" · ")
                }
                true
            }
            if (completed == null) {
                status = "TIMEOUT"
                notes = "$stage — timed out after 50 s"
            }
        }
        return Row(provider.id, status, latency, counts, notes)
    }
}
