package com.example.transfer

import com.example.i18n.tr

import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.BackupArchive
import org.json.JSONObject
import java.io.File
import java.io.Reader

internal object ArchiveRows {
    // Archive versions are independent of Room's user_version. v1/schema12 and
    // v2/schema13 both predate many-to-many memberships.
    const val MULTI_CATEGORY_SCHEMA = 14
    const val SCHEMA = 15
    val tables = BackupArchive.tables
    val relationTables = setOf("book_categories", "favorite_memberships", "category_preferences", "category_work_order")
    private val literals = setOf("category", "categoryName", "name", "sourceId", "comicId", "sortMode", "workKey")
    fun literalColumn(key: String) = key in literals
    fun normalizeLegacy(schema: Int, table: String, row: JSONObject, sequence: Int) {
        if (table == "category_work_order") require(schema >= SCHEMA)
        if (schema >= MULTI_CATEGORY_SCHEMA) return
        require(table !in relationTables) { tr("不支持的数据版本，请升级应用") }
        if (table != "categories" && table != "favorite_categories") return
        // Only synthesize known, formerly absent columns. Missing required legacy
        // fields or unknown columns must still fail the regular schema checks.
        if (table == "categories") row.put("sortOrder", row.getInt("id"))
        else row.put("id", sequence) // Stable per archive, remapped by name on merge.
        row.put("sortMode", "").put("descending", 0)
    }
    val journalTables = tables + listOf("transfer_identities", "transfer_receipts")
    fun row(cursor: Cursor): JSONObject = JSONObject().apply {
        for (i in 0 until cursor.columnCount) put(cursor.getColumnName(i), when(cursor.getType(i)) {
            Cursor.FIELD_TYPE_NULL -> JSONObject.NULL
            Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(i)
            Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(i)
            Cursor.FIELD_TYPE_STRING -> cursor.getString(i)
            else -> error(com.example.i18n.tr("不支持的数据库类型"))
        })
    }
    fun all(db: SupportSQLiteDatabase, table: String, where: String = "1", args: Array<out Any?> = emptyArray()): List<JSONObject> {
        require(table in journalTables)
        return db.query("SELECT * FROM `$table` WHERE $where", args).use { c -> buildList { while(c.moveToNext()) add(row(c)) } }
    }
    fun insert(db: SupportSQLiteDatabase, table: String, row: JSONObject, replace: Boolean = false): Long {
        require(table in journalTables)
        val keys = row.keys().asSequence().toList()
        require(keys.all { it.matches(Regex("[a-zA-Z][a-zA-Z0-9_]*")) })
        val sql = "INSERT ${if (replace) "OR REPLACE " else ""}INTO `$table` (${keys.joinToString { "`$it`" }}) VALUES (${keys.joinToString { "?" }})"
        db.compileStatement(sql).use { statement -> keys.forEachIndexed { i, key ->
            when(val value = row.get(key)) {
                JSONObject.NULL -> statement.bindNull(i+1)
                is String -> statement.bindString(i+1, value)
                is Float, is Double -> statement.bindDouble(i+1, (value as Number).toDouble())
                is Number -> statement.bindLong(i+1, value.toLong())
                else -> error(com.example.i18n.tr("无效数据库字段"))
            }
        }; return statement.executeInsert() }
    }
    fun boundedLine(reader: Reader): String? {
        val text = StringBuilder()
        while(true) { val ch = reader.read(); if(ch < 0) return text.toString().takeIf { it.isNotEmpty() }
            if(ch == 10) return text.toString()
            require(text.length < 512 * 1024) { tr("数据行过大") }; text.append(ch.toChar()) }
    }
    fun forEach(file: File, table: String? = null, metadata: java.io.Writer? = null, action: (String, JSONObject, JSONObject) -> Unit) {
        file.bufferedReader().use { reader ->
            val header = JSONObject(boundedLine(reader) ?: error(com.example.i18n.tr("缺少数据头")))
            require(header.getInt("version") in 1..2 && header.getInt("schema") in 12..SCHEMA) { tr("不支持的数据版本，请升级应用") }
            metadata?.appendLine(header.toString())
            var count = 0
            while(true) { val line = boundedLine(reader) ?: break
                require(++count <= 1_000_000) { tr("数据条目过多") }
                val envelope = JSONObject(line); val name = envelope.getString("table")
                require(name in tables) { tr("包含未知数据表") }
                if (name != "chapters") metadata?.appendLine(line)
                if(table == null || name == table) {
                    val data = envelope.getJSONObject("row")
                    normalizeLegacy(header.getInt("schema"), name, data, count)
                    action(name, data, envelope)
                }
            }
        }
    }
    fun snapshot(db: SupportSQLiteDatabase, destination: File) {
        destination.bufferedWriter().use { out ->
            out.appendLine(JSONObject().put("schema", SCHEMA).toString())
            for(table in journalTables) db.query("SELECT * FROM `$table`").use { c ->
                while(c.moveToNext()) out.appendLine(JSONObject().put("table", table).put("row", row(c)).toString())
            }
        }
    }
    fun restoreSnapshot(db: SupportSQLiteDatabase, source: File) {
        require(source.length() > 0) { tr("回退快照为空") }
        journalTables.asReversed().forEach { db.execSQL("DELETE FROM `$it`") }
        // A pending journal or an undo snapshot can outlive an app update.
        // Previous journals had no header and used the v18 single-name projection.
        var legacy = true
        source.bufferedReader().use { reader ->
            var first = true
            var count = 0
            while (true) {
                val item = JSONObject(boundedLine(reader) ?: break)
                if (first && item.has("schema")) {
                    require(item.getInt("schema") in MULTI_CATEGORY_SCHEMA..SCHEMA)
                    first = false
                    legacy = false
                    continue
                }
                first = false
                val table = item.getString("table")
                val row = item.getJSONObject("row")
                if (legacy) normalizeLegacy(13, table, row, ++count)
                insert(db, table, row)
            }
        }
        if (legacy) repairArchiveCategories(db)
    }
}
