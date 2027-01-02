package dev.dettmer.simplenotes.crypto

import android.content.Context
import android.content.SharedPreferences
import dev.dettmer.simplenotes.utils.CredentialKeyProvider
import io.mockk.every
import io.mockk.mockk
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** [E2eeKeyStore] auf der JVM: der [CredentialKeyProvider]-Seam ersetzt den AndroidKeyStore. */
class E2eeKeyStoreTest {
    private val stored = mutableMapOf<String, String?>()
    private val context = mockk<Context>(relaxed = true).also {
        every { it.applicationContext } returns it
        every { it.getSharedPreferences("e2ee", Context.MODE_PRIVATE) } returns fakePrefs()
    }
    private val masterKey = ByteArray(E2eeCrypto.KEY_BYTES) { it.toByte() }

    private fun keyStore(key: SecretKey?) = E2eeKeyStore(context, CredentialKeyProvider { key })

    private fun aesKey(seed: Int) = SecretKeySpec(ByteArray(E2eeCrypto.KEY_BYTES) { (it + seed).toByte() }, "AES")

    private val server = "https://dav.example/remote.php/dav/files/u/"

    @Test
    fun `saved key loads again`() {
        keyStore(aesKey(1)).save(masterKey, server, "notes")
        assertArrayEquals(masterKey, keyStore(aesKey(1)).load(server.trimEnd('/'), "notes"))
    }

    @Test
    fun `another server or sync folder gives null`() {
        keyStore(aesKey(1)).save(masterKey, server, "notes")
        assertNull("other sync folder", keyStore(aesKey(1)).load(server, "work"))
        assertNull("other server", keyStore(aesKey(1)).load("https://other.example/", "notes"))
        assertArrayEquals("back to the first target", masterKey, keyStore(aesKey(1)).load(server, "notes"))
    }

    @Test
    fun `http and https are the same server`() {
        keyStore(aesKey(1)).save(masterKey, server.replace("https://", "http://"), "notes")
        assertArrayEquals(masterKey, keyStore(aesKey(1)).load(server, "notes"))
    }

    @Test
    fun `nothing saved, keystore key gone or replaced gives null`() {
        assertNull(keyStore(aesKey(1)).load(server, "notes"))
        keyStore(aesKey(1)).save(masterKey, server, "notes")
        assertNull("prefs restored without the keystore key", keyStore(null).load(server, "notes"))
        assertNull("prefs restored onto a new keystore key", keyStore(aesKey(2)).load(server, "notes"))
    }

    @Test
    fun `clear forgets the key`() {
        keyStore(aesKey(1)).save(masterKey, server, "notes")
        keyStore(aesKey(1)).clear()
        assertNull(keyStore(aesKey(1)).load(server, "notes"))
    }

    private fun fakePrefs(): SharedPreferences {
        val editor = mockk<SharedPreferences.Editor>(relaxed = true)
        every { editor.putString(any(), any()) } answers {
            stored[firstArg()] = secondArg()
            editor
        }
        every { editor.remove(any()) } answers {
            stored.remove(firstArg<String>())
            editor
        }
        return mockk<SharedPreferences>().also {
            every { it.edit() } returns editor
            every { it.contains(any()) } answers { stored.containsKey(firstArg()) }
            every { it.getString(any(), any()) } answers { stored[firstArg()] ?: secondArg() }
        }
    }
}
