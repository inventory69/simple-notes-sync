package dev.dettmer.simplenotes.sync

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import dev.dettmer.simplenotes.crypto.E2eeKeyStore
import dev.dettmer.simplenotes.models.DeletionTracker
import dev.dettmer.simplenotes.models.Note
import dev.dettmer.simplenotes.models.SyncStatus
import dev.dettmer.simplenotes.storage.AssetStore
import dev.dettmer.simplenotes.storage.FolderMeta
import dev.dettmer.simplenotes.storage.FolderStore
import dev.dettmer.simplenotes.storage.NotesStorage
import dev.dettmer.simplenotes.sync.PendingServerDeletions.PendingDeletion
import dev.dettmer.simplenotes.sync.parallel.DownloadTask
import dev.dettmer.simplenotes.sync.parallel.DownloadTaskResult
import dev.dettmer.simplenotes.sync.parallel.ParallelDownloader
import dev.dettmer.simplenotes.sync.webdav.WebDavClient
import dev.dettmer.simplenotes.sync.webdav.WebDavException
import dev.dettmer.simplenotes.sync.webdav.WebDavResource
import dev.dettmer.simplenotes.sync.webdav.comparablePath
import dev.dettmer.simplenotes.sync.webdav.etagsMatch
import dev.dettmer.simplenotes.sync.webdav.isWebDavNotFound
import dev.dettmer.simplenotes.sync.webdav.listTreeOrNull
import dev.dettmer.simplenotes.utils.AssetReferences
import dev.dettmer.simplenotes.utils.DeviceIdGenerator
import dev.dettmer.simplenotes.utils.FolderNameValidator
import dev.dettmer.simplenotes.utils.Logger
import java.io.File
import java.net.URI
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private const val TAG = "MigrationSource"

/** Ein Bild, das hier und auf dem Server fehlt, nur vor dem Einschalten gefragt. [notes]: Titel der Notizen, die es zeigen. */
internal class MissingImageException(val notes: List<String>) : IllegalStateException("Image missing here and on the server")

