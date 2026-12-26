package dev.dettmer.simplenotes.noteimport

import dev.dettmer.simplenotes.sync.SyncHarness
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** #211: Datei- und Ordnernamen vom Server standen unkodiert in der URL. Mit `#` oder `%` fehlte die Datei beim Import. */
@OptIn(ExperimentalCoroutinesApi::class)
class NotesImportWizardWebDavTest {
    @Test fun `files and folders with special characters are imported`() = runTest {
        val h = SyncHarness()
        try {
            val files = mapOf(
                "abc%20%231.txt" to "abc #1.txt",
                "50%2541.txt" to "50%41.txt",
                "job%231/M%C3%BCller%20(1).txt" to "job#1/Müller (1).txt",
                "job%231/%23.txt" to "job#1/#.txt"
            )
            files.forEach { (path, name) -> h.dav.putFile("/import/$path", "Text von $name") }
            val wizard = NotesImportWizard(h.storage, h.context)
            val webdav = checkNotNull(h.service(UnconfinedTestDispatcher(testScheduler)).getOrCreateWebDavClient())

            val found = wizard.scanWebDavFolder(webdav, h.server.url("/import/").toString())
            assertEquals(files.values.toSet(), found.map { it.name }.toSet())

            found.forEach { wizard.importFile(it) }
            assertEquals(files.values.map { "Text von $it" }.toSet(), h.storage.loadAllNotes().map { it.content }.toSet())
        } finally {
            h.close()
        }
    }
}
