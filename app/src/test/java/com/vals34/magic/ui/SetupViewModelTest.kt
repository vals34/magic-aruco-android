package com.vals34.magic.ui

import com.vals34.magic.MainDispatcherRule
import com.vals34.magic.data.Grade
import com.vals34.magic.fakes.FakeDeps
import com.vals34.magic.render.AnalysisProgress
import com.vals34.magic.ui.receiver.AnalysisUi
import com.vals34.magic.ui.receiver.SetupViewModel
import com.vals34.magic.vision.AnalysisReport
import com.vals34.magic.vision.FrameTrack
import com.vals34.magic.vision.MarkerQuality
import com.vals34.magic.vision.TrackData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SetupViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val tmp = TemporaryFolder()

    private val track = TrackData(1920, 1080, 0, listOf(FrameTrack(0, emptyList())))

    @Test
    fun importAnalyzeAndReport() {
        val d = FakeDeps(tmp.newFolder())
        d.analyzerResult = {
            AnalysisProgress.Done(AnalysisReport(track, mapOf(0 to MarkerQuality(0, 0.98f, 100, 90f), 1 to MarkerQuality(1, 0.3f, 1500, 50f)), listOf("Flou de mouvement à 0:04")))
        }
        val vm = SetupViewModel(d, main.dispatcher)
        assertFalse(vm.ui.value.hasBaseVideo)
        vm.importVideo { "vidéo".byteInputStream() }
        assertTrue(vm.ui.value.hasBaseVideo)
        assertFalse(vm.ui.value.readyForShow)
        vm.analyze()
        val done = vm.ui.value.analysis as AnalysisUi.Done
        assertEquals(Grade.GREEN, done.summary.forMarker(0).grade)
        assertEquals(Grade.RED, done.summary.forMarker(1).grade)
        assertEquals(Grade.RED, done.summary.forMarker(3).grade) // jamais vu
        assertEquals(listOf("Flou de mouvement à 0:04"), done.summary.warnings)
        assertTrue(vm.ui.value.readyForShow)
        assertEquals(track, d.trackIo.stored)
        assertTrue(d.analyzer.sources.single().path!!.endsWith("base.mp4"))

        // Le rapport survit à un nouveau ViewModel (process tué).
        val again = SetupViewModel(d, main.dispatcher)
        assertTrue(again.ui.value.analysis is AnalysisUi.Done)
    }

    @Test
    fun analysisFailureAndImportFailure() {
        val d = FakeDeps(tmp.newFolder())
        d.analyzerResult = { AnalysisProgress.Failed(IllegalStateException("décodeur absent")) }
        val vm = SetupViewModel(d, main.dispatcher)
        vm.importVideo { null }
        assertEquals("Impossible d'importer cette vidéo. La vidéo précédente est conservée.", vm.ui.value.message)
        vm.importVideo { "v".byteInputStream() }
        vm.analyze()
        assertEquals(AnalysisUi.Failed("décodeur absent"), vm.ui.value.analysis)
    }

    @Test
    fun slotUpdatesArePersisted() {
        val d = FakeDeps(tmp.newFolder())
        val vm = SetupViewModel(d, main.dispatcher)
        vm.updateSlot(vm.ui.value.slots[1].copy(enabled = true, defaultValue = "Lune", dx = 1f))
        val again = SetupViewModel(d, main.dispatcher)
        assertEquals("Lune", again.ui.value.slots[1].defaultValue)
        assertEquals(2, again.ui.value.enabledSlots.size)
    }
}
