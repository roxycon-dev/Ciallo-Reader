package com.example.download

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class GuestNovelIntegrityTest {
    private fun epub(vararg bodies: ByteArray, opfPath: String = "book.opf"): File {
        val file = File(ApplicationProvider.getApplicationContext<Context>().cacheDir, "quality.epub")
        val directory = opfPath.substringBeforeLast('/', "")
        val entries = linkedMapOf(
            "META-INF/container.xml" to "<container><rootfiles><rootfile full-path=\"$opfPath\"/></rootfiles></container>".toByteArray(),
            opfPath to ("<package><manifest>" + bodies.indices.joinToString("") {
                "<item id=\"c$it\" href=\"c$it.xhtml\"/>"
            } + "</manifest><spine>" + bodies.indices.joinToString("") { "<itemref idref=\"c$it\"/>" } + "</spine></package>").toByteArray()
        )
        val prefix = if (directory.isEmpty()) "" else "$directory/"
        bodies.forEachIndexed { i, body -> entries["${prefix}c$i.xhtml"] = "<html><body><h1>第${i + 1}章</h1><p>".toByteArray() + body + "</p></body></html>".toByteArray() }
        ZipOutputStream(file.outputStream()).use { zip -> entries.forEach { (path, data) ->
            zip.putNextEntry(ZipEntry(path)); zip.write(data); zip.closeEntry()
        } }
        return file
    }

    @Test fun isolatedSourceMissingCharacterDoesNotRejectAnOtherwiseCompleteNovel() {
        val file = epub(("中文正文".repeat(800) + "视线向�太移去").toByteArray())
        val before = file.readBytes()
        try {
            val result = GuestNovelIntegrity.epub(file)
            assertEquals(1, result.replacementCharacters)
            assertEquals(listOf("第1章"), result.titles)
            assertArrayEquals("Source text must not be silently rewritten", before, file.readBytes())
        } finally { file.delete() }
    }

    @Test fun sparseSourceMissingCharactersCanAppearInOneChapterAndAcrossALongNovel() {
        val paragraph = "中文正文".repeat(700)
        val chapters = arrayOf(
            (paragraph + "第一个缺字\uFFFD和第二个缺字\uFFFD。").toByteArray(),
            *Array(3) { (paragraph + "这里也有一个缺字\uFFFD。").toByteArray() }
        )
        val file = epub(*chapters)
        val before = file.readBytes()
        try {
            val result = GuestNovelIntegrity.epub(file)
            assertEquals(5, result.replacementCharacters)
            assertEquals(listOf("第1章", "第2章", "第3章", "第4章"), result.titles)
            assertArrayEquals("Source text must not be silently rewritten", before, file.readBytes())
        } finally { file.delete() }
    }

    @Test fun malformedUtf8AndNullStillRejectEvenInLongChapters() {
        for (invalid in listOf(byteArrayOf(0xc3.toByte(), 0x28), byteArrayOf(0))) {
            val file = epub("中文正文".repeat(800).toByteArray() + invalid)
            try { assertTrue(runCatching { GuestNovelIntegrity.epub(file) }.isFailure) } finally { file.delete() }
        }
    }

    @Test fun packagePathsWithSpacesCanResolveChapters() {
        val file = epub("中文正文".repeat(10).toByteArray(), opfPath = "本地 书/内容.opf")
        try {
            assertEquals(listOf("第1章"), GuestNovelIntegrity.epub(file).titles)
        } finally { file.delete() }
    }

    @Test fun embeddedBase64ImageIsAcceptedAndExternalImageIsRejected() {
        val png = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGNgYGAAAAAEAAH2FzhVAAAAAElFTkSuQmCC"
        val inline = epub(("中文正文".repeat(10) + "<img src='data:image/png;base64,$png' />").toByteArray())
        try {
            assertEquals(1, GuestNovelIntegrity.epub(inline).images)
        } finally { inline.delete() }
        val remote = epub(("中文正文".repeat(10) + "<img src='https://example.invalid/image.png' />").toByteArray())
        try {
            val error = assertThrows(IllegalArgumentException::class.java) { GuestNovelIntegrity.epub(remote) }
            assertEquals("EPUB 使用远程正文或插图，离线内容不完整", error.message)
        } finally { remote.delete() }
    }

    @Test fun replacementBurstsAndHighChapterDensityStillReject() {
        val cases = listOf(
            ("中文正文".repeat(800) + "\uFFFD\uFFFD").toByteArray(),
            ("中文正文".repeat(300) + "缺\uFFFD字，另一个缺\uFFFD字。").toByteArray(),
            "中文正文缺\uFFFD字".toByteArray()
        )
        for (body in cases) {
            val file = epub("完整章节".repeat(800).toByteArray(), body)
            try {
                val error = assertThrows(IllegalArgumentException::class.java) { GuestNovelIntegrity.epub(file) }
                assertEquals("EPUB 正文包含大量缺字或乱码", error.message)
            } finally { file.delete() }
        }
    }

    @Test fun missingContentPlaceholderStillRejects() {
        val file = epub(("中文正文".repeat(800) + "内容加载失败").toByteArray())
        try { assertTrue(runCatching { GuestNovelIntegrity.epub(file) }.isFailure) } finally { file.delete() }
    }
}
