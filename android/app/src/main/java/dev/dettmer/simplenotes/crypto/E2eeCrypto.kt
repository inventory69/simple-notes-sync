package dev.dettmer.simplenotes.crypto

import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import dev.dettmer.simplenotes.backup.pbkdf2HmacSha256
import java.io.IOException
import java.math.BigInteger
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.text.Normalizer
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 🔐 E2EE-Wire-Format, byte-genau wie in project-docs `simple-notes-sync/e2ee/format.md` (festgeschrieben
 * 16.12.2026). Rein, ohne Android-Abhängigkeit. Der Desktop baut dasselbe in `src-tauri/src/crypto.rs`,
 * beide prüfen sich gegen dieselbe `e2ee-vectors.json`.
 *
 * Container für alles: `"SNC1" · 0x01 · Nonce (12) · Ciphertext ‖ Tag (16)`, AES-256-GCM,
 * AAD = `0x01 ‖ UTF-8(Kontext)`. Der Kontext bindet den Inhalt an Dateiname und Zweck.
 */
object E2eeCrypto {
    const val KEY_BYTES = 32
    const val FOLDERS = "folders"
    const val DELETIONS = "deletions"
    const val WRAP_PASSPHRASE = "wrap:passphrase"
    const val WRAP_RECOVERY = "wrap:recovery"
    const val CANARY = "canary"

    private val MAGIC = "SNC1".toByteArray(Charsets.US_ASCII)
    private const val VERSION: Byte = 1
    private const val NONCE_BYTES = 12
    private const val TAG_BITS = 128
    private const val TAG_BYTES = 16
    private const val HEADER_BYTES = 4 + 1 + NONCE_BYTES
    internal const val MIN_SEALED_BYTES = HEADER_BYTES + TAG_BYTES

    /** Nur A-Z wird klein (format.md), lowercase() hielte sich nicht an die Regel und träfe Rust nicht. */
    fun noteContext(id: String) = "note:" + id.map { if (it in 'A'..'Z') it.lowercaseChar() else it }.joinToString("")

    fun assetContext(fileName: String) = "asset:$fileName"

    fun seal(key: ByteArray, context: String, plain: ByteArray): ByteArray = seal(key, context, plain, randomBytes(NONCE_BYTES))

    /** Mit fester Nonce nur für die Testvektoren. */
    internal fun seal(key: ByteArray, context: String, plain: ByteArray, nonce: ByteArray): ByteArray =
        MAGIC + VERSION + nonce + cipher(Cipher.ENCRYPT_MODE, key, context, nonce).doFinal(plain)

    /** Beginnt [data] wie ein Container dieser Version? Auch, wenn schon der Kopf abgeschnitten ist. */
    internal fun startsLikeContainer(data: ByteArray): Boolean {
        val head = MAGIC + VERSION
        return head.startsWith(data.copyOf(minOf(data.size, head.size)))
    }

    /** Wirft [E2eeException] bei falschem Schlüssel oder Kontext, Kürzung und fremdem Format. */
    fun open(key: ByteArray, context: String, sealed: ByteArray): ByteArray {
        // Zu kurz zuerst: JDK 17 wirft sonst eine ProviderException statt AEADBadTagException.
        val wellFormed = sealed.size >= MIN_SEALED_BYTES &&
            sealed.copyOf(MAGIC.size).contentEquals(MAGIC) &&
            sealed[MAGIC.size] == VERSION
        if (!wellFormed) throw E2eeException("Not an SNC1 version 1 container (${sealed.size} bytes)")
        val nonce = sealed.copyOfRange(MAGIC.size + 1, HEADER_BYTES)
        return try {
            cipher(Cipher.DECRYPT_MODE, key, context, nonce).doFinal(sealed, HEADER_BYTES, sealed.size - HEADER_BYTES)
        } catch (e: GeneralSecurityException) {
            throw E2eeException("Decryption failed for $context", e)
        }
    }

    /**
     * KEK aus Passphrase oder kanonischem Recovery-Code: NFC, UTF-8, PBKDF2-HMAC-SHA256. Immer die eigene
     * Ableitung, auch ab API 26: ein Pfad, den die JVM-Vektoren genau so prüfen, wie er am Gerät läuft.
     */
    fun kek(secret: String, salt: ByteArray, iterations: Int): ByteArray {
        require(secret.isNotEmpty()) { "Empty secret" }
        return pbkdf2HmacSha256(Normalizer.normalize(secret, Normalizer.Form.NFC), salt, iterations)
    }

