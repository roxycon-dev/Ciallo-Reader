package com.example.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.io.Closeable

data class BookImportProgress(val completed: Int, val total: Int, val fileName: String)

data class BookImportReport(val succeeded: Int, val failed: Int, val failures: List<String>) {
    fun message(): String = buildString {
        append("导入完成：成功 $succeeded 本，失败 $failed 本")
        if (failures.isNotEmpty()) append("\n" + failures.joinToString("\n"))
        if (failed > failures.size) append("\n另有 ${failed - failures.size} 本失败，请检查文件后重试")
    }
}

internal val importWorkerLimit = minOf(3, Runtime.getRuntime().availableProcessors().coerceAtLeast(2))

private class PendingImport<P> {
    lateinit var job: Job
    @Volatile var name: String? = null
    @Volatile var result: Result<P>? = null
}

/** Called on IO. Bound the whole window, including drafts waiting for a slower predecessor.
 * Workers write only their own slot. The consumer owns progress, retries and commits. */
internal suspend fun <T, P : Closeable> importPreparedBatch(
    items: List<T>,
    onProgress: (BookImportProgress) -> Unit,
    onFailure: (T) -> Unit = {},
    prepare: suspend (T, (String) -> Unit) -> P,
    commit: suspend (P) -> Unit,
): BookImportReport {
    val files = items.distinct()
    if (files.size <= 1) return reportImports(files, onProgress, onFailure) { item, name ->
        prepare(item, name).use { commit(it) }
    }

    val pending = ArrayDeque<PendingImport<P>>()
    try {
        return coroutineScope {
            val remaining = files.iterator()
            reportImports(files, onProgress, onFailure) { _, reportName ->
                while (pending.size < importWorkerLimit && remaining.hasNext()) {
                    val item = remaining.next()
                    val slot = PendingImport<P>()
                    pending.addLast(slot)
                    slot.job = launch {
                        slot.result = try {
                            Result.success(prepare(item) { slot.name = it })
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            Result.failure(failure)
                        }
                    }
                }
                val slot = pending.first()
                slot.job.join()
                currentCoroutineContext().ensureActive()
                pending.removeFirst()
                val result = checkNotNull(slot.result)
                result.getOrNull().use {
                    slot.name?.let(reportName)
                    currentCoroutineContext().ensureActive()
                    commit(result.getOrThrow())
                }
            }
        }
    } finally {
        // coroutineScope has cancelled and joined all workers, even if join was interrupted.
        // Synchronous close also covers a worker finishing just as its parent was cancelled.
        pending.forEach { it.result?.getOrNull()?.close() }
    }
}

/** Each file owns its transaction and failures do not abort the batch. */
internal suspend fun <T> importBookBatch(
    items: List<T>,
    onProgress: (BookImportProgress) -> Unit,
    onFailure: (T) -> Unit = {},
    importOne: suspend (T, (String) -> Unit) -> Unit
): BookImportReport = reportImports(items.distinct(), onProgress, onFailure, importOne)

private suspend fun <T> reportImports(
    files: List<T>,
    onProgress: (BookImportProgress) -> Unit,
    onFailure: (T) -> Unit,
    importOne: suspend (T, (String) -> Unit) -> Unit,
): BookImportReport {
    var succeeded = 0
    var failed = 0
    val failures = mutableListOf<String>()
    files.forEachIndexed { index, item ->
            currentCoroutineContext().ensureActive()
            var name = "文件 ${index + 1}"
            onProgress(BookImportProgress(index, files.size, name))
            try {
                importOne(item) { resolved ->
                    name = resolved
                    onProgress(BookImportProgress(index, files.size, name))
                }
                succeeded++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed++
                onFailure(item)
                if (failures.size < 5) {
                    val reason = when (e) {
                        is SecurityException -> "无法访问文件，请在文件管理器中重新选择并允许读取"
                        is java.io.FileNotFoundException -> "文件不存在或暂时无法读取，请确认文件已下载到本机"
                        is java.util.zip.ZipException -> "压缩包损坏或格式不支持，请检查文件是否下载完整"
                        else -> e.localizedMessage?.take(200) ?: "未知错误"
                    }
                    failures += name.take(120) + "：" + reason
                }
            }
            onProgress(BookImportProgress(index + 1, files.size, name))
    }
    return BookImportReport(succeeded, failed, failures)
}

/** Conflate bursts without delaying the first indication or the final count. */
internal fun importProgressPublisher(
    clock: () -> Long = System::nanoTime,
    publish: (BookImportProgress) -> Unit,
): (BookImportProgress) -> Unit {
    var last: Long? = null
    var firstName = true
    return { progress ->
        val now = clock()
        if (last == null || now - last!! >= 80_000_000L || progress.completed == progress.total ||
            (firstName && progress.completed == 0)) {
            if (last != null) firstName = false
            last = now
            publish(progress)
        }
    }
}
