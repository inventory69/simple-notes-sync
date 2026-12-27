package dev.dettmer.simplenotes.sync

import android.content.SharedPreferences
import dev.dettmer.simplenotes.utils.Constants
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * 🆕 v2.0.0: Extracted from WebDavSyncService (Commit 17).
 * Constructs WebDAV server URLs for notes and markdown folders.
 *
 * Reads the configured sync folder name from SharedPreferences on each call
 * so it always reflects the current user setting without caching.
 */
class SyncUrlBuilder(private val prefs: SharedPreferences) {
    companion object {
        internal const val MARKDOWN_SUFFIX = "-md"
        internal const val ASSETS_SUFFIX = "-assets"
        internal const val E2EE_SUFFIX = "-e2ee"

        internal fun encodeSegment(segment: String): String =
            java.net.URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
    }

    /**
     * Returns the configured server URL, or null if not set.
     *
     * 🔧 Kanonisiert den gespeicherten Wert über OkHttps `HttpUrl`: der kommt aus einem Textfeld
     * und darf rohe Sonderzeichen im Pfad enthalten — etwa das Leerzeichen in
     * `.../Userstore/Max Mustermann/notes/` (OX App Suite legt den Userstore unter dem Klarnamen
     * an). OkHttp kodiert das beim Request selbst, `java.net.URI` in [dev.dettmer.simplenotes.sync
     * .webdav.groupByFolder] wirft dagegen `URISyntaxException` und ließ den kompletten Sync
     * scheitern. Nach dem Encoding liefert `URI(url).path` denselben dekodierten Pfad, gegen den
     * die PROPFIND-hrefs verglichen werden.
     *
     * Unparsbare Werte (z. B. der Platzhalter `https://`) gehen unverändert zurück — die
     * bestehenden Leer-Prüfungen der Aufrufer greifen wie bisher.
     */
    fun getServerUrl(): String? {
        val raw = prefs.getString(Constants.KEY_SERVER_URL, null) ?: return null
        return raw.toHttpUrlOrNull()?.toString() ?: raw
    }

    /**
     * Constructs the notes folder URL from the base server URL.
     *
     * Examples:
     * - http://server:8080/ → http://server:8080/notes/
     * - http://server:8080/notes/ → http://server:8080/notes/
     * - http://server:8080/notes → http://server:8080/notes/
     * - http://server:8080/my-path/ → http://server:8080/my-path/notes/
     *
     * @param baseUrl Base server URL
     * @return Notes folder URL (with trailing slash)
     */
    fun getNotesUrl(baseUrl: String): String =
        if (e2eeLayout) siblingUrl(baseUrl, E2EE_SUFFIX) else plainNotesUrl(baseUrl)

    /**
     * 🆕 v2.27.0 (E2EE-Slice 3): Flaches Layout in `<sf>-e2ee/`. Ordner stehen nur im Notiz-Body, nicht im Pfad.
     * Plan: `project-docs/simple-notes-sync/e2ee/slice-3.md`.
     *
     * 🆕 v2.28.0 (Slice 4): An, solange dieses Gerät das aktuelle Ziel verschlüsselt, also die gemerkte Marker-URL
     * die des Ziels ist. Nach einem Wechsel von Server oder Ordner gilt das Klartext-Layout. Ob der Schlüssel da ist,
     * entscheidet [dev.dettmer.simplenotes.crypto.E2eeState], nicht das Layout.
     *
     * Bei jedem Aufruf frisch aus den Prefs wie der Ordnername. Gesetzt wird es unter dem Sync-Lock.
     */
    val e2eeLayout: Boolean
        get() = prefs.getString(Constants.KEY_E2EE_LAYOUT_MARKER, null)
            ?.let { it == getServerUrl()?.let(::getE2eeMarkerUrl) } == true

    /** Markdown-Spiegel: im E2EE-Layout hart aus, sonst läge jede Notiz daneben lesbar in `<sf>-md/`. */
    val markdownExportEnabled: Boolean
        get() = !e2eeLayout && prefs.getBoolean(Constants.KEY_MARKDOWN_EXPORT, false)

    val markdownImportEnabled: Boolean
        get() = !e2eeLayout && prefs.getBoolean(Constants.KEY_MARKDOWN_AUTO_IMPORT, false)

    /** Ordner einer Notiz auf dem Server: im E2EE-Layout immer die Wurzel. */
    fun serverFolder(folderName: String?): String? = folderName.takeUnless { e2eeLayout }

    /** `<sf>/` ohne Layout. Darauf setzen alle Geschwister auf, sonst wanderten Marker und Bilder mit. */
    internal fun plainNotesUrl(baseUrl: String): String {
        val folderName = folderName()
        val normalized = baseUrl.trimEnd('/')
        return if (normalized.endsWith("/$folderName")) {
            "$normalized/"
        } else {
            "$normalized/$folderName/"
        }
    }

    /**
     * Constructs the markdown folder URL based on the notes folder URL.
     *
     * Examples:
     * - http://server:8080/ → http://server:8080/notes-md/
     * - http://server:8080/notes/ → http://server:8080/notes-md/
     * - http://server:8080/my-path/ → http://server:8080/my-path/notes-md/
     *
     * @param baseUrl Base server URL
     * @return Markdown folder URL (with trailing slash)
     */
    fun getMarkdownUrl(baseUrl: String): String = siblingUrl(baseUrl, MARKDOWN_SUFFIX)

