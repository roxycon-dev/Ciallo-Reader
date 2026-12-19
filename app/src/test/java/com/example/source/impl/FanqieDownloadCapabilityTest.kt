package com.example.source.impl

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.source.SourceException
import com.example.source.SourceResult
import com.example.source.isNovelSource
import com.example.source.sync.ManagedNativeNovel
import com.example.source.sync.ManagedSourceCatalog
import com.example.source.sync.ManagedSourceCatalogRegistry
import com.example.source.sync.ManagedSourceEntry
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class FanqieDownloadCapabilityTest {
    @Test fun managedFanqieIsCatalogOnlyAndRejectsDownloadBeforeTransport() = runBlocking {
        val previous = ManagedSourceCatalogRegistry.current()
        val rule = ManagedNativeNovel.decode("fanqie", mapOf("discoverTitleKey" to "bookName"))
        val context: Context = ApplicationProvider.getApplicationContext()
        val noNetwork = OkHttpClient.Builder()
            .addInterceptor { throw AssertionError("A disabled download must not reach transport") }.build()
        val source = PublicNovelSource(context, PublicNovelSite.FANQIE, client = noNetwork)
        ManagedSourceCatalogRegistry.install(ManagedSourceCatalog(listOf(
            ManagedSourceEntry("fanqie", "novel", "Fanqie", null, null, nativeNovel = rule, scoped = true),
        )))
        try {
            val unrelated = PublicNovelSource(context, PublicNovelSite.IHUABEN, client = noNetwork)
            assertTrue(source.isNovelSource)
            assertTrue(source.capabilities.supportOnlineText)
            assertFalse(source.capabilities.supportDownload)
            assertTrue(unrelated.capabilities.supportDownload)
            val rejected = source.getDownloadInfo("7123456789012345678")
            assertTrue(rejected is SourceResult.Error && rejected.exception is SourceException.ParseError)
        } finally {
            ManagedSourceCatalogRegistry.install(previous ?: ManagedSourceCatalog(emptyList()))
        }
    }
}