/** Ausschließlich die alte URL. Vor dem Marker nur lesen, danach nur belegte Einzelaufträge ausführen. */
internal class MigrationSource(
    private val context: Context,
    private val prefs: SharedPreferences,
    private val storage: NotesStorage,
    private val dav: WebDavClient
) {
    private val urls = SyncUrlBuilder(prefs)
    private val server = checkNotNull(urls.getServerUrl())
    private val root = urls.plainNotesUrl(server)
    private val queue = PendingServerDeletions(context, strict = true)
    private val folders = FolderStore(context)
    private val folderSync = FolderSyncManager(urls, folders, prefs)
    private val ledgerSync = DeletionSyncManager(urls)
    private val assets = AssetStore(context)

    class Metadata(val folders: List<FolderMeta>, val deletions: DeletionTracker)

    /** Die leere Liste bleibt hier ebenfalls lokal. Der letzte PUT gehört ausschließlich zu PUBLISH. */
    suspend fun metadata(confirmed: DeletionTracker): Metadata {
        val remote = folderSync.downloadStrict(dav, root + FolderSyncManager.FOLDERS_FILE_NAME).orEmpty()
        val localOnly = folders.getLocalOnlyFolderNames().map { it.lowercase() }.toSet()
        val removal = folders.getServerRemovalQueue().map { it.lowercase() }.toSet()
        val visible = remote.filterNot { it.name.lowercase() in localOnly || it.name.lowercase() in removal }
        val merged = folderSync.mergeByName(folders.loadMetaStrict(), visible)
        val target = folderSync.buildUploadList(merged, remote, localOnly, removal)
        val ledger = ledgerSync.downloadRemote(dav, root + DeletionSyncManager.DELETIONS_FILE_NAME) ?: DeletionTracker()
        return Metadata(target, DeletionSyncManager.merge(ledger, confirmed.deletedNotes))
    }

    /** [skipMissingImages]: Ein Bild, das hier und auf dem Server fehlt, hält nicht an. */
    suspend fun preflight(skipMissingImages: Boolean): Boolean {
        val pending = queue.getForCurrentTarget()
        val local = checkNotNull(storage.getNotesDir().listFiles()).filter { it.extension == "json" }.map { file ->
            checkedNote(file.readText(), file.nameWithoutExtension)
        }
        if (local.any { it.syncStatus == SyncStatus.CONFLICT }) return false
        metadata(DeletionTracker())
        // Name des Bildes und Titel der Notiz
        val images = local.filterNot { folders.isLocalOnly(it.folderName) || it.syncStatus == SyncStatus.DELETED_ON_SERVER }
            .flatMapTo(mutableSetOf(), ::imagesOf)
        val tree = sourceTree()
        if (tree == null) check(local.none { it.syncStatus == SyncStatus.SYNCED })
        val tasks = noteFiles(tree.orEmpty()).map { (folder, file) ->
            val id = file.name.removeSuffix(".json")
            check(PendingServerDeletions.validPath(id, folder))
            val url = urls.plainFolderUrl(server, folder) + file.name
            check(samePath(file.path, url))
            DownloadTask(id, url, file, file.etag, file.modified?.time ?: 0L)
        }
        // Notizen aus hier nur lokalen Ordnern lassen sich hier nicht bearbeiten. Ein fehlendes Bild hält dort nichts auf.
        val hidden = noteFiles(tree.orEmpty()).filter { (folder, _) -> folders.isLocalOnly(folder) }.map { (_, file) -> file.name }.toSet()
        val oldPaths = pending.map { urls.plainFolderUrl(server, it.folderName) + "${it.id}.json" }.toSet()
        check(tasks.distinctBy { it.url }.size == tasks.size)
        check(tasks.groupBy { it.noteId }.all { (_, copies) -> copies.count { it.url !in oldPaths } <= 1 })
        val downloader = ParallelDownloader(dav, retryCount = 0) { _, bytes -> bytes.decodeToString(throwOnInvalidSequence = true) }
        for (batch in tasks.chunked(ParallelDownloader.DEFAULT_MAX_PARALLEL)) {
            for (result in downloader.downloadAll(batch)) {
                if (result is DownloadTaskResult.Failure) throw result.error
                check(result is DownloadTaskResult.Success)
                val note = checkedNote(result.content, result.noteId)
                if ("${note.id}.json" !in hidden) images.addAll(imagesOf(note))
            }
        }
        val missing = images.filterNot { (name, _) -> assets.getAssetFile(name).isFile }
        if (missing.isNotEmpty() && !skipMissingImages) {
            val available = dav.listOrNull(urls.getAssetsUrl(server)).orEmpty().filterNot { it.isDirectory }.map { it.name }.toSet()
            val lost = missing.filterNot { (name, _) -> name in available }
            if (lost.isNotEmpty()) throw MissingImageException(lost.map { (_, title) -> title }.distinct())
        }
        return true
    }

    private fun imagesOf(note: Note) = AssetReferences.extractShownNames(note.content).map { it to note.title }

    /** Wie der normale Sync: Nur `<uuid>.json` ist eine Notiz. Fremdes bleibt unberührt im Klartextordner. */
    private fun noteFiles(tree: Map<String?, List<WebDavResource>>): List<Pair<String?, WebDavResource>> {
        val files = tree.flatMap { (folder, entries) ->
            entries.filterNot { it.isDirectory || folder == null && it.name in METADATA }.map { folder to it }
        }
        val (notes, foreign) = files.partition { (_, file) ->
            file.name.endsWith(".json") && NoteDownloader.UUID_REGEX.matches(file.name.removeSuffix(".json"))
        }
        if (foreign.isNotEmpty()) Logger.w(TAG, "Skipping ${foreign.size} foreign file(s) in the source tree")
        return notes
    }

    /** Ordner (`null` = Wurzel) und Datei jeder Notiz in `<sf>/`. Auch fürs Ausschalten (4D). */
    suspend fun plainNotes(): List<Pair<String?, WebDavResource>> = noteFiles(sourceTree().orEmpty())

    /** Stand jeder Notizdatei in `<sf>/` vor dem letzten Abgleich. Ohne ETag Zeit und Größe. */
    suspend fun snapshot(): JsonObject = JsonObject().apply {
        for ((_, file) in noteFiles(sourceTree().orEmpty())) addProperty(comparablePath(file.path).joinToString("/"), file.version())
    }

    /**
     * Serverkopien in hier nur lokalen Ordnern („auf Server behalten“). Sie gehen unverändert ins Ziel, nie in den
     * lokalen Bestand. [exclude]: IDs, die als lokale Notiz übertragen werden.
     */
    suspend fun hiddenCopies(exclude: Set<String>): List<Note> {
        val removal = folders.getServerRemovalQueue().map { it.lowercase() }.toSet()
        return noteFiles(sourceTree().orEmpty()).mapNotNull { (folder, file) ->
            val id = file.name.removeSuffix(".json")
            if (folder == null || !folders.isLocalOnly(folder) || folder.lowercase() in removal || id in exclude) return@mapNotNull null
            currentCoroutineContext().ensureActive()
            readNote(id, folder)?.copy(folderName = folder, syncStatus = SyncStatus.SYNCED)
        }.distinctBy { it.id }
    }

    /**
     * Was nach [snapshot] in `<sf>/` ankam, etwa von einem Klartext-Client, der den Marker knapp verpasst hat. Fehlen
     * zählt nie als Löschung. Eine hier unveränderte Notiz übernimmt die neuere Fassung. Bei Änderungen auf beiden
     * Seiten bleibt die hiesige, die andere liegt weiter im Klartextordner. Aktualisiert [snapshot].
     *
     * @return true, wenn lokal etwas übernommen wurde und noch einmal kopiert werden muss.
     */
    suspend fun adoptLate(snapshot: JsonObject): Boolean {
        val tracker = storage.loadDeletionTracker()
        var again = false
        for ((folder, file) in noteFiles(sourceTree().orEmpty())) {
            val key = comparablePath(file.path).joinToString("/")
            if (snapshot[key]?.asString == file.version()) continue
            currentCoroutineContext().ensureActive()
            val server = readNote(file.name.removeSuffix(".json"), folder)?.copy(folderName = folder)
            if (server != null && adopt(server, tracker)) again = true
            snapshot.addProperty(key, file.version())
        }
        return again
    }

    @Suppress("ReturnCount") // Ein Fall je Zeile.
    private suspend fun adopt(server: Note, tracker: DeletionTracker): Boolean {
        // Ausgeblendete Serverkopie: Das Kopieren liest sie neu aus der Quelle.
        if (folders.isLocalOnly(server.folderName)) return true
        val local = localNote(server.id)
        if (local == null) {
            val deletedAt = tracker.getDeletionTimestamp(server.id)
            if (deletedAt != null && server.updatedAt <= deletedAt) return false
            storage.saveNote(server.copy(syncStatus = SyncStatus.PENDING))
            return true
        }
        if (local.contentHash() == server.contentHash()) return false
        if (local.syncStatus != SyncStatus.SYNCED || server.updatedAt <= local.updatedAt) {
            Logger.w(TAG, "Kept the local version of a note changed on both sides, the other one stays in the plaintext folder")
            return false
        }
        return storage.updateNote(local.id) { onDisk -> server.copy(syncStatus = SyncStatus.PENDING).takeIf { onDisk == local } } != null
    }

    private fun WebDavResource.version() = etag ?: "${modified?.time}:$contentLength"

    private suspend fun sourceTree(): Map<String?, List<WebDavResource>>? {
        dav.listTreeOrNull(root) {}?.let { return it }
        currentCoroutineContext().ensureActive()
        val entries = dav.listOrNull(root) ?: return null
        val children = entries.filterNot { samePath(it.path, root) }
        val tree = mutableMapOf<String?, List<WebDavResource>>(null to children)
        for (dir in children.filter { it.isDirectory }) {
            check(FolderNameValidator.isValid(dir.name))
            val url = urls.plainFolderUrl(server, dir.name)
            tree[dir.name] = dav.list(url).filterNot { samePath(it.path, url) }
        }
        return tree
    }

    /** Änderungen an der Queue während eines GET bleiben für den nächsten Durchlauf stehen. */
    suspend fun process(job: JsonObject): Boolean {
        val confirmed = job["confirmed"]?.let(DeletionSyncManager::parseLedger) ?: DeletionTracker()
        metadata(confirmed)
        val orders = queue.prepare(root, DeviceIdGenerator.getDeviceId(context))
        for (entry in orders) {
            currentCoroutineContext().ensureActive()
            val local = localNote(entry.id)
            if (!entry.isMove) {
                if (!finishDeletion(entry, local, confirmed, job)) return false
            } else if (local != null) {
                finishMove(entry, local)
            }
        }
        return true
    }

    /** false: anhalten, bis die Löschung geklärt ist. */
    private suspend fun finishDeletion(entry: PendingDeletion, local: Note?, confirmed: DeletionTracker, job: JsonObject): Boolean {
        // Lebt die Notiz in einem nur lokalen Ordner weiter, räumt der Auftrag nur den Serverpfad.
        val keptLocally = local != null && folders.isLocalOnly(local.folderName)
        val removal = when {
            local != null && !keptLocally -> Removal.WAIT
            entry.confirmed -> Removal.DONE
            else -> deleteOriginal(entry, null)
        }
        if (removal == Removal.NEWER) {
            // Bearbeiten schlägt Löschen: Die neuere Fassung bleibt und wird migriert, kein Eintrag in der Löschliste.
            Logger.w(TAG, "Kept a server version this device never saw, dropped its deletion order")
            queue.remove(listOf(entry))
            return true
        }
        val done = (if (removal == Removal.DONE) queue.confirm(entry) else null) ?: return false
        if (!keptLocally) {
            confirmed.upsertIfNewer(done.record())
            job.add("confirmed", strictJson.fromJson(confirmed.toJson(), JsonElement::class.java))
            E2eeKeyStore(context).checkpoint(job.toString())
        }
        queue.remove(listOf(done))
        return true
    }

    private suspend fun finishMove(entry: PendingDeletion, local: Note) {
        if (entry.folderName != local.folderName) {
            if (local.syncStatus != SyncStatus.SYNCED) return
            val copy = readNote(entry.id, local.folderName) ?: return
            if (copy.copy(syncStatus = local.syncStatus, folderName = local.folderName) != local) return
            if (deleteOriginal(entry, local) != Removal.DONE) return
        }
        queue.remove(listOf(entry))
    }

    private suspend fun deleteOriginal(entry: PendingDeletion, copy: Note?): Removal {
        val dir = urls.plainFolderUrl(server, entry.folderName)
        val name = "${entry.id}.json"
        val listed = dav.listOrNull(dir)?.filter { it.name == name }.orEmpty()
        val original = readNote(entry.id, entry.folderName) ?: return if (listed.isEmpty()) Removal.DONE else Removal.WAIT
        val file = listed.singleOrNull()?.takeIf { stillRequested(entry, copy) } ?: return Removal.WAIT
        check(samePath(file.path, dir + name))
        matchesSource(entry, file, original, copy).takeIf { it != Removal.DONE }?.let { return it }
        currentCoroutineContext().ensureActive()
        try {
            dav.delete(dir + name, file.etag)
        } catch (e: WebDavException) {
            if (!e.isWebDavNotFound()) throw e
        }
        return Removal.DONE
    }

    private fun matchesSource(entry: PendingDeletion, file: WebDavResource, original: Note, copy: Note?): Removal {
        val queuedAt = checkNotNull(entry.queuedAt)
        if (file.isDirectory) return Removal.WAIT
        if (copy != null) {
            val intact = original.updatedAt <= queuedAt && copy.updatedAt >= original.updatedAt && copy.textHash() == original.textHash()
            return if (intact) Removal.DONE else Removal.WAIT
        }
        // Gleicher ETag belegt die zuletzt hier gesehene Fassung, dann zählt keine Uhr. Nur ohne ETag entscheidet sie.
        val cached = ETagCache(prefs).getJsonETag(entry.id)
        val known = if (cached != null && file.etag != null) etagsMatch(cached, file.etag) else original.updatedAt <= queuedAt
        return if (known) Removal.DONE else Removal.NEWER
    }

    private suspend fun stillRequested(entry: PendingDeletion, copy: Note?): Boolean {
        val local = localNote(entry.id)
        val matches = if (entry.isMove) local == copy else local == null || folders.isLocalOnly(local.folderName)
        return matches && entry in queue.getForCurrentTarget()
    }

    private fun localNote(id: String): Note? {
        val file = File(storage.getNotesDir(), "$id.json")
        return if (file.exists()) checkedNote(file.readText(), id) else null
    }

    fun readNote(id: String, folder: String?): Note? = try {
        check(PendingServerDeletions.validPath(id, folder))
        val bytes = dav.get(urls.plainFolderUrl(server, folder) + "$id.json").use { it.readBytes() }
        checkedNote(bytes.decodeToString(throwOnInvalidSequence = true), id)
    } catch (e: WebDavException) {
        if (!e.isWebDavNotFound()) throw e
        null
    }

    /** DONE: gelöscht oder nachweislich weg. WAIT: später erneut prüfen. NEWER: Der Server hat eine hier unbekannte Fassung. */
    private enum class Removal { DONE, WAIT, NEWER }

    companion object {
        private val METADATA = setOf(FolderSyncManager.FOLDERS_FILE_NAME, DeletionSyncManager.DELETIONS_FILE_NAME)

        private fun samePath(path: String, url: String) = comparablePath(path) == comparablePath(URI(url).path)

        /** Strenger als [Note.fromJson], das bei fehlender ID eine neue vergäbe. */
        fun checkedNote(text: String, id: String): Note {
            val obj = strictJson.fromJson(text, JsonObject::class.java)
            check(obj.requiredString("id") == id)
            obj.timestamp("updatedAt")
            check(obj["title"].asJsonPrimitive.isString && obj["content"].asJsonPrimitive.isString)
            return checkNotNull(Note.fromJson(text)).also { check(it.id == id) }
        }
    }
}