    /**
     * 🆕 v2.7.0 (Folders): URL eines JSON-Ordners. folderName == null → identisch zu getNotesUrl.
     * Das Pfadsegment wird URL-enkodiert (Leerzeichen → %20 usw.). Im E2EE-Layout immer getNotesUrl.
     */
    fun getNotesFolderUrl(baseUrl: String, folderName: String?): String {
        return if (e2eeLayout) encryptedNotesUrl(baseUrl) else plainFolderUrl(baseUrl, folderName)
    }

    internal fun plainFolderUrl(baseUrl: String, folder: String?): String {
        val base = plainNotesUrl(baseUrl)
        return if (folder.isNullOrEmpty()) base else base + encodeSegment(folder) + "/"
    }

    /**
     * 🆕 v2.7.0 (Folders): URL eines Markdown-Ordners (nested mirror).
     * Robust gebaut: Folder-Segment NACH der berechneten md-Basis angehängt — kein String-replace
     * auf "/notes", damit ein Ordner namens "notes" den Pfad nicht korrumpiert.
     */
    fun getMarkdownFolderUrl(baseUrl: String, folderName: String?): String {
        val base = getMarkdownUrl(baseUrl)
        if (folderName.isNullOrEmpty()) return base
        return base.trimEnd('/') + "/" + encodeSegment(folderName) + "/"
    }

    /**
     * 🐛 #211: URL einer Datei im Markdown-Ordner, [fileName] unkodiert und mit `.md`. Notiztitel und Namen aus einem
     * Listing nur hierüber in eine URL setzen: Unkodiert endet sie am ersten `#`, und aus `DELETE …/#test.md` wird
     * `DELETE …/`, der ganze Ordner.
     */
    fun getMarkdownFileUrl(baseUrl: String, folderName: String?, fileName: String): String =
        getMarkdownFolderUrl(baseUrl, folderName) + encodeSegment(fileName)

    /**
     * 🆕 Bild-Attachments: Geschwister-Ordner `<syncFolder>-assets/` (flach), analog zu
     * [getMarkdownUrl]. Bewusst NICHT `.assets/` im Notiz-Baum — jedes Unterverzeichnis
     * dort würde von bereits ausgelieferten Clients (Subdir-Scan) als Notiz-Ordner gelesen.
     */
    fun getAssetsUrl(baseUrl: String): String =
        siblingUrl(baseUrl, if (e2eeLayout) E2EE_SUFFIX + ASSETS_SUFFIX else ASSETS_SUFFIX)

    /** 🆕 v2.20.0 (E2EE-Slice 1): Markierungsdatei eines verschlüsselten Sync-Ordners, siehe [E2eeGate]. */
    fun getE2eeMarkerUrl(baseUrl: String): String = encryptedNotesUrl(baseUrl) + "e2ee.json"

    internal fun encryptedNotesUrl(baseUrl: String) = siblingUrl(baseUrl, E2EE_SUFFIX)

    internal fun encryptedAssetsUrl(baseUrl: String) = siblingUrl(baseUrl, E2EE_SUFFIX + ASSETS_SUFFIX)

    internal fun plainAssetsUrl(baseUrl: String) = siblingUrl(baseUrl, ASSETS_SUFFIX)

    /** URL einer einzelnen Asset-Datei im Geschwister-Ordner (flach, keine Unterordner). */
    fun getAssetUrl(baseUrl: String, assetName: String): String =
        getAssetsUrl(baseUrl) + encodeSegment(assetName)

    /**
     * Geschwister-Ordner der Notes-URL: `<base>/<folder>/` → `<base>/<folder><suffix>/`.
     *
     * 🐛 #150: Vorher `notesUrl.replace("/$folderName", "/$folderName$suffix")`. `replace` trifft
     * **jedes** Vorkommen — bei `https://notes.example.com/notes/` also auch das `/notes` hinter
     * `https:/`. Heraus kam `https://notes-md.example.com/notes-md/`: eine nie konfigurierte
     * Subdomain. TLS scheiterte (fremdes Zertifikat), MD-Export und Assets blieben still leer,
     * und die Basic-Auth-Credentials gingen an einen fremden Host. Derselbe Fehler traf jeden
     * Basispfad, der den Ordnernamen enthält (`/notes-archive/` → `/notes-md-archive/`).
     *
     * [plainNotesUrl] endet per Konstruktion auf dem Ordnernamen — das Suffix wird deshalb nur
     * angehängt, nie irgendwo ersetzt. Bewusst nicht [getNotesUrl]: im E2EE-Layout läge der Marker
     * sonst in `<sf>-e2ee-e2ee/`.
     */
    private fun siblingUrl(baseUrl: String, suffix: String): String =
        plainNotesUrl(baseUrl).trimEnd('/') + suffix + "/"

    /** Leerer Ordnername (z. B. aus einem alten Backup) fiele sonst auf `<base>-md/` zurück. */
    fun folderName(): String =
        prefs.getString(Constants.KEY_SYNC_FOLDER_NAME, Constants.DEFAULT_SYNC_FOLDER_NAME)
            ?.takeIf { it.isNotEmpty() }
            ?: Constants.DEFAULT_SYNC_FOLDER_NAME
}
