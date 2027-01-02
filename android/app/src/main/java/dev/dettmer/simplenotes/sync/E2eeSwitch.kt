package dev.dettmer.simplenotes.sync

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import dev.dettmer.simplenotes.crypto.E2eeCrypto
import dev.dettmer.simplenotes.crypto.E2eeException
import dev.dettmer.simplenotes.crypto.E2eeKeyStore
import dev.dettmer.simplenotes.crypto.E2eeMarker
import dev.dettmer.simplenotes.crypto.E2eeState
import dev.dettmer.simplenotes.crypto.RecoveryCode
import dev.dettmer.simplenotes.models.DeletionTracker
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.models.holdsLocalEdit
import dev.dettmer.simplenotes.storage.AssetStore
import dev.dettmer.simplenotes.storage.FolderStore
import dev.dettmer.simplenotes.storage.NotesStorage
import dev.dettmer.simplenotes.sync.PendingServerDeletions.PendingDeletion
import dev.dettmer.simplenotes.sync.WebDavSyncService.Companion.removeServerCaches
import dev.dettmer.simplenotes.sync.parallel.DownloadTask
import dev.dettmer.simplenotes.sync.parallel.DownloadTaskResult
import dev.dettmer.simplenotes.sync.parallel.ParallelDownloader
import dev.dettmer.simplenotes.sync.webdav.WebDavClient
import dev.dettmer.simplenotes.sync.webdav.WebDavResource
import dev.dettmer.simplenotes.sync.webdav.deleteIfPresent
import dev.dettmer.simplenotes.sync.webdav.putVerified
import dev.dettmer.simplenotes.sync.webdav.requireWholeFile
import dev.dettmer.simplenotes.utils.AssetReferences
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.FolderNameValidator
import dev.dettmer.simplenotes.utils.Logger
import java.io.IOException
import java.util.Date
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private const val TAG = "E2eeSwitch"

/** Das Ausschalten gab auf, weil ein anderes Gerät laufend schreibt. Alles bleibt verschlüsselt. */
internal class NotesKeepChangingException : IllegalStateException("Another device keeps changing notes")

/**
 * 🆕 v2.28.0 (E2EE-Slices 4C und 4D): Beitritt eines weiteren Geräts zu einem verschlüsselten Ordner und Ausschalten.
 * Läuft unter `WebDavSyncService.syncMutex`. Plan: `project-docs/simple-notes-sync/e2ee/slice-4.md`, Abschnitte C und D.
 */