    internal fun randomBytes(size: Int) = ByteArray(size).also { SecureRandom().nextBytes(it) }

    private fun cipher(mode: Int, key: ByteArray, context: String, nonce: ByteArray): Cipher {
        require(key.size == KEY_BYTES) { "AES-256 key expected" }
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
            updateAAD(byteArrayOf(VERSION) + context.toByteArray(Charsets.UTF_8))
        }
    }
}

internal fun ByteArray.startsWith(start: ByteArray): Boolean = start.size <= size && start.indices.all { this[it] == start[it] }

/** Recovery-Code: Crockford-Base32, 24 Zeichen = 120 Bit, angezeigt in sechs Vierergruppen. */
object RecoveryCode {
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    private const val LENGTH = 24
    private const val RANDOM_BYTES = 15
    private const val BITS = 5
    private const val MASK = 0x1f
    private const val GROUP = 4

    /** Neuer Code in kanonischer Form, ohne Trenner. */
    fun generate(): String = fromBytes(E2eeCrypto.randomBytes(RANDOM_BYTES))

    /** Je 5 Bit von vorn, höchstes Bit zuerst: 15 Byte ergeben genau 24 Zeichen, ohne Bias. */
    internal fun fromBytes(random: ByteArray): String {
        require(random.size == RANDOM_BYTES)
        val n = BigInteger(1, random)
        return (LENGTH - 1 downTo 0).map { ALPHABET[n.shiftRight(BITS * it).toInt() and MASK] }.joinToString("")
    }

    fun format(code: String): String = code.chunked(GROUP).joinToString("-")

    /** Eingabe → kanonische Form, null bei falschem Format. Alles außer ASCII-Buchstaben und -Ziffern fällt weg. */
    fun normalize(input: String): String? {
        val code = input.filter { it in '0'..'9' || it in 'a'..'z' || it in 'A'..'Z' }
            .uppercase(Locale.ROOT)
            .replace('O', '0')
            .replace('I', '1')
            .replace('L', '1')
        return code.takeIf { it.length == LENGTH && it.all { c -> c in ALPHABET } }
    }
}

/**
 * Inhalt von `<sf>-e2ee/e2ee.json`: der Masterkey zweimal gewrappt (Passphrase, Recovery-Code) und die Canary.
 * [parse] prüft alles, bevor gerechnet wird, denn die Datei kommt vom Server.
 */
class E2eeMarker private constructor(private val passphrase: Kek, private val recovery: Kek, private val canary: ByteArray) {
    private class Kek(val salt: ByteArray, val iterations: Int, val wrap: ByteArray)

    /** Masterkey per Passphrase. Falsche Passphrase: [E2eeException]. */
    fun unlockWithPassphrase(passphrase: String): ByteArray = unlock(this.passphrase, passphrase, E2eeCrypto.WRAP_PASSPHRASE)

    /** Masterkey per Recovery-Code in beliebiger Eingabeform. Falsches Format oder falscher Code: [E2eeException]. */
    fun unlockWithRecoveryCode(input: String): ByteArray {
        val code = RecoveryCode.normalize(input) ?: throw E2eeException("Invalid recovery code format")
        return unlock(recovery, code, E2eeCrypto.WRAP_RECOVERY)
    }

    /** Wirft [E2eeException], wenn [masterKey] nicht mehr zu diesem Marker passt. Vor jedem Schreiben (Slice 4). */
    fun verify(masterKey: ByteArray) {
        if (!E2eeCrypto.open(masterKey, E2eeCrypto.CANARY, canary).contentEquals(CANARY_TEXT)) {
            throw E2eeException("Canary text mismatch")
        }
    }

    private fun unlock(kek: Kek, secret: String, context: String): ByteArray {
        val masterKey = E2eeCrypto.open(E2eeCrypto.kek(secret, kek.salt, kek.iterations), context, kek.wrap)
        verify(masterKey)
        return masterKey
    }

