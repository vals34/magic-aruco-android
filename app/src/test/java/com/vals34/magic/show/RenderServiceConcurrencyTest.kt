package com.vals34.magic.show

import com.vals34.magic.MagicApplication
import com.vals34.magic.MainDispatcherRule
import com.vals34.magic.data.QualitySummary
import com.vals34.magic.data.SlotConfig
import com.vals34.magic.fakes.FakeDeps
import com.vals34.magic.link.ContentType
import com.vals34.magic.link.Prediction
import com.vals34.magic.link.SlotContent
import com.vals34.magic.vision.FrameTrack
import com.vals34.magic.vision.TrackData
import kotlinx.coroutines.channels.Channel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.android.controller.ServiceController

/**
 * Revue PR #9 (défaut 1) : un second onStartCommand pendant un rendu actif ne doit NI lancer
 * un second job NI arrêter le service — sinon le rendu en cours est détruit. Seul le job actif
 * appelle stopForeground puis stopSelf(lastStartId), avec le DERNIER startId reçu.
 */
@RunWith(RobolectricTestRunner::class)
class RenderServiceConcurrencyTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val tmp = TemporaryFolder()

    private fun until(timeoutMs: Long = 3_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!cond()) {
            if (System.currentTimeMillis() > end) fail("condition jamais atteinte")
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    @Test
    fun secondStartCommandDuringActiveRenderDoesNotDestroyIt() {
        val d = FakeDeps(tmp.newFolder("proj"))
        d.store.importBase("base".byteInputStream())
        d.store.saveAnalysis(
            TrackData(1920, 1080, 0, listOf(FrameTrack(0, emptyList()))),
            QualitySummary(emptyList(), emptyList()),
        )
        d.store.saveSlots(SlotConfig.defaults())
        val gate = Channel<Unit>(1) // retient le rendu « pa » mi-course
        d.fakeRenderer.gate = gate
        val app = org.robolectric.RuntimeEnvironment.getApplication() as MagicApplication
        app.deps = d
        d.engine.submit(Prediction("pa", listOf(SlotContent(0, ContentType.CARD, "QH"))))

        val controller: ServiceController<RenderService> = Robolectric.buildService(RenderService::class.java)
        val service = controller.create().get()
        val shadow = Shadows.shadowOf(service)

        controller.startCommand(0, 1) // 1er appel : rendu bloqué sur la gate, job actif
        until { d.fakeRenderer.requests.size == 1 && d.engine.state.value is ShowState.Rendering }
        assertFalse(shadow.isStoppedBySelf)

        controller.startCommand(0, 2) // 2e appel PENDANT le rendu actif
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle() // laisse passer les dispatch eventuals
        assertFalse("le service ne doit pas être arrêté pendant un rendu", shadow.isStoppedBySelf)
        assertEquals(1, d.fakeRenderer.requests.size) // aucun second rendu
        assertTrue("le rendu en cours doit survivre", d.engine.state.value is ShowState.Rendering)

        gate.trySend(Unit) // fin du rendu : le job actif arrête le service…
        until { d.engine.state.value is ShowState.Ready && shadow.isStoppedBySelf }
        assertTrue(d.engine.state.value is ShowState.Ready)
        assertNotNull(d.store.resultFor("pa"))
        assertEquals("stopSelf doit utiliser le dernier startId", 2, shadow.stopSelfId)
        controller.destroy()
    }
}