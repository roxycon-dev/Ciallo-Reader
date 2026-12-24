package com.example.sync.webdav

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.data.favorite.ChapterReadEntity
import com.example.data.favorite.ComicProgressEntity
import com.example.data.favorite.FavoriteEntity
import com.example.god.GodMomentEntity
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.Headers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class WebDavSyncTest {

    private lateinit var context: Context
    private lateinit var tempDir: File
    private lateinit var dbA: AppDatabase
    private lateinit var dbB: AppDatabase
    private lateinit var secrets: InMemorySecretBackend

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        tempDir = File(context.cacheDir, "webdav_unit_test_${UUID.randomUUID()}").apply { mkdirs() }
        dbA = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        dbB = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        secrets = InMemorySecretBackend()
    }

    @After
    fun tearDown() {
        dbA.close()
        dbB.close()
        tempDir.deleteRecursively()
    }

    private fun newManager(
        name: String,
        db: AppDatabase,
        deviceId: String,
        transport: WebDavTransport,
    ): WebDavSyncManager {
        val prefs = context.getSharedPreferences("webdav_test_${name}_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val configStore = WebDavConfigStore(prefs, InMemorySecretBackend()).apply {
            update {
                it.copy(
                    serverUrl = "https://dav.example.com/dav/",
                    username = "tester",
                    password = "secret",
                    deviceId = deviceId,
                )
            }
        }
        val stateDir = File(tempDir, "state_$name")
        val workTempDir = File(tempDir, "tmp_$name")
        return WebDavSyncManager(
            tempRootDir = workTempDir,
            configStore = configStore,
            historyStore = WebDavHistorySyncStore(stateDir, db, configStore::ensureDeviceId),
            collectionStore = WebDavCollectionSyncStore(stateDir, db, configStore::ensureDeviceId),
            transportFactory = { transport },
        )
    }

    @Test
    fun normalizesMultipleWwwAuthenticateHeadersLikeKazumi() {
        val bearerAndBasic = Headers.Builder()
            .add("WWW-Authenticate", """Bearer realm="cloud"""")
            .add("WWW-Authenticate", """Basic realm="webdav"""")
            .build()
        assertEquals(
            """Basic realm="webdav"""",
            normalizeWebDavAuthenticateHeaders(bearerAndBasic)["WWW-Authenticate"],
        )

        val digestAndBasic = Headers.Builder()
            .add("WWW-Authenticate", """Basic realm="basic-realm"""")
            .add("WWW-Authenticate", """Digest realm="digest-realm", nonce="123", qop="auth"""")
            .build()
        assertEquals(
            """Digest realm="digest-realm", nonce="123", qop="auth"""",
            normalizeWebDavAuthenticateHeaders(digestAndBasic)["WWW-Authenticate"],
        )

        val sha256AndMd5 = Headers.Builder()
            .add("WWW-Authenticate", """Digest realm="dav", nonce="1", algorithm=SHA-256, qop="auth"""")
            .add("WWW-Authenticate", """Digest realm="dav", nonce="1", algorithm=MD5, qop="auth"""")
            .build()
        assertEquals(
            """Digest realm="dav", nonce="1", algorithm=MD5, qop="auth"""",
            normalizeWebDavAuthenticateHeaders(sha256AndMd5)["WWW-Authenticate"],
        )

        val singleBasic = Headers.Builder()
            .add("WWW-Authenticate", """Basic realm="webdav"""")
            .build()
        assertEquals(
            """Basic realm="webdav"""",
            normalizeWebDavAuthenticateHeaders(singleBasic)["WWW-Authenticate"],
        )

        val unsupportedOnly = Headers.Builder()
            .add("WWW-Authenticate", "Negotiate")
            .add("WWW-Authenticate", "NTLM")
            .build()
        assertEquals(
            "Negotiate",
            normalizeWebDavAuthenticateHeaders(unsupportedOnly)["WWW-Authenticate"],
        )
    }

    @Test
    fun computesRfc2617DigestAuthHeader() {
        val challenge = DigestChallenge.parse(
            """Digest realm="testrealm@host.com", qop="auth,auth-int", nonce="dcd98b7102dd2f0e8b11d0f600bfb0c093", opaque="5ccc069c403ebaf9f0171e9517f40e41"""",
        )
        assertNotNull(challenge)
        val header = challenge!!.authorizationHeader(
            username = "Mufasa",
            password = "Circle Of Life",
            method = "GET",
            uri = "/dir/index.html",
            nc = 1,
            cnonce = "0a4f113b",
        )
        assertTrue(header.startsWith("Digest "))
        assertTrue(header.contains("""response="6629fae49393a05397450978507c4ef1""""))
        assertTrue(header.contains("""opaque="5ccc069c403ebaf9f0171e9517f40e41""""))
    }

    @Test
    fun parsesPropfindMultistatusWithNamespacesAndEncodedNames() {
        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <d:multistatus xmlns:d="DAV:">
              <d:response>
                <d:href>/dav/cialloSync/backups/</d:href>
                <d:propstat>
                  <d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop>
                </d:propstat>
              </d:response>
              <d:response>
                <d:href>/dav/cialloSync/backups/ciallo%20%E5%A4%87%E4%BB%BD.ciallo</d:href>
                <d:propstat>
                  <d:prop>
                    <d:getcontentlength>4096</d:getcontentlength>
                    <d:getlastmodified>Wed, 23 Dec 2026 12:00:00 GMT</d:getlastmodified>
                    <d:resourcetype/>
                  </d:prop>
                </d:propstat>
              </d:response>
              <d:response>
                <d:href>/dav/cialloSync/backups/history/</d:href>
                <d:propstat>
                  <d:prop>
                    <d:displayname>history</d:displayname>
                    <d:resourcetype><d:collection/></d:resourcetype>
                  </d:prop>
                </d:propstat>
              </d:response>
            </d:multistatus>
        """.trimIndent()

        val entries = WebDavPropfindParser.parse(
            xml = xml,
            requestedRemotePath = "/cialloSync/backups",
            basePathPrefix = "/dav/",
        )
        assertEquals(2, entries.size)
        val file = entries.first { !it.isDir }
        assertEquals("ciallo 备份.ciallo", file.name)
        assertEquals(4096L, file.size)
        assertTrue(file.modifiedAt > 0L)
        val dir = entries.first { it.isDir }
        assertEquals("history", dir.name)
    }

    @Test
    fun remoteFileCommitterReplacesAtomicallyAndCleansTempOnError() = runBlocking {
        val transport = MemoryWebDavTransport()
        val committer = WebDavRemoteFileCommitter()
        val src = File(tempDir, "payload.json").apply { writeText("""{"ok":true}""") }

        committer.replaceFile(
            sourceFile = src,
            temporaryPath = "/cialloSync/data.json.cache",
            destinationPath = "/cialloSync/data.json",
            remove = transport::remove,
            uploadFromFile = transport::uploadFile,
            rename = { s, d -> transport.rename(s, d, overwrite = true) },
            exists = transport::exists,
        )
        assertEquals("""{"ok":true}""", transport.files["/cialloSync/data.json"]?.decodeToString())
        assertFalse(transport.files.containsKey("/cialloSync/data.json.cache"))

        transport.failRename = true
        var threw = false
        try {
            committer.replaceFile(
                sourceFile = src,
                temporaryPath = "/cialloSync/other.json.cache",
                destinationPath = "/cialloSync/other.json",
                remove = transport::remove,
                uploadFromFile = transport::uploadFile,
                rename = { s, d -> transport.rename(s, d, overwrite = true) },
                exists = transport::exists,
            )
        } catch (_: Throwable) {
            threw = true
        }
        assertTrue(threw)
        assertFalse(transport.files.containsKey("/cialloSync/other.json.cache"))
    }

    @Test
    fun serialQueueAndSingleFlightCoordinateConcurrency() = runBlocking {
        val queue = AsyncSerialQueue()
        val order = mutableListOf<Int>()
        listOf(
            async { queue.run { delay(30); order.add(1) } },
            async { queue.run { order.add(2) } },
        ).awaitAll()
        assertEquals(listOf(1, 2), order)

        val singleFlight = AsyncSingleFlight<Int>()
        var executions = 0
        val results = listOf(
            async { singleFlight.run { delay(40); ++executions } },
            async { singleFlight.run { delay(40); ++executions } },
            async { singleFlight.run { delay(40); ++executions } },
        ).awaitAll()
        assertEquals(1, executions)
        assertEquals(listOf(1, 1, 1), results)
        assertFalse(singleFlight.isRunning)
    }

    @Test
    fun disablingWebDavClearsAllDependentFlagsAndFailedInitResetsConnection() = runBlocking {
        val transport = MemoryWebDavTransport()
        val manager = newManager("flags", dbA, "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", transport)
        manager.setEnabled(true)
        assertTrue(manager.config.value.enabled)
        assertTrue(manager.config.value.syncHistory)
        assertTrue(manager.config.value.syncFavorites)
        assertTrue(manager.config.value.syncAnnotations)

        manager.setEnabled(false)
        assertFalse(manager.config.value.enabled)
        assertFalse(manager.config.value.syncHistory)
        assertFalse(manager.config.value.syncFavorites)
        assertFalse(manager.config.value.syncAnnotations)

        transport.failPing = true
        val res = manager.saveAndTestServer("https://dav.example.com/dav/", "/cialloSync", "u", "p")
        assertTrue(res.isFailure)
        assertFalse(manager.initialized)
        assertFalse(manager.config.value.enabled)
    }

    @Test
    fun readingHistorySyncMergesAcrossDevicesAndQuarantinesCorruptLogs() = runBlocking {
        val transport = MemoryWebDavTransport()
        val devA = newManager("histA", dbA, "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", transport)
        val devB = newManager("histB", dbB, "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", transport)

        dbA.favoriteDao().upsertProgress(
            ComicProgressEntity("src1", "comic1", "ch5", 4, 12, 20, lastReadAt = 2_000L),
        )
        dbA.favoriteDao().upsertChapterStates(
            listOf(ChapterReadEntity("src1", "comic1", "ch5", status = 1, pageIndex = 12, pageCount = 20, chapterIndex = 4, updatedAt = 2_000L)),
        )
        devA.syncHistory()

        // Plant a corrupt remote event log from a broken third device.
        transport.files["/cialloSync/history/changes/broken.jsonl"] = "{invalid-json".toByteArray()

        dbB.favoriteDao().upsertProgress(
            ComicProgressEntity("src1", "comic2", "ch2", 1, 5, 10, lastReadAt = 3_000L),
        )
        devB.syncHistory()

        // Device B received comic1 from Device A, and broken.jsonl was quarantined.
        val prog1OnB = dbB.favoriteDao().progress("src1", "comic1")
        assertNotNull(prog1OnB)
        assertEquals("ch5", prog1OnB!!.lastChapterId)
        assertEquals(12, prog1OnB.lastPageIndex)
        assertFalse(transport.files.containsKey("/cialloSync/history/changes/broken.jsonl"))
        assertTrue(transport.files.keys.any { it.startsWith("/cialloSync/history/changes/broken.jsonl.invalid.") })

        // Device A pulls comic2 from Device B.
        devA.syncHistory()
        val prog2OnA = dbA.favoriteDao().progress("src1", "comic2")
        assertNotNull(prog2OnA)
        assertEquals("ch2", prog2OnA!!.lastChapterId)
    }

    @Test
    fun favoritesCrdtSyncPropagatesDeletionsReAddsAndRejectsCorruptRemote() = runBlocking {
        val transport = MemoryWebDavTransport()
        val devA = newManager("favA", dbA, "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", transport)
        val devB = newManager("favB", dbB, "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", transport)

        dbA.favoriteDao().insertFavorite(
            FavoriteEntity(sourceId = "s1", comicId = "c1", title = "Frieren", author = "Yamada"),
        )
        devA.syncFavorites()

        devB.syncFavorites()
        assertEquals("Frieren", dbB.favoriteDao().favorite("s1", "c1")?.title)

        // Device B removes the favorite; sync propagates deletion tombstone to Device A.
        dbB.favoriteDao().deleteFavorite("s1", "c1")
        devB.syncFavorites()
        devA.syncFavorites()
        assertNull(dbA.favoriteDao().favorite("s1", "c1"))

        // Re-adding on Device A resurrects cleanly on Device B.
        dbA.favoriteDao().insertFavorite(
            FavoriteEntity(sourceId = "s1", comicId = "c1", title = "Frieren Re-added"),
        )
        devA.syncFavorites()
        devB.syncFavorites()
        assertEquals("Frieren Re-added", dbB.favoriteDao().favorite("s1", "c1")?.title)

        // Corrupt remote file must throw and never delete local data.
        transport.files["/cialloSync/favorites/cccccccccccccccccccccccccccccccc.json"] = "{corrupt".toByteArray()
        var failed = false
        try {
            devA.syncFavorites()
        } catch (_: Throwable) {
            failed = true
        }
        assertTrue(failed)
        assertNotNull(dbA.favoriteDao().favorite("s1", "c1"))
    }

    @Test
    fun annotationsAndGodMomentsSyncConvergeAcrossDevices() = runBlocking {
        val transport = MemoryWebDavTransport()
        val devA = newManager("annA", dbA, "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", transport)
        val devB = newManager("annB", dbB, "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", transport)

        dbA.godMomentDao().upsert(
            GodMomentEntity(
                bookId = "s1::c1",
                chapterId = "ch10",
                bookTitle = "One Piece",
                chapterTitle = "Ch 10",
                chapterNumber = 10,
                title = "Peak Scene",
                titleIsCustom = true,
                rating = 5.0f,
                note = "Unforgettable panel",
                createdAt = 1000L,
                updatedAt = 2000L,
            ),
        )
        devA.syncAnnotations()

        devB.syncAnnotations()
        val synced = dbB.godMomentDao().chapterSync("s1::c1", "ch10")
        assertNotNull(synced)
        assertEquals("Peak Scene", synced!!.title)
        assertEquals("Unforgettable panel", synced.note)

        // Delete on Device B -> deleted on Device A after sync.
        dbB.godMomentDao().deleteForChapter("s1::c1", "ch10")
        devB.syncAnnotations()
        devA.syncAnnotations()
        assertNull(dbA.godMomentDao().chapterSync("s1::c1", "ch10"))
    }

    @Test
    fun okHttpWebDavClientWorksEndToEndOverHttpWithMultiAuthChallenge() = runBlocking {
        val store = mutableMapOf<String, ByteArray>()
        val expectedBasic = okhttp3.Credentials.basic("alice", "app-token", Charsets.UTF_8)
        val mockHttp = okhttp3.OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val auth = req.header("Authorization")
                val builder = okhttp3.Response.Builder()
                    .request(req)
                    .protocol(okhttp3.Protocol.HTTP_1_1)
                if (auth == null || !auth.startsWith("Basic ")) {
                    return@addInterceptor builder
                        .code(401)
                        .message("Unauthorized")
                        .addHeader("WWW-Authenticate", """Bearer realm="oauth"""")
                        .addHeader("WWW-Authenticate", """Basic realm="webdav"""")
                        .body(okhttp3.ResponseBody.create(null, ByteArray(0)))
                        .build()
                }
                if (auth != expectedBasic) {
                    return@addInterceptor builder
                        .code(403)
                        .message("Forbidden")
                        .body(okhttp3.ResponseBody.create(null, ByteArray(0)))
                        .build()
                }
                val path = req.url.encodedPath.removePrefix("/dav").trimEnd('/').ifEmpty { "/" }
                when (req.method) {
                    "OPTIONS" -> builder.code(200).message("OK").addHeader("DAV", "1, 2")
                        .body(okhttp3.ResponseBody.create(null, ByteArray(0))).build()
                    "MKCOL" -> builder.code(201).message("Created")
                        .body(okhttp3.ResponseBody.create(null, ByteArray(0))).build()
                    "PUT" -> {
                        val buf = okio.Buffer()
                        req.body?.writeTo(buf)
                        store[path] = buf.readByteArray()
                        builder.code(201).message("Created")
                            .body(okhttp3.ResponseBody.create(null, ByteArray(0))).build()
                    }
                    "GET" -> {
                        val data = store[path]
                        if (data == null) {
                            builder.code(404).message("Not Found")
                                .body(okhttp3.ResponseBody.create(null, ByteArray(0))).build()
                        } else {
                            builder.code(200).message("OK")
                                .body(okhttp3.ResponseBody.create(null, data)).build()
                        }
                    }
                    "MOVE" -> {
                        val destUri = java.net.URI.create(requireNotNull(req.header("Destination")))
                        val destPath = destUri.rawPath.removePrefix("/dav").trimEnd('/').ifEmpty { "/" }
                        val data = store.remove(path)
                        if (data == null) {
                            builder.code(404).message("Not Found")
                                .body(okhttp3.ResponseBody.create(null, ByteArray(0))).build()
                        } else {
                            store[destPath] = data
                            builder.code(201).message("Created")
                                .body(okhttp3.ResponseBody.create(null, ByteArray(0))).build()
                        }
                    }
                    "DELETE" -> {
                        store.remove(path)
                        builder.code(204).message("No Content")
                            .body(okhttp3.ResponseBody.create(null, ByteArray(0))).build()
                    }
                    "PROPFIND" -> {
                        val prefix = if (path == "/") "/" else "$path/"
                        val childrenXml = store.entries
                            .filter { it.key.startsWith(prefix) && !it.key.removePrefix(prefix).contains('/') }
                            .joinToString("") { (k, v) ->
                                """<D:response><D:href>/dav$k</D:href><D:propstat><D:prop><D:getcontentlength>${v.size}</D:getcontentlength><D:resourcetype/></D:prop></D:propstat></D:response>"""
                            }
                        val xml = """<?xml version="1.0" encoding="utf-8"?><D:multistatus xmlns:D="DAV:"><D:response><D:href>/dav$path/</D:href><D:propstat><D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop></D:propstat></D:response>$childrenXml</D:multistatus>"""
                        builder.code(207).message("Multi-Status")
                            .body(okhttp3.ResponseBody.create(null, xml.toByteArray(Charsets.UTF_8))).build()
                    }
                    else -> builder.code(405).message("Method Not Allowed")
                        .body(okhttp3.ResponseBody.create(null, ByteArray(0))).build()
                }
            }
            .build()

        val client = OkHttpWebDavClient(
            baseUrl = "https://dav.example.com/dav/",
            username = "alice",
            password = "app-token",
            client = mockHttp,
        )
        client.ping()
        client.mkdir("/cialloSync")
        val src = File(tempDir, "hello.txt").apply { writeText("ciallo-webdav-ok") }
        client.uploadFile(src, "/cialloSync/hello.txt.cache")
        client.rename("/cialloSync/hello.txt.cache", "/cialloSync/hello.txt", overwrite = true)

        val entries = client.readDir("/cialloSync")
        assertEquals(1, entries.size)
        assertEquals("hello.txt", entries[0].name)

        val downloaded = File(tempDir, "downloaded.txt")
        client.downloadFile("/cialloSync/hello.txt", downloaded)
        assertEquals("ciallo-webdav-ok", downloaded.readText())

        client.remove("/cialloSync/hello.txt")
        assertFalse(client.exists("/cialloSync/hello.txt"))
    }
}

private class InMemorySecretBackend : WebDavSecretBackend {
    private val map = mutableMapOf<String, String>()
    override fun read(key: String): String? = map[key]
    override fun write(key: String, value: String): Boolean {
        map[key] = value
        return true
    }

    override fun remove(key: String) {
        map.remove(key)
    }
}

private class MemoryWebDavTransport : WebDavTransport {
    val dirs = linkedSetOf("/")
    val files = linkedMapOf<String, ByteArray>()
    var failPing = false
    var failRename = false

    override suspend fun ping() {
        if (failPing) throw WebDavException(503, "Mock ping failure")
    }

    override suspend fun mkdir(path: String) {
        dirs.add(OkHttpWebDavClient.normalizeRemotePath(path))
    }

    override suspend fun readDir(path: String): List<WebDavEntry> {
        val norm = OkHttpWebDavClient.normalizeRemotePath(path)
        val prefix = if (norm == "/") "/" else "$norm/"
        val result = mutableListOf<WebDavEntry>()
        for ((p, data) in files) {
            if (p.startsWith(prefix)) {
                val rest = p.removePrefix(prefix)
                if (!rest.contains('/')) {
                    result.add(WebDavEntry(rest, p, isDir = false, size = data.size.toLong(), modifiedAt = 1000L))
                }
            }
        }
        for (d in dirs) {
            if (d != norm && d.startsWith(prefix)) {
                val rest = d.removePrefix(prefix)
                if (!rest.contains('/')) {
                    result.add(WebDavEntry(rest, d, isDir = true))
                }
            }
        }
        return result
    }

    override suspend fun exists(path: String): Boolean {
        val norm = OkHttpWebDavClient.normalizeRemotePath(path)
        return norm in files || norm in dirs
    }

    override suspend fun downloadFile(remotePath: String, targetFile: File) {
        val norm = OkHttpWebDavClient.normalizeRemotePath(remotePath)
        val bytes = files[norm] ?: throw WebDavException(404, "Not found: $norm")
        targetFile.parentFile?.mkdirs()
        targetFile.writeBytes(bytes)
    }

    override suspend fun uploadFile(sourceFile: File, remotePath: String) {
        val norm = OkHttpWebDavClient.normalizeRemotePath(remotePath)
        files[norm] = sourceFile.readBytes()
    }

    override suspend fun rename(sourcePath: String, destinationPath: String, overwrite: Boolean) {
        if (failRename) throw WebDavException(500, "Mock rename failure")
        val src = OkHttpWebDavClient.normalizeRemotePath(sourcePath)
        val dst = OkHttpWebDavClient.normalizeRemotePath(destinationPath)
        val data = files.remove(src) ?: throw WebDavException(404, "Missing $src")
        if (!overwrite && dst in files) throw WebDavException(412, "Exists $dst")
        files[dst] = data
    }

    override suspend fun remove(path: String) {
        val norm = OkHttpWebDavClient.normalizeRemotePath(path)
        files.remove(norm)
        dirs.remove(norm)
    }
}
