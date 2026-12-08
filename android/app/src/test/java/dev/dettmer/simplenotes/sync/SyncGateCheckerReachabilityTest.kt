package dev.dettmer.simplenotes.sync

import android.content.Context
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.FakeSharedPreferences
import io.mockk.mockk
import java.net.BindException
import java.net.InetAddress
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeNoException
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * PR #188: Der Hostname liefert zwei Adressen, nur eine antwortet. So sieht ein Server aus,
 * dessen AAAA- oder A-Eintrag ins Leere zeigt. OkHttp probiert alle Adressen, der Gate-Check muss
 * das auch tun, sonst meldet der normale Sync "nicht erreichbar", obwohl der Sync selbst ginge.
 * Beide Richtungen, weil OkHttp (Fast Fallback) IPv6 zuerst versucht, der alte Socket aber die
 * erste DNS-Adresse nahm: Je nach Reihenfolge deckt nur einer der Fälle den toten ersten Versuch ab.
 */
class SyncGateCheckerReachabilityTest {
    private val server = MockWebServer()

    @After fun tearDown() {
        ConnectionManager.closeIdleConnections()
        server.shutdown()
    }

    @Test fun `gate reaches a server that answers only on the second address`() = runTest {
        assertReachableListeningOnly { it.last() }
    }

    @Test fun `gate reaches a server that answers only on the first address`() = runTest {
        assertReachableListeningOnly { it.first() }
    }

    private suspend fun TestScope.assertReachableListeningOnly(pick: (Array<InetAddress>) -> InetAddress) {
        val addresses = InetAddress.getAllByName("localhost")
        assumeTrue("localhost needs an IPv4 and an IPv6 address", addresses.map { it.javaClass }.toSet().size == 2)
        // Lauschen nur auf einer Adresse, die andere bleibt tot (Connection refused)
        try {
            server.start(pick(addresses), 0)
        } catch (e: BindException) {
            assumeNoException("localhost address resolves but cannot be bound (IPv6 disabled?)", e)
        }
        server.enqueue(MockResponse().setResponseCode(401))

        val prefs = FakeSharedPreferences()
        prefs.edit().putString(Constants.KEY_SERVER_URL, "http://localhost:${server.port}/").apply()
        val context: Context = mockk(relaxed = true)
        val gate = SyncGateChecker(context, prefs, UnconfinedTestDispatcher(testScheduler))

        assertEquals(Reachability.Reachable, gate.checkReachability())
    }
}
