package dev.dettmer.simplenotes.sync

import android.content.Context
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.FakeSharedPreferences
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PendingServerDeletionsTest {
    private lateinit var tmpDir: File
    private lateinit var store: PendingServerDeletions
    private val prefs = FakeSharedPreferences()
    private var now = 1_000_000L

    @Before fun setUp() {
        tmpDir = Files.createTempDirectory("pending-del-test").toFile()
        val context = mockk<Context> {
            every { filesDir } returns tmpDir
            every { getSharedPreferences(any(), any()) } returns prefs
        }
        prefs.edit()
            .putString(Constants.KEY_SERVER_URL, "https://dav.example/")
            .putString(Constants.KEY_SYNC_FOLDER_NAME, "notes")
            .apply()
        store = PendingServerDeletions(context, nowMs = { now })
    }

    private fun switchFolder(name: String) = prefs.edit().putString(Constants.KEY_SYNC_FOLDER_NAME, name).apply()

    @After fun tearDown() {
        tmpDir.deleteRecursively()
    }

    @Test fun `parallel adds through separate instances lose nothing`() = runBlocking {
        val context = mockk<Context> {
            every { filesDir } returns tmpDir
            every { getSharedPreferences(any(), any()) } returns prefs
        }
        // Liste, Papierkorb und Sync-Worker legen je eine eigene Instanz an.
        (1..40).map { i ->
            launch(Dispatchers.IO) {
                PendingServerDeletions(context).add(listOf(PendingServerDeletions.PendingDeletion("id$i")))
            }
        }.joinAll()

        assertEquals(40, store.getAll().size)
    }

    @Test fun `add and getAll preserves folderName`() = runBlocking {
        store.add(
            listOf(
                PendingServerDeletions.PendingDeletion("id1", "Rezepte"),
                PendingServerDeletions.PendingDeletion("id2", null)
            )
        )
        val all = store.getAll().associateBy { it.id }
        assertEquals("Rezepte", all["id1"]!!.folderName)
        assertNull(all["id2"]!!.folderName)
    }

    @Test fun `remove drops only the given entries`() = runBlocking {
        store.add(
            listOf(
                PendingServerDeletions.PendingDeletion("id1", "A"),
                PendingServerDeletions.PendingDeletion("id2", "B")
            )
        )
        store.remove(store.getAll().filter { it.id == "id1" })
        assertEquals(listOf("id2"), store.getAll().map { it.id })
    }

    @Test fun `legacy string array format reads as null folder`() = runBlocking {
        File(tmpDir, PendingServerDeletions.FILENAME).writeText("""["legacy-1","legacy-2"]""")
        val all = store.getAll()
        assertEquals(2, all.size)
        assertNull(all.first().folderName)
        assertEquals(setOf("legacy-1", "legacy-2"), all.map { it.id }.toSet())
    }

    @Test fun `isMove defaults to false and roundtrips`() = runBlocking {
        store.add(
            listOf(
                PendingServerDeletions.PendingDeletion("mv", "A", isMove = true),
                PendingServerDeletions.PendingDeletion("del", "B")
            )
        )
        val all = store.getAll().associateBy { it.id }
        assertEquals(true, all["mv"]!!.isMove)
        assertEquals(false, all["del"]!!.isMove)
    }

    @Test fun `legacy entries read as non-move`() = runBlocking {
        File(tmpDir, PendingServerDeletions.FILENAME)
            .writeText("""[{"id":"old","folderName":"A"}]""")
        assertEquals(false, store.getAll().first().isMove)
    }

    @Test fun `real delete wins over move on id collision`() = runBlocking {
        store.add(listOf(PendingServerDeletions.PendingDeletion("x", "A", isMove = true)))
        store.add(listOf(PendingServerDeletions.PendingDeletion("x", "A", isMove = false)))
        val entries = store.getAll().filter { it.id == "x" }
        assertEquals(1, entries.size)
        assertEquals(false, entries.first().isMove)
    }

    @Test fun `real delete wins over move within a single add`() = runBlocking {
        store.add(
            listOf(
                PendingServerDeletions.PendingDeletion("x", "A", isMove = true),
                PendingServerDeletions.PendingDeletion("x", "A", isMove = false)
            )
        )
        val entries = store.getAll().filter { it.id == "x" }
        assertEquals(1, entries.size)
        assertEquals(false, entries.first().isMove)
    }

    @Test fun `each server path keeps its entry and a real delete covers all of them`() = runBlocking {
        store.add(listOf(PendingServerDeletions.PendingDeletion("x", "A", isMove = true)))
        store.add(listOf(PendingServerDeletions.PendingDeletion("x", "B", isMove = true)))
        assertEquals(listOf("A" to true, "B" to true), store.getAll().map { it.folderName to it.isMove })

        store.add(listOf(PendingServerDeletions.PendingDeletion("x", null)))

        assertEquals(listOf("A" to false, "B" to false, null to false), store.getAll().map { it.folderName to it.isMove })
    }

    @Test fun `an entry that changed while the sync ran stays queued`() = runBlocking {
        store.add(listOf(PendingServerDeletions.PendingDeletion("x", "A", isMove = true)))
        val processed = store.getForCurrentTarget()
        store.add(listOf(PendingServerDeletions.PendingDeletion("x", null)))

        store.remove(processed)

        assertEquals(listOf("A", null), store.getAll().map { it.folderName })
    }

    @Test fun `add tags the current target and time`() = runBlocking {
        store.add(listOf(PendingServerDeletions.PendingDeletion("id1", "A")))
        val entry = store.getAll().single()
        assertEquals("https://dav.example/notes/", entry.target)
        assertEquals(now, entry.queuedAt)
    }

    @Test fun `entries of another target wait and come back`() = runBlocking {
        store.add(listOf(PendingServerDeletions.PendingDeletion("id1")))
        switchFolder("other")
        assertEquals(emptyList<PendingServerDeletions.PendingDeletion>(), store.getForCurrentTarget())
        assertEquals(1, store.getAll().size)

        switchFolder("notes")
        assertEquals(listOf("id1"), store.getForCurrentTarget().map { it.id })
    }

    @Test fun `legacy entries are pinned to the target active on first load`() = runBlocking {
        File(tmpDir, PendingServerDeletions.FILENAME).writeText("""[{"id":"old","folderName":"A"}]""")
        assertEquals(listOf("old"), store.getForCurrentTarget().map { it.id })

        switchFolder("other")
        assertEquals(emptyList<PendingServerDeletions.PendingDeletion>(), store.getForCurrentTarget())
    }

    @Test fun `foreign entries expire after the trash retention, current ones never`() = runBlocking {
        store.add(listOf(PendingServerDeletions.PendingDeletion("foreign")))
        switchFolder("other")
        store.add(listOf(PendingServerDeletions.PendingDeletion("mine")))

        now += Constants.TRASH_RETENTION_MS
        assertEquals(listOf("mine"), store.getAll().map { it.id })
    }

    @Test fun `same id for two targets - removing for the current one keeps the other`() = runBlocking {
        store.add(listOf(PendingServerDeletions.PendingDeletion("x")))
        switchFolder("other")
        store.add(listOf(PendingServerDeletions.PendingDeletion("x")))
        assertEquals(2, store.getAll().size)

        store.remove(store.getForCurrentTarget())
        assertEquals(listOf("https://dav.example/notes/"), store.getAll().map { it.target })
    }

    private suspend fun etags() = store.getAll().associate { it.folderName to it.etag }

    @Test fun `a move remembers the version it replaced until it is forgotten`() = runBlocking {
        fun move(folder: String, etag: String? = null) = PendingServerDeletions.PendingDeletion("x", folder, isMove = true, etag = etag)
        store.add(listOf(move("A"), move("B")))
        store.rememberReplaced(listOf(ServerCopy("x", "A", "\"1\"", 0L), ServerCopy("y", "B", "\"9\"", 0L)))
        assertEquals(mapOf("A" to "\"1\"", "B" to null), etags())

        store.add(listOf(move("A"))) // noch einmal verschoben, der alte Platz ist derselbe
        assertEquals("\"1\"", etags()["A"])
        store.rememberReplaced(listOf(ServerCopy("x", "A", "\"2\"", 0L)))
        assertEquals("\"2\"", etags()["A"])
        store.add(listOf(move("A", etag = "\"3\"")))
        assertEquals("\"3\"", etags()["A"])

        store.forgetReplaced("x")
        assertEquals(mapOf("A" to null, "B" to null), etags())
    }

    @Test fun `a real delete does not depend on the replaced version`() = runBlocking {
        store.add(listOf(PendingServerDeletions.PendingDeletion("x", "A", isMove = true, etag = "\"1\"")))
        store.add(listOf(PendingServerDeletions.PendingDeletion("x", "B")))
        store.rememberReplaced(listOf(ServerCopy("x", "A", "\"1\"", 0L)))

        assertEquals(mapOf("A" to null, "B" to null), etags())
        assertTrue(store.getAll().none { it.isMove })
    }

    // Liste, Papierkorb und Verschieben rufen die Queue ohne Fehlerbehandlung auf. Streng liest nur die Migration.
    @Test fun `unsafe paths and broken files never fail the caller`() = runBlocking {
        store.add(listOf(PendingServerDeletions.PendingDeletion("a/b"), PendingServerDeletions.PendingDeletion("note.v2", "Ordner")))
        assertEquals(listOf("note.v2"), store.getAll().map { it.id })

        val file = File(tmpDir, PendingServerDeletions.FILENAME)
        file.writeText("""[{"id":"../x"},{"id":"ok"}]""")
        val context = mockk<Context> {
            every { filesDir } returns tmpDir
            every { getSharedPreferences(any(), any()) } returns prefs
        }
        assertTrue(runCatching { PendingServerDeletions(context, strict = true).getAll() }.isFailure)
        assertEquals(listOf("ok"), store.getForCurrentTarget().map { it.id })

        file.writeText("{")
        assertTrue(store.getAll().isEmpty())
        store.add(listOf(PendingServerDeletions.PendingDeletion("next")))
        assertEquals(listOf("next"), store.getAll().map { it.id })
    }
}
