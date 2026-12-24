package dev.dettmer.simplenotes.sync

import dev.dettmer.simplenotes.crypto.E2eeCrypto
import dev.dettmer.simplenotes.crypto.E2eeException
import dev.dettmer.simplenotes.crypto.E2eeState
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.NoteType
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.storage.FolderStore
import dev.dettmer.simplenotes.storage.NotesStorage
import dev.dettmer.simplenotes.sync.PendingServerDeletions.PendingDeletion
import dev.dettmer.simplenotes.sync.parallel.UploadTaskResult
import dev.dettmer.simplenotes.sync.webdav.WebDavClient
import dev.dettmer.simplenotes.sync.webdav.WebDavResource
import dev.dettmer.simplenotes.sync.webdav.etagsMatch
import dev.dettmer.simplenotes.sync.webdav.isWebDavNotFound
import dev.dettmer.simplenotes.sync.webdav.listTreeOrNull
import dev.dettmer.simplenotes.utils.FolderNameValidator
import dev.dettmer.simplenotes.utils.Logger
import java.io.IOException
import java.security.MessageDigest

/**
 * Fingerabdruck von Titel und Inhalt, gleich nach denselben Regeln wie [Note.contentDiffers]. Ohne alles,
 * was Verschieben und Papierkorb ändern (Ordner, `updatedAt`, `trashedAt`). Der Sync merkt ihn sich je
 * Notiz zusammen mit dem ETag ([ETagCache.baseHashKey]) und erkennt daran, welche Seite den Text seit dem
 * letzten gemeinsamen Stand angefasst hat.
 */
internal fun Note.textHash(): String {
    val body = if (noteType == NoteType.CHECKLIST) {
        checklistItems.orEmpty().sortedBy { it.order }.joinToString("\n") { "${it.isChecked} ${it.indentationLevel} ${it.text}" }
    } else {
        content.trim()
    }
    return MessageDigest.getInstance("SHA-256").digest("$noteType\n$title\n$body".toByteArray())
        .joinToString("") { "%02x".format(it) }
}

/**
 * Eine hier geänderte Notiz trifft auf ihre [remote]-Fassung an einem anderen Platz: Eine Seite hat sie
 * verschoben (oder mit ihrem Ordner gelöscht), ohne die Änderung der anderen zu kennen. Platz und Text
 * sind unabhängig, also zählt der Text der Seite, die ihn seit [baseHash] geändert hat. Farbe, Anheften
 * und Archiv kommen wie bei jedem Upload von [local].
 *
 * @param descends [remote] ist sicher aus dem gemeinsamen Stand entstanden. Sonst kann [local] seitdem oben gewesen sein,
 *   und sein unveränderter Text ist nicht der ältere: Dann ersetzt der fremde ihn nicht.
 * @return [local] mit dem gültigen Text, `null`, wenn beide Seiten ihn geändert haben oder der gemeinsame
 *   Stand unbekannt ist. Dann muss der Nutzer entscheiden.
 */
internal fun mergeRelocated(local: Note, remote: Note, baseHash: String?, descends: Boolean = true): Note? {
    val mine = local.textHash()
    val theirs = remote.textHash()
    return when {
        theirs == baseHash || theirs == mine -> local
        mine == baseHash && descends -> local.copy(
            title = remote.title,
            content = remote.content,
            noteType = remote.noteType,
            checklistItems = remote.checklistItems,
            checklistSortOption = remote.checklistSortOption,
            contentUpdatedAt = remote.editedAt
        )
        else -> null
    }
}

/** Eine Notizdatei auf dem Server, [folder] `null` = Root, [size] `-1` = unbekannt. */
internal data class ServerCopy(val noteId: String, val folder: String?, val etag: String?, val modified: Long, val size: Long = -1) {
    fun isIn(etags: List<String>) = etags.any { etagsMatch(it, etag) }
}

