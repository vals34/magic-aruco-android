package com.vals34.magic.ui

import com.vals34.magic.MainDispatcherRule
import com.vals34.magic.data.QualitySummary
import com.vals34.magic.data.SlotConfig
import com.vals34.magic.fakes.FakeDeps
import com.vals34.magic.link.ContentType
import com.vals34.magic.link.LinkState
import com.vals34.magic.link.Prediction
import com.vals34.magic.link.ReceiverStatus
import com.vals34.magic.link.SlotContent
import com.vals34.magic.show.ShowState
import com.vals34.magic.ui.receiver.ShowViewModel
import com.vals34.magic.vision.FrameTrack
import com.vals34.magic.vision.TrackData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ShowViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun emitterChoiceIsRenderedAndStatusReportedBack() {
        val d = FakeDeps(tmp.newFolder())
        d.store.importBase("v".byteInputStream())
        d.store.saveAnalysis(TrackData(1080, 1920, 90, listOf(FrameTrack(0, emptyList()))), QualitySummary(emptyList(), emptyList()))
        d.store.saveSlots(listOf(SlotConfig(0, type = ContentType.CARD, defaultValue = "AS")))
        d.engine.launcher = { CoroutineScope(Dispatchers.Main).launch { d.engine.runPending() } }

        val vm = ShowViewModel(d)
        assertEquals("482915", vm.ui.value.pairing!!.code)
        assertTrue(vm.ui.value.link is LinkState.Waiting)

        d.receiver.deliver(Prediction("p9", listOf(SlotContent(0, ContentType.CARD, "QH"))))
        val s = vm.ui.value.show
        assertTrue("état : $s", s is ShowState.Ready)
        assertTrue(vm.ui.value.link is LinkState.Connected)
        assertEquals(listOf("C:QH"), d.fakeOverlays.calls)
        assertEquals(ReceiverStatus.Idle, d.receiver.published.first())
        assertTrue(d.receiver.published.any { it is ReceiverStatus.Rendering })
        assertEquals(ReceiverStatus.Ready, d.receiver.published.last())

        vm.reset()
        assertEquals(ShowState.Waiting, vm.ui.value.show)
    }

    @Test
    fun renderFailurePublishesReportWithoutSensitiveData() {
        val base = FakeDeps(tmp.newFolder())
        base.store.importBase("v".byteInputStream())
        base.store.saveAnalysis(TrackData(1080, 1920, 90, listOf(FrameTrack(0, emptyList()))), QualitySummary(emptyList(), emptyList()))
        base.store.saveSlots(listOf(SlotConfig(0, type = ContentType.CARD, defaultValue = "AS")))
        base.fakeRenderer.failWith = IllegalStateException("disque plein pendant la lecture de Dame de coeur")
        base.engine.launcher = { CoroutineScope(Dispatchers.Main).launch { base.engine.runPending() } }
        val d = object : com.vals34.magic.MagicDeps by base {
            override fun deviceInfo() = com.vals34.magic.show.DeviceInfo("0.8.0", "OnePlus", "GM1925", "10 (API 29)")
            override fun videoInfo() = com.vals34.magic.show.VideoInfo(1080, 1920, "video/avc")
            override fun redactionValues() = listOf("Dame de coeur", "AS")
        }
        val vm = ShowViewModel(d)
        base.engine.submit(Prediction("p9", listOf(SlotContent(0, ContentType.CARD, "QH"))))
        val last = base.receiver.published.last()
        assertTrue("statut : $last", last is ReceiverStatus.Error)
        val err = last as ReceiverStatus.Error
        assertTrue(err.report.contains("Étape : rendu"))
        assertTrue(err.report.contains("0.8.0"))
        assertTrue(err.report.contains("OnePlus GM1925"))
        assertTrue(err.report.contains("10 (API 29)"))
        assertTrue(err.report.contains("1080x1920"))
        assertTrue(err.report.contains("video/avc"))
        assertTrue(err.report.length <= com.vals34.magic.show.ErrorReport.MAX_CHARS)
        assertTrue(!err.report.contains("Dame de coeur"))
    }

    @Test
    fun failureKeepsTypeCauseAndExportErrorCode() {
        val base = FakeDeps(tmp.newFolder())
        base.store.importBase("v".byteInputStream())
        base.store.saveAnalysis(TrackData(1080, 1920, 90, listOf(FrameTrack(0, emptyList()))), QualitySummary(emptyList(), emptyList()))
        base.store.saveSlots(listOf(SlotConfig(0, type = ContentType.CARD, defaultValue = "AS")))
        // ExportException Media3 construite par réflexion (dépendance runtime de :render).
        val export = runCatching {
            val cls = Class.forName("androidx.media3.transformer.ExportException")
            cls.getMethod("createForUnexpected", Exception::class.java)
                .invoke(null, IllegalStateException("cause du décodeur")) as Throwable
        }.getOrNull()
        base.fakeRenderer.failWith = export ?: IllegalStateException("sans media3", IllegalArgumentException("cause du décodeur"))
        base.engine.launcher = { CoroutineScope(Dispatchers.Main).launch { base.engine.runPending() } }
        val vm = ShowViewModel(base)
        base.engine.submit(Prediction("p1", listOf(SlotContent(0, ContentType.CARD, "QH"))))
        val failed = base.engine.state.value as ShowState.Failed
        assertTrue("type conservé : ${failed.errorType}", failed.errorType != null)
        assertTrue("cause conservée", failed.causeType != null && failed.causeMessage != null)
        if (export != null) {
            assertTrue("code ExportException : ${failed.errorCodeName}", failed.errorCodeName != null)
            val err = base.receiver.published.last() as ReceiverStatus.Error
            assertTrue(err.report.contains("Code : "))
        }
    }

    @Test
    fun linkErrorIsShown() {
        val d = object : com.vals34.magic.MagicDeps by FakeDeps(tmp.newFolder()) {
            override fun receiverEndpoint() = object : com.vals34.magic.link.ReceiverEndpoint by com.vals34.magic.fakes.FakeReceiverEndpoint() {
                override suspend fun start(): com.vals34.magic.link.PairingInfo = throw IllegalStateException("Wi-Fi coupé")
            }
        }
        val vm = ShowViewModel(d)
        assertEquals("Wi-Fi coupé", vm.ui.value.linkError)
    }
}
