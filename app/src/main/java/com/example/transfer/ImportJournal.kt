package com.example.transfer

import android.content.Context
import android.util.AtomicFile
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.io.File

/** A private undo log, recovered by Room.onOpen before readers can see a partial import. */
internal object ImportJournal {
    // A replaced book can be absent from both live tables for longer than the
    // orphan grace period. Index only the paths (never copy the image bytes).
    private data class UndoIndex(val path: File, val modified: Long, val bytes: Long, val paths: Set<String>)
    @Volatile private var undoIndex: UndoIndex? = null

    fun undoArtwork(root: File): Set<String> {
        val file = File(root, "transfer_undo/artwork.paths")
        if (!file.isFile) return emptySet()
        val modified = file.lastModified()
        val bytes = file.length()
        undoIndex?.let { if (it.path == file && it.modified == modified && it.bytes == bytes) return it.paths }
        val paths = file.useLines { it.toSet() }
        undoIndex = UndoIndex(file, modified, bytes, paths)
        return paths
    }

    private fun directory(context: Context) = File(context.filesDir, "transfer_journal")
    private fun atomic(file: File, value: String) {
        val target = AtomicFile(file); val stream = target.startWrite()
        try { stream.write(value.toByteArray()); target.finishWrite(stream) }
        catch(e: Exception) { target.failWrite(stream); throw e }
    }
    suspend fun prepare(context: Context, db: SupportSQLiteDatabase, stageName: String, keepUndo: Boolean, transactional: Boolean = false) {
        val dir = directory(context)
        if (File(dir, "failed").exists()) {
            // Keep diagnostic data, but never replay a failed snapshot over newer library edits.
            check(dir.renameTo(File(context.filesDir, "failed_journal_${java.util.UUID.randomUUID()}")))
        }
        check(!File(dir, "pending.json").exists()) { com.example.i18n.tr("上一次导入需要先恢复") }
        if(dir.exists())check(dir.deleteRecursively()) { com.example.i18n.tr("无法清理上次未开始提交的临时快照") }
        dir.mkdirs()
        if (!transactional || keepUndo) {
            val rows = File(dir, "database.rows")
            ArchiveRows.snapshot(db, rows)
            atomic(File(dir, "database.size"), rows.length().toString())
        }
        if (keepUndo) {
            File(dir, "payload.paths").bufferedWriter().use { out ->
                db.query("SELECT filePath,coverUri FROM books").use { c ->
                    while (c.moveToNext()) for (i in 0..1) if (!c.isNull(i))
                        out.appendLine(JSONObject().put("path", c.getString(i)).toString())
                }
            }
            File(dir, "artwork.paths").bufferedWriter().use { out ->
                db.query("SELECT customCoverUri FROM books WHERE customCoverUri IS NOT NULL UNION " +
                    "SELECT customCoverPath FROM favorites WHERE customCoverPath IS NOT NULL").use { c ->
                    while (c.moveToNext()) com.example.data.customCoverFile(context.filesDir, c.getString(0))
                        ?.let { out.appendLine(it.absolutePath) }
                }
            }
        }
        val prefs = JSONObject()
        PortableSettings.stores.forEach { prefs.put(it, PortableSettings.encode(context.getSharedPreferences(it, 0).all)) }
        prefs.put("god", com.example.god.GodMomentSettingsStore(context).exportPortable())
        atomic(File(dir, "settings.json"), prefs.toString())
        for(name in listOf("source_configs","js_sources")) {
            val sources = File(context.filesDir, name)
            val sourceUndo = File(dir, name)
            sourceUndo.deleteRecursively()
            if(sources.exists()) check(sources.copyRecursively(sourceUndo, overwrite = true))
        }
        atomic(File(dir, "pending.json"), JSONObject().put("stage", stageName).put("keep", keepUndo).put("transactional", transactional).toString())
    }
    // A unique receipt written in the SAME transaction is authoritative even if the
    // process dies between Room's commit and rotating the filesystem journal.
    fun recordCommit(db: SupportSQLiteDatabase, stage: String) {
        db.execSQL("INSERT INTO transfer_receipts(packageId,importedAt) VALUES(?,?)",
            arrayOf(stage, System.currentTimeMillis()))
    }