internal fun WebDavResource.toServerCopy(folder: String?) =
    ServerCopy(name.removeSuffix(".json"), folder, etag, modified?.time ?: 0L, contentLength)

/**
 * Alle Dateien der gesuchten Notizen auf dem Server, auch zwei zu derselben: Wurde sie verschoben, bleibt die alte liegen,
 * bis das Gerät sie aufräumt.
 *
 * @param failed Ordner, deren Listing scheiterte. Über sie gibt es kein Urteil, ohne die Wurzel (`null`) über keinen.
 */
internal class NoteFiles(
    private val files: Map<String, List<ServerCopy>> = emptyMap(),
    private val failed: Map<String?, IOException> = emptyMap()
) {
    val failure: IOException? get() = failed.values.firstOrNull()

    fun of(noteId: String): List<ServerCopy> = files[noteId].orEmpty()

    fun at(noteId: String, folder: String?): ServerCopy? = of(noteId).find { it.folder == folder }

    /** Sicher bekannt, dass die Datei der Notiz dort fehlt. */
    fun lacks(noteId: String, folder: String?) = null !in failed && folder !in failed && at(noteId, folder) == null

    /** Je Notiz die neueste, wie beim Download. */
    fun newest(): Map<String, ServerCopy> = files.mapValues { (_, copies) -> copies.maxBy { it.modified } }
}

/**
 * Sucht die Dateien der Notizen [ids] in allen Ordnern, `null` = aller Notizen. Kostet ein PROPFIND, auf Servern ohne `Depth: infinity` eines je
 * Ordner. Im E2EE-Layout zählt nur die Wurzel.
 */
internal fun WebDavClient.findNoteFiles(
    urlBuilder: SyncUrlBuilder,
    connectionManager: ConnectionManager?,
    serverUrl: String,
    ids: Set<String>?
): NoteFiles {
    val baseUrl = urlBuilder.getNotesUrl(serverUrl)
    val failed = mutableMapOf<String?, IOException>()

    fun list(folder: String?, url: String): List<WebDavResource> = try {
        // null = 404: Ordner fehlt (z. B. neu benannt), damit auch jede Datei darin.
        listOrNull(url).orEmpty()
    } catch (e: Exception) {
        Logger.w("NoteFiles", "⚠️ Listing failed for folder=$folder: ${e.message}")
        failed[folder] = e as? IOException ?: IOException(e)
        emptyList()
    }
    if (urlBuilder.e2eeLayout) return NoteFiles(list(null, baseUrl).notesIn(null, ids).groupBy { it.noteId }, failed)

    val tree = if (connectionManager?.deepPropfindRefused == true) {
        null
    } else {
        listTreeOrNull(baseUrl) { connectionManager?.deepPropfindRefused = true }
    }
    val root = tree?.get(null) ?: list(null, baseUrl)
    val found = root.notesIn(null, ids).toMutableList()
    for (dir in root.filter { it.isDirectory && it.name.isNotBlank() && !baseUrl.trimEnd('/').endsWith("/" + it.name) }) {
        val folder = FolderNameValidator.sanitize(dir.name) ?: continue
        found += (tree?.get(dir.name) ?: list(folder, urlBuilder.getNotesFolderUrl(serverUrl, folder))).notesIn(folder, ids)
    }
    return NoteFiles(found.groupBy { it.noteId }, failed)
}

internal val WebDavResource.isNoteFile: Boolean
    get() = !isDirectory && name.endsWith(".json") && NoteDownloader.UUID_REGEX.matches(name.removeSuffix(".json"))

private fun List<WebDavResource>.notesIn(folder: String?, ids: Set<String>?) =
    filter { if (ids == null) it.isNoteFile else !it.isDirectory && it.name.removeSuffix(".json") in ids }
        .map { it.toServerCopy(folder) }