    companion object {
        const val FORMAT = "simple-notes-e2ee"
        const val ITERATIONS = 600_000
        private const val VERSION = 1
        private const val MAX_ITERATIONS = 10_000_000
        private const val SALT_BYTES = 16
        private val CANARY_TEXT = FORMAT.toByteArray(Charsets.UTF_8)

        /** Neuer Marker für [masterKey]: zufällige Salts, [ITERATIONS], beide Wraps, Canary. */
        fun create(masterKey: ByteArray, passphrase: String, recoveryCode: String): String {
            val code = requireNotNull(RecoveryCode.normalize(recoveryCode)) { "Invalid recovery code" }

            fun kek(secret: String, context: String) = JsonObject().apply {
                val salt = E2eeCrypto.randomBytes(SALT_BYTES)
                addProperty("salt", salt.toHexString())
                addProperty("iterations", ITERATIONS)
                addProperty("wrap", E2eeCrypto.seal(E2eeCrypto.kek(secret, salt, ITERATIONS), context, masterKey).toHexString())
            }
            return JsonObject().apply {
                addProperty("format", FORMAT)
                addProperty("version", VERSION)
                add("passphrase", kek(passphrase, E2eeCrypto.WRAP_PASSPHRASE))
                add("recovery", kek(code, E2eeCrypto.WRAP_RECOVERY))
                addProperty("canary", E2eeCrypto.seal(masterKey, E2eeCrypto.CANARY, CANARY_TEXT).toHexString())
            }.toString()
        }

        /** Liest e2ee.json. Wirft [E2eeException] bei allem, was nicht genau diesem Format entspricht. */
        fun parse(json: String): E2eeMarker {
            val root = try {
                JsonParser.parseString(json) as? JsonObject
            } catch (e: JsonParseException) {
                throw E2eeException("e2ee.json is not JSON", e)
            } ?: invalid("not an object")
            if (root.primitive("format").takeIf { it.isString }?.asString != FORMAT) invalid("format")
            val version = root.integer("version")
            if (version != null && version > VERSION) throw E2eeException("e2ee.json version $version", newerVersion = true)
            if (version != VERSION) invalid("unsupported version")
            val wrapBytes = E2eeCrypto.MIN_SEALED_BYTES + E2eeCrypto.KEY_BYTES
            return E2eeMarker(
                passphrase = root.kek("passphrase", wrapBytes),
                recovery = root.kek("recovery", wrapBytes),
                canary = root.hex("canary", E2eeCrypto.MIN_SEALED_BYTES + CANARY_TEXT.size)
            )
        }

        private fun JsonObject.kek(name: String, wrapBytes: Int): Kek {
            val kek = get(name) as? JsonObject ?: invalid("$name missing")
            val iterations = kek.integer("iterations")?.takeIf { it in ITERATIONS..MAX_ITERATIONS }
                ?: invalid("$name iterations outside $ITERATIONS..$MAX_ITERATIONS")
            return Kek(kek.hex("salt", SALT_BYTES), iterations, kek.hex("wrap", wrapBytes))
        }

        /** Nur echte JSON-Zahlen ohne Nachkommastellen, kein String, kein 6e5. */
        private fun JsonObject.integer(name: String): Int? = primitive(name).takeIf { it.isNumber }?.asString?.toIntOrNull()

        private fun JsonObject.hex(name: String, size: Int): ByteArray {
            val text = primitive(name).takeIf { it.isString }?.asString ?: invalid("$name not a string")
            val bytes = try {
                text.hexToByteArray()
            } catch (e: IllegalArgumentException) {
                throw E2eeException("Invalid e2ee.json: $name not hex", e)
            }
            if (bytes.size != size) invalid("$name has ${bytes.size} bytes, expected $size")
            return bytes
        }

        private fun JsonObject.primitive(name: String): JsonPrimitive = get(name) as? JsonPrimitive ?: invalid("$name missing")

        private fun invalid(why: String): Nothing = throw E2eeException("Invalid e2ee.json: $why")
    }
}

/**
 * Nicht entschlüsselbar, nicht lesbar oder kein gültiges Format. Eine [IOException], damit jede Lesestelle des Syncs sie
 * behandelt wie ein gescheitertes Lesen: nichts überschreiben, nichts lokal schreiben (Slice 4).
 *
 * @param newerVersion `e2ee.json` einer neueren Version: App aktualisieren, nie als Fehler, der etwas löscht.
 */
class E2eeException(message: String, cause: Throwable? = null, val newerVersion: Boolean = false) : IOException(message, cause)
