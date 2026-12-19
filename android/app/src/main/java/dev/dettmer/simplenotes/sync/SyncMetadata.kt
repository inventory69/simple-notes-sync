package dev.dettmer.simplenotes.sync

import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.Strictness
import dev.dettmer.simplenotes.crypto.E2eeState
import dev.dettmer.simplenotes.storage.FolderMeta
import dev.dettmer.simplenotes.sync.webdav.WebDavClient
import dev.dettmer.simplenotes.sync.webdav.WebDavException
import dev.dettmer.simplenotes.sync.webdav.isWebDavNotFound
import dev.dettmer.simplenotes.utils.FolderNameValidator

internal val strictJson = GsonBuilder().setStrictness(Strictness.STRICT).create()

/** Nur HTTP 404 bedeutet fehlend. Auch eine leere Antwort mit HTTP 200 ist ein Lesefehler. */
internal fun WebDavClient.readMetadata(url: String, state: E2eeState, kind: String): JsonElement? = try {
    val bytes = state.open(kind, get(url).use { it.readBytes() })
    checkNotNull(strictJson.fromJson(bytes.decodeToString(throwOnInvalidSequence = true), JsonElement::class.java))
} catch (e: WebDavException) {
    if (!e.isWebDavNotFound()) throw e
    null
}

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
