package com.example.ui.comic

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Looper
import org.junit.Assert.assertEquals
import java.io.File
import java.nio.ByteBuffer

/**
 * Android V's Robolectric native runtime uses LayoutLib's libandroid_runtime. Its
 * lazily initialized JniConstants holds a shared JNIEnv during initialization;
 * concurrent first bitmap/NIO calls can replace it and abort the JVM.
 * Warm it on the sandbox main thread before the reader launches decode workers.
 * This fresh decode is recycled and is never put into the ComicPageLoader cache,
 * so the test still requires its real asynchronous decode to finish.
 *
 * AOSP: frameworks/base/libs/nativehelper_jvm/JniConstants.c (EnsureInitialized).
 */
internal fun warmNativeComicDecode(file: File, width: Int, height: Int) {
    check(Looper.myLooper() == Looper.getMainLooper())
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    assertEquals(width, bounds.outWidth)
    assertEquals(height, bounds.outHeight)
    val bitmap = checkNotNull(BitmapFactory.decodeFile(file.absolutePath))
    try {
        assertEquals(width, bitmap.width)
        assertEquals(height, bitmap.height)
        // Actual native AutoBufferPointer/NIO path: initialize all JniConstants
        // classes before either neighboring IO worker can start decoding.
        val pixels = ByteBuffer.allocateDirect(bitmap.byteCount)
        bitmap.copyPixelsToBuffer(pixels)
        assertEquals(bitmap.byteCount, pixels.position())
    } finally {
        bitmap.recycle()
    }
}
