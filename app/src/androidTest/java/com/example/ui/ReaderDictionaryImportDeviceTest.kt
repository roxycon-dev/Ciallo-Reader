package com.example.ui

import android.net.Uri
import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.example.data.MissingMdxCompanionException
import com.example.data.ReaderDictionaryStore
import com.example.data.StarDictIndexTooLargeException
import com.example.data.UnsupportedMdx
import com.example.data.UnsupportedMdxException
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.zip.Adler32
import java.util.zip.DeflaterOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ReaderDictionaryImportDeviceTest {
    @Test fun importsSingleMdxAndMobiThroughContentResolver() = fixture { folder, store, uri ->
        val mdx = File(folder, "Dictionary.MDX").also { writeMdx(it, "Single MDX") }
        val mobi = File(folder, "Pocket.PRC").also(::writeMobi)
        store.import(listOf(uri(mdx)))
        store.import(listOf(uri(mobi)))
        assertEquals("A fox.", store.lookup("vulpes").single { it.dictionary == "Single MDX" }.definition)
        assertEquals("A reader.", store.lookup("reader").single { it.dictionary == "Pocket" }.definition)
    }

    @Test fun readsZlibMdxV1AndSeparatesUnsupportedVariantsFromCorruption() = fixture { folder, store, uri ->
        val legacy = File(folder, "Legacy.mdx").also { writeMdx(it, "Legacy MDX", version = "1.2") }
        store.import(listOf(uri(legacy)))
        assertEquals("A fox.", store.lookup("vulpes").single { it.dictionary == "Legacy MDX" }.definition)
        val before = store.list()
        for (reason in UnsupportedMdx.entries) {
            val invalid = File(folder, "Unsupported.mdx").also {
                writeMdx(it, "Unsupported Fixture",
                    version = if (reason == UnsupportedMdx.Version) "3.0" else "2.0",
                    encryption = if (reason == UnsupportedMdx.Encryption) "1" else "No",
                    compression = if (reason == UnsupportedMdx.Compression) 0x01000000 else 0x02000000)
            }
            val failure = runCatching { store.import(listOf(uri(invalid))) }.exceptionOrNull()
            assertEquals(reason, (failure as? UnsupportedMdxException)?.reason)
            assertEquals(before, store.list())
        }
    }

    @Test fun importsMultipleMdxAndStarDictWithMddAndZip() = fixture { folder, store, uri ->
        val first = File(folder, "Paired.MDX").also { writeMdx(it, "Paired MDX") }
        val second = File(folder, "Independent.mdx").also { writeMdx(it, "Independent MDX") }
        val mdd = File(folder, "paired.MDD").apply { writeText("unused companion") }
        val numbered = File(folder, "Paired.1.MDD").apply { writeText("unused companion") }
        val ifo = File(folder, "Gloss.IFO").apply {
            writeText("StarDict's dict ifo file\nversion=2.4.2\nwordcount=1\nsametypesequence=m\n")
        }
        val dict = File(folder, "GLOSS.dict").apply { writeText("Original test gloss.") }
        val idx = File(folder, "gloss.IDX").apply {
            DataOutputStream(outputStream()).use { it.writeBytes("gloss"); it.writeByte(0); it.writeInt(0); it.writeInt(dict.length().toInt()) }
        }
        store.import(listOf(mdd, first, numbered, second, ifo, dict, idx).map(uri))
        assertTrue(store.lookup("fox").map { it.dictionary }.containsAll(listOf("Paired MDX", "Independent MDX")))
        assertEquals("Original test gloss.", store.lookup("gloss").single { it.dictionary == "Gloss" }.definition)
        val zip = File(folder, "bundle.zip")
        ZipOutputStream(zip.outputStream()).use { out ->
            listOf(first, mdd, numbered, second, ifo, dict, idx).forEach {
                out.putNextEntry(ZipEntry("nested/${it.name}"))
                it.inputStream().use { input -> input.copyTo(out) }
                out.closeEntry()
            }
        }
        store.import(listOf(uri(zip)))
        assertEquals(2, store.lookup("fox").count { it.dictionary == "Paired MDX" })
        assertEquals(2, store.lookup("gloss").count { it.dictionary == "Gloss" })
    }

    @Test fun rejectsOrphanMddAndCorruptMdxWithoutInstallingPartialSelection() = fixture { folder, store, uri ->
        val good = File(folder, "Good.mdx").also { writeMdx(it, "Rollback Fixture") }
        val broken = File(folder, "broken.mdx").apply { writeBytes(byteArrayOf(0, 0, 0, 88, 1)) }
        val orphan = File(folder, "orphan.mdd").apply { writeText("unused companion") }
        val before = store.list()
        assertTrue(runCatching { store.import(listOf(uri(orphan))) }.exceptionOrNull() is MissingMdxCompanionException)
        for (selection in listOf(listOf(orphan), listOf(broken), listOf(good, broken))) {
            assertTrue(runCatching { store.import(selection.map(uri)) }.isFailure)
            assertEquals(before, store.list())
            assertFalse(store.lookup("fox").any { it.dictionary == "Rollback Fixture" })
        }
        store.import(listOf(uri(good)))
        assertTrue(store.lookup("fox").any { it.dictionary == "Rollback Fixture" })
    }

    @Test fun streamsStarDictAcrossMillionEntryBoundary() = fixture { folder, store, uri ->
        // A complete nested ZIP with a partial final batch, generated without bundling dictionary data.
        val count = 1_000_001
        val archive = File(folder, "large.zip")
        ZipOutputStream(archive.outputStream().buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("nested/probe.ifo"))
            zip.write(("StarDict's dict ifo file\nversion=2.4.2\nwordcount=$count\n" +
                "bookname=Large Fixture\nsametypesequence=m\nsynwordcount=1\n").toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("nested/probe.dict"))
            zip.write("ab".toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("nested/probe.idx"))
            val index = DataOutputStream(zip.buffered())
            repeat(count) { id ->
                index.writeBytes("term" + (10_000_000 + id))
                index.writeByte(0)
                index.writeInt(id % 2)
                index.writeInt(1)
            }
            index.flush()
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("nested/probe.syn"))
            index.writeBytes("tail")
            index.writeByte(0)
            index.writeInt(count - 1)
            index.flush()
            zip.closeEntry()
        }
        store.import(listOf(uri(archive)))
        for (id in listOf(0, 63, 64, count - 2, count - 1)) {
            val result = store.lookup("TERM" + (10_000_000 + id)).single { it.dictionary == "Large Fixture" }
            assertEquals(if (id % 2 == 0) "a" else "b", result.definition)
        }
        assertEquals("a", store.lookup("tail").single { it.dictionary == "Large Fixture" }.definition)
    }

    @Test fun rejectsOversizeAndRollsBackInvalidStarDictTail() = fixture { folder, store, uri ->
        val good = File(folder, "Good.mdx").also { writeMdx(it, "Rollback Probe") }
        val ifo = File(folder, "broken.ifo")
        val dict = File(folder, "broken.dict").apply { writeText("a") }
        val idx = File(folder, "broken.idx").apply {
            DataOutputStream(outputStream()).use { out ->
                repeat(65) { id ->
                    out.writeBytes("head$id")
                    out.writeByte(0)
                    out.writeLong(if (id == 64) 1L else 0L)
                    out.writeInt(1)
                }
            }
        }
        val before = store.list()
        for (count in listOf(4_000_001, 65, 64)) {
            ifo.writeText("StarDict's dict ifo file\nversion=3.0.0\nwordcount=$count\nidxoffsetbits=64\nsametypesequence=m\n")
            val failure = runCatching { store.import(listOf(good, ifo, dict, idx).map(uri)) }.exceptionOrNull()
            assertTrue(failure is IllegalArgumentException)
            assertEquals(count == 4_000_001, failure is StarDictIndexTooLargeException)
            assertEquals(before, store.list())
            assertTrue(File(folder.parentFile, "reader_dictionaries").listFiles().orEmpty().none { it.name.startsWith(".import-") })
        }
    }

    private fun fixture(block: suspend (File, ReaderDictionaryStore, (File) -> Uri) -> Unit) = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val folder = File(app.filesDir, "synthetic-dictionary-${System.nanoTime()}").apply { check(mkdir()) }
        val store = ReaderDictionaryStore(app)
        val existing = store.list().map { it.id }.toSet()
        try {
            block(folder, store) { FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", it) }
        } finally {
            store.list().filterNot { it.id in existing }.forEach { store.remove(it.id) }
            folder.deleteRecursively()
            Unit
        }
    }

    private fun writeMdx(
        input: File, title: String, version: String = "2.0",
        encryption: String = "No", compression: Int = 0x02000000,
    ) {
        val modern = version.toDouble() >= 2
        fun DataOutputStream.number(value: Long) {
            if (modern) writeLong(value) else writeInt(value.toInt())
        }
        val record = "<b>A fox.</b>\u0000".toByteArray()
        val definitions = mdxBlock(record, compression)
        val keyData = fixtureBytes { out ->
            for (word in listOf("fox", "vulpes")) {
                out.number(0)
                out.write(word.toByteArray())
                out.writeByte(0)
            }
        }
        val keys = mdxBlock(keyData)
        val infoData = fixtureBytes { out ->
            out.number(2)
            for (word in listOf("fox", "vulpes")) {
                if (modern) out.writeShort(word.length) else out.writeByte(word.length)
                out.write(word.toByteArray())
                if (modern) out.writeByte(0)
            }
            out.number(keys.size.toLong())
            out.number(keyData.size.toLong())
        }
        val info = if (modern) mdxBlock(infoData) else infoData
        val header = """<Dictionary GeneratedByEngineVersion="$version" Encoding="UTF-8" Title="$title" Encrypted="$encryption" />"""
            .toByteArray(Charsets.UTF_16LE) + byteArrayOf(0, 0)
        val keyHeader = fixtureBytes { out ->
            out.number(1)
            out.number(2)
            if (modern) out.number(infoData.size.toLong())
            out.number(info.size.toLong())
            out.number(keys.size.toLong())
        }
        DataOutputStream(input.outputStream()).use { out ->
            out.writeInt(header.size)
            out.write(header)
            out.writeInt(Integer.reverseBytes(adlerValue(header)))
            out.write(keyHeader)
            if (modern) out.writeInt(adlerValue(keyHeader))
            out.write(info)
            out.write(keys)
            listOf(1L, 2L, if (modern) 16L else 8L, definitions.size.toLong(), definitions.size.toLong(), record.size.toLong())
                .forEach { out.number(it) }
            out.write(definitions)
        }
    }

    private fun writeMobi(file: File) {
        val text = "<p>A reader.</p>".toByteArray()
        val header = java.nio.ByteBuffer.allocate(232)
        header.putShort(0, 1)
        header.putInt(4, text.size)
        header.putShort(8, 1)
        header.position(16)
        header.put("MOBI".toByteArray()).putInt(192)
        header.putInt(28, 65001)
        header.putInt(36, 6)
        header.putInt(40, 2)
        val metadata = java.nio.ByteBuffer.allocate(80)
        metadata.put("INDX".toByteArray()).putInt(52)
        metadata.putInt(24, 1)
        metadata.putInt(28, 65001)
        metadata.putInt(36, 1)
        metadata.position(52)
        metadata.put("TAGX".toByteArray()).putInt(24).putInt(1)
        metadata.put(byteArrayOf(1, 1, 1, 0, 2, 1, 2, 0, 0, 0, 0, 1))
        val record = java.nio.ByteBuffer.allocate(70)
        record.put("INDX".toByteArray()).putInt(32)
        record.putInt(20, 64)
        record.putInt(24, 1)
        record.position(32)
        record.put(6).put("reader".toByteArray()).put(3).put(0x80.toByte()).put((text.size or 128).toByte())
        record.position(64)
        record.put("IDXT".toByteArray()).putShort(32)
        val records = listOf(header.array(), text, metadata.array(), record.array())
        val pdb = java.nio.ByteBuffer.allocate(78 + 8 * records.size)
        pdb.position(60)
        pdb.put("BOOKMOBI".toByteArray())
        pdb.putShort(76, records.size.toShort())
        pdb.position(78)
        var offset = pdb.capacity()
        for (part in records) {
            pdb.putInt(offset).putInt(0)
            offset += part.size
        }
        file.outputStream().use { out ->
            out.write(pdb.array())
            records.forEach { out.write(it) }
        }
    }

    private fun mdxBlock(bytes: ByteArray, compression: Int = 0x02000000): ByteArray = fixtureBytes { output ->
        output.writeInt(compression)
        output.writeInt(adlerValue(bytes))
        DeflaterOutputStream(output).use { it.write(bytes) }
    }

    private fun fixtureBytes(write: (DataOutputStream) -> Unit): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use(write)
        return bytes.toByteArray()
    }

    private fun adlerValue(bytes: ByteArray) = Adler32().apply { update(bytes) }.value.toInt()

}
