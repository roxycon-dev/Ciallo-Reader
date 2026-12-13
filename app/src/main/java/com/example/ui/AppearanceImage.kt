package com.example.ui

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

// Keep the Android file:/// contract and encode path components, not a drive letter as a host.
internal fun appearanceFileUri(file: File): String =
    Uri.Builder().scheme("file").authority("").path(file.toURI().path).build().toString()

/** One slot per setting, shared between the reader and Settings. Never remove the
 * previous file before its replacement was actually accepted by the UI. */
internal object AppearanceImports {
    private val slots = mutableMapOf<String, Any>()

    @Synchronized
    fun cancel(prefix: String) { slots.remove(prefix) }

    @Synchronized
    private fun begin(prefix: String): Any = Any().also { slots[prefix] = it }

    @Synchronized
    private fun checkLatest(prefix: String, token: Any) {
        if (slots[prefix] !== token) throw CancellationException("Appearance selection superseded")
    }

    @Synchronized
    private fun finish(prefix: String, token: Any) {
        if (slots[prefix] === token) slots.remove(prefix)
    }

    suspend fun replace(
        context: Context,
        prefix: String,
        previous: String?,
        open: () -> InputStream?,
        publish: (String) -> Unit,
    ) {
        require(prefix == "custom_poster" || prefix == "custom_app_bg")
        val token = begin(prefix)
        var created: File? = null
        var committed = false
        try {
            val uri = withContext(Dispatchers.IO) {
                val file = File.createTempFile("${prefix}_", ".jpg", context.filesDir)
                created = file
                requireNotNull(open()).use { input ->
                    file.outputStream().use { output ->
                        val buffer = ByteArray(32 * 1024)
                        var total = 0L
                        while (true) {
                            ensureActive()
                            checkLatest(prefix, token)
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            total += n
                        }
                        check(total > 0)
                    }
                }
                appearanceFileUri(file)
            }
            currentCoroutineContext().ensureActive()
            synchronized(this) {
                checkLatest(prefix, token)
                publish(uri)
                committed = true
            }
        } finally {
            finish(prefix, token)
            withContext(NonCancellable + Dispatchers.IO) {
                if (!committed) {
                    created?.delete()
                } else {
                    previous?.let(Uri::parse)?.takeIf { it.scheme == "file" }?.path?.let { path ->
                        val old = File(path)
                        if (old.parentFile == context.filesDir && old.name.startsWith("${prefix}_") &&
                            old != created && old.isFile) old.delete()
                    }
                }
            }
        }
    }
}

internal suspend fun importAppearanceImage(
    context: Context, uri: Uri, prefix: String, previous: String?, publish: (String) -> Unit,
) = AppearanceImports.replace(context, prefix, previous,
    open = { context.contentResolver.openInputStream(uri) }, publish = publish)
