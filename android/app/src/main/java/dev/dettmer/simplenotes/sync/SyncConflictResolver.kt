package dev.dettmer.simplenotes.sync

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dev.dettmer.simplenotes.crypto.E2eeCrypto
import dev.dettmer.simplenotes.crypto.E2eeState
import dev.dettmer.simplenotes.models.ChecklistNesting
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.storage.NotesStorage
import dev.dettmer.simplenotes.sync.PendingServerDeletions.PendingDeletion
import dev.dettmer.simplenotes.sync.webdav.WebDavClient
import dev.dettmer.simplenotes.sync.webdav.etagsMatch
import dev.dettmer.simplenotes.sync.webdav.isWebDavNotFound
import dev.dettmer.simplenotes.utils.ActivityLog
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.FolderNameValidator
import dev.dettmer.simplenotes.utils.Logger
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 🆕 v2.16.0: Auflösung eines Sync-Konflikts — die beiden Wege aus dem
 * [SyncStatus.CONFLICT]-Zustand heraus.
 *
 * Ohne diese Klasse ist eine markierte Notiz eine Sackgasse: Der Uploader nimmt nur
 * `LOCAL_ONLY` und `PENDING`, lädt sie also nie hoch, und der Downloader überschreibt sie
 * seit diesem Release ebenfalls nicht mehr. Sie bliebe für immer stehen — und ein simples
 * Weiter-Editieren hilft nicht, weil das `If-Match` beim Upload erneut auf `412` läuft.
 *
 * Der Nutzer kann sich die Server-Fassung vorher ansehen ([fetchServerVersion]), aber nicht
 * zeilenweise mergen: Der Desktop-Client bietet an derselben Stelle
 * `resolve_conflict(id, "keep_mine" | "use_server")`, und mehr braucht es für eine
 * persönliche Notiz-App nicht.
 */
