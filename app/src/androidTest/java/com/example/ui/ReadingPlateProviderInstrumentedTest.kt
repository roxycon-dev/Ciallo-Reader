package com.example.ui

import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.net.Uri
import androidx.core.content.res.ResourcesCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.R
import com.example.ui.wenku.ShelfCoverFonts
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileNotFoundException

/** Device provider probe. All data is synthetic, no actual book is opened,
 * and neither the chooser nor any recipient app is started. */
@RunWith(AndroidJUnit4::class)
class ReadingPlateProviderInstrumentedTest {
    @Suppress("DEPRECATION")
    @Test fun pngRoundTripsThroughOneReadOnlyUriAndIsRemovedOnRevoke() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val report = ReadingPlate(
            period = 2, firstDay = "2024-01-01", lastDay = "2024-12-31", mondayOffset = 0,
            daily = List(366) { if (it % 5 == 0) 0L else 19L * it },
            streak = 0, english = false,
        )
        val fonts = ShelfCoverFonts(
            ResourcesCompat.getFont(app, R.font.noto_serif_sc_regular) ?: Typeface.SERIF,
            ResourcesCompat.getFont(app, R.font.noto_sans_sc_regular) ?: Typeface.SANS_SERIF,
        )
        val image = renderReadingPlate(app, report, emptyList(), fonts)
        val lease = try { ReadingPlateLease.write(app, image) } finally { image.recycle() }
        val uri = lease.uri
        val png = File(app.cacheDir, "share_temp/" + uri.lastPathSegment)
        try {
            assertEquals("content", uri.scheme)
            assertEquals(app.packageName + ".fileprovider", uri.authority)
            assertEquals(listOf("share_temp", png.name), uri.pathSegments)
            assertTrue(png.name.startsWith("Ciallo-plate-") && png.extension == "png")
            assertTrue(png.isFile)
            val resolver = app.contentResolver
            assertEquals("image/png", resolver.getType(uri))
            val decoded = checkNotNull(resolver.openInputStream(uri)).use { BitmapFactory.decodeStream(it) }
            assertEquals(960, decoded.width)
            assertEquals(1280, decoded.height)
            decoded.recycle()

            val chooser = lease.chooser("Preview only")
            assertEquals(Intent.ACTION_CHOOSER, chooser.action)
            val send = checkNotNull(chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
            assertEquals(Intent.ACTION_SEND, send.action)
            assertEquals("image/png", send.type)
            assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, send.flags)
            assertEquals(uri, send.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
            assertFalse(send.hasExtra(Intent.EXTRA_TEXT))
            assertEquals(1, send.clipData!!.itemCount)
            assertEquals(uri, send.clipData!!.getItemAt(0).uri)
            assertEquals(1, chooser.clipData!!.itemCount)
            assertEquals(uri, chooser.clipData!!.getItemAt(0).uri)
            assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION,
                chooser.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PREFIX_URI_PERMISSION))
        } finally {
            lease.close()
        }
        assertFalse(png.exists())
        try {
            app.contentResolver.openInputStream(uri)?.use { fail("Revoked image still readable") }
        } catch (_: FileNotFoundException) {
            // Owner also loses access because the cache file is gone.
        } catch (_: SecurityException) {
            // The platform rejected the grant before opening the file.
        }
    }
}
