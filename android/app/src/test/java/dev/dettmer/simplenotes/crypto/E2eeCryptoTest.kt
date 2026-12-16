package dev.dettmer.simplenotes.crypto

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.security.MessageDigest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Das E2EE-Format gegen `e2ee-vectors.json`. Die Datei erzeugt `make_vectors.py` in project-docs
 * (`simple-notes-sync/e2ee/`) unabhängig von App und Desktop. Der Desktop-Test in `src-tauri/src/crypto.rs`
 * liest eine Kopie und prüft denselben SHA-256.
 */
class E2eeCryptoTest {
    private val bytes = checkNotNull(javaClass.getResourceAsStream("/e2ee-vectors.json")).use { it.readBytes() }
    private val vectors = JsonParser.parseString(bytes.toString(Charsets.UTF_8)).asJsonObject

    @Test
    fun `fixture matches the desktop copy`() {
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
        assertEquals(VECTORS_SHA256, sha)
    }

    @Test
    fun `kek matches the vectors, NFD and NFC give the same key`() {
        vectors.list("kdf").forEach {
            val key = E2eeCrypto.kek(it.str("secret"), it.hex("salt"), it["iterations"].asInt)
            assertEquals(it.str("secret"), it.str("key"), key.toHexString())
        }
    }

    @Test
    fun `recovery codes and their normalization match the vectors`() {
        vectors.list("recoveryCodes").forEach {
            val code = RecoveryCode.fromBytes(it.hex("random"))
            assertEquals(it.str("code"), code)
            assertEquals(code, RecoveryCode.normalize(RecoveryCode.format(code)))
        }
        vectors.list("recoveryInputs").forEach {
            val expected = it["canonical"].takeUnless { c -> c.isJsonNull }?.asString
            assertEquals(it.str("input"), expected, RecoveryCode.normalize(it.str("input")))
        }
        val fresh = RecoveryCode.generate()
        assertEquals(fresh, RecoveryCode.normalize(RecoveryCode.format(fresh)))
    }

    @Test
    fun `note context is the lower-case id`() {
        vectors.list("noteContexts").forEach { assertEquals(it.str("context"), E2eeCrypto.noteContext(it.str("id"))) }
        assertEquals("asset:0123456789abcdef.PNG", E2eeCrypto.assetContext("0123456789abcdef.PNG"))
    }

    @Test
    fun `containers seal and open byte for byte`() {
        vectors.list("containers").forEach {
            val sealed = E2eeCrypto.seal(it.hex("key"), it.str("context"), it.hex("plaintext"), it.hex("nonce"))
            assertEquals(it.str("context"), it.str("sealed"), sealed.toHexString())
            assertArrayEquals(it.hex("plaintext"), E2eeCrypto.open(it.hex("key"), it.str("context"), it.hex("sealed")))
        }
    }

    @Test
    fun `tampered containers do not open`() {
        val note = vectors.list("containers").first()
        val key = note.hex("key")
        val context = note.str("context")
        val sealed = note.hex("sealed")
        val otherKey = key.copyOf().also { it[0] = (it[0] + 1).toByte() }
        val cases = mapOf(
            "other context" to { E2eeCrypto.open(key, "note:other", sealed) },
            "folders context" to { E2eeCrypto.open(key, E2eeCrypto.FOLDERS, sealed) },
            "wrong key" to { E2eeCrypto.open(otherKey, context, sealed) },
            "last byte cut" to { E2eeCrypto.open(key, context, sealed.copyOf(sealed.size - 1)) },
            "shorter than header and tag" to { E2eeCrypto.open(key, context, sealed.copyOf(E2eeCrypto.MIN_SEALED_BYTES - 1)) },
            "empty" to { E2eeCrypto.open(key, context, ByteArray(0)) },
            "magic" to { E2eeCrypto.open(key, context, sealed.flipped(0)) },
            "version byte" to { E2eeCrypto.open(key, context, sealed.copyOf().also { it[4] = 2 }) },
            "nonce" to { E2eeCrypto.open(key, context, sealed.flipped(5)) },
            "ciphertext" to { E2eeCrypto.open(key, context, sealed.flipped(sealed.size / 2)) },
            "tag" to { E2eeCrypto.open(key, context, sealed.flipped(sealed.size - 1)) }
        )
        cases.forEach { (name, open) -> assertThrows(name, E2eeException::class.java) { open() } }
    }

    @Test
    fun `marker unlocks with NFD passphrase and sloppy recovery code`() {
        val case = vectors.obj("marker")
        val marker = E2eeMarker.parse(case.obj("json").toString())
        val masterKey = case.hex("masterKey")

        assertArrayEquals(masterKey, marker.unlockWithPassphrase(case.str("passphrase")))
        assertArrayEquals(masterKey, marker.unlockWithRecoveryCode(case.str("recoveryInput")))
        marker.verify(masterKey)

        assertThrows(E2eeException::class.java) { marker.unlockWithPassphrase("Grüße aus Köln") }
        assertThrows(E2eeException::class.java) { marker.unlockWithRecoveryCode(RecoveryCode.fromBytes(ByteArray(15))) }
        assertThrows(E2eeException::class.java) { marker.unlockWithRecoveryCode("ABCD-EFGH") }
        assertThrows(E2eeException::class.java) { marker.verify(ByteArray(E2eeCrypto.KEY_BYTES)) }
    }

    @Test
    fun `invalid markers are refused before any key derivation`() {
        vectors.list("invalidMarkers").forEach {
            assertThrows(it.str("why"), E2eeException::class.java) { E2eeMarker.parse(it.obj("json").toString()) }
        }
        listOf("", "[]", "{", "null", "<html>Login</html>").forEach {
            assertThrows(it, E2eeException::class.java) { E2eeMarker.parse(it) }
        }
    }

    @Test
    fun `created marker round-trips and carries the slice-1 detection string`() {
        val masterKey = E2eeCrypto.randomBytes(E2eeCrypto.KEY_BYTES)
        val code = RecoveryCode.generate()
        val json = E2eeMarker.create(masterKey, "Grüße", RecoveryCode.format(code))

        assertTrue(json, json.contains("\"simple-notes-e2ee\""))
        val marker = E2eeMarker.parse(json)
        assertArrayEquals(masterKey, marker.unlockWithPassphrase("Grüße"))
        assertArrayEquals(masterKey, marker.unlockWithRecoveryCode(code.lowercase()))
        assertNotEquals(json, E2eeMarker.create(masterKey, "Grüße", code))
    }

    private fun ByteArray.flipped(index: Int) = copyOf().also { it[index] = (it[index].toInt() xor 1).toByte() }

    private fun JsonObject.list(name: String): List<JsonObject> = (get(name) as JsonArray).map { it.asJsonObject }

    private fun JsonObject.obj(name: String): JsonObject = getAsJsonObject(name)

    private fun JsonObject.str(name: String): String = get(name).asString

    private fun JsonObject.hex(name: String): ByteArray = str(name).hexToByteArray()

    private companion object {
        /** Gleicher Wert in `src-tauri/src/crypto.rs`. Ändert sich das Format, beide Kopien neu erzeugen. */
        const val VECTORS_SHA256 = "a58b2ad7fd72d20c87a34458614a21a43b3fef18b0ff7120e42049e4994ee44f"
    }
}
