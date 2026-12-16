package dev.dettmer.simplenotes.crypto

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import dev.dettmer.simplenotes.utils.Logger
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlin.system.measureTimeMillis
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Die E2EE-Testvektoren (`src/test/resources/e2ee-vectors.json`) mit den Krypto-Providern des Geräts,
 * vor allem auf Android 7, wo `SecretKeyFactory` kein `PBKDF2WithHmacSHA256` kennt. Loggt die Dauer einer
 * Ableitung, ab API 26 auch die der Plattform (Tag `E2eeCryptoInstrumentedTest`).
 *
 * Per `am instrument`, nicht `connectedAndroidTest`, das die App danach deinstalliert:
 *   adb shell am instrument -w -r \
 *     -e class dev.dettmer.simplenotes.crypto.E2eeCryptoInstrumentedTest \
 *     dev.dettmer.simplenotes.debug.test/androidx.test.runner.AndroidJUnitRunner
 */
@RunWith(AndroidJUnit4::class)
class E2eeCryptoInstrumentedTest {
    private val vectors = checkNotNull(javaClass.getResourceAsStream("/e2ee-vectors.json"))
        .use { JsonParser.parseString(it.readBytes().toString(Charsets.UTF_8)).asJsonObject }

    @Test
    fun vectorsMatchOnDevice() {
        vectors.getAsJsonArray("kdf").map { it.asJsonObject }.forEach {
            assertEquals(it.str("key"), E2eeCrypto.kek(it.str("secret"), it.hex("salt"), it["iterations"].asInt).toHexString())
        }
        vectors.getAsJsonArray("containers").map { it.asJsonObject }.forEach {
            val sealed = E2eeCrypto.seal(it.hex("key"), it.str("context"), it.hex("plaintext"), it.hex("nonce"))
            assertEquals(it.str("sealed"), sealed.toHexString())
            assertArrayEquals(it.hex("plaintext"), E2eeCrypto.open(it.hex("key"), it.str("context"), sealed))
        }
        val case = vectors.getAsJsonObject("marker")
        val marker = E2eeMarker.parse(case.getAsJsonObject("json").toString())
        val millis = measureTimeMillis {
            assertArrayEquals(case.hex("masterKey"), marker.unlockWithPassphrase(case.str("passphrase")))
        }
        assertArrayEquals(case.hex("masterKey"), marker.unlockWithRecoveryCode(case.str("recoveryInput")))
        Logger.i(TAG, "API ${Build.VERSION.SDK_INT}: unlock with passphrase took $millis ms")
    }

    @Test
    fun ownDerivationMatchesPlatformAndIsTimed() {
        val salt = ByteArray(SALT_BYTES) { it.toByte() }
        val own: ByteArray
        val ownMillis = measureTimeMillis { own = E2eeCrypto.kek(PASSPHRASE, salt, E2eeMarker.ITERATIONS) }
        Logger.i(TAG, "API ${Build.VERSION.SDK_INT}: own PBKDF2 took $ownMillis ms")
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val spec = PBEKeySpec(PASSPHRASE.toCharArray(), salt, E2eeMarker.ITERATIONS, KEY_BITS)
        val platform: ByteArray
        val platformMillis = measureTimeMillis {
            platform = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        }
        Logger.i(TAG, "API ${Build.VERSION.SDK_INT}: platform PBKDF2 took $platformMillis ms")
        assertArrayEquals(platform, own)
    }

    private fun JsonObject.str(name: String): String = get(name).asString

    private fun JsonObject.hex(name: String): ByteArray = str(name).hexToByteArray()

    private companion object {
        const val TAG = "E2eeCryptoInstrumentedTest"
        const val PASSPHRASE = "Grüße aus Köln"
        const val SALT_BYTES = 16
        const val KEY_BITS = 256
    }
}
