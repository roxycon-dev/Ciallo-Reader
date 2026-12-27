package com.example.library

import android.graphics.BitmapFactory
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.example.ui.buildComicImageLoader
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

@SdkSuppress(minSdkVersion = 31)
class LargeAvifDeviceTest {
    @Test fun chapterAndCoverDecodeLargeAvif() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val raw = instrumentation.context.assets.open("issue23-page.avif").use { it.readBytes() }
        // Preserve the compatible avif brand in ftyp while varying the major brand.
        val compatible = raw.clone().apply { "mif1".toByteArray().copyInto(this, 8) }
        val reader = buildComicImageLoader(context)
        try {
            for (bytes in listOf(raw, compatible)) {
                assertTrue(ImageBytes.isAvif(bytes))
                val normalized = ImageBytes.normalizeImage(bytes)
                assertTrue(ImageBytes.detectMimeType(normalized) in setOf("image/jpeg", "image/png"))
                val bitmap = requireNotNull(BitmapFactory.decodeByteArray(normalized, 0, normalized.size))
                assertEquals(1069, bitmap.width)
                assertEquals(1500, bitmap.height)
                bitmap.recycle()
                for ((loader, height) in listOf(GenericCoverLoader.get(context) to 800, reader to 1500)) {
                    val result = loader.execute(ImageRequest.Builder(context).data(bytes)
                        .allowHardware(false).size(1069 * height / 1500, height).build())
                    assertTrue("height=$height, result=$result", result is SuccessResult)
                    val image = (result as SuccessResult).drawable
                    assertTrue(image.intrinsicWidth > 0)
                    assertEquals(height, image.intrinsicHeight)
                }
            }
        } finally { reader.shutdown() }
    }
}
