package dev.dettmer.simplenotes.sync

import android.content.SharedPreferences
import androidx.core.content.edit
import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.Strictness
import dev.dettmer.simplenotes.crypto.E2eeException
import dev.dettmer.simplenotes.crypto.E2eeState
import dev.dettmer.simplenotes.storage.FolderMeta
import dev.dettmer.simplenotes.sync.webdav.WebDavClient
import dev.dettmer.simplenotes.sync.webdav.WebDavException
import dev.dettmer.simplenotes.sync.webdav.WebDavResource
import dev.dettmer.simplenotes.sync.webdav.etagsMatch
import dev.dettmer.simplenotes.sync.webdav.isWebDavNotFound
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.FolderNameValidator
import java.io.IOException
import java.nio.charset.CharacterCodingException

internal val strictJson = GsonBuilder().setStrictness(Strictness.STRICT).create()

internal fun parseMetadata(bytes: ByteArray, state: E2eeState, kind: String): JsonElement {
    val text = state.open(kind, bytes).decodeToString(throwOnInvalidSequence = true)
    return checkNotNull(strictJson.fromJson(text, JsonElement::class.java))
}

/** Nur HTTP 404 bedeutet fehlend. Auch eine leere Antwort mit HTTP 200 ist ein Lesefehler. */
internal fun WebDavClient.readMetadata(url: String, state: E2eeState, kind: String): JsonElement? = try {
    parseMetadata(get(url).use { it.readBytes() }, state, kind)
} catch (e: WebDavException) {
    if (!e.isWebDavNotFound()) throw e
    null
}

/**
 * 🆕 v2.28.0: Die gemeinsame Liste unter [url], wenn sie nachweislich nur der Rest eines abgerissenen Uploads ist: ganz
 * geladen und trotzdem mittendrin zu Ende. Nur so eine darf ein Gerät durch seinen Stand ersetzen, mit ihrem ETag als
 * `If-Match`. Netzfehler werfen, falscher Schlüssel und neueres Format ergeben `null`. Dieselbe Regel gilt in der Desktop-App.
 */
internal fun WebDavClient.findCutOffList(url: String, state: E2eeState, kind: String): WebDavResource? {
    val file = list(url, 0).firstOrNull() ?: return null
    val found = get(url).use { it.readBytes() }
    return file.takeIf { it.etag != null && it.contentLength == found.size.toLong() && state.isCutOffJson(kind, found) }
}

/** Lag [rest] beim letzten Mal schon genauso da? Sonst träfe das Ersetzen einen Upload, der gerade noch läuft. */
internal fun SharedPreferences.sawBefore(rest: WebDavResource, kind: String): Boolean {
    val key = "etag_json_rest_$kind"
    return etagsMatch(rest.etag, getString(key, null)).also { seen -> if (!seen) edit { putString(key, rest.etag) } }
}

/** So lange liegt die Löschliste unverändert da, dass alle Einträge darin abgelaufen sind. Dann verliert niemand etwas. */
internal fun WebDavResource.hasOnlyExpiredDeletions(): Boolean =
    modified?.let { System.currentTimeMillis() - it.time > Constants.TRASH_RETENTION_MS } == true

/** Ganz gelesen, aber nicht zu verstehen. Ein Netzfehler oder eine HTTP-Antwort sagt über den Inhalt nichts. */
internal fun Exception.meansUnreadable(): Boolean = this !is IOException || this is E2eeException || this is CharacterCodingException

internal fun JsonObject.requiredString(name: String): String =
    getAsJsonPrimitive(name).also { check(it.isString) }.asString.also { check(it.isNotBlank()) }

internal fun JsonObject.timestamp(name: String): Long =
    getAsJsonPrimitive(name).also { check(it.isNumber) }.asString.toLong().also { check(it >= 0) }

internal fun JsonElement.folderEntries(legacy: Boolean = false): List<FolderMeta> {
    val entries = asJsonArray.map { element ->
        if (legacy && element.isJsonPrimitive && element.asJsonPrimitive.isString) {
            FolderMeta(element.asString)
        } else {
            val obj = element.asJsonObject
            val color = obj.get("color")?.takeUnless { it.isJsonNull }?.asJsonPrimitive
            val deleted = obj.get("deleted")?.asJsonPrimitive
            check(color == null || color.isString)
            check(deleted == null || deleted.isBoolean)
            FolderMeta(obj.requiredString("name"), color?.asString, obj.timestamp("updatedAt"), deleted?.asBoolean ?: false)
        }
    }
    check(entries.all { FolderNameValidator.isValid(it.name) })
    check(entries.distinctBy { it.name.lowercase() }.size == entries.size)
    return entries
}