/** Fassungen, die dieses Gerät hatte: der letzte gemeinsame Stand und was seine Uploads an alten Plätzen ersetzt haben ([moves]). */
internal fun ETagCache.knownVersions(noteId: String, moves: List<PendingDeletion>): List<String> =
    listOfNotNull(getJsonETag(noteId)) + moves.filter { it.id == noteId }.mapNotNull { it.etag }

/** Was [RelocatedNotes.reconcile] für den Upload einer Notiz entschieden hat. */
internal sealed interface Reconciled {
    /** Hochladen, gegebenenfalls in zusammengeführter Fassung. */
    data class Upload(val note: Note) : Reconciled

    /** Beide Seiten haben den Text geändert. */
    data class Conflict(val note: Note) : Reconciled

    /** In diesem Sync nicht hochladen, die Notiz bleibt PENDING. */
    data class Postponed(val result: UploadTaskResult) : Reconciled
}

/**
 * Notizen, die auf dem Server an einem anderen Platz liegen als hier, weil zwei Geräte sie gleichzeitig
 * verschoben, samt Ordner gelöscht oder bearbeitet haben.
 */
@Suppress("LongParameterList")
internal class RelocatedNotes(
    private val storage: NotesStorage,
    private val eTagCache: ETagCache,
    private val urlBuilder: SyncUrlBuilder,
    private val folderStore: FolderStore,
    private val pendingDeletions: PendingServerDeletions,
    private val markdownSyncManager: MarkdownSyncManager,
    private val markdownEnabled: () -> Boolean,
    private val sentUploads: SentUploads,
    private val e2ee: () -> E2eeState = { E2eeState.Plain } // 🆕 v2.28.0 (E2EE-Slice 4)
) {
    /**
     * Vor dem Upload: [notes] sind schon einmal gesyncte Notizen, [files] ihre Dateien auf dem Server. Liegt in einem
     * anderen Ordner eine neuere Fassung, die dieses Gerät nicht kennt, wird sie eingearbeitet statt überschrieben:
     * [mergeRelocated] entscheidet über den Text, für den Platz gilt der eigene, wenn die Notiz hier
     * verschoben wurde, sonst folgt sie der Server-Fassung. In den Papierkorb folgt eine Bearbeitung nicht.
     *
     * 🔧 v2.28.0: Auch wenn die eigene Datei noch da ist. Hat das andere Gerät sie nach dem Verschieben nicht aufgeräumt
     * (Netz weg, App beendet), ginge die Änderung sonst dort hinein und mit dem Aufräumen verloren.
     *
     * Notizen ohne Eintrag im Ergebnis lädt der Upload hoch wie sie sind. Kostet ein GET je fremder Fassung.
     */
    // ponytail: GETs nacheinander. Viele werden es nur, wenn zwei Geräte denselben großen Ordner bearbeiten.
    suspend fun reconcile(webdav: WebDavClient, serverUrl: String, notes: List<Note>, files: NoteFiles): Map<String, Reconciled> {
        // 🆕 v2.27.0 (E2EE-Slice 3): Im E2EE-Layout hat jede Notiz nur einen Platz. Fehlt sie dort, ist sie
        // serverseitig gelöscht, nicht umgezogen, und wird hochgeladen wie bisher.
        if (notes.isEmpty() || urlBuilder.e2eeLayout) return emptyMap()
        // Vor dem ersten PUT: Bricht der Lauf danach ab, weiß der nächste, welche Fassungen er löschen darf.
        pendingDeletions.rememberReplaced(
            notes.flatMap { note ->
                val known = eTagCache.getJsonETag(note.id)
                files.of(note.id).filter { it.folder != note.folderName && etagsMatch(it.etag, known) }
            }
        )
        val moves = pendingDeletions.getForCurrentTarget().filter { it.isMove }.groupBy { it.id }
        return notes.mapNotNull { note ->
            outcomeFor(webdav, serverUrl, note, files, moves[note.id].orEmpty())?.let { note.id to it }
        }.toMap()
    }

    private suspend fun outcomeFor(
        webdav: WebDavClient,
        serverUrl: String,
        note: Note,
        files: NoteFiles,
        moves: List<PendingDeletion>
    ): Reconciled? {
        val base = eTagCache.getJsonETag(note.id)
        val known = eTagCache.knownVersions(note.id, moves)
        // Zurück an einem Platz, den ein früherer Umzug noch nicht geräumt hat: Dort liegt unsere alte Fassung, keine fremde.
        files.at(note.id, note.folderName)
            ?.takeIf { own -> moves.any { it.folderName == own.folder && etagsMatch(it.etag, own.etag) } }
            ?.let { eTagCache.batchUpdate(mapOf(ETagCache.jsonETagKey(note.id) to it.etag)) }

        // Nur die neueste Datei zählt, bei gleicher Zeit die unbekannte. Eine ältere ist der Rest eines Umzugs, den das
        // Gerät aufräumt, das ihn gemacht hat.
        val settled = known + eTagCache.getLeftovers(note.id)
        val foreign = files.of(note.id)
            .maxWithOrNull(compareBy<ServerCopy> { it.modified }.thenBy { !it.isIn(settled) })
            ?.takeIf { it.folder != note.folderName && !it.isIn(settled) }
        val failure = files.failure
        return when {
            foreign != null -> try {
                val descends = files.of(note.id).none { etagsMatch(it.etag, base) }
                val movedHere = moves.any { it.folderName != note.folderName }
                fetch(webdav, serverUrl, foreign)?.let { reconcile(webdav, serverUrl, note, foreign, it, movedHere, descends) }
            } catch (e: IOException) {
                Logger.w(TAG, "⚠️ Could not read the moved copy of ${note.id}: ${e.message}")
                Reconciled.Postponed(UploadTaskResult.Failure(note.id, e))
            }
            // Ohne vollständiges Listing ist offen, ob anderswo eine fremde Fassung liegt. Der Download danach
            // listet dieselbe URL und scheitert dann ebenso.
            failure != null && (moves.isNotEmpty() || files.lacks(note.id, note.folderName)) ->
                Reconciled.Postponed(UploadTaskResult.Failure(note.id, failure))
            else -> null
        }
    }

    /**
     * 🆕 v2.28.0 (E2EE-Slice 4): Gegenstück im E2EE-Layout. Dort ist jede Notiz eine Datei, Verschieben ändert nur den
     * Ordner im Body. Für [stale] (Note → ETag der Server-Datei, die sich seit dem letzten Abgleich geändert hat) wird
     * die Server-Fassung geholt. Liegt sie in einem anderen Ordner, hat eine Seite verschoben: zusammenführen wie oben.
     * Gleicher Ordner fehlt im Ergebnis, der Preflight macht daraus den Konflikt wie bisher. Nicht entschlüsselbar ebenso:
     * Sonst scheiterte jeder Sync, ohne dass der Nutzer die eigene Fassung wählen könnte.
     *
     * Kostet ein GET je Notiz in [stale], die gibt es nur, wenn zwei Geräte dieselbe Notiz geändert haben.
     */
    suspend fun reconcileFlat(webdav: WebDavClient, serverUrl: String, stale: Map<Note, String>): Map<String, Reconciled> {
        if (stale.isEmpty() || !urlBuilder.e2eeLayout) return emptyMap()
        val moves = pendingDeletions.getForCurrentTarget().filter { it.isMove }
        return stale.entries.mapNotNull { (note, etag) ->
            val outcome = try {
                val remote = fetch(webdav, serverUrl, ServerCopy(note.id, null, etag, 0L)) ?: return@mapNotNull null
                val folder = remote.folderName?.let(FolderNameValidator::sanitize)
                if (folder.equals(note.folderName, ignoreCase = true)) return@mapNotNull null
                val movedHere = moves.any { it.id == note.id && it.folderName != note.folderName }
                reconcile(webdav, serverUrl, note, ServerCopy(note.id, folder, etag, 0L), remote.copy(folderName = folder), movedHere)
            } catch (e: E2eeException) {
                Logger.w(TAG, "⚠️ Server copy of ${note.id} not decryptable: ${e.message}")
                return@mapNotNull null
            } catch (e: IOException) {
                // Nichts überschreiben, nächster Sync versucht es neu.
                Logger.w(TAG, "⚠️ Could not read the server copy of ${note.id}: ${e.message}")
                Reconciled.Postponed(UploadTaskResult.Failure(note.id, e))
            }
            note.id to outcome
        }.toMap()
    }

    /**
     * 🆕 v2.28.0: Nach einem Zielwechsel passt der gemerkte ETag auch dann nicht, wenn am neuen Ziel noch der letzte
     * gemeinsame Text liegt, etwa nach dem Ausschalten der Verschlüsselung. Hat ihn dort niemand geändert, gilt ab jetzt
     * der ETag von dort, und die offene Änderung ([edited]) lädt normal hoch. Sonst macht der Preflight daraus den Konflikt.
     *
     * Nur Kopien am selben Platz, die anderen übernimmt [reconcile]. Im E2EE-Layout schreibt der Beitritt die ETags.
     * Kostet ein GET je Notiz in [edited].
     */
    // ponytail: GETs nacheinander, wie in [reconcile]. Viele werden es nur nach einer langen Zeit offline.
    suspend fun adoptUnchanged(webdav: WebDavClient, serverUrl: String, edited: Map<Note, ServerCopy>) {
        if (urlBuilder.e2eeLayout) return
        val etags = mutableMapOf<String, String?>()
        for ((note, copy) in edited.filter { (note, copy) -> copy.folder == note.folderName }) {
            val remote = try {
                fetch(webdav, serverUrl, copy)
            } catch (e: IOException) {
                Logger.w(TAG, "⚠️ Could not read ${note.id} at the new target: ${e.message}")
                null
            }
            if (remote == null || remote.textHash() !in setOf(eTagCache.getBaseHash(note.id), note.textHash())) continue
            // Jünger als beide Seiten, sonst hält ein anderes Gerät seine Fassung für die neuere.
            storage.updateNote(note.id) { onDisk ->
                onDisk.copy(updatedAt = remote.updatedAt + 1).takeIf { onDisk.updatedAt <= remote.updatedAt }
            }
            etags[ETagCache.jsonETagKey(note.id)] = copy.etag
        }
        if (etags.isNotEmpty()) eTagCache.batchUpdate(etags)
    }

    private suspend fun reconcile(
        webdav: WebDavClient,
        serverUrl: String,
        note: Note,
        copy: ServerCopy,
        remote: Note,
        movedHere: Boolean,
        descends: Boolean = true
    ): Reconciled {
        val merged = mergeRelocated(note, remote, eTagCache.getBaseHash(note.id), descends)
        val stays = movedHere || remote.isTrashed || folderStore.isLocalOnly(copy.folder)
        val target = if (stays) note.folderName else copy.folder
        val next = (merged ?: note).copy(folderName = target, updatedAt = maxOf(note.updatedAt, remote.updatedAt + 1))
        storage.updateNote(note.id) { onDisk ->
            next.takeIf { onDisk.updatedAt == note.updatedAt && onDisk.syncStatus == note.syncStatus }
        } ?: return Reconciled.Postponed(UploadTaskResult.Skipped(note.id, "changed locally meanwhile"))

        // Räumt Step 4.5 auf, sobald die Notiz an ihrem Platz oben ist. Flach gibt es keinen alten Platz.
        // Im Konflikt gilt die fremde Fassung erst als bekannt, wenn der Nutzer entschieden hat ([SyncConflictResolver]).
        val elsewhere = target != copy.folder && !urlBuilder.e2eeLayout
        if (elsewhere) {
            pendingDeletions.add(listOf(PendingDeletion(note.id, copy.folder, isMove = true, etag = copy.etag.takeIf { merged != null })))
        }
        Logger.i(TAG, "🔀 ${note.id}: server copy moved, text ${if (merged == null) "differs on both sides" else "merged"}")
        if (merged == null) return Reconciled.Conflict(next)

        if (target != copy.folder && markdownEnabled()) markdownSyncManager.deleteCopyIn(webdav, serverUrl, copy.folder, remote)
        eTagCache.batchUpdate(
            buildMap {
                // Die Datei am eigenen Platz behält ihren ETag, die fremde kennt ab jetzt die Queue.
                if (!elsewhere) put(ETagCache.jsonETagKey(note.id), copy.etag)
                put(ETagCache.baseHashKey(note.id), remote.textHash())
                put(ETagCache.contentHashKey(note.id), null)
            }
        )
        return Reconciled.Upload(next)
    }

    /**
     * 🆕 v2.28.0: Vor dem endgültigen Löschen ([orders]): Bearbeiten schlägt Löschen, wie bei der Migration. Steht in einer
     * Datei der Notiz ein Text, den dieses Gerät nie hatte, lebt sie weiter: Der Download holt sie zurück, und die Aufträge
     * räumen nur noch auf wie nach einem Verschieben.
     *
     * Bei unbekanntem ETag zählt der Text. Eine Datei, die nur anderswo liegt oder angeheftet wurde, hält das Löschen nicht
     * auf, und eine eigene alte Kopie holt die Notiz nicht zurück. Kostet ein GET je Datei mit unbekanntem ETag.
     *
     * @return Notizen, deren Dateien in diesem Sync liegen bleiben, auch die gerade nicht prüfbaren.
     */
    suspend fun spareUnseenEdits(webdav: WebDavClient, serverUrl: String, orders: List<PendingDeletion>, files: NoteFiles): Set<String> {
        val spared = mutableSetOf<String>()
        for ((noteId, own) in orders.groupBy { it.id }) {
            try {
                if (!hasUnseenText(webdav, serverUrl, noteId, own, files)) continue
                Logger.i(TAG, "↩️ $noteId was edited elsewhere before it was deleted here, keeping it")
                pendingDeletions.keepNotes(listOf(noteId))
                // Was dieses Gerät zuletzt kannte. Liegt am Platz etwas anderes, löscht es auch der nächste Sync nicht.
                val known = eTagCache.getJsonETag(noteId)
                pendingDeletions.rememberReplaced(own.filter { it.etag == null }.map { ServerCopy(noteId, it.folderName, known, 0L) })
                storage.untrackDeletions(listOf(noteId))
            } catch (e: IOException) {
                Logger.w(TAG, "⚠️ Server copies of $noteId not checked, deleting it later: ${e.message}")
            }
            spared += noteId
        }
        return spared
    }

    private fun hasUnseenText(
        webdav: WebDavClient,
        serverUrl: String,
        noteId: String,
        orders: List<PendingDeletion>,
        files: NoteFiles
    ): Boolean {
        val places = orders.map { urlBuilder.serverFolder(it.folderName) }
        if (places.any { files.at(noteId, it) == null && !files.lacks(noteId, it) }) throw files.failure ?: IOException("not listed")
        val known = eTagCache.knownVersions(noteId, orders) + eTagCache.getLeftovers(noteId)
        return files.of(noteId).filterNot { it.isIn(known) || sentUploads.adopt(webdav, serverUrl, it) }.any { copy ->
            val remote = fetch(webdav, serverUrl, copy) ?: throw IOException("unreadable copy in folder=${copy.folder}")
            remote.textHash() != eTagCache.getBaseHash(noteId)
        }
    }

    /**
     * Nach dem Download: Räumt ältere Zweitkopien weg. Ältere Versionen ließen sie liegen, wenn eine Notiz
     * auf zwei Geräten zugleich umzog, und nach dem endgültigen Löschen kam die Notiz aus ihnen zurück.
     *
     * 🔧 v2.28.0: Eine Kopie mit anderem Text bleibt, auch eine ältere: Sie kann der einzige Rest einer Bearbeitung sein,
     * die dieses Gerät nie hatte. Aufräumen darf sie nur das Gerät, das sie ersetzt hat ([PendingDeletion.etag]). Ihr ETag
     * wird gemerkt, damit sie den Leerlauf-Sync nichts kostet. Löscht der Nutzer die Notiz endgültig, gilt das auch für
     * ihre Kopien, sonst käme sie aus ihnen zurück.
     */
    suspend fun tidy(webdav: WebDavClient, serverUrl: String, leftovers: List<ServerCopy>) {
        // Eine Zweitkopie gibt es im E2EE-Layout nicht. Ein Rest wäre die einzige Datei der Notiz.
        if (urlBuilder.e2eeLayout) return
        for ((noteId, copies) in leftovers.filter { it.etag != null }.groupBy { it.noteId }) {
            try {
                tidy(webdav, serverUrl, storage.loadNote(noteId), noteId, copies)
            } catch (e: IOException) {
                Logger.w(TAG, "⚠️ Could not tidy up a second copy of $noteId, next sync tries again: ${e.message}")
            }
        }
    }

    private fun tidy(webdav: WebDavClient, serverUrl: String, note: Note?, noteId: String, copies: List<ServerCopy>) {
        // Hier ändert sich gerade noch etwas, oder die gültige Fassung ist nicht die lokale.
        if (note != null && (note.syncStatus != SyncStatus.SYNCED || copies.any { it.folder == note.folderName })) return
        // Ohne Löschvermerk fehlt nur die Datei hier, die Notiz ist nicht gelöscht.
        if (note == null && !storage.isNoteDeleted(noteId)) return
        val known = eTagCache.getLeftovers(noteId)
        val kept = copies.filterNot { copy ->
            val judged = known.any { etagsMatch(it, copy.etag) }
            // Geprüft und behalten, oder die Notiz ist gelöscht und diese Kopie hat hier nie jemand gesehen.
            if (judged == (note != null)) return@filterNot false
            val old = fetch(webdav, serverUrl, copy)
            (note == null || old?.isOutdatedBy(note) == true) && delete(webdav, serverUrl, copy, old)
        }
        val etags = kept.mapNotNull { it.etag }
        val remembered = if (note != null) etags else etags.filter { it in known }
        if (remembered != known) eTagCache.setLeftovers(noteId, remembered)
    }

    private fun Note.isOutdatedBy(current: Note) = updatedAt <= current.updatedAt && textHash() == current.textHash()

    private fun delete(webdav: WebDavClient, serverUrl: String, copy: ServerCopy, content: Note?): Boolean {
        try {
            webdav.delete(jsonUrl(serverUrl, copy))
            Logger.d(TAG, "🗑️ Removed second copy of ${copy.noteId} in folder=${copy.folder}")
        } catch (e: IOException) {
            if (!e.isWebDavNotFound()) throw e
        }
        if (content != null && markdownEnabled()) markdownSyncManager.deleteCopyIn(webdav, serverUrl, copy.folder, content)
        return true
    }

    private fun fetch(webdav: WebDavClient, serverUrl: String, copy: ServerCopy): Note? {
        val bytes = e2ee().open(E2eeCrypto.noteContext(copy.noteId), webdav.get(jsonUrl(serverUrl, copy)).use { it.readBytes() })
        return Note.fromJson(bytes.decodeToString())?.takeIf { it.id == copy.noteId }
    }

    private fun jsonUrl(serverUrl: String, copy: ServerCopy) = urlBuilder.getNotesFolderUrl(serverUrl, copy.folder) + "${copy.noteId}.json"

    private companion object {
        const val TAG = "RelocatedNotes"
    }
}
