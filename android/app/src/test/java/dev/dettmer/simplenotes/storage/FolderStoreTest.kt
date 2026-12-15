package dev.dettmer.simplenotes.storage

import android.content.Context
import android.content.SharedPreferences
import dev.dettmer.simplenotes.models.Folder
import dev.dettmer.simplenotes.models.Note
import io.mockk.every
import io.mockk.mockk
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class FolderStoreTest {
    private lateinit var tmpDir: File
    private lateinit var store: FolderStore
    private lateinit var prefs: SharedPreferences

    @Before fun setUp() {
        tmpDir = Files.createTempDirectory("folderstore-test").toFile()
        prefs = mockk<SharedPreferences>(relaxed = true) {
            every { edit() } returns mockk(relaxed = true)
        }
        val context = mockk<Context> {
            every { filesDir } returns tmpDir
            every { getSharedPreferences(any(), any()) } returns prefs
        }
        store = FolderStore(context)
    }

    @After fun tearDown() {
        tmpDir.deleteRecursively()
    }

    @Test fun `parallel adds through separate instances lose nothing`() = runBlocking {
        val context = mockk<Context> {
            every { filesDir } returns tmpDir
            every { getSharedPreferences(any(), any()) } returns prefs
        }
        // Liste, Editor und Sync-Worker legen je eine eigene Instanz an.
        (1..40).map { i -> launch(Dispatchers.IO) { FolderStore(context).addFolder("Folder$i") } }.joinAll()

        assertEquals(40, store.loadFolders(emptyList()).size)
    }

    @Test fun `add and load deduplicates case-insensitively`() = runBlocking {
        store.addFolder("Rezepte")
        store.addFolder("rezepte")
        store.addFolder("Arbeit")
        val folders = store.load()
        assertEquals(2, folders.size)
        assertTrue(folders.any { it.equals("Rezepte", ignoreCase = true) })
        assertTrue(folders.contains("Arbeit"))
    }

    @Test fun `addFolders bulk merges new only`() = runBlocking {
        store.addFolder("A")
        store.addFolders(listOf("A", "B", "C"))
        assertEquals(setOf("A", "B", "C"), store.load().toSet())
    }

    @Test fun `addFolders does not overwrite existing color`() = runBlocking {
        store.addFolder("A")
        store.setColor("A", "#FF0000")
        // addFolders should not touch existing entry
        store.addFolders(listOf("A"))
        val meta = store.loadMeta().first { it.name == "A" }
        assertEquals("#FF0000", meta.color)
    }

    @Test fun `deleteFolder creates tombstone`() = runBlocking {
        store.addFolders(listOf("A", "B"))
        store.deleteFolder("A")
        // load() hides tombstones
        assertEquals(listOf("B"), store.load())
        // loadMeta() shows tombstone
        val meta = store.loadMeta()
        val aEntry = meta.first { it.name.equals("A", ignoreCase = true) }
        assertTrue(aEntry.deleted)
    }

    @Test fun `setColor stores color and updatedAt`() = runBlocking {
        store.addFolder("Foo")
        store.setColor("Foo", "#123456")
        val folders = store.loadFolders(emptyList())
        val foo = folders.first { it.name == "Foo" }
        assertEquals("#123456", foo.color)
    }

    @Test fun `loadFolders returns color`() = runBlocking {
        store.addFolder("Colored")
        store.setColor("Colored", "#AABBCC")
        val result = store.loadFolders(emptyList())
        assertEquals("#AABBCC", result.first().color)
    }

    @Test fun `rename tombstones old and creates new with old color`() = runBlocking {
        store.addFolder("Old")
        store.setColor("Old", "#FF0000")
        store.rename("Old", "New")
        // Old is gone from visible list
        assertTrue(store.load().contains("New"))
        assertFalse(store.load().contains("Old"))
        // Old is tombstoned in meta
        val oldMeta = store.loadMeta().first { it.name.equals("Old", ignoreCase = true) }
        assertTrue(oldMeta.deleted)
        // New inherits color
        val newFolder = store.loadFolders(emptyList()).first { it.name == "New" }
        assertEquals("#FF0000", newFolder.color)
    }

    @Test fun `load corrupt json returns empty`() = runBlocking {
        File(tmpDir, FolderStore.FILE_NAME).writeText("{not json")
        assertTrue(store.load().isEmpty())
    }

    @Test fun `empty name is ignored`() = runBlocking {
        store.addFolder("   ")
        assertFalse(File(tmpDir, FolderStore.FILE_NAME).exists())
    }

    @Test fun `backward compat reads old string array format`() = runBlocking {
        // Write old format
        File(tmpDir, FolderStore.FILE_NAME).writeText("[\"Alpha\",\"Beta\"]")
        val folders = store.load()
        assertEquals(setOf("Alpha", "Beta"), folders.toSet())
        // Meta should have updatedAt=0
        val meta = store.loadMeta()
        assertTrue(meta.all { it.updatedAt == 0L })
    }

    @Test fun `loadMeta includes tombstones`() = runBlocking {
        store.addFolder("Keep")
        store.addFolder("Delete")
        store.deleteFolder("Delete")
        val meta = store.loadMeta()
        assertEquals(2, meta.size)
        assertTrue(meta.any { it.name == "Delete" && it.deleted })
        assertTrue(meta.any { it.name == "Keep" && !it.deleted })
    }

    @Test fun `setColor on unknown folder is no-op`() = runBlocking {
        store.setColor("NonExistent", "#000000")
        assertTrue(store.loadMeta().isEmpty())
    }

    @Test fun `addFolder reactivates tombstone`() = runBlocking {
        store.addFolder("A")
        store.deleteFolder("A")
        assertTrue(store.load().isEmpty())
        store.addFolder("A")
        assertEquals(listOf("A"), store.load())
        val meta = store.loadMeta().first { it.name == "A" }
        assertFalse(meta.deleted)
    }

    @Test fun `loadFolders returns null color when not set`() = runBlocking {
        store.addFolder("NoColor")
        val folder = store.loadFolders(emptyList()).first()
        assertNull(folder.color)
    }

    private fun noteIn(folder: String, trashedAt: Long? = null, archivedAt: Long? = null) =
        Note(title = "n", content = "x", deviceId = "test", folderName = folder, trashedAt = trashedAt, archivedAt = archivedAt)

    @Test fun `a deleted folder is shown as long as an active note is in it`() = runBlocking {
        store.addFolder("Weg")
        store.setColor("Weg", "#FF0000")
        store.deleteFolder("Weg")
        store.addFolder("B")

        assertEquals(
            listOf("B"),
            store.loadFolders(listOf(noteIn("B"), noteIn("Weg", trashedAt = 1), noteIn("Weg", archivedAt = 1))).map {
                it.name
            }
        )
        assertEquals(listOf(Folder("B"), Folder("Weg", "#FF0000")), store.loadFolders(listOf(noteIn("Weg"), noteIn("Weg"))))
        assertEquals("nur angezeigt, nicht wiederbelebt", listOf("B"), store.load())
    }

    // Die Ansichten filtern nach exakter Schreibweise, der Store kennt je Name nur eine.
    @Test fun `a note in a differently spelled folder is shown too`() = runBlocking {
        store.addFolder("Ideen")
        assertEquals(listOf("Ideen", "ideen"), store.loadFolders(listOf(noteIn("ideen"))).map { it.name })
    }

    @Test fun `coloring a deleted folder that still holds a note keeps it`() = runBlocking {
        store.addFolder("Weg")
        store.deleteFolder("Weg")

        store.setColor("Weg", "#FF0000")

        assertEquals(listOf(Folder("Weg", "#FF0000")), store.loadFolders(emptyList()))
    }

    @Test fun `clear removes folders and local-only markers`() = runBlocking {
        store.addFolders(listOf("A", "B"))
        store.setLocalOnly("A", true)
        assertTrue(store.load().isNotEmpty())

        store.clear()

        assertTrue(store.load().isEmpty())
        assertFalse(store.isLocalOnly("A"))
    }

    @Test fun `FolderMeta uses stable JSON wire keys`() {
        val json = com.google.gson.Gson().toJson(
            FolderMeta(name = "Arbeit", color = "#FF0000", updatedAt = 42L, deleted = true)
        )
        assertTrue(json.contains("\"name\""))
        assertTrue(json.contains("\"color\""))
        assertTrue(json.contains("\"updatedAt\""))
        assertTrue(json.contains("\"deleted\""))
    }
}
