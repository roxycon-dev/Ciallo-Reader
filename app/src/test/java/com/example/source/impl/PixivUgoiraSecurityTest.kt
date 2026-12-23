package com.example.source.impl

import com.example.ui.pixiv.PixivUgoiraFrame
import com.example.ui.pixiv.validatePixivUgoiraArchive
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PixivUgoiraSecurityTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun validatesExpectedFlatMembersInASyntheticArchive() = runBlocking {
        val archive = archive("valid.zip", listOf("one.png", "two.webp"))
        validatePixivUgoiraArchive(archive, listOf(PixivUgoiraFrame("one.png", 80), PixivUgoiraFrame("two.webp", 101)))
    }

    @Test fun rejectsNestedAndUnexpectedMemberNamesAndInvalidTiming() {
        val flat = archive("flat.zip", listOf("one.png"))
        val nested = archive("nested.zip", listOf("album/one.png"))
        rejected(nested, listOf(PixivUgoiraFrame("one.png", 80)))
        rejected(nested, listOf(PixivUgoiraFrame("album/one.png", 80)))
        rejected(flat, listOf(PixivUgoiraFrame("different.png", 80)))
        rejected(flat, listOf(PixivUgoiraFrame("one.png", 0)))
    }

    @Test fun rejectsFrameCountAndSizeAboveConfiguredBounds() {
        val flat = archive("count.zip", listOf("one.png"))
        rejected(flat, List(301) { PixivUgoiraFrame("frame" + it + ".png", 80) })
        val oversized = temp.newFile("large.zip").apply {
            java.io.RandomAccessFile(this, "rw").use { it.setLength(32L * 1024 * 1024 + 1) }
        }
        rejected(oversized, listOf(PixivUgoiraFrame("one.png", 80)))
    }

    private fun rejected(file: File, frames: List<PixivUgoiraFrame>) {
        assertThrows(IOException::class.java) { runBlocking { validatePixivUgoiraArchive(file, frames) } }
    }

    private fun archive(name: String, members: List<String>): File {
        val file = temp.newFile(name)
        ZipOutputStream(file.outputStream()).use { zip ->
            members.forEach { frame ->
                zip.putNextEntry(ZipEntry(frame))
                zip.write(byteArrayOf(1, 2, 3))
                zip.closeEntry()
            }
        }
        return file
    }
}
