package dev.dettmer.simplenotes.sync

import dev.dettmer.simplenotes.crypto.E2eeCrypto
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
 * @return [local] mit dem gültigen Text, `null`, wenn beide Seiten ihn geändert haben oder der gemeinsame
 *   Stand unbekannt ist. Dann muss der Nutzer entscheiden.
 */
internal fun mergeRelocated(local: Note, remote: Note, baseHash: String?): Note? {
    val mine = local.textHash()
    val theirs = remote.textHash()
    return when {
        theirs == baseHash || theirs == mine -> local
        mine == baseHash -> local.copy(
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

/** Eine Notizdatei auf dem Server, [folder] `null` = Root. */
internal data class ServerCopy(val noteId: String, val folder: String?, val etag: String?, val modified: Long)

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
    private val connectionManager: ConnectionManager,
    private val pendingDeletions: PendingServerDeletions,
    private val markdownSyncManager: MarkdownSyncManager,
    private val markdownEnabled: () -> Boolean,
    private val e2ee: () -> E2eeState = { E2eeState.Plain } // 🆕 v2.28.0 (E2EE-Slice 4)
) {
    /**
     * Vor dem Upload: [missing] sind schon einmal gesyncte Notizen, deren Datei am Zielpfad fehlt. Liegt
     * anderswo eine Fassung, die dieses Gerät nicht kennt, wird sie eingearbeitet statt überschrieben:
     * [mergeRelocated] entscheidet über den Text, für den Platz gilt der eigene, wenn die Notiz hier
     * verschoben wurde, sonst folgt sie der Server-Fassung. In den Papierkorb folgt eine Bearbeitung nicht.
     *
     * Kostet ein Listing des ganzen Baums, wenn [missing] nicht leer ist, plus ein GET je fremder Fassung.
     */
    // ponytail: GETs nacheinander. Viele werden es nur, wenn zwei Geräte denselben großen Ordner bearbeiten.
    suspend fun reconcile(webdav: WebDavClient, serverUrl: String, missing: List<Note>): Map<String, Reconciled> {
        // 🆕 v2.27.0 (E2EE-Slice 3): Im E2EE-Layout hat jede Notiz nur einen Platz. Fehlt sie dort, ist sie
        // serverseitig gelöscht, nicht umgezogen, und wird hochgeladen wie bisher.
        if (missing.isEmpty() || urlBuilder.e2eeLayout) return emptyMap()
        val copies = try {
            listCopies(webdav, serverUrl, missing.mapTo(mutableSetOf()) { it.id })
        } catch (e: IOException) {
            // Ohne Listing ist offen, ob anderswo eine fremde Fassung liegt. Der Download danach
            // listet dieselbe URL und scheitert dann ebenso.
            Logger.w(TAG, "⚠️ Listing for relocated notes failed: ${e.message}")
            return missing.associate { it.id to Reconciled.Postponed(UploadTaskResult.Failure(it.id, e)) }
        }
        val moves = pendingDeletions.getForCurrentTarget().filter { it.isMove }
        return missing.associate { note ->
            val copy = copies[note.id]
            note.id to when {
                // Nirgends mehr, oder nur hier verschoben: hochladen, die alte Kopie steht in der Queue.
                copy == null || etagsMatch(copy.etag, eTagCache.getJsonETag(note.id)) -> Reconciled.Upload(note)
                else -> try {
                    val remote = fetch(webdav, serverUrl, copy)
                    val movedHere = moves.any { it.id == note.id && it.folderName != note.folderName }
                    if (remote == null) Reconciled.Upload(note) else reconcile(webdav, serverUrl, note, copy, remote, movedHere)
                } catch (e: IOException) {
                    Logger.w(TAG, "⚠️ Could not read the moved copy of ${note.id}: ${e.message}")
                    Reconciled.Postponed(UploadTaskResult.Failure(note.id, e))
                }
            }
        }
    }

    /**
     * 🆕 v2.28.0 (E2EE-Slice 4): Gegenstück im E2EE-Layout. Dort ist jede Notiz eine Datei, Verschieben ändert nur den
     * Ordner im Body. Für [stale] (Note → ETag der Server-Datei, die sich seit dem letzten Abgleich geändert hat) wird
     * die Server-Fassung geholt. Liegt sie in einem anderen Ordner, hat eine Seite verschoben: zusammenführen wie oben.
     * Gleicher Ordner fehlt im Ergebnis, der Preflight macht daraus den Konflikt wie bisher.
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
            } catch (e: IOException) {
                // Auch nicht entschlüsselbar (E2eeException). Nichts überschreiben, nächster Sync versucht es neu.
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
        movedHere: Boolean
    ): Reconciled {
        val merged = mergeRelocated(note, remote, eTagCache.getBaseHash(note.id))
        val stays = movedHere || remote.isTrashed || folderStore.isLocalOnly(copy.folder)
        val target = if (stays) note.folderName else copy.folder
        val next = (merged ?: note).copy(folderName = target, updatedAt = maxOf(note.updatedAt, remote.updatedAt + 1))
        storage.updateNote(note.id) { onDisk ->
            next.takeIf { onDisk.updatedAt == note.updatedAt && onDisk.syncStatus == note.syncStatus }
        } ?: return Reconciled.Postponed(UploadTaskResult.Skipped(note.id, "changed locally meanwhile"))

        // Räumt Step 4.5 auf, sobald die Notiz an ihrem Platz oben ist. Flach gibt es keinen alten Platz.
        if (target != copy.folder && !urlBuilder.e2eeLayout) {
            pendingDeletions.add(listOf(PendingDeletion(note.id, copy.folder, isMove = true)))
        }
        Logger.i(TAG, "🔀 ${note.id}: server copy moved, text ${if (merged == null) "differs on both sides" else "merged"}")
        if (merged == null) return Reconciled.Conflict(next)

        if (target != copy.folder && markdownEnabled()) markdownSyncManager.deleteCopyIn(webdav, serverUrl, copy.folder, remote)
        eTagCache.batchUpdate(
            mapOf(
                ETagCache.jsonETagKey(note.id) to copy.etag,
                ETagCache.baseHashKey(note.id) to remote.textHash(),
                ETagCache.contentHashKey(note.id) to null
            )
        )
        return Reconciled.Upload(next)
    }

    /**
     * Nach dem Download: Räumt ältere Zweitkopien weg. Ältere Versionen ließen sie liegen, wenn eine Notiz
     * auf zwei Geräten zugleich umzog, und nach dem endgültigen Löschen kam die Notiz aus ihnen zurück.
     *
     * Eine Kopie, deren Text jünger ist als der gültige, bleibt: Sie kann der einzige Rest einer
     * überschriebenen Bearbeitung sein. Ihr ETag wird gemerkt, damit sie den Leerlauf-Sync nichts kostet,
     * und gelöscht wird sie mit ihrer Notiz.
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
        val known = eTagCache.getLeftovers(noteId)
        val kept = copies.filterNot { copy ->
            val judged = known.any { etagsMatch(it, copy.etag) }
            // Geprüft und behalten, oder die Notiz ist weg und diese Kopie hat hier nie jemand gesehen.
            if (judged == (note != null)) return@filterNot false
            val old = fetch(webdav, serverUrl, copy)
            (note == null || old?.isOutdatedBy(note) == true) && delete(webdav, serverUrl, copy, old)
        }
        val etags = kept.mapNotNull { it.etag }
        val remembered = if (note != null) etags else etags.filter { it in known }
        if (remembered != known) eTagCache.setLeftovers(noteId, remembered)
    }

    private fun Note.isOutdatedBy(current: Note) =
        updatedAt <= current.updatedAt && (editedAt <= current.editedAt || textHash() == current.textHash())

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

    /** Neueste Kopie je ID, wie beim Download. */
    fun listCopies(webdav: WebDavClient, serverUrl: String, ids: Set<String>): Map<String, ServerCopy> {
        val baseUrl = urlBuilder.getNotesUrl(serverUrl)
        val tree = if (connectionManager.deepPropfindRefused) {
            null
        } else {
            webdav.listTreeOrNull(baseUrl) { connectionManager.deepPropfindRefused = true }
        }
        val root = tree?.get(null) ?: webdav.listOrNull(baseUrl).orEmpty()
        val found = root.notesIn(null, ids).toMutableList()
        root.filter { it.isDirectory && it.name.isNotBlank() && !baseUrl.trimEnd('/').endsWith("/" + it.name) }.forEach { dir ->
            val folder = FolderNameValidator.sanitize(dir.name) ?: return@forEach
            found += (tree?.get(dir.name) ?: webdav.listOrNull(urlBuilder.getNotesFolderUrl(serverUrl, folder)).orEmpty())
                .notesIn(folder, ids)
        }
        return found.groupBy { it.noteId }.mapValues { (_, copies) -> copies.maxBy { it.modified } }
    }

    private fun List<WebDavResource>.notesIn(folder: String?, ids: Set<String>) =
        filter { !it.isDirectory && it.name.removeSuffix(".json") in ids }
            .map { ServerCopy(it.name.removeSuffix(".json"), folder, it.etag, it.modified?.time ?: 0L) }

    private fun fetch(webdav: WebDavClient, serverUrl: String, copy: ServerCopy): Note? {
        val bytes = e2ee().open(E2eeCrypto.noteContext(copy.noteId), webdav.get(jsonUrl(serverUrl, copy)).use { it.readBytes() })
        return Note.fromJson(bytes.decodeToString())?.takeIf { it.id == copy.noteId }
    }

    private fun jsonUrl(serverUrl: String, copy: ServerCopy) = urlBuilder.getNotesFolderUrl(serverUrl, copy.folder) + "${copy.noteId}.json"

    private companion object {
        const val TAG = "RelocatedNotes"
    }
}
