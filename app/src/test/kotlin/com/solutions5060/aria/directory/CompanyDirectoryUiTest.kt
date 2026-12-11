package com.solutions5060.aria.directory

import com.solutions5060.aria.service.PbxApiClient
import com.solutions5060.aria.ui.contacts.CompanyViewModel
import com.solutions5060.aria.ui.settings.MyPhotoActions
import com.solutions5060.aria.ui.settings.MyPhotoViewModel
import com.solutions5060.aria.ui.settings.PhotoError
import com.solutions5060.aria.ui.settings.PhotoResize
import com.solutions5060.aria.ui.settings.PreparedPhoto
import com.solutions5060.aria.ui.settings.SettingsGroup
import com.solutions5060.aria.ui.settings.SettingsInputs
import com.solutions5060.aria.ui.settings.SettingsLayout
import com.solutions5060.aria.ui.settings.SettingsRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CompanyDirectoryUiTest {

    private val dispatcher = UnconfinedTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private val dana = DirectoryEntry(
        "e1", "1001", "Dana Ruiz", "Sales Director", "Sales",
        DirectoryPhoto("/p/e1", "h1"), listOf("+15552014410"),
    )
    private val jose = DirectoryEntry("e2", "1002", "José Álvarez", department = "Support")
    private val queue = DirectoryEntry("e3", "6000", "Support line", kind = DirectoryKind.QUEUE)
    private val all = listOf(queue, jose, dana)

    // ── Who a number is ────────────────────────────────────────────────

    @Test fun personalContactsWinOverTheDirectory() {
        assertEquals("Mom", CallerLabel.name("Mom", dana, "CALLER", "1001"))
        assertEquals("Dana Ruiz", CallerLabel.name(null, dana, "CALLER", "1001"))
        assertEquals("Dana Ruiz", CallerLabel.name(" ", dana, null, "1001"))
        assertEquals("CALLER", CallerLabel.name(null, null, "CALLER", "1001"))
        assertEquals("1001", CallerLabel.name(null, null, "", "1001"))
    }

    @Test fun theDirectoryPhotoShowsOnlyWhenTheDirectoryNamedThem() {
        assertEquals(dana, CallerLabel.photoOf(null, dana))
        assertNull(CallerLabel.photoOf("Mom", dana))
        assertNull(CallerLabel.photoOf(null, jose))
        assertNull(CallerLabel.photoOf(null, null))
    }

    // ── Company search ─────────────────────────────────────────────────

    @Test fun listsPeopleByNameThenGroups() {
        val r = CompanySearch.search(all, "")
        assertEquals(listOf("Dana Ruiz", "José Álvarez"), r.people.map { it.displayName })
        assertEquals(listOf("Support line"), r.groups.map { it.displayName })
    }

    @Test fun searchesNamesTitlesDepartmentsAndNumbers() {
        assertEquals(listOf(jose), CompanySearch.search(all, "jose").people)
        assertEquals(listOf(dana), CompanySearch.search(all, "director").people)
        val support = CompanySearch.search(all, "support")
        assertEquals(listOf(jose), support.people)
        assertEquals(listOf(queue), support.groups)
        assertEquals(listOf(dana), CompanySearch.search(all, "100").people.take(1))
        assertEquals(listOf(dana), CompanySearch.search(all, "(555) 201").people)
        assertTrue(CompanySearch.search(all, "zzz").isEmpty)
    }

    @Test fun theViewModelFollowsTheDirectoryAndTheQuery() {
        val directory = MutableStateFlow(DirectoryState())
        val model = CompanyViewModel(directory)
        assertFalse(model.state.value.available)
        directory.value = DirectoryState(available = true, snapshot = DirectorySnapshot("v1", all))
        assertTrue(model.state.value.available)
        assertEquals(2, model.state.value.results.people.size)
        model.search("dana")
        assertEquals("dana", model.state.value.query)
        assertEquals(listOf(dana), model.state.value.results.people)
        assertTrue(model.state.value.results.groups.isEmpty())
        // The PBX lost the route: nothing to offer.
        directory.value = DirectoryState()
        assertFalse(model.state.value.available)
    }

    // ── Your photo ─────────────────────────────────────────────────────

    private class FakeActions(var failure: Exception? = null) : MyPhotoActions {
        val calls = mutableListOf<String>()
        override fun upload(bytes: ByteArray, contentType: String) {
            calls += "upload ${bytes.size} $contentType"
            failure?.let { throw it }
        }
        override fun remove() {
            calls += "remove"
            failure?.let { throw it }
        }
    }

    @Test fun setsAndRemovesThePhoto() {
        val actions = FakeActions()
        val model = MyPhotoViewModel(actions, dispatcher)
        model.set { PreparedPhoto(ByteArray(3), "image/jpeg") }
        model.remove()
        assertEquals(listOf("upload 3 image/jpeg", "remove"), actions.calls)
        assertFalse(model.state.value.busy)
        assertNull(model.state.value.error)
    }

    @Test fun explainsRefusals() {
        val actions = FakeActions(PbxApiClient.HttpException(413, "too large"))
        val model = MyPhotoViewModel(actions, dispatcher)
        model.set { PreparedPhoto(ByteArray(1), "image/jpeg") }
        assertEquals(PhotoError.TOO_LARGE, model.state.value.error)
        model.dismissError()
        assertNull(model.state.value.error)
        actions.failure = PbxApiClient.HttpException(422, "not an image")
        model.set { PreparedPhoto(ByteArray(1), "image/jpeg") }
        assertEquals(PhotoError.NOT_AN_IMAGE, model.state.value.error)
        actions.failure = java.io.IOException("offline")
        model.remove()
        assertEquals(PhotoError.FAILED, model.state.value.error)
        model.set { null }
        assertEquals(PhotoError.UNREADABLE, model.state.value.error)
    }

    @Test fun aPbxWithoutThePhotoRouteHidesTheRow() {
        val model = MyPhotoViewModel(FakeActions(PbxApiClient.HttpException(404, "")), dispatcher)
        model.remove()
        assertTrue(model.state.value.unsupported)
        assertNull(model.state.value.error)
    }

    @Test fun yourPhotoShowsOnlyWithADirectory() {
        val signedIn = SettingsInputs(signedIn = true)
        assertFalse(SettingsRow.YOUR_PHOTO in SettingsLayout.rows(SettingsGroup.ACCOUNT, signedIn))
        assertEquals(
            SettingsRow.YOUR_PHOTO,
            SettingsLayout.rows(SettingsGroup.ACCOUNT, signedIn.copy(directoryAvailable = true))[1],
        )
        assertFalse(SettingsRow.YOUR_PHOTO in SettingsLayout.rows(SettingsGroup.ACCOUNT, SettingsInputs(signedIn = false, directoryAvailable = true)))
    }

    @Test fun resizesOnlyDown() {
        assertEquals(1024 to 768, PhotoResize.targetSize(4032, 3024, 1024))
        assertEquals(768 to 1024, PhotoResize.targetSize(3024, 4032, 1024))
        assertEquals(500 to 400, PhotoResize.targetSize(500, 400, 1024))
    }
}