internal class E2eeSwitch(
    private val context: Context,
    private val prefs: SharedPreferences,
    private val storage: NotesStorage,
    private val dav: WebDavClient
) {
    private val urls = SyncUrlBuilder(prefs)
    private val server = checkNotNull(urls.getServerUrl())
    private val folder = urls.folderName()
    private val keys = E2eeKeyStore(context)
    private val folders = FolderStore(context)
    private val markerUrl = urls.getE2eeMarkerUrl(server)
    private val destination = urls.encryptedNotesUrl(server)

    /**
     * 4C: Marker per Passphrase oder Recovery-Code entsperren und die von Gerät A zuletzt veröffentlichte Löschliste streng
     * lesen (Vertrag aus 4B). Dann alles aus `<sf>-e2ee/` lesen und je Notiz über den gemerkten gemeinsamen Text abgleichen,
     * sonst überschriebe dieses Gerät A oder legte dessen Notizen in den Papierkorb (Gefahr 6). Erst danach Schlüssel,
     * Caches, Layout-Flag und Ziel. Bis dahin bleibt das Gerät gesperrt, ein Abbruch lässt sich wiederholen.
     *
     * Derselbe Abgleich bei schon gesetztem Layout-Flag: nach einem Gerätewechsel mit zurückgespielten Prefs (Schlüssel fehlt,
     * Slice 5) und wenn der Marker zu einem neuen Schlüssel gehört (anderswo aus- und wieder eingeschaltet).
     *
     * @return Zahl der Notizen, die der nächste Sync hochlädt. `null`: Die Migration ist noch nicht veröffentlicht, nichts
     *   geschrieben.
     */
    suspend fun join(secret: String): Int? {
        check(!keys.migrating)
        val marker = E2eeMarker.parse(checkNotNull(E2eeGate.fetchMarker(dav, markerUrl)) { "No marker" })
        val master = unlock(marker, secret)
        val state = E2eeState.Unlocked(master)
        val ledger = readLedger(destination + DeletionSyncManager.DELETIONS_FILE_NAME, state) ?: return null
        val remote = readAll(state)
        val cache = ETagCache(prefs)
        // Vor commitJoin: Das Umhängen aufs neue Ziel verwirft die Verschiebe-Aufträge.
        val moves = PendingServerDeletions(context).getForCurrentTarget().filter { it.isMove }
        val updates = mutableMapOf<String, String?>()
        var uploads = 0
        for (local in storage.loadAllNotes(forceReload = true)) {
            if (folders.isLocalOnly(local.folderName) || local.syncStatus == SyncStatus.DELETED_ON_SERVER) continue
            val (copy, etag) = remote[local.id] ?: (null to null)
            // Nur für lokale Notizen: Mit passendem ETag übersähe der Download eine Notiz, die hier fehlt.
            if (copy != null) {
                updates[ETagCache.jsonETagKey(local.id)] = etag
                updates[ETagCache.contentHashKey(local.id)] = copy.contentHash()
                updates[ETagCache.baseHashKey(local.id)] = copy.textHash()
            }
            val movedHere = moves.any { it.id == local.id && it.folderName != local.folderName }
            val next = joined(local, copy, ledger, cache.getBaseHash(local.id), movedHere) ?: local
            if (next != local) storage.updateNote(local.id) { onDisk -> next.takeIf { onDisk == local } }
            if (next.syncStatus == SyncStatus.PENDING || next.syncStatus == SyncStatus.LOCAL_ONLY) uploads++
        }
        currentCoroutineContext().ensureActive()
        commitJoin(master, updates)
        Logger.i(TAG, "Joined the encrypted folder, $uploads notes to upload")
        return uploads
    }

    /** Schlüssel, Caches, Layout-Flag und Ziel. Die Caches in einem Schreibvorgang mit dem Flag. */
    private suspend fun commitJoin(master: ByteArray, updates: Map<String, String?>) {
        keys.save(master, server, folder)
        val editor = prefs.edit().apply { removeServerCaches(prefs) }
        for ((key, value) in updates) editor.putString(key, value)
        editor.putString(Constants.KEY_E2EE_LAYOUT_MARKER, markerUrl)
            .putString(Constants.KEY_SYNC_STATE_TARGET, SyncTarget.of(context, destination))
        check(editor.commit() && urls.e2eeLayout)
        PendingServerDeletions(context).retarget(urls.plainNotesUrl(server), destination)
    }

    /**
     * Neuer Stand einer lokalen Notiz gegen ihre verschlüsselte Kopie, `null` = bleibt. Gleicher Text wird SYNCED. Den Platz
     * behält, wer selbst verschoben hat ([movedHere]), sonst gilt der der Kopie, nur nicht in den Papierkorb und nicht in
     * einen hier nur lokalen Ordner. Wie [RelocatedNotes.reconcile] und der Desktop.
     */
    private fun joined(local: Note, copy: Note?, ledger: DeletionTracker, baseHash: String?, movedHere: Boolean): Note? = when {
        // Steht sie in der Liste, legt der nächste Sync sie wie sonst in den Papierkorb.
        copy == null -> local.copy(syncStatus = SyncStatus.PENDING)
            .takeIf { local.syncStatus == SyncStatus.SYNCED && !ledger.isDeleted(local.id) }
        local.contentHash() == copy.contentHash() -> local.copy(syncStatus = SyncStatus.SYNCED)
        // Ein offener Konflikt bleibt offen, der Nutzer entscheidet. Nach einem früheren Beitritt ist der gemerkte Text schon
        // die Serverfassung, der Merge hielte dann nur diese Seite für geändert und überschriebe die andere.
        local.syncStatus == SyncStatus.CONFLICT -> null
        local.syncStatus == SyncStatus.SYNCED -> joinedSynced(local, copy)
        else -> mergeRelocated(local, copy, baseHash)
            // Einen älteren fremden Text nicht übernehmen, etwa Klartext von vor einem neuen Schlüssel. Wie der Desktop.
            ?.takeIf { it.textHash() == local.textHash() || copy.editedAt >= local.editedAt }
            ?.let { merged ->
                val stays = movedHere || copy.isTrashed || folders.isLocalOnly(copy.folderName)
                merged.copy(
                    folderName = if (stays) local.folderName else copy.folderName?.let(FolderNameValidator::sanitize),
                    // Jünger als beide Seiten, sonst hält das andere Gerät seine Fassung für die neuere.
                    updatedAt = maxOf(local.updatedAt, copy.updatedAt + 1),
                    syncStatus = SyncStatus.PENDING
                )
            } ?: local.copy(syncStatus = SyncStatus.CONFLICT)
    }

    /**
     * Hier seit dem letzten Sync unverändert. Die Kopie stammt aber nicht immer davon ab: Nach einem neuen Schlüssel oder einer
     * späten Klartext-Änderung kann die Migration eine ältere Fassung verschlüsselt haben. Dann Konflikt statt Verlust.
     * Wie `reconciled` im Desktop.
     */
    private fun joinedSynced(local: Note, copy: Note): Note? {
        val sameText = local.textHash() == copy.textHash()
        return when {
            // Dort in einen Ordner verschoben, den dieses Gerät nicht synct.
            folders.isLocalOnly(copy.folderName) -> null
            // Nur Ordner, Farbe oder Anheften sind hier jünger.
            sameText && copy.updatedAt < local.updatedAt -> local.copy(syncStatus = SyncStatus.PENDING)
            sameText || copy.editedAt >= local.editedAt -> copy.copy(syncStatus = SyncStatus.SYNCED)
            else -> local.copy(syncStatus = SyncStatus.CONFLICT)
        }
    }

    /** Slice 5, „Prüfen“: Passt [secret] zum Marker und zum Schlüssel dieses Geräts? Schreibt nichts. */
    fun verify(secret: String): Boolean {
        val marker = E2eeMarker.parse(checkNotNull(E2eeGate.fetchMarker(dav, markerUrl)) { "No marker" })
        val key = checkNotNull(keys.load(server, folder)) { "No key for this folder" }
        return try {
            unlock(marker, secret).contentEquals(key)
        } catch (_: E2eeException) {
            false
        }
    }

    /**
     * Slice 5, Bereinigung: der Klartext von vor der Migration (`<sf>/`, `<sf>-assets/`, `<sf>-md/`). Nur nach der
     * Bestätigung „alle Geräte verschlüsseln“, sonst verlöre ein Gerät ohne Schlüssel seinen Abgleich. Geräte ab v2.20.0
     * sehen danach weiter den Marker und halten an.
     */
    suspend fun removePlaintext() {
        check(!keys.migrating && urls.e2eeLayout)
        val master = checkNotNull(keys.load(server, folder)) { "No key for this folder" }
        E2eeMarker.parse(checkNotNull(E2eeGate.fetchMarker(dav, markerUrl)) { "No marker" }).verify(master)
        for ((url, suffix) in listOf(
            urls.plainNotesUrl(server) to "",
            urls.plainAssetsUrl(server) to SyncUrlBuilder.ASSETS_SUFFIX,
            urls.getMarkdownUrl(server) to SyncUrlBuilder.MARKDOWN_SUFFIX
        )) {
            // Nie die Wurzel oder einen fremden Ordner (Gefahr 5).
            check(folder.isNotEmpty() && url.trimEnd('/').endsWith("/$folder$suffix"))
            currentCoroutineContext().ensureActive()
            dav.deleteIfPresent(url)
        }
        Logger.i(TAG, "Removed the plaintext copy")
    }

    /** Recovery-Code, wenn die Eingabe so aussieht, sonst Passphrase. Falsch: [E2eeException]. */
    private fun unlock(marker: E2eeMarker, secret: String): ByteArray {
        if (RecoveryCode.normalize(secret) != null) {
            try {
                return marker.unlockWithRecoveryCode(secret)
            } catch (_: E2eeException) {
                // Eine Passphrase, die wie ein Code aussieht.
            }
        }
        return marker.unlockWithPassphrase(secret)
    }

    /**
     * 4D: Den aktuellen Stand aus `<sf>-e2ee/` lesbar nach `<sf>/` legen, dort Veraltetes entfernen, dann `<sf>-e2ee/` samt
     * Marker in einem DELETE. Erst danach laufen andere Clients im Klartext. Zuletzt lokal: Layout-Flag und Schlüssel weg,
     * der nächste Sync gleicht über den Zielwechsel ab ([WebDavSyncService] `adoptNewTarget`).
     *
     * Fehlt der Marker schon (auf einem anderen Gerät ausgeschaltet), nur der lokale Teil. Der Nutzer hat das bestätigt,
     * von selbst fällt kein Gerät mit Schlüssel auf Klartext zurück.
     */
    suspend fun disable() {
        check(!keys.migrating)
        val marker = E2eeGate.fetchMarker(dav, markerUrl)
        val purged = if (marker == null) forgetPurged() else emptyList()
        if (marker != null) {
            val master = checkNotNull(keys.load(server, folder)) { "No key for this folder" }
            E2eeMarker.parse(marker).verify(master)
            check(urls.e2eeLayout)
            // Offene Änderungen erst verschlüsselt hochladen, sonst fehlten sie im Klartext.
            check(storage.loadAllNotes(forceReload = true).none { it.syncStatus.holdsLocalEdit && !folders.isLocalOnly(it.folderName) }) {
                "Sync first"
            }
            restorePlain(E2eeState.Unlocked(master))
            currentCoroutineContext().ensureActive()
            removeEncryptedNotes()
            try {
                dav.deleteIfPresent(urls.encryptedAssetsUrl(server))
            } catch (e: IOException) {
                // Ohne Notizen liest sie niemand mehr. Beim nächsten Einschalten kommt die Frage nach dem Rest.
                Logger.w(TAG, "Encrypted images are left on the server: ${e.message}")
            }
        }
        check(prefs.edit().remove(Constants.KEY_E2EE_LAYOUT_MARKER).commit())
        keys.clear()
        // Erst jetzt gelten Aufträge für `<sf>/`. Der nächste Sync löscht die Dateien und ergänzt die Löschliste.
        if (purged.isNotEmpty()) PendingServerDeletions(context).add(purged)
        Logger.i(TAG, "Encryption turned off")
    }

    /**
     * Der Marker fehlt. In `<sf>/` kann noch liegen, was verschlüsselt endgültig gelöscht wurde, und was ein anderes Gerät
     * gelöscht hat, weiß dieses vielleicht noch nicht. Beides käme sonst zurück. Wie der Desktop.
     *
     * Es bleibt, was hier geändert ist, was noch verschlüsselt auf dem Server liegt und was dort danach geschrieben wurde.
     *
     * @return die überholten Kopien in `<sf>/`.
     */
    private suspend fun forgetPurged(): List<PendingDeletion> {
        val alive = dav.listOrNull(destination).orEmpty().mapTo(mutableSetOf()) { it.name.removeSuffix(".json") }
        val list = DeletionSyncManager.DELETIONS_FILE_NAME
        val encrypted = keys.load(server, folder)?.let { DeletionSyncManager.readOrNull(dav, destination + list, E2eeState.Unlocked(it)) }
        val plain = DeletionSyncManager.readOrNull(dav, urls.plainNotesUrl(server) + list, E2eeState.Plain)
        // Ohne Marker ruht der Sync, hier Gelöschtes wartet noch als Auftrag. Was seit dem letzten Sync nach `<sf>/` kam, hat
        // dieses Gerät beim Löschen nicht gesehen.
        val seen = prefs.getLong(Constants.KEY_LAST_SUCCESSFUL_SYNC, 0L)
        val waiting = PendingServerDeletions(context).getForCurrentTarget().filterNot { it.isMove }
        val listed = listOfNotNull(encrypted, plain).flatMap { it.deletedNotes }.filter { it.id !in alive }
        val deletions = listed.map { it.id to it.deletedAt } + waiting.map { it.id to minOf(checkNotNull(it.queuedAt), seen) }
        val copies = MigrationSource(context, prefs, storage, dav).plainNotes().groupBy { (_, file) -> file.name.removeSuffix(".json") }
        val purged = deletions.filter { (id, deletedAt) ->
            val local = storage.loadNote(id)
            val unchanged = local == null ||
                local.syncStatus == SyncStatus.SYNCED &&
                local.updatedAt <= deletedAt &&
                !folders.isLocalOnly(local.folderName)
            unchanged && copies[id].orEmpty().all { (_, file) -> file.modified?.let { it.time <= deletedAt } == true }
        }.map { it.first }.distinct()
        purged.forEach { storage.deleteNote(it) }
        return purged.flatMap { id -> copies[id].orEmpty().map { (dir, _) -> PendingDeletion(id, dir) } }
    }

    /**
     * Bricht das DELETE ab, fehlt vielleicht schon ein Teil, und jedes Gerät mit Schlüssel hielte diese Notizen für
     * gelöscht. Deshalb noch einmal, sonst wenigstens den Marker: Ohne ihn halten alle an, und der Klartext ist
     * vollständig. Wie der Desktop.
     */
    private fun removeEncryptedNotes() {
        val first = try {
            return dav.delete(destination)
        } catch (e: IOException) {
            e
        }
        Logger.w(TAG, "Deleting the encrypted folder failed, trying again: ${first.message}")
        try {
            dav.deleteIfPresent(destination)
        } catch (e: IOException) {
            Logger.w(TAG, "Leaving encrypted files behind, removing only the marker: ${e.message}")
            dav.deleteIfPresent(markerUrl)
        }
    }

    /**
     * Alles lesbar zurückschreiben, bis es nachweislich so dort steht und sich `<sf>-e2ee/` dabei nicht mehr ändert. Was ein
     * anderes Gerät nach dem Lesen hochlädt, ginge sonst mit dem DELETE verloren.
     */
    private suspend fun restorePlain(state: E2eeState) {
        var listed = encryptedFiles()
        val confirmed = mutableMapOf<String, Note>()
        var complete = false
        repeat(MAX_ROUNDS) {
            complete = writePlain(state, listed, confirmed)
            // ponytail: zwischen diesem Nachsehen und dem DELETE bleiben Millisekunden, WebDAV hat dafür keine Sperre.
            val now = encryptedFiles()
            if (complete && now == listed) return
            Logger.i(TAG, "Another round: readable copy complete=$complete, encrypted folder changed=${now != listed}")
            listed = now
        }
        if (complete) throw NotesKeepChangingException()
        error("The readable copy is still incomplete after $MAX_ROUNDS attempts")
    }

    private fun encryptedFiles() = dav.list(destination).filterNot { it.isDirectory }.toSet()

    /**
     * Eine Runde. [confirmed]: Notizen, die nachweislich schon so dort stehen, sie werden nicht noch einmal geschrieben.
     * @return Alles in dieser Runde Geschriebene kam richtig an. Sonst bleibt auch Veraltetes noch liegen.
     */
    private suspend fun writePlain(state: E2eeState, listed: Set<WebDavResource>, confirmed: MutableMap<String, Note>): Boolean {
        val markerTime = checkNotNull(listed.single { it.name == MARKER_NAME }.modified)
        val notes = readAll(state).mapValues { it.value.first }
        val folderList = dav.readMetadata(destination + FolderSyncManager.FOLDERS_FILE_NAME, state, E2eeCrypto.FOLDERS)?.folderEntries()
        val ledger = readLedger(destination + DeletionSyncManager.DELETIONS_FILE_NAME, state) ?: DeletionTracker()
        val plain = urls.plainNotesUrl(server)
        if (dav.listOrNull(plain) == null) dav.createDirectory(plain)
        // Bilder vor den Notizen, die auf sie zeigen.
        var complete = restoreAssets(notes.values, state)

        for (dir in notes.values.mapNotNull { it.folderName }.distinct()) dav.createDirectory(urls.plainFolderUrl(server, dir))
        // Inzwischen gelöscht: Käme sie wieder, müsste sie neu geschrieben werden.
        confirmed.keys.retainAll(notes.keys)
        for (note in notes.values.filter { it != confirmed[it.id] }) {
            currentCoroutineContext().ensureActive()
            confirmed -= note.id
            val url = urls.plainFolderUrl(server, note.folderName) + "${note.id}.json"
            if (dav.putVerified(url, note.toJson().toByteArray(), "application/json")) confirmed[note.id] = note else complete = false
        }
        if (folderList != null) {
            val json = Gson().toJson(folderList).toByteArray()
            complete = dav.putVerified(plain + FolderSyncManager.FOLDERS_FILE_NAME, json, "application/json") && complete
        }
        val plainLedgerUrl = plain + DeletionSyncManager.DELETIONS_FILE_NAME
        // Halb geschrieben von einem abgebrochenen Versuch? Die Einträge stehen auch in der verschlüsselten Liste.
        val before = DeletionSyncManager.readOrNull(dav, plainLedgerUrl, E2eeState.Plain) ?: DeletionTracker()
        val merged = DeletionSyncManager.merge(before, ledger.deletedNotes)
        // Verschlüsselt wieder aufgelebt, hier stand noch die Löschung von davor.
        notes.keys.forEach(merged::removeDeletion)
        complete = dav.putVerified(plainLedgerUrl, merged.toJson().toByteArray(), "application/json") && complete
        if (complete) removeStalePlain(notes, markerTime)
        return complete
    }

    /** @return Alle geschriebenen Bilder kamen richtig an. */
    private suspend fun restoreAssets(notes: Collection<Note>, state: E2eeState): Boolean {
        val assets = urls.plainAssetsUrl(server)
        if (dav.listOrNull(assets) == null) dav.createDirectory(assets)
        val present = sizes(assets)
        val sealed = sizes(urls.encryptedAssetsUrl(server))
        // Der Name allein genügt nicht: Ein abgebrochener PUT kann eine halbe Datei hinterlassen.
        val complete = present.filter { (name, size) -> size + E2eeCrypto.MIN_SEALED_BYTES == sealed[name] }.keys
        var allArrived = true
        for (name in AssetReferences.extractAllReferenced(notes.toList()) - complete) {
            currentCoroutineContext().ensureActive()
            val bytes = assetBytes(name, state, listed = name in sealed) ?: continue
            if (!dav.putVerified(assets + name, bytes, "application/octet-stream")) {
                allArrived = false
                // Bei richtiger Größe gälte das falsche Bild in der nächsten Runde als vollständig.
                dav.deleteIfPresent(assets + name)
            }
        }
        return allArrived
    }

    private fun sizes(url: String): Map<String, Long> =
        dav.listOrNull(url).orEmpty().filterNot { it.isDirectory }.associate { it.name to it.contentLength }

    /**
     * `null`: hier nicht da und auf dem Server weg oder beschädigt. Verschlüsselt käme das Bild auch nicht wieder. Danach wird
     * das Original gelöscht, im Zweifel wirft es deshalb.
     */
    private fun assetBytes(name: String, state: E2eeState, listed: Boolean): ByteArray? {
        val local = AssetStore(context).getAssetFile(name)
        if (local.isFile) return local.readBytes()
        if (!listed) {
            Logger.w(TAG, "Image $name is gone, continuing without it")
            return null
        }
        val url = urls.getAssetUrl(server, name)
        val bytes = dav.get(url).use { it.readBytes() }
        return try {
            state.open(E2eeCrypto.assetContext(name), bytes)
        } catch (e: E2eeException) {
            dav.requireWholeFile(url, bytes.size)
            Logger.w(TAG, "Image $name is damaged, continuing without it: ${e.message}")
            null
        }
    }

    private suspend fun removeStalePlain(notes: Map<String, Note>, markerTime: Date) {
        // Kopien an alten Plätzen und Notizen von vor der Verschlüsselung, die es nicht mehr gibt. Was ein alter Client erst
        // danach in den Klartextordner schrieb, bleibt und kommt als Notiz zurück.
        val emptied = mutableSetOf<String>()
        val plain = MigrationSource(context, prefs, storage, dav).plainNotes()
        val places = plain.mapTo(mutableSetOf()) { (dir, file) -> dir to file.name }
        for ((dir, file) in plain) {
            val current = notes[file.name.removeSuffix(".json")]
            val stale = if (current != null) {
                // Nur wenn auch der richtige Platz im Listing steht. Wo „Work“ und „work“ derselbe Ordner sind, wäre es sonst
                // die gerade geschriebene Datei.
                current.folderName != dir && current.folderName to file.name in places
            } else {
                file.modified?.let { it <= markerTime } == true
            }
            if (!stale) continue
            dav.deleteIfPresent(urls.plainFolderUrl(server, dir) + file.name)
            if (dir != null) emptied += dir
        }
        // Ein leerer alter Ordner käme sonst beim nächsten Sync als Ordner zurück.
        for (dir in emptied - notes.values.mapNotNull { it.folderName }.toSet()) {
            val url = urls.plainFolderUrl(server, dir)
            if (WebDavSyncService.isDeletableEmptyDir(url, dav.listOrNull(url))) dav.deleteIfPresent(url)
        }
    }

    /** Alle Notizen aus `<sf>-e2ee/` samt ETag. Jeder Lese- oder Entschlüsselungsfehler bricht ab, bevor etwas geschrieben ist. */
    private suspend fun readAll(state: E2eeState): Map<String, Pair<Note, String?>> {
        val files = dav.list(destination).filter {
            !it.isDirectory && it.name.endsWith(".json") && NoteDownloader.UUID_REGEX.matches(it.name.removeSuffix(".json"))
        }
        val tasks = files.map { DownloadTask(it.name.removeSuffix(".json"), destination + it.name, it, it.etag, it.modified?.time ?: 0L) }
        val downloader = ParallelDownloader(dav, retryCount = 0) { id, bytes ->
            state.open(E2eeCrypto.noteContext(id), bytes).decodeToString(throwOnInvalidSequence = true)
        }
        val notes = mutableMapOf<String, Pair<Note, String?>>()
        for (batch in tasks.chunked(ParallelDownloader.DEFAULT_MAX_PARALLEL)) {
            for (result in downloader.downloadAll(batch)) {
                if (result is DownloadTaskResult.Failure) throw result.error
                check(result is DownloadTaskResult.Success)
                notes[result.noteId] = MigrationSource.checkedNote(result.content, result.noteId) to result.etag
            }
        }
        return notes
    }

    private fun readLedger(url: String, state: E2eeState): DeletionTracker? =
        dav.readMetadata(url, state, E2eeCrypto.DELETIONS)?.let(DeletionSyncManager::parseLedger)

    private companion object {
        const val MARKER_NAME = "e2ee.json"

        /** Wie oft das Ausschalten neu schreibt, wenn etwas falsch ankommt oder ein anderes Gerät weiter Notizen ändert. */
        const val MAX_ROUNDS = 3
    }
}
