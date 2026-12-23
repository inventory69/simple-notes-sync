package dev.dettmer.simplenotes.sync

import android.webkit.MimeTypeMap
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.storage.AssetStore
import dev.dettmer.simplenotes.storage.FolderStore
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Bilder, die nur Notizen aus nur lokalen Ordnern oder auf dem Server gelöschte zeigen, gehören nicht auf den Server. */
class LocalOnlyAssetSyncTest {
    private lateinit var h: SyncHarness

    @Before fun setup() {
        h = SyncHarness()
        h.enableMigration()
        mockkStatic(MimeTypeMap::class)
        every { MimeTypeMap.getSingleton() } returns mockk { every { getMimeTypeFromExtension(any()) } returns "image/png" }
        FolderStore(h.context).setLocalOnly("private", true)
    }

    @After fun close() = h.close()

    private suspend fun TestScope.sync() = assertTrue(h.service(UnconfinedTestDispatcher(testScheduler)).syncNotes(null).isSuccess)

    private fun assetStore() = AssetStore(h.context, freeBytes = { Long.MAX_VALUE / 2 })

    private suspend fun image(content: String) = assetStore().saveAsset(content.toByteArray(), "png")

    private suspend fun note(image: String, folder: String? = null, status: SyncStatus = SyncStatus.LOCAL_ONLY) =
        Note(title = image, content = "![](.assets/$image)", deviceId = "test", folderName = folder, syncStatus = status)
            .also { h.storage.saveNote(it) }

    @Test fun `images of notes that stay on this device are not uploaded`() = runTest {
        // Auf einem frisch angelegten Ordner gilt eine gelöschte Notiz wieder als neu.
        sync()
        val (private, gone) = listOf("private", "gone").map { image(it) }
        val (both, shared) = listOf("both", "shared").map { image(it) }
        note(private, "private")
        note(gone, status = SyncStatus.DELETED_ON_SERVER)
        note(both, "private")
        note(both)
        note(shared, "work")

        sync()

        val uploaded = listOf(private, gone, both, shared).filter { h.dav.exists("/notes-assets/$it") }
        assertEquals(listOf(both, shared), uploaded)
        assertTrue(listOf(private, gone, both, shared).all { assetStore().getAssetFile(it).isFile })
    }

    @Test fun `an image uploaded earlier leaves the server but not this device`() = runTest {
        val image = image("private")
        note(image, "private")
        note(image("shared"))
        h.dav.clockAheadMs = -2 * AssetGc.GRACE_PERIOD_MS
        h.dav.putFile("/notes-assets/$image", "private")
        assertTrue(assetStore().getAssetFile(image).setLastModified(System.currentTimeMillis() - 2 * AssetGc.GRACE_PERIOD_MS))

        sync()

        assertFalse(h.dav.exists("/notes-assets/$image"))
        assertTrue(assetStore().getAssetFile(image).isFile)
    }

    /** „Auf Server behalten“: Was die dortigen Notizen zeigen, weiß dieses Gerät nicht. */
    @Test fun `an image stays on the server while it keeps notes of the folder`() = runTest {
        val image = image("private")
        note(image, "private")
        note(image("shared"))
        h.dav.clockAheadMs = -2 * AssetGc.GRACE_PERIOD_MS
        h.dav.putFile("/notes-assets/$image", "private")
        val kept = Note(title = "kept", content = "![](.assets/$image)", deviceId = "tablet", syncStatus = SyncStatus.SYNCED)
        h.dav.putFile("/notes/private/${kept.id}.json", kept.toJson())

        sync()

        assertTrue(h.dav.exists("/notes-assets/$image"))
    }

    /** Fehlt das Bild hier noch, ist die Datei auf dem Server die einzige. */
    @Test fun `an image missing here is fetched and not removed`() = runTest {
        val image = image("private")
        assertTrue(assetStore().deleteAsset(image))
        note(image, "private")
        note(image("shared"))
        h.dav.clockAheadMs = -2 * AssetGc.GRACE_PERIOD_MS
        h.dav.putFile("/notes-assets/$image", "private")
        h.dav.respond("/notes-assets/$image", 503, method = "GET")

        sync()

        assertTrue(h.dav.exists("/notes-assets/$image"))
    }
}
