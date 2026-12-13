package com.example.ui

import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * 存储行数据。zone 划分即安全模型：
 * 0=缓存（删除后自动重建，即时清理） 1=用户数据（不可再生或含状态，删除需确认） 2=应用核心数据（只读统计）
 */
internal data class StorageRow(
    val key: String,
    private val rawName: String,
    private val rawDesc: String,
    val size: Long,
    val zone: Int,
    val deletable: Boolean,
    private val rawConfirmTip: String? = null,
    val countLabel: String? = null
) {
    // 展示文案在读取时翻译：构造这些行的地方保持中文原文当 key，
    // 换语言时已经建好的对象也会跟着变（不需要重建整张表）。
    val name: String get() = com.example.i18n.tr(rawName)
    val desc: String get() = com.example.i18n.tr(rawDesc)
    val confirmTip: String? get() = rawConfirmTip?.let { com.example.i18n.tr(it) }
}

/** One snapshot drives the legend, overall size, cleanup button and bar. */
internal data class StorageBreakdown(
    val cache: Long,
    val user: Long,
    val core: Long,
    val other: Long
) {
    val total: Long = cache + user + core + other

    fun fraction(bytes: Long): Float =
        if (total <= 0) 0f else (bytes.toDouble() / total).toFloat().coerceIn(0f, 1f)
}

internal fun storageBreakdown(rows: List<StorageRow>): StorageBreakdown {
    var cache = 0L
    var user = 0L
    var core = 0L
    var other = 0L
    for (row in rows) {
        when {
            row.zone == 0 -> cache += row.size
            row.zone == 1 -> user += row.size
            row.key == "other" -> other += row.size
            else -> core += row.size
        }
    }
    return StorageBreakdown(cache, user, core, other)
}

/** Called on IO. Check even on directories, not just at the end of a large tree. */
internal suspend fun measuredStorageBytes(target: File?): Long {
    val context = currentCoroutineContext()
    context.ensureActive()
    if (target == null) return 0L
    var bytes = 0L
    try {
        for (file in target.walkTopDown()) {
            context.ensureActive()
            if (file.isFile) bytes += file.length()
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: SecurityException) {
        // An unreadable subtree does not invalidate the readable siblings.
    }
    return bytes
}
