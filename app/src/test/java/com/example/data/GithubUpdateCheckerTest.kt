package com.example.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GithubUpdateCheckerTest {
    private val web = "https://github.com/roxycon-dev/Ciallo-Reader/releases/latest"
    private fun checker(answer: (Request) -> Pair<Int,String>) = GithubUpdateChecker(client = OkHttpClient.Builder()
        .addInterceptor { chain ->
            val request = chain.request()
            val (code, body) = answer(request)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("fixture")
                .apply { if (code == 302) header("Location",body) }
                .body((if (code == 302) "" else body).toResponseBody("application/json".toMediaType())).build()
        }.build())

    @Test fun comparesNumericVersionsAndDoesNotOfferAnOlderRelease() = runBlocking {
        for ((local,remote,newer) in listOf(Triple("1.2.2","v1.2.1",false),Triple("1.2.2","v1.2.2",false),
            Triple("1.2.9","v1.2.10",true),Triple("1.2.2","v1.3.0",true),Triple("1.2.2","v1.2.2.0",false))) {
            val result=checker { 200 to """{"tag_name":"$remote"}""" }.check(local)
            assertEquals("$local/$remote",newer,result.releaseUrl!=null)
            if (!newer) assertTrue(result.message.contains("最新版本"))
        }
    }

    @Test fun syncFrameworkIsOfferedAsUpgradeFromLastPublishedFourPartVersion() = runBlocking {
        val version = "1.9.10"
        val filename = "Ciallo-Reader-v$version.apk"
        val href = "https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v$version/$filename"
        val payload = """{"tag_name":"v$version","draft":false,"prerelease":false,"assets":[{"name":"$filename","browser_download_url":"$href","content_type":"application/vnd.android.package-archive","size":35556301}]}"""
        val check = checker { 200 to payload }
        val prior = check.check("1.7.9.3")
        assertEquals("https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v$version", prior.releaseUrl)
        assertNull(check.check(version).releaseUrl)
        assertNull(check.check("1.9.11").releaseUrl)
    }

    @Test fun fourPartPatchUpgradesFromBaseVersion() = runBlocking {
        val result = checker { 200 to """{"tag_name":"v1.7.2.1","draft":false,"prerelease":false}""" }
            .check("1.7.2")
        assertEquals("https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v1.7.2.1", result.releaseUrl)
    }

    @Test fun newVersionLinksToItsExactOfficialRelease() = runBlocking {
        val result=checker { request ->
            assertTrue(request.header("User-Agent")!!.startsWith("Ciallo-Reader/"))
            assertNull(request.header("Authorization"))
            200 to """{"tag_name":"v1.2.2","draft":false,"prerelease":false}"""
        }.check("1.2.1")
        assertEquals("https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/v1.2.2",result.releaseUrl)
    }

    @Test fun apiRateLimitFallsBackToOfficialLatestRedirect() = runBlocking {
        val calls=mutableListOf<String>()
        val result=checker { request ->
            calls+=request.url.host
            if (request.url.host=="api.github.com") 403 to "{}"
            else if (request.url.encodedPath.endsWith("/latest")) 302 to "/roxycon-dev/Ciallo-Reader/releases/tag/v1.2.2"
            else 404 to ""
        }.check("1.2.1")
        assertEquals(listOf("api.github.com","github.com","github.com","github.com"),calls)
        assertNotNull(result.releaseUrl)
        assertTrue(result.message.contains("1.2.2"))
    }

    @Test fun apiTimeoutStillAllowsTheReleasePagePath() = runBlocking {
        val result=checker { request ->
            if (request.url.host=="api.github.com") throw java.net.SocketTimeoutException("fixture")
            302 to web.replace("latest","tag/v1.2.2")
        }.check("1.2.2")
        assertTrue(result.message.contains("最新版本"))
    }

    @Test fun failedPathsExposeReasonsAndAllowAnotherAttempt() = runBlocking {
        var failing=true
        val checker=checker { request ->
            if (failing) { if (request.url.host=="api.github.com") throw java.net.UnknownHostException("fixture"); 503 to "{}" }
            else 200 to """{"tag_name":"v1.2.2"}"""
        }
        val first=checker.check("1.2.2")
        assertTrue(first.message.contains("域名解析失败"))
        assertTrue(first.message.contains("HTTP 503"))
        failing=false
        assertTrue(checker.check("1.2.2").message.contains("最新版本"))
    }

    @Test fun fallbackDoesNotTrustAnExternalOrDifferentRepositoryRedirect() = runBlocking {
        for (location in listOf("https://example.com/releases/tag/v1.2.3",
            "https://github.com/another/repo/releases/tag/v1.2.3",
            "https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/not-a-version",
            "https://github.com/roxycon-dev/Ciallo-Reader/releases/tag/extra/v1.2.3")) {
            val result=checker { request -> if (request.url.host=="api.github.com") 500 to "{}" else 302 to location }.check("1.2.2")
            assertNull(result.releaseUrl)
            assertTrue(result.message.contains("失败"))
        }
    }

    @Test fun invalidOrPrereleaseApiMetadataUsesOnlyAStableFallback() = runBlocking {
        for (json in listOf("{}","broken","""{"tag_name":"v1.3.0-beta","prerelease":true}""")) {
            val result=checker { request -> if (request.url.host=="api.github.com") 200 to json
                else 302 to "/roxycon-dev/Ciallo-Reader/releases/tag/v1.2.2" }.check("1.2.1")
            assertTrue(result.message.contains("1.2.2"))
        }
    }

    @Test fun cancellationIsNotTurnedIntoAFailureMessageOrAFallbackRequest() = runBlocking {
        var calls=0
        try {
            checker { calls++; throw CancellationException("cancelled") }.check("1.2.2")
            fail("Cancellation must propagate")
        } catch (_:CancellationException) { assertEquals(1,calls) }
    }

    private fun assetJson(url: String = "https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.2.4/Ciallo-Reader-v1.2.4.apk", size: Long = 24_000_000, digest: String = "sha256:${"a".repeat(64)}") =
        """{"name":"Ciallo-Reader-v1.2.4.apk","browser_download_url":"$url","size":$size,"digest":"$digest","state":"uploaded"}"""

    @Test fun includesReleaseNotesSizeAndVerifiedOfficialAsset() = runBlocking {
        val result = checker { 200 to """{"tag_name":"v1.2.4","body":"Faster updates","assets":[${assetJson()}]}""" }.check("1.2.3")
        assertEquals("Faster updates", result.release!!.notes)
        assertEquals(24_000_000L, result.release!!.apk!!.size)
        assertEquals("a".repeat(64), result.release!!.apk!!.sha256)
    }

    @Test fun latestVersionNeverOffersInstallationEvenWhenAssetsExist() = runBlocking {
        val result = checker { 200 to """{"tag_name":"v1.2.4","assets":[${assetJson()}]}""" }.check("1.2.4")
        assertNull(result.release)
    }

    @Test fun rejectsOtherRepositoriesWrongTagsAndInvalidDigestsWithoutBreakingVersionCheck() = runBlocking {
        for (json in listOf(assetJson(url = "https://evil.example/update.apk"),
            assetJson(url = "https://github.com/other/repo/releases/download/v1.2.4/Ciallo-Reader-v1.2.4.apk"),
            assetJson(url = "https://github.com/roxycon-dev/Ciallo-Reader/releases/download/v1.2.3/Ciallo-Reader-v1.2.4.apk"),
            assetJson(size = MAX_UPDATE_BYTES + 1), assetJson(digest = "sha256:broken"))) {
            val result = checker { 200 to """{"tag_name":"v1.2.4","assets":[$json]}""" }.check("1.2.3")
            assertNotNull(result.release)
            assertNull(result.release!!.apk)
        }
    }

    @Test fun ambiguousApksFallBackToReleasePageInsteadOfGuessing() = runBlocking {
        val alternate = assetJson().replace("Ciallo-Reader-v1.2.4.apk", "Ciallo-other.apk")
        val second = alternate.replace("Ciallo-other.apk", "Ciallo-third.apk")
        val result = checker { 200 to """{"tag_name":"v1.2.4","assets":[$alternate,$second]}""" }.check("1.2.3")
        assertNull(result.release!!.apk)
    }

    @Test fun apiUnavailableStillOffersOurOfficialReleaseFilename() = runBlocking {
        val result = checker { request -> if (request.url.host == "api.github.com") 403 to "{}"
            else 302 to "/roxycon-dev/Ciallo-Reader/releases/tag/v1.2.4" }.check("1.2.3")
        assertEquals("Ciallo-Reader-v1.2.4.apk", result.release!!.apk!!.name)
        assertNull(result.release!!.apk!!.sha256)
        assertTrue(officialUpdateAsset(result.release!!.tag, result.release!!.apk!!.name, result.release!!.apk!!.url))
    }

    @Test fun rateLimitedCheckStillOffersMirrorUsingTheOfficialReleaseChecksum() = runBlocking {
        val digest = "A".repeat(64)
        val result = checker { request ->
            when {
                request.url.host == "api.github.com" -> 403 to "{}"
                request.url.encodedPath.endsWith("/latest") -> 302 to "$UPDATE_REPOSITORY/releases/tag/v1.6.5.1"
                request.url.encodedPath.endsWith("/SHA256SUMS.txt") -> 302 to "https://release-assets.githubusercontent.com/fixture"
                request.url.host == "release-assets.githubusercontent.com" -> 200 to "$digest *Ciallo-Reader-v1.6.5.1.apk\r\n"
                else -> 404 to ""
            }
        }.check("1.6.5")
        val release = requireNotNull(result.release)
        val apk = requireNotNull(release.apk)
        assertEquals(digest.lowercase(), apk.sha256)
        assertEquals(UPDATE_MIRROR_PREFIX + apk.url, mirrorDownloadUrl(release.tag, apk))
    }

    @Test fun checksumWithWrongFileNameOrExternalRedirectCannotEnableMirror() = runBlocking {
        val result = checker { request ->
            when {
                request.url.host == "api.github.com" -> 200 to """{"tag_name":"v1.2.4","assets":[${assetJson(digest = "")}]}"""
                request.url.host != "github.com" -> fail("Unexpected checksum host ${request.url.host}").let { 500 to "" }
                request.url.encodedPath.endsWith("/SHA256SUMS.txt") -> 302 to "https://example.org/checksum"
                else -> 200 to "${"a".repeat(64)}  Another.apk\n"
            }
        }.check("1.2.3")
        val release = requireNotNull(result.release)
        assertNull(mirrorDownloadUrl(release.tag, requireNotNull(release.apk)))
    }
}
