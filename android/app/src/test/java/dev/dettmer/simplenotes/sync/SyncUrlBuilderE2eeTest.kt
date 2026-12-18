package dev.dettmer.simplenotes.sync

import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.FakeSharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** E2EE-Slice 3: flaches Layout in `<sf>-e2ee/`, Geschwister setzen auf `<sf>` ohne Layout auf. */
class SyncUrlBuilderE2eeTest {
    private val prefs = FakeSharedPreferences().apply {
        edit().putString(Constants.KEY_SYNC_FOLDER_NAME, "notes").apply()
    }
    private val builder = SyncUrlBuilder(prefs)

    /** Das Flag gilt für das Ziel, dessen Marker-URL es trägt (Slice 4). */
    private fun layout(on: Boolean) = prefs.edit()
        .putString(Constants.KEY_SERVER_URL, "http://s:8080/")
        .putString(Constants.KEY_E2EE_LAYOUT_MARKER, if (on) "http://s:8080/notes-e2ee/e2ee.json" else null)
        .apply()

    @Test fun `the flat layout ends with a change of server or sync folder`() {
        layout(true)
        assertEquals(true, builder.e2eeLayout)

        prefs.edit().putString(Constants.KEY_SYNC_FOLDER_NAME, "work").apply()
        assertFalse(builder.e2eeLayout)
        assertEquals("http://s:8080/work/", builder.getNotesUrl("http://s:8080/"))

        prefs.edit().putString(Constants.KEY_SYNC_FOLDER_NAME, "notes").putString(Constants.KEY_SERVER_URL, "http://other/").apply()
        assertFalse(builder.e2eeLayout)
    }

    @Test fun `flat layout puts notes and every folder into the e2ee folder`() {
        layout(true)

        assertEquals("http://s:8080/notes-e2ee/", builder.getNotesUrl("http://s:8080/"))
        assertEquals("http://s:8080/notes-e2ee/", builder.getNotesUrl("http://s:8080/notes/"))
        assertEquals("http://s:8080/notes-e2ee/", builder.getNotesFolderUrl("http://s:8080/", "Rezepte"))
        assertEquals("http://s:8080/notes-e2ee/", builder.getNotesFolderUrl("http://s:8080/", null))
    }

    /** #150 war ein `replace`, das auch `/notes` im Hostnamen traf. Hier kommt das Suffix zweimal dran. */
    @Test fun `siblings append to the plain folder only, never to the host`() {
        layout(true)

        assertEquals("https://notes.example.com/notes-e2ee/", builder.getNotesUrl("https://notes.example.com/"))
        assertEquals("https://notes.example.com/notes-e2ee-assets/", builder.getAssetsUrl("https://notes.example.com/"))
        assertEquals(
            "https://notes.example.com/notes-e2ee-assets/a.png",
            builder.getAssetUrl("https://notes.example.com/notes", "a.png")
        )
        assertEquals("http://s:8080/notes-archive/notes-e2ee/", builder.getNotesUrl("http://s:8080/notes-archive/"))
    }

    @Test fun `marker url is the same in both layouts`() {
        for (base in listOf("http://s:8080/", "http://s:8080/notes", "https://notes.example.com/")) {
            layout(false)
            val plain = builder.getE2eeMarkerUrl(base)
            layout(true)
            assertEquals(base, plain, builder.getE2eeMarkerUrl(base))
        }
        assertEquals("http://s:8080/notes-e2ee/e2ee.json", builder.getE2eeMarkerUrl("http://s:8080/"))
    }

    @Test fun `plain layout is unchanged`() {
        layout(false)

        assertEquals("http://s:8080/notes/", builder.getNotesUrl("http://s:8080/"))
        assertEquals("http://s:8080/notes/Rezepte/", builder.getNotesFolderUrl("http://s:8080/", "Rezepte"))
        assertEquals("http://s:8080/notes-assets/", builder.getAssetsUrl("http://s:8080/"))
        assertEquals("Rezepte", builder.serverFolder("Rezepte"))
    }

    @Test fun `markdown is off in the flat layout even when enabled`() {
        prefs.edit()
            .putBoolean(Constants.KEY_MARKDOWN_EXPORT, true)
            .putBoolean(Constants.KEY_MARKDOWN_AUTO_IMPORT, true)
            .apply()
        layout(true)

        assertFalse(builder.markdownExportEnabled)
        assertFalse(builder.markdownImportEnabled)
    }
}