    fun finish(context: Context, db: SupportSQLiteDatabase) {
        val dir = directory(context)
        val pending = JSONObject(File(dir, "pending.json").readText())
        finalizeCommitted(context, pending)
        db.execSQL("DELETE FROM transfer_receipts WHERE packageId=?", arrayOf(pending.getString("stage")))
    }

    /** null means the previous format has no index, so defer orphan removal. */
    fun undoPayloads(root: File): List<String>? {
        if (File(root, "transfer_journal/pending.json").exists()) return null
        val undo = File(root, "transfer_undo")
        if (!undo.isDirectory) return emptyList()
        val paths = File(undo, "payload.paths")
        return if (!paths.isFile) null else paths.useLines { lines ->
            lines.map { JSONObject(it).getString("path") }.toList()
        }
    }

    fun markFailed(context: Context) {
        val dir = directory(context)
        if (File(dir, "pending.json").exists()) atomic(File(dir, "failed"), "1")
    }

    private fun finalizeCommitted(context: Context, pending: JSONObject) {
        val dir = directory(context)
        if(pending.optBoolean("keep")) {
            val undo = File(context.filesDir, "transfer_undo")
            undo.deleteRecursively()
            check(dir.renameTo(undo)) { com.example.i18n.tr("无法保留迁移回退快照") }
            undoIndex = null
            File(undo, "pending.json").delete(); File(undo, "committed").delete()
        } else {
            check(File(dir, "pending.json").delete())
            dir.deleteRecursively()
        }
    }
    fun recover(context: Context, db: SupportSQLiteDatabase) {
        val dir = directory(context); val marker = File(dir, "pending.json")
        if (!marker.exists() || File(dir, "failed").exists()) return
        val pending = JSONObject(marker.readText())
        if(File(dir, "committed").exists()) { finalizeCommitted(context, pending); return }
        val transactional = pending.optBoolean("transactional")
        if (transactional && db.query("SELECT 1 FROM transfer_receipts WHERE packageId=?",
                arrayOf(pending.getString("stage"))).use { it.moveToFirst() }) {
            finish(context, db)
            return
        }
        // SQLite has already rolled back uncommitted imports. Only legacy snapshots
        // and explicit undo need to reconstruct the entire library.
        if (!transactional) {
            val size = File(dir, "database.size")
            if (size.exists()) check(size.readText().toLong() == File(dir, "database.rows").length()) {
                com.example.i18n.tr("回退快照不完整")
            }
            db.beginTransaction()
        }
        try {
            if (!transactional) ArchiveRows.restoreSnapshot(db, File(dir, "database.rows"))
            val settings = JSONObject(File(dir, "settings.json").readText())
            PortableSettings.stores.forEach { PortableSettings.write(context.getSharedPreferences(it, 0), settings.getJSONObject(it), true) }
            runBlocking { com.example.god.GodMomentSettingsStore(context).importPortable(settings.getJSONObject("god")) }
            for(name in listOf("source_configs","js_sources")) {
                val sources = File(context.filesDir, name); sources.deleteRecursively()
                File(dir, name).takeIf { it.exists() }?.let { check(it.copyRecursively(sources, overwrite = true)) }
            }
            if (!transactional) db.setTransactionSuccessful()
        } finally { if (!transactional) db.endTransaction() }
        check(marker.delete())
        val stageName = pending.optString("stage")
        if(stageName.matches(Regex("received_[a-f0-9-]+"))) File(context.filesDir, stageName).deleteRecursively()
        dir.deleteRecursively()
    }
    fun hasUndo(context: Context): Boolean = File(context.filesDir, "transfer_undo/database.rows").isFile
    fun activateUndo(context: Context) {
        val undo = File(context.filesDir, "transfer_undo")
        check(hasUndo(context)) { com.example.i18n.tr("没有可用的回退快照") }
        val dir = directory(context); check(!File(dir,"pending.json").exists())
        dir.deleteRecursively(); check(undo.renameTo(dir))
        undoIndex = null
        File(dir, "committed").delete()
        atomic(File(dir, "pending.json"), JSONObject().put("stage", "").put("keep", false).toString())
    }
}
