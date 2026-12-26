package com.vals34.magic.ui

import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.vals34.magic.MagicDeps
import com.vals34.magic.MainDispatcherRule
import com.vals34.magic.data.AppSettings
import com.vals34.magic.data.InMemorySettingsStore
import com.vals34.magic.data.QualitySummary
import com.vals34.magic.data.Role
import com.vals34.magic.data.SlotConfig
import com.vals34.magic.data.SlotQuality
import com.vals34.magic.fakes.FakeDeps
import com.vals34.magic.fakes.FakeReceiverEndpoint
import com.vals34.magic.link.ContentType
import com.vals34.magic.link.EmitterConfig
import com.vals34.magic.link.LinkCrypto
import com.vals34.magic.link.LinkState
import com.vals34.magic.link.PairingInfo
import com.vals34.magic.link.Prediction
import com.vals34.magic.link.ReceiverConfig
import com.vals34.magic.link.ReceiverEndpoint
import com.vals34.magic.link.ReceiverStatus
import com.vals34.magic.link.SlotContent
import com.vals34.magic.link.TcpEmitterEndpoint
import com.vals34.magic.link.TcpReceiverEndpoint
import com.vals34.magic.show.ShowState
import com.vals34.magic.vision.FrameTrack
import com.vals34.magic.vision.TrackData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Dernier point PR #19 : un seul ShowViewModel pour la vérification et le mode show (entrée PREFLIGHT),
 * une prédiction reçue pendant la vérification est rendue tout de suite, l'écoute est libérée en
 * quittant la vérification et reste ouverte entre vérification et show.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
class PreflightShowVmTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun battery(level: Int, charging: Boolean) = Intent(Intent.ACTION_BATTERY_CHANGED)
        .putExtra(BatteryManager.EXTRA_LEVEL, level)
        .putExtra(BatteryManager.EXTRA_SCALE, 100)
        .putExtra(BatteryManager.EXTRA_STATUS, if (charging) BatteryManager.BATTERY_STATUS_CHARGING else BatteryManager.BATTERY_STATUS_DISCHARGING)
        .putExtra(BatteryManager.EXTRA_PLUGGED, if (charging) BatteryManager.BATTERY_PLUGGED_AC else 0)

    private fun readyBase(role: Role = Role.RECEIVER): FakeDeps {
        val d = FakeDeps(tmp.newFolder(), InMemorySettingsStore(AppSettings(role = role, askCode = false)))
        d.store.importBase("v".byteInputStream())
        d.store.saveAnalysis(
            TrackData(1080, 1920, 90, listOf(FrameTrack(0, emptyList()))),
            QualitySummary(listOf(SlotQuality(0, 0.95f, 100, 85f)), emptyList()),
        )
        d.store.saveSlots(listOf(SlotConfig(0, type = ContentType.CARD, defaultValue = "AS")))
        return d
    }

    private fun waitFor(timeoutMs: Long = 10_000, what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (cond()) return
            Thread.sleep(20)
        }
        throw AssertionError("Délai dépassé : $what")
    }

    /** Modèle de SharedReceiverHost : une référence par acquire(), inner.stop() quand il n'en reste plus. */
    private class TrackingHost(val inner: FakeReceiverEndpoint = FakeReceiverEndpoint()) {
        var refs = 0
        var active = false
        var startCalls = 0
        var stopCalls = 0

        fun acquire(): ReceiverEndpoint {
            synchronized(this) { refs += 1 }
            return Handle()
        }

        private inner class Handle : ReceiverEndpoint {
            private var released = false
            override val state: StateFlow<LinkState> get() = inner.state
            override val predictions: Flow<Prediction> get() = inner.predictions
            override suspend fun start(): PairingInfo {
                synchronized(this@TrackingHost) { active = true; startCalls += 1 }
                return inner.start()
            }
            override suspend fun publishStatus(status: ReceiverStatus) = inner.publishStatus(status)
            override fun stop() {
                val stopInner = synchronized(this@TrackingHost) {
                    if (released) return
                    released = true
                    stopCalls += 1
                    refs = (refs - 1).coerceAtLeast(0)
                    if (refs == 0) {
                        active = false
                        true
                    } else false
                }
                if (stopInner) inner.stop()
            }
        }
    }

    @Test
    fun predictionDuringPreflightRendersOnceThenShowDisplaysVideoWithoutSecondRender() {
        val code = "482915"
        val secret = LinkCrypto.secretFromCode(code)
        val receiver = TcpReceiverEndpoint(ReceiverConfig(port = 0, advertisedHost = "127.0.0.1", code = code, secret = secret))
        val emitter = TcpEmitterEndpoint(EmitterConfig(pingIntervalMs = 500))
        val base = readyBase()
        base.engine.launcher = { CoroutineScope(Dispatchers.IO).launch { base.engine.runPending() } }
        val d = object : MagicDeps by base {
            override fun receiverEndpoint() = receiver
            override fun emitterEndpoint() = emitter
        }
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.sendStickyBroadcast(battery(80, charging = true))
        try {
            compose.setContent { MagicApp(d) }
            compose.onNodeWithText("5. Mode show").performClick()
            compose.waitUntil(10_000) {
                receiver.boundPort > 0 && compose.onAllNodesWithTag("preflight-pairing").fetchSemanticsNodes().isNotEmpty()
            }

            // Prédiction envoyée pendant que l'écran de vérification est affiché (vrais points TCP).
            val info = PairingInfo("127.0.0.1", receiver.boundPort, code, secret)
            kotlinx.coroutines.runBlocking {
                assertTrue(emitter.connect(info).isSuccess)
                assertTrue(emitter.send(Prediction("p-preflight", listOf(SlotContent(0, ContentType.CARD, "QH")))).isSuccess)
            }
            compose.waitUntil(10_000) {
                base.fakeRenderer.requests.size == 1 && base.engine.state.value is ShowState.Ready
            }
            assertEquals("rendu fait pendant la vérification", 1, base.fakeRenderer.requests.size)

            // « Démarrer le spectacle » montre la vidéo déjà rendue, sans second rendu.
            compose.onNodeWithTag("preflight-start").performScrollTo().assertIsEnabled().performClick()
            compose.waitUntil(5_000) {
                compose.onAllNodesWithTag("show-player").fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitForIdle()
            assertEquals("aucun second rendu", 1, base.fakeRenderer.requests.size)
            assertTrue(base.engine.state.value is ShowState.Ready)
            compose.onNodeWithTag("show-player").assertExists()
        } finally {
            emitter.close()
            receiver.stop()
        }
    }

    @Test
    fun leavingPreflightThreeTimesStopsServerAndShowKeepsConnection() {
        val host = TrackingHost()
        val base = readyBase()
        val d = object : MagicDeps by base {
            override fun receiverEndpoint() = host.acquire()
        }
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.sendStickyBroadcast(battery(80, charging = true))
        compose.setContent { MagicApp(d) }

        repeat(3) { i ->
            compose.onNodeWithText("5. Mode show").performClick()
            compose.waitUntil(5_000) {
                compose.onAllNodesWithTag("preflight-check-video").fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals("une référence pendant la visite ${i + 1}", 1, host.refs)
            assertTrue(host.active)
            compose.onNodeWithContentDescription("Retour").performClick()
            compose.waitUntil(5_000) {
                compose.onAllNodesWithTag("preflight-check-video").fetchSemanticsNodes().isEmpty()
            }
            compose.waitForIdle()
            assertEquals("plus aucune référence après la visite ${i + 1}", 0, host.refs)
            assertFalse("le serveur est arrêté après la visite ${i + 1}", host.active)
            assertEquals("un start par visite", i + 1, host.startCalls)
            assertEquals("un stop par visite", i + 1, host.stopCalls)
        }

        // Vérification -> mode show -> retour : la connexion n'est pas coupée entre les deux.
        compose.onNodeWithText("5. Mode show").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("preflight-check-video").fetchSemanticsNodes().isNotEmpty()
        }
        host.inner.state.value = LinkState.Connected("émetteur")
        compose.waitForIdle()
        compose.onNodeWithTag("preflight-start").performScrollTo().assertIsEnabled().performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("• En attente · émetteur connecté").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals("même référence dans le show", 1, host.refs)
        assertTrue("serveur toujours actif dans le show", host.active)
        assertTrue("connexion conservée", host.inner.state.value is LinkState.Connected)
        assertEquals("aucun stop en passant au show", 3, host.stopCalls)

        // Retour du show vers la vérification : même VM, même écoute.
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("preflight-check-video").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(1, host.refs)
        assertTrue(host.active)
        assertTrue("connexion conservée au retour", host.inner.state.value is LinkState.Connected)

        // Retour à l'accueil : l'entrée PREFLIGHT est retirée, l'écoute est libérée.
        compose.onNodeWithContentDescription("Retour").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("preflight-check-video").fetchSemanticsNodes().isEmpty()
        }
        compose.waitForIdle()
        assertEquals("plus aucune référence", 0, host.refs)
        assertFalse("serveur arrêté", host.active)
        assertTrue(host.inner.state.value is LinkState.Stopped)
    }
}
