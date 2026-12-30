package com.example.comments

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class ParagraphAnchorerTest {
    private fun chapter(id: String, vararg entries: ParagraphCommentSummary) =
        ChapterCommentSummary(id, id, "1", "2", paragraphSummaries = entries.toList())

    @Test fun skipsRepeatedHeadingAndQidianAndZonghengTrailingNoise() {
        val title = "第一章 山雨"
        val paragraphs = listOf("〔第一章 山雨 正文〕", "", "第一段", "第二段", "ＰＳ：作者留言", "求月票")
        for (provider in listOf("qidian", "zongheng")) {
            val summary = chapter(provider, ParagraphCommentSummary(0, count = 2), ParagraphCommentSummary(1, count = 3),
                ParagraphCommentSummary(2, count = 5))
            val result = CommentMatcher.anchorParagraphsDetailed(paragraphs, summary, false, title)
            assertEquals(setOf(2, 3), result.anchored.keys)
            assertEquals(2, result.unanchored.single().paragraphIndex)
            assertTrue(result.anchored.values.all { it.spans.isEmpty() })
        }
    }

    @Test fun alignsRemainingOrdinalsByMedianDelta() {
        val body = listOf("导语甲", "导语乙", "纸船沿着初春的小河向前漂浮着", "村里所有人都听见风铃轻响", "旧伞在山路边的树枝上摇晃", "第四段没有引文", "终章尾声")
        val entries = (0..2).map { ParagraphCommentSummary(it, body[it + 2], 2) } + ParagraphCommentSummary(3, count = 4)
        val summary = chapter("qidian", *entries.toTypedArray())
        val result = CommentMatcher.anchorParagraphs(body, summary, false)
        assertEquals(setOf(2, 3, 4, 5), result.keys)
        assertEquals(AnchorConfidence.ORDINAL, result.getValue(5).summaries.single().anchorConfidence)
        assertTrue(result.getValue(5).spans.isEmpty())
    }

    @Test fun zonghengTriesHashVariantsBeforePreview() {
        val text = "  ＡＢＣ　“山雨”！ "
        fun hash(value: String) = MessageDigest.getInstance("MD5").digest(value.toByteArray())
            .joinToString("") { "%02x".format(it) }
        for (variant in listOf(text.trim(), "abc山雨", "ABC \"山雨\"!")) {
            val resolved = CommentMatcher.anchorParagraphs(listOf("无关", text),
                chapter("zongheng", ParagraphCommentSummary(0, count = 5, anchorId = hash(variant))), false)
            assertEquals(AnchorConfidence.EXACT_HASH, resolved.getValue(1).summaries.single().anchorConfidence)
        }
        val excerpt = "村里所有人都听见远处的风铃轻响"
        val resolved = CommentMatcher.anchorParagraphs(listOf("无关", excerpt + "起来。"),
            chapter("zongheng", ParagraphCommentSummary(0, count = 5, anchorId = "fake", hotPreview = excerpt + "…")), false)
        assertEquals(AnchorConfidence.PREFIX, resolved.getValue(1).summaries.single().anchorConfidence)
    }

    @Test fun ihuabenSpeakerPrefixesKeepOriginalUnderlineOffsets() {
        val quote = "好久没有听见这山谷里的春雨声"
        val text = "旁白：" + quote
        val result = CommentMatcher.anchorParagraphs(listOf("【旁白】", text),
            chapter("ihuaben", ParagraphCommentSummary(0, "王小二：" + quote, 4)), false)
        assertEquals(quote, text.substring(result.getValue(1).spans.single().range))
    }

    @Test fun allFiveProvidersResolveFiftyLabeledParagraphs() {
        val expected = checkNotNull(javaClass.getResourceAsStream("/anchor/paragraphs.tsv"))
            .bufferedReader(Charsets.UTF_8).useLines { rows ->
                rows.map { row -> row.substringBefore('\t').toInt() to row.substringAfter('\t') }.toList()
            }
        assertEquals(50, expected.size)
        val title = "第三章 来客"
        val body = listOf(title) + expected.map { it.second } + "作者有话要说"
        for (provider in listOf("qidian", "zongheng", "jjwxc", "ihuaben", "weread")) {
            val anchors = expected.map { (index, text) ->
                val anchor = index.toString()
                val quote = text.substringBefore('，')
                when (provider) {
                    "qidian" -> ParagraphCommentSummary(index + 1, quote, 2, anchor)
                    "zongheng" -> ParagraphCommentSummary(index, count = 2, anchorId = anchor,
                        paragraphHash = CommentMatcher.paragraphHashVariants(text).first())
                    "jjwxc" -> ParagraphCommentSummary(index, quote + "…", 2, anchor)
                    "ihuaben" -> ParagraphCommentSummary(index, "旁白：" + quote, 2, anchor)
                    else -> ParagraphCommentSummary(null, text, 200, anchor, pillKind = PillKind.HIGHLIGHT)
                }
            }
            val resolved = CommentMatcher.anchorParagraphsDetailed(body, chapter(provider, *anchors.toTypedArray()), false, title)
            val correctlyAnchored = expected.count { (index, _) ->
                resolved.anchored[index + 1]?.summaries?.any { it.anchorId == index.toString() &&
                    it.anchorConfidence != AnchorConfidence.ORDINAL } == true
            }
            assertTrue(provider + " precision " + correctlyAnchored + "/50", correctlyAnchored >= 48)
            assertTrue(resolved.anchored.values.none { it.kind == AnchorKind.ORDINAL && it.spans.isNotEmpty() })
        }
    }

    @Test fun jjwxcParsesNumericIdAndHtmlAndStopsAtAuthorNotes() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"data":{"commentTotal":2,"commentList":[
                {"commentId":"1","commentBody":"正文评论","paragraph_id":2,
                 "paragraph_content":"她说 &quot;那一艘纸船顺着小河慢慢漂走了&quot;<br>…"},
                {"commentId":"2","commentBody":"附注评论","paragraph_id":3}
            ]}}"""))
            val provider = JjwxcCommentProvider(OkHttpClient(), server.url("/"), server.url("/"), 0) { 0L }
            val summary = provider.getChapterCommentSummary("1", "2").commentValue()
            assertEquals("2", summary.quotedComments.first().paragraphAnchorId)
            assertEquals(1, summary.paragraphSummaries.first().paragraphIndex)
            assertTrue(summary.paragraphSummaries.first().quoteText.orEmpty().contains("\"那一艘"))
            val result = CommentMatcher.anchorParagraphsDetailed(
                listOf("开头", "", "她说 那一艘纸船顺着小河慢慢漂走了。", "作者有话要说：", "附注"), summary, false)
            assertEquals(AnchorConfidence.PREFIX, result.anchored.getValue(2).summaries.single().anchorConfidence)
            assertEquals("3", result.unanchored.single().anchorId)
        }
    }
}
