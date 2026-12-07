package com.example.data

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * issue #6（EPUB 连续插图显示成第一张）的解析侧回归。
 *
 * 样本 = issue 附件《无职转生 01》：其中 Section006/007/008 等章节含 3 连图
 * （例如 006.jpg + note.png + note.png）。这里导入后逐章检查图片 token：
 * 同一章内不同 src 必须得到不同 path —— 否则正文里几张连图会全部指向同一张。
 */
@RunWith(AndroidJUnit4::class)
class EpubConsecutiveImageTokensDeviceTest {

    private val tokenRegex = Regex("""\[IMG:([^|\]]+)\|(\d+)\|(\d+)]""")

    @Test
    fun consecutiveImagesKeepTheirOwnPaths(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        // 样本放在应用私有 cache（adb 预置）：/sdcard 受分区存储限制，debug 包无法直接读。
        val sample = File(context.cacheDir, "mushoku01.epub")
        // 样本来自 issue #6 的附件（7MB），不入库；未预置时跳过，避免 CI 失败。
        org.junit.Assume.assumeTrue("跳过：未预置 issue #6 样本 $sample", sample.isFile)

        val dao = AppDatabase.getDatabase(context).bookDao()
        val book = EpubParser
            .importEpub(context, Uri.fromFile(sample), "mushoku01.epub", dao)
            .getOrThrow()

        val chapters = dao.getChaptersListForBook(book.id)
        val report = StringBuilder()
        var chaptersWithRun = 0

        for (chapter in chapters) {
            val tokens = tokenRegex.findAll(chapter.content).map { it.groupValues[1] }.toList()
            if (tokens.size < 3) continue
            chaptersWithRun++
            val distinct = tokens.distinct()
            report.appendLine("《${chapter.title}》 tokens=${tokens.size} distinct=${distinct.size}")
            tokens.forEach { report.appendLine("    - $it") }
        }

        println("=== issue#6 连续插图 token 报告 ===")
        println(report)
        assertTrue("样本里应至少有一章含 3 个以上图片 token", chaptersWithRun > 0)

        // 关键断言：每章内「不同图片文件」的数量必须 > 1（含 3 连图的章节里既有大图也有装饰图）
        for (chapter in chapters) {
            val tokens = tokenRegex.findAll(chapter.content).map { it.groupValues[1] }.toList()
            if (tokens.size < 3) continue
            val distinct = tokens.distinct()
            assertTrue(
                "《${chapter.title}》的 ${tokens.size} 个图片 token 全部指向同一路径：" +
                    "${distinct.firstOrNull()}（连续插图被折叠成同一张）",
                distinct.size > 1
            )
        }

        // 清理：不把测试书留在书架里
        runCatching { dao.deleteBook(book) }
    }
}
