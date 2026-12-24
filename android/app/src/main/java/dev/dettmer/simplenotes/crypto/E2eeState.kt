package dev.dettmer.simplenotes.crypto

/**
 * 🔐 E2EE-Zustand eines Sync-Ziels, einmal pro Lauf aus Marker, Schlüssel und Layout-Flag gebaut (Slice 4,
 * `project-docs/simple-notes-sync/e2ee/slice-4.md`). Nur [Plain] und [Unlocked] dürfen den Server anfassen.
 *
 * [seal] und [open] sind die einzige Stelle, an der Bytes ver- oder entschlüsselt werden. [Plain] reicht durch, alle
 * gesperrten Zustände werfen [E2eeException]: Ein Pfad, der sie trotz Sperre erreicht, schreibt dann nichts, statt
 * Klartext in den verschlüsselten Ordner zu legen.
 */
sealed class E2eeState {
    /** Kein Marker, kein Schlüssel, kein Flag: Klartext wie bisher. */
    data object Plain : E2eeState() {
        override fun seal(context: String, plain: ByteArray) = plain

        override fun open(context: String, data: ByteArray) = data

        override fun isCutOff(found: ByteArray, plain: ByteArray) = found.size < plain.size && plain.startsWith(found)

        override fun isCutOffJson(context: String, found: ByteArray) =
            endsInsideJson(found) && !NEWER_LIST.containsMatchIn(found.decodeToString())
    }

    /** Marker da, Schlüssel für dieses Ziel passt zur Canary. */
    class Unlocked(private val masterKey: ByteArray) : E2eeState() {
        override fun seal(context: String, plain: ByteArray) = E2eeCrypto.seal(masterKey, context, plain)

        override fun open(context: String, data: ByteArray) = E2eeCrypto.open(masterKey, context, data)

        override fun sealedSize(plainSize: Long) = plainSize + E2eeCrypto.MIN_SEALED_BYTES

        override fun isCutOff(found: ByteArray, plain: ByteArray) =
            found.size < sealedSize(plain.size.toLong()) && E2eeCrypto.startsLikeContainer(found)

        override fun isCutOffJson(context: String, found: ByteArray) = try {
            open(context, found)
            false
        } catch (_: E2eeException) {
            E2eeCrypto.startsLikeContainer(found)
        }

        override fun toString() = "Unlocked"
    }

    /** Marker da, aber kein oder ein unpassender Schlüssel, oder der Marker ist kaputt. „Passphrase eingeben“. */
    data object Locked : E2eeState()

    /** Dieses Gerät verschlüsselt das Ziel, der Marker fehlt. Nie still zurück auf Klartext, sonst reichte ein DELETE. */
    data object MarkerGone : E2eeState()

    /** Marker einer neueren Version: App aktualisieren. */
    data object NewerVersion : E2eeState()

    val canSync: Boolean get() = this is Plain || this is Unlocked

    open fun seal(context: String, plain: ByteArray): ByteArray = throw E2eeException("E2EE $this, nothing written")

    /** Wirft [E2eeException], wenn [data] nicht zu Schlüssel und [context] passt. */
    open fun open(context: String, data: ByteArray): ByteArray = throw E2eeException("E2EE $this, nothing read")

    /** So groß wird [seal] aus [plainSize] Bytes. */
    open fun sealedSize(plainSize: Long): Long = plainSize

    /**
     * Ist [found] sicher nur der Rest eines abgebrochenen Uploads von [plain]? Nur für Inhalte, die unter ihrem Namen nie
     * wechseln (Bilder): Verschlüsselt steht damit die Länge fest, eine andere Versionsnummer zählt nicht als Rest.
     */
    open fun isCutOff(found: ByteArray, plain: ByteArray): Boolean = false

    /**
     * Ist [found] nur der Rest einer JSON-Datei, deren Upload abgerissen ist? Der Inhalt ist nicht bekannt. Verschlüsselt
     * reicht, dass der Kopf zu dieser Version passt und der Schlüssel nicht: Er ist gegen die Canary geprüft, die Datei
     * könnte kein Gerät mehr lesen. Klartext oder ein neueres Format an dieser Stelle zählt nicht als Rest.
     */
    open fun isCutOffJson(context: String, found: ByteArray): Boolean = false

    companion object {
        /**
         * @param markerJson Inhalt von `e2ee.json`, `null` = kein Marker.
         * @param masterKey gespeicherter Schlüssel für dieses Ziel ([E2eeKeyStore.load]).
         * @param enabled Layout-Flag für dieses Ziel. [Unlocked] nur damit, sonst gingen Ciphertexte in den
         *   Klartext-Ordner (Schlüssel da, Flag weg: alte Prefs zurückgespielt).
         */
        fun of(markerJson: String?, masterKey: ByteArray?, enabled: Boolean): E2eeState {
            if (markerJson == null) return if (masterKey != null || enabled) MarkerGone else Plain
            val marker = try {
                E2eeMarker.parse(markerJson)
            } catch (e: E2eeException) {
                return if (e.newerVersion) NewerVersion else Locked
            }
            if (masterKey == null || !enabled) return Locked
            return try {
                marker.verify(masterKey)
                Unlocked(masterKey)
            } catch (_: E2eeException) {
                Locked
            }
        }
    }
}

/** `"version"` über 1. In den Listen steht sie nur vorn, Anführungszeichen in Namen sind maskiert. */
private val NEWER_LIST = Regex(""""version"\s*:\s*([2-9]|1\d)""")

/** Hört [json] mitten in einer Liste oder einem Objekt auf? Eine leere Datei auch. */
// ponytail: zählt nur Klammern. Ein anderer Syntaxfehler davor fiele nicht auf, den schreibt aber keine der Apps.
internal fun endsInsideJson(json: ByteArray): Boolean {
    var depth = 0
    var inString = false
    var escaped = false
    val text = json.decodeToString().trim()
    for (c in text) {
        when {
            escaped -> escaped = false
            inString -> if (c == '\\') escaped = true else inString = c != '"'
            c == '"' -> inString = true
            c == '{' || c == '[' -> depth++
            c == '}' || c == ']' -> depth--
        }
    }
    return text.isEmpty() || (depth > 0 && text[0] in "{[")
}