class SyncConflictResolver(
    private val context: Context,
    private val storage: NotesStorage = NotesStorage(context),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    prefsOverride: SharedPreferences? = null,
    // Testeingriff: sonst baut der ConnectionManager den Client aus dem CredentialStore.
    private val webdavProvider: (() -> WebDavClient?)? = null,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val prefs: SharedPreferences = prefsOverride
        ?: context.getSharedPreferences(Constants.PREFS_NAME, Context.MODE_PRIVATE)

    private val connectionManager = ConnectionManager(context, prefs)
    private val urlBuilder = SyncUrlBuilder(prefs)
    private val eTagCache = ETagCache(prefs)

    /**
     * "Meine behalten": Die lokale Fassung gewinnt.
     *
     * Der gecachte ETag muss weg — er ist der Grund, warum der nächste Upload wieder auf `412`
     * liefe. Ohne ihn geht das PUT ohne Precondition raus und setzt die lokale Fassung
     * bewusst über die des Servers. Der Content-Hash muss mit, sonst hält der Uploader die
     * Notiz für unverändert und überspringt sie ([NoteUploader] Skip-Logik).
     *
     * `updatedAt` rückt auf jetzt, wie in der Desktop-App. War die eigene Bearbeitung die ältere, hielte
     * das andere Gerät sonst seine Fassung für die neuere und meldete denselben Konflikt noch einmal.
     * [Note.editedAt] bleibt stehen, der Text hat sich nicht geändert.
     *
     * 🆕 v2.28.0: Ging es nur um die Markdown-Kopie ([ETagCache.getHeldMd]), bleibt der ETag der JSON stehen: Hat sie
     * inzwischen jemand geändert, soll der Upload das merken. Der Export schreibt danach die Kopie neu.
     */
    suspend fun keepLocal(noteId: String): Boolean = WebDavSyncService.withSyncPaused {
        !E2eeGate.migrating(context) && keepLocalPaused(noteId)
    }

    private suspend fun keepLocalPaused(noteId: String): Boolean = withContext(ioDispatcher) {
        if (storage.loadNote(noteId) == null) return@withContext false
        PendingServerDeletions(context).forgetReplaced(noteId)
        if (eTagCache.getHeldMd(noteId) == null) {
            eTagCache.batchUpdate(mapOf("etag_json_$noteId" to null))
        } else {
            eTagCache.rejectHeldMd(noteId)
        }
        prefs.edit { remove("content_hash_$noteId") }
        // Erst die Caches leeren, dann PENDING: ein Sync dazwischen lädt sonst mit altem ETag hoch.
        val note = storage.updateNote(noteId) {
            it.copy(syncStatus = SyncStatus.PENDING, updatedAt = maxOf(clock(), it.updatedAt + 1))
        } ?: return@withContext false
        ActivityLog.log(
            ActivityLog.Op.CONFLICT,
            ActivityLog.Src.LOCAL,
            id = noteId,
            title = note.title,
            folder = note.folderName,
            why = "resolved_keep_local"
        )
        Logger.i(TAG, "✅ Conflict resolved (keep local): $noteId")
        true
    }

    /**
     * Die Fassung, die gerade auf dem Server liegt — Grundlage der Vergleichsansicht und
     * von [useServer].
     *
     * Sie wird bei Bedarf geholt statt beim Erkennen des Konflikts vorgehalten — ein GET in
     * dem Moment, in dem der Nutzer hinsieht, ist billiger als eine zweite Kopie im Storage
     * samt Lebenszyklus, und liefert außerdem den aktuellen Stand statt eines womöglich
     * Tage alten Schnappschusses.
     *
     * Der Ordner wird aus der lokalen Notiz übernommen: Die Zuordnung ist eine Eigenschaft
     * des Ablageorts, keine des Inhalts — sie kommt aus dem Pfad, unter dem die Datei liegt,
     * nicht aus der JSON. Nur im E2EE-Layout steht sie im Body und kommt von dort.
     *
     * @return `null`, wenn die Notiz lokal fehlt, kein Server eingerichtet ist oder der GET scheitert.
     */
    suspend fun fetchServerVersion(noteId: String): Note? = WebDavSyncService.withSyncPaused {
        if (E2eeGate.migrating(context)) null else fetchWithPlace(noteId)?.note
    }

    /** @param elsewhere die Datei, aus der [note] stammt, falls sie nicht am Platz der lokalen Notiz liegt. */
    private class ServerVersion(val note: Note, val elsewhere: ServerCopy?, val fromMarkdown: Boolean)

    private suspend fun fetchWithPlace(noteId: String): ServerVersion? = withContext(ioDispatcher) {
        val local = storage.loadNote(noteId) ?: return@withContext null
        val serverUrl = prefs.getString(Constants.KEY_SERVER_URL, null)
        if (serverUrl.isNullOrBlank()) {
            Logger.w(TAG, "⚠️ Cannot fetch server version: no server configured")
            return@withContext null
        }
        val webdav = (webdavProvider?.invoke() ?: connectionManager.getOrCreateClient()) ?: run {
            Logger.w(TAG, "⚠️ Cannot fetch server version: no credentials")
            return@withContext null
        }

        var elsewhere: ServerCopy? = null
        var fromMarkdown = false
        val remote = try {
            // 🆕 v2.20.0 (E2EE-Slice 1): Ordner verschlüsselt → die Klartext-Datei ist veraltet und
            // darf die lokale Änderung nicht ersetzen. Fail-closed, „Meine behalten" bleibt.
            // 🆕 v2.28.0 (Slice 4): Mit passendem Schlüssel wird die Server-Fassung entschlüsselt.
            val state = E2eeGate.state(context, webdav, urlBuilder, serverUrl)
            if (!state.canSync) {
                Logger.w(TAG, "🔒 Server version not fetched: sync folder is end-to-end encrypted ($state)")
                null
            } else {
                val foreign = foreignFile(webdav, serverUrl, local)
                elsewhere = foreign?.takeIf { it.folder != local.folderName }
                // Die JSON kennt dieses Gerät, also geht es um die Markdown-Kopie.
                val markdown = if (etagsMatch(foreign?.etag, eTagCache.getJsonETag(noteId))) readHeldMarkdown(webdav, local) else null
                fromMarkdown = markdown != null
                // Nicht mit `?:`: `folder = null` ist die Wurzel, dort liegt der Papierkorb.
                markdown ?: readNote(webdav, serverUrl, if (foreign != null) foreign.folder else local.folderName, noteId, state)
            }
        } catch (e: java.io.IOException) {
            Logger.e(TAG, "❌ Failed to fetch server version of $noteId: ${e.message}")
            null
        } finally {
            if (webdavProvider == null) connectionManager.clearSession()
        }
        remote?.let {
            val folder = if (urlBuilder.e2eeLayout) it.folderName?.let(FolderNameValidator::sanitize) else local.folderName
            ServerVersion(it.copy(folderName = folder), elsewhere, fromMarkdown)
        }
    }

    /**
     * 🆕 v2.28.0: [local] mit Titel und Text der Markdown-Kopie, auf deren Entscheidung sie wartet. `null`, wenn sie auf
     * keine wartet oder die Datei fehlt.
     */
    private fun readHeldMarkdown(webdav: WebDavClient, local: Note): Note? {
        val url = eTagCache.getMdPath(local.id)?.takeIf { eTagCache.getHeldMd(local.id) != null } ?: return null
        val file = try {
            webdav.get(url).use { it.bufferedReader().readText() }
        } catch (e: java.io.IOException) {
            if (!e.isWebDavNotFound()) throw e
            return null
        }
        val parsed = Note.fromMarkdown(file) ?: throw java.io.IOException("Markdown copy not readable")
        val version = local.copy(
            // Endet die Datei vor dem Titel, nennt der Parser sie „Untitled“.
            title = if (file.lineSequence().any { it.startsWith("# ") && it.length > 2 }) parsed.title else local.title,
            content = parsed.content,
            checklistItems = ChecklistNesting.withLevelsFrom(parsed.checklistItems, local.checklistItems)
        )
        // Eine Checkliste zeigt den Text, den erst das Speichern bildet.
        return Note.fromJson(version.toJson())
    }

    /**
     * Wo die fremde Fassung liegt: die neueste Datei, die dieses Gerät nicht kennt. Hat eine Seite verschoben, können auch
     * die eigene oder die gemeinsame noch daliegen. `null` = am Platz der Notiz, im E2EE-Layout gibt es nur den.
     */
    private suspend fun foreignFile(webdav: WebDavClient, serverUrl: String, local: Note): ServerCopy? {
        if (urlBuilder.e2eeLayout) return null
        val files = webdav.findNoteFiles(urlBuilder, connectionManager, serverUrl, setOf(local.id))
        val moves = PendingServerDeletions(context).getForCurrentTarget().filter { it.isMove && it.id == local.id }
        val known = eTagCache.knownVersions(local.id, moves)
        val leftovers = eTagCache.getLeftovers(local.id)
        val copies = files.of(local.id)
        // Eine geprüfte Zweitkopie ist nicht der Grund für den Konflikt, außer an einem Platz, den dieses Gerät räumen soll.
        val foreign = copies
            .filter { copy -> !copy.isIn(known) && (!copy.isIn(leftovers) || moves.any { it.folderName == copy.folder }) }
            .maxByOrNull { it.modified }
        // Lieber keine Fassung zeigen als die eigene unter falschem Namen.
        if (foreign == null) files.failure?.let { throw it }
        return foreign ?: files.at(local.id, local.folderName) ?: copies.maxByOrNull { it.modified }
    }

    /**
     * `null` bei 404 oder wenn dort nicht diese Notiz steht. Nicht entschlüsselbar: [dev.dettmer.simplenotes.crypto.E2eeException],
     * wie ein Lesefehler.
     */
    private fun readNote(webdav: WebDavClient, serverUrl: String, folder: String?, noteId: String, e2ee: E2eeState): Note? = try {
        val bytes = webdav.get(urlBuilder.getNotesFolderUrl(serverUrl, folder) + "$noteId.json").use { it.readBytes() }
        // Ohne ID im Inhalt vergäbe fromJson eine neue, etwa bei einer Fehlermeldung von einer anderen Seite.
        Note.fromJson(e2ee.open(E2eeCrypto.noteContext(noteId), bytes).decodeToString())?.takeIf { it.id == noteId }
    } catch (e: java.io.IOException) {
        if (!e.isWebDavNotFound()) throw e
        null
    }

    /**
     * "Server nehmen": Die Server-Fassung gewinnt. Liegt sie an einem anderen Platz als die Notiz, muss sie
     * an deren Platz hoch (PENDING), bevor der Sync den anderen aufräumt.
     */
    suspend fun useServer(noteId: String): Boolean = WebDavSyncService.withSyncPaused {
        !E2eeGate.migrating(context) && useServerPaused(noteId)
    }

    private suspend fun useServerPaused(noteId: String): Boolean = withContext(ioDispatcher) {
        val version = fetchWithPlace(noteId) ?: return@withContext false
        val remote = version.note
        val elsewhere = version.elsewhere

        if (version.fromMarkdown) {
            // Die JSON hat noch den langen Text, sie muss hoch.
            val now = maxOf(clock(), remote.updatedAt + 1)
            storage.saveNote(remote.copy(syncStatus = SyncStatus.PENDING, updatedAt = now, contentUpdatedAt = now))
        } else if (elsewhere == null) {
            storage.saveNote(remote.copy(syncStatus = SyncStatus.SYNCED))
        } else {
            // Sie ersetzt am Platz der Notiz eine Fassung, die jünger sein kann. Andere Geräte hielten ihre sonst für die neuere.
            val replaced = storage.loadNote(noteId)?.updatedAt ?: 0L
            storage.saveNote(remote.copy(syncStatus = SyncStatus.PENDING, updatedAt = maxOf(replaced, remote.updatedAt) + 1))
        }
        eTagCache.clearHeldMd(noteId)
        // Erst jetzt ist sie übernommen, der Sync darf genau diese Fassung dort löschen.
        elsewhere?.let {
            PendingServerDeletions(context).add(listOf(PendingDeletion(noteId, it.folder, isMove = true, etag = it.etag)))
        }
        // Der gecachte ETag bleibt bewusst stehen: er ist jetzt veraltet, der nächste Sync lädt
        // die Notiz deshalb einmal nach und frischt ihn dabei auf. Ein GET zu viel ist billiger
        // als ein falsch gesetzter ETag, der eine echte Server-Änderung überspringen ließe.
        prefs.edit {
            remove("content_hash_$noteId")
            if (!version.fromMarkdown) putString(ETagCache.baseHashKey(noteId), remote.textHash())
        }
        ActivityLog.log(
            ActivityLog.Op.CONFLICT,
            ActivityLog.Src.REMOTE,
            id = noteId,
            title = remote.title,
            folder = remote.folderName,
            why = "resolved_use_server"
        )
        Logger.i(TAG, "✅ Conflict resolved (use server): $noteId")
        true
    }

    companion object {
        private const val TAG = "SyncConflictResolver"
    }
}
