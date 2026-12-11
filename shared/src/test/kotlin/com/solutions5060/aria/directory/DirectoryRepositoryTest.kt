package com.solutions5060.aria.directory

import com.solutions5060.aria.service.PbxApiClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DirectoryRepositoryTest {

    private val pbx = MockWebServer()
    private val store = MemoryDirectoryStore()
    private val auth = FakeAuth()

    @Before
    fun setUp() = pbx.start()

    @After
    fun tearDown() = pbx.shutdown()

    private fun client() = PbxApiClient(pbx.url("").toString().trimEnd('/'))
    private fun repository() = DirectoryRepository({ client() }, auth, store) { "US" }

    private fun directory(etag: String = "\"v1\"") =
        MockResponse().setBody(DIRECTORY_BODY).setHeader("ETag", etag)

    // ── PbxApiClient ───────────────────────────────────────────────────

    @Test fun clientGetsTheDirectory() {
        pbx.enqueue(directory())
        val answer = client().directory("jwt", null)
        val request = pbx.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/v1/me/directory", request.path)
        assertEquals("Bearer jwt", request.getHeader("Authorization"))
        assertNull(request.getHeader("If-None-Match"))
        answer as PbxApiClient.Conditional.Fresh
        assertEquals("\"v1\"", answer.etag)
        assertEquals(DIRECTORY_BODY, answer.value)
    }

    @Test fun clientSendsIfNoneMatchAndReads304() {
        pbx.enqueue(MockResponse().setResponseCode(304))
        assertEquals(PbxApiClient.Conditional.NotModified, client().directory("jwt", "\"v1\""))
        assertEquals("\"v1\"", pbx.takeRequest().getHeader("If-None-Match"))
    }

    @Test fun clientFetchesAPhotoBySizeWithItsEtag() {
        val jpeg = byteArrayOf(1, 2, 3)
        pbx.enqueue(MockResponse().setBody(Buffer().write(jpeg)).setHeader("ETag", "\"p96\""))
        pbx.enqueue(MockResponse().setResponseCode(304))
        val first = client().directoryPhoto("jwt", "/api/v1/me/directory/photos/e-1001", 96, null)
        first as PbxApiClient.Conditional.Fresh
        assertArrayEquals(jpeg, first.value)
        assertEquals("\"p96\"", first.etag)
        assertEquals("/api/v1/me/directory/photos/e-1001?size=96", pbx.takeRequest().path)
        assertEquals(
            PbxApiClient.Conditional.NotModified,
            client().directoryPhoto("jwt", "/api/v1/me/directory/photos/e-1001", 96, "\"p96\""),
        )
        assertEquals("\"p96\"", pbx.takeRequest().getHeader("If-None-Match"))
    }

    @Test fun clientNeverSendsTheSessionToAnotherHost() {
        assertNull(client().directoryPhoto("jwt", "https://elsewhere.example.com/photo", 96, null))
        assertNull(client().directoryPhoto("jwt", "//elsewhere.example.com/photo", 96, null))
        assertEquals(0, pbx.requestCount)
    }

    @Test fun clientPutsAndDeletesTheUsersPhoto() {
        pbx.enqueue(MockResponse().setResponseCode(204))
        pbx.enqueue(MockResponse().setResponseCode(204))
        client().putMyPhoto("jwt", byteArrayOf(9, 9), "image/jpeg")
        client().deleteMyPhoto("jwt")
        val put = pbx.takeRequest()
        assertEquals("PUT", put.method)
        assertEquals("/api/v1/me/photo", put.path)
        assertEquals("image/jpeg", put.getHeader("Content-Type"))
        assertArrayEquals(byteArrayOf(9, 9), put.body.readByteArray())
        val delete = pbx.takeRequest()
        assertEquals("DELETE", delete.method)
        assertEquals("/api/v1/me/photo", delete.path)
    }

    // ── DirectoryRepository ────────────────────────────────────────────

    @Test fun refreshCachesToDiskAndRevalidatesWithTheVersion() {
        pbx.enqueue(directory())
        pbx.enqueue(MockResponse().setResponseCode(304))
        val repo = repository()
        assertFalse(repo.state.value.available)
        assertEquals(DirectoryRefresh.UPDATED, repo.refresh())
        assertTrue(repo.state.value.available)
        assertEquals(3, repo.state.value.people.size)
        pbx.takeRequest()
        assertEquals(DirectoryRefresh.UNCHANGED, repo.refresh())
        assertEquals("\"v1\"", pbx.takeRequest().getHeader("If-None-Match"))
        // A new launch reads the copy on disk before any network.
        val again = repository()
        assertTrue(again.state.value.available)
        assertEquals("Dana Ruiz", again.match("sip:1001@pbx")?.displayName)
    }

    @Test fun refreshLogsInAgainOnce401() {
        pbx.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"expired"}"""))
        pbx.enqueue(directory())
        assertEquals(DirectoryRefresh.UPDATED, repository().refresh())
        assertEquals(1, auth.logins)
        assertEquals("Bearer old", pbx.takeRequest().getHeader("Authorization"))
        assertEquals("Bearer new", pbx.takeRequest().getHeader("Authorization"))
    }

    @Test fun aPbxWithoutTheRouteHidesTheDirectoryQuietly() {
        pbx.enqueue(directory())
        pbx.enqueue(MockResponse().setResponseCode(404))
        val repo = repository()
        repo.refresh()
        assertEquals(DirectoryRefresh.UNSUPPORTED, repo.refresh())
        assertFalse(repo.state.value.available)
        assertNull(repo.match("1001"))
        assertNull(store.directory)

        pbx.enqueue(MockResponse().setResponseCode(405))
        assertEquals(DirectoryRefresh.UNSUPPORTED, repo.refresh())
    }

    @Test(expected = PbxApiClient.HttpException::class)
    fun otherFailuresKeepTheCopyAndThrow() {
        pbx.enqueue(directory())
        pbx.enqueue(MockResponse().setResponseCode(500))
        val repo = repository()
        repo.refresh()
        try {
            repo.refresh()
        } finally {
            assertTrue(repo.state.value.available)
        }
    }

    @Test fun photosAreCachedByHashAndRevalidatedWhenItChanges() {
        val jpeg = byteArrayOf(1, 2, 3)
        pbx.enqueue(directory())
        pbx.enqueue(MockResponse().setBody(Buffer().write(jpeg)).setHeader("ETag", "\"p96\""))
        val repo = repository()
        repo.refresh()
        pbx.takeRequest()
        val dana = repo.match("1001")!!
        assertNull(repo.cachedPhoto(dana, 96))
        assertArrayEquals(jpeg, repo.photo(dana, 96))
        assertEquals("/api/v1/me/directory/photos/e-1001?size=96", pbx.takeRequest().path)
        // Current: no request at all.
        assertArrayEquals(jpeg, repo.photo(dana, 96))
        assertArrayEquals(jpeg, repo.cachedPhoto(dana, 96))
        assertEquals(2, pbx.requestCount)

        // The directory says the photo changed: asked again with the ETag held; 304 keeps the bytes.
        val changed = dana.copy(photo = dana.photo!!.copy(etag = "h2"))
        assertNull(repo.cachedPhoto(changed, 96))
        pbx.enqueue(MockResponse().setResponseCode(304))
        assertArrayEquals(jpeg, repo.photo(changed, 96))
        assertEquals("\"p96\"", pbx.takeRequest().getHeader("If-None-Match"))
        assertArrayEquals(jpeg, repo.cachedPhoto(changed, 96))
    }

    @Test fun aMissingPhotoIsForgotten() {
        pbx.enqueue(directory())
        pbx.enqueue(MockResponse().setResponseCode(404))
        val repo = repository()
        repo.refresh()
        val dana = repo.match("1001")!!
        store.photos["e-1001_96"] = CachedPhoto("old", "\"x\"", byteArrayOf(7))
        assertNull(repo.photo(dana, 96))
        assertFalse(store.photos.containsKey("e-1001_96"))
        // No photo at all: never asked.
        assertNull(repo.photo(repo.match("1002")!!, 96))
        assertEquals(2, pbx.requestCount)
    }

    @Test fun settingThePhotoRefreshesTheDirectory() {
        pbx.enqueue(MockResponse().setResponseCode(204))
        pbx.enqueue(directory("\"v2\""))
        repository().setMyPhoto(byteArrayOf(1), "image/jpeg")
        assertEquals("/api/v1/me/photo", pbx.takeRequest().path)
        assertEquals("/api/v1/me/directory", pbx.takeRequest().path)
    }

    @Test fun anEventForTheHeldVersionIsNotNews() {
        pbx.enqueue(directory())
        val repo = repository()
        assertTrue(repo.isNewVersion("v1"))
        repo.refresh()
        assertFalse(repo.isNewVersion("v1"))
        assertTrue(repo.isNewVersion("v2"))
        assertTrue(repo.isNewVersion(""))
    }

    @Test fun clearForgetsEverything() {
        pbx.enqueue(directory())
        val repo = repository()
        repo.refresh()
        repo.clear()
        assertFalse(repo.state.value.available)
        assertNull(store.directory)
    }

    @Test fun anAnswerAfterSignOutIsNotWrittenBack() {
        pbx.enqueue(directory())
        pbx.enqueue(MockResponse().setBody(Buffer().write(byteArrayOf(1))).setHeader("ETag", "\"p\""))
        val repo = repository()
        repo.clear()
        repo.refresh()
        assertNull(store.directory)
        assertFalse(repo.state.value.available)
        assertNull(repo.photo(DirectoryJson.parse(DIRECTORY_BODY).people[0], 96))
        assertTrue(store.photos.isEmpty())
    }

    @Test fun photosLiveUnderTheApiPathPrefix() {
        val prefixed = PbxApiClient(pbx.url("/pbx").toString())
        pbx.enqueue(MockResponse().setBody(Buffer().write(byteArrayOf(1))))
        prefixed.directoryPhoto("jwt", "/api/v1/me/directory/photos/e-1001", 192, null)
        assertEquals("/pbx/api/v1/me/directory/photos/e-1001?size=192", pbx.takeRequest().path)
    }
}
