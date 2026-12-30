package com.example.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

data class BookImportProgress(val completed: Int, val total: Int, val fileName: String)

data class BookImportReport(val succeeded: Int, val failed: Int, val failures: List<String>) {
    fun message(): String = buildString {
        append("导入完成：成功 $succeeded 本，失败 $failed 本")
        if (failures.isNotEmpty()) append("\n" + failures.joinToString("\n"))
        if (failed > failures.size) append("\n另有 ${failed - failures.size} 本失败，请检查文件后重试")
    }
}

/** Serial processing bounds memory; each file owns its transaction and failures do not abort the batch. */
internal suspend fun <T> importBookBatch(
    items: List<T>,
    onProgress: (BookImportProgress) -> Unit,
    onFailure: (T) -> Unit = {},
    importOne: suspend (T, (String) -> Unit) -> Unit
): BookImportReport {
    var succeeded = 0
    var failed = 0
    val failures = mutableListOf<String>()
    items.distinct().let { files ->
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
    }
    return BookImportReport(succeeded, failed, failures)
}
