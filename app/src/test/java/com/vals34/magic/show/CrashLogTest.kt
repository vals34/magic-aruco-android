package com.vals34.magic.show

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicBoolean

/** PR v0.8 fiabilité : dernier plantage écrit localement, puis gestionnaire précédent rappelé. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CrashLogTest {
    @get:Rule val tmp = TemporaryFolder()
    private val device = DeviceInfo("0.8.0", "OnePlus", "GM1925", "10 (API 29)")

    @Test
    fun crashIsWrittenThenPreviousHandlerCalled() {
        val file = tmp.newFile("crash.txt")
        val called = AtomicBoolean(false)
        val previous = Thread.UncaughtExceptionHandler { _, _ -> called.set(true) }
        val h = CrashLog.handler(
            file = file,
            device = { device },
            redactions = { listOf("Dame de coeur", "482915") },
            previous = previous,
            now = { "2026-12-26T10:00:00+01:00" },
        )
        val boom = IllegalStateException("plantage dans ctl avec Dame de coeur et 482915", IllegalArgumentException("cause profonde"))
        h.uncaughtException(Thread("main"), boom)
        assertTrue("le gestionnaire précédent doit être appelé", called.get())
        val text = file.readText()
        assertTrue(text.contains("Étape : application"))
        assertTrue(text.contains("IllegalStateException"))
        assertTrue(text.contains("cause profonde"))
        assertTrue(text.contains("OnePlus GM1925"))
        assertTrue(text.contains("0.8.0"))
        assertFalse(text.contains("Dame de coeur"))
        assertFalse(text.contains("482915"))
        // Les 15 premières lignes de pile (classe.méthode:ligne) sont ajoutées, sans plus.
        assertTrue(text.contains("Pile :"))
        val stackLines = text.substringAfter("Pile :\n").lines()
        assertTrue("au moins une ligne de pile", stackLines.size >= 1)
        assertTrue("15 lignes de pile au plus", stackLines.size <= ErrorReport.MAX_STACK_LINES)
        assertTrue("classe de test dans la pile", text.contains("CrashLogTest"))
    }

    @Test
    fun readReturnsNullWhenNoCrashFile() {
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        java.io.File(ctx.filesDir, CrashLog.FILE_NAME).delete()
        assertEquals(null, CrashLog.read(ctx))
    }
}
