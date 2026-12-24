package com.example.sync.webdav

import java.io.File

/**
 * Atomic remote file replacement helper (ported from Kazumi's WebDavRemoteFileCommitter).
 *
 * Uploads to a temporary `.cache` path first, removes the previous target, and promotes the
 * temporary file with WebDAV MOVE so interrupted uploads never corrupt remote state.
 */
class WebDavRemoteFileCommitter {
    suspend fun replaceFile(
        sourceFile: File,
        temporaryPath: String,
        destinationPath: String,
        remove: suspend (String) -> Unit,
        uploadFromFile: suspend (File, String) -> Unit,
        rename: suspend (String, String) -> Unit,
        exists: suspend (String) -> Boolean,
    ) {
        removeIfExists(temporaryPath, remove, exists)
        try {
            uploadFromFile(sourceFile, temporaryPath)
            removeIfExists(destinationPath, remove, exists)
            rename(temporaryPath, destinationPath)
        } catch (error: Throwable) {
            runCatching { removeIfExists(temporaryPath, remove, exists) }
            throw error
        }
    }

    private suspend fun removeIfExists(
        path: String,
        remove: suspend (String) -> Unit,
        exists: suspend (String) -> Boolean,
    ) {
        try {
            remove(path)
        } catch (error: Throwable) {
            if (exists(path)) {
                throw error
            }
        }
    }
}
