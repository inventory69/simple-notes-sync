package dev.dettmer.simplenotes.ui.settings

import android.app.Application
import dev.dettmer.simplenotes.utils.Constants
import dev.dettmer.simplenotes.utils.FakeSharedPreferences
import io.mockk.every
import io.mockk.mockk
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** Die App-Sperre baut den Screen beim Entsperren neu auf, und der ruft dabei `refresh()`. */
class E2eeSettingsDialogTest {
    private lateinit var tmpDir: File
    private lateinit var e2ee: E2eeSettings

    @Before
    fun setUp() {
        tmpDir = Files.createTempDirectory("e2ee-dialog-test").toFile()
        val prefs = FakeSharedPreferences()
        prefs.edit().putBoolean(Constants.KEY_OFFLINE_MODE, true).apply()
        val app = mockk<Application>(relaxed = true) {
            every { filesDir } returns tmpDir
            every { getSharedPreferences(any(), any()) } returns prefs
            every { applicationContext } returns this
        }
        e2ee = E2eeSettings(
            SettingsContext(app, CoroutineScope(Dispatchers.Unconfined), prefs, MutableSharedFlow(), MutableSharedFlow())
        )
    }

    @After
    fun tearDown() {
        tmpDir.deleteRecursively()
    }

    @Test
    fun `returning from the app lock keeps the recovery code and does not start a check`() {
        val dialog = E2eeDialog.ShowCode("passphrase", e2ee.newRecoveryCode())
        e2ee.showDialog(dialog)

        e2ee.refresh()

        assertEquals(dialog, e2ee.dialog.value)
        assertEquals(E2eeSettings.Status.Checking, e2ee.status.value)
    }

    @Test
    fun `refresh checks again once the dialog is closed`() {
        e2ee.showDialog(E2eeDialog.Verify)
        e2ee.showDialog(null)

        e2ee.refresh()

        assertEquals(E2eeSettings.Status.NoServer, e2ee.status.value)
    }
}
