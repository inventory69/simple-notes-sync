package dev.dettmer.simplenotes.sync

import android.content.Context
import dev.dettmer.simplenotes.crypto.startsWith
import dev.dettmer.simplenotes.sync.webdav.WebDavClient
import dev.dettmer.simplenotes.sync.webdav.etagsMatch
import dev.dettmer.simplenotes.utils.Logger
import java.io.File
import java.io.IOException

/**
 * 🆕 v2.28.0: Was dieses Gerät zuletzt für eine Notiz geschickt hat, bis der Server es bestätigt.
 *
 * Bricht ein PUT ab, kann auf dem Server eine halbe Datei mit neuem ETag liegen bleiben (hacdias/webdav bis v6.0.0 leert die
 * alte zuerst), oder sie kam ganz an und nur die Antwort fehlt. Beides sah aus wie die Änderung eines anderen Geräts. Ist die
 * Datei ein Anfang der gemerkten Bytes, ist sie von hier. Verschlüsselt beweist das schon die Nonce am Anfang, ein falscher
 * Schlüssel oder ein neueres Format können nicht passen. Alles andere bleibt ein Konflikt.
 *
 * Dieselbe Regel gilt in der Desktop-App.
 */
internal class SentUploads(context: Context, private val eTagCache: ETagCache, private val urlBuilder: SyncUrlBuilder) {
    // Nicht im Backup, auf einem anderen Gerät beweisen die Bytes nichts. Erst bei Gebrauch: Der Sync-Dienst entsteht auch auf
    // dem Main Thread, und der Pfad kostet einen Plattenzugriff.
    private val dir by lazy { File(context.noBackupFilesDir, "sent_uploads") }

    /** Vor dem PUT. Scheitert das, fehlt später nur der Beweis, und es bleibt beim Konflikt. */
    fun remember(noteId: String, bytes: ByteArray) {
        try {
            dir.mkdirs()
            File(dir, noteId).writeBytes(bytes)
        } catch (e: IOException) {
            Logger.w(TAG, "⚠️ Sent bytes of $noteId not stored: ${e.message}")
        }
    }

    fun has(noteId: String): Boolean = File(dir, noteId).exists()

    fun forget(noteId: String) {
        File(dir, noteId).delete()
    }

    /** Räumt weg, was zu keiner Notiz und keinem Löschauftrag mehr gehört. [inUse] läuft nur, wenn etwas gemerkt ist. */
    suspend fun tidy(inUse: suspend () -> Set<String>) {
        val stored = dir.listFiles().orEmpty()
        if (stored.isEmpty()) return
        val ids = inUse()
        stored.filter { it.name !in ids }.forEach { it.delete() }
    }

    /**
     * Stammt [file] von hier, gilt ihr ETag ab jetzt als bekannt, als wäre die Antwort auf den PUT angekommen. Der Upload
     * danach trägt ihn als `If-Match`: Wächst die Datei gerade noch, scheitert er.
     *
     * Kostet ein GET, aber nur, wenn etwas gemerkt ist und der Server einen anderen ETag nennt. Netzfehler werfen, sie
     * beweisen nichts. Ein verkürzter Download auch nicht, deshalb muss die Länge aus dem Listing stimmen.
     */
    fun adopt(webdav: WebDavClient, serverUrl: String, file: ServerCopy): Boolean {
        val noteId = file.noteId
        if (file.etag == null || !has(noteId) || etagsMatch(file.etag, eTagCache.getJsonETag(noteId))) return false
        val found = webdav.get(urlBuilder.getNotesFolderUrl(serverUrl, file.folder) + "$noteId.json").use { it.readBytes() }
        if (found.size.toLong() != file.size || !File(dir, noteId).readBytes().startsWith(found)) return false
        Logger.i(TAG, "↩️ $noteId: ${found.size} bytes on the server are from an own upload that was cut off")
        eTagCache.batchUpdate(mapOf(ETagCache.jsonETagKey(noteId) to file.etag, ETagCache.contentHashKey(noteId) to null))
        return true
    }

    private companion object {
        const val TAG = "SentUploads"
    }
}
