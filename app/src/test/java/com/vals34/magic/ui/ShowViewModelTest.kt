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
