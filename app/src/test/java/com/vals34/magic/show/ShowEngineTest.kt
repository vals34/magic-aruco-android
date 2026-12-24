package com.vals34.magic.show

import com.vals34.magic.data.ProjectStore
import com.vals34.magic.data.SlotConfig
import com.vals34.magic.fakes.FakeOverlays
import com.vals34.magic.fakes.FakeRenderer
import com.vals34.magic.fakes.FakeTrackIo
import com.vals34.magic.link.ContentType
import com.vals34.magic.link.Prediction
import com.vals34.magic.link.ReceiverStatus
import com.vals34.magic.link.SlotContent
import com.vals34.magic.vision.FrameTrack
import com.vals34.magic.vision.TrackData
import com.vals34.magic.data.QualitySummary
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ShowEngineTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var store: ProjectStore
    private val io = FakeTrackIo()
    private val renderer = FakeRenderer()
    private val overlays = FakeOverlays()
    private val queenOfHearts = Prediction("p1", listOf(SlotContent(0, ContentType.CARD, "QH")))

    @Before
    fun setUp() {
        store = ProjectStore(tmp.newFolder("project"), io)
        store.importBase("base".byteInputStream())
        store.saveAnalysis(TrackData(1920, 1080, 0, listOf(FrameTrack(0, emptyList()))), QualitySummary(emptyList(), emptyList()))
        store.saveSlots(SlotConfig.defaults())
    }

    private fun TestScope.engine(launches: MutableList<Int> = mutableListOf()): ShowEngine {
        lateinit var e: ShowEngine
        e = ShowEngine(store, renderer, overlays, launcher = { launches += 1; launch { e.runPending() } })
        return e
    }

    @Test
    fun predictionIsPersistedRenderedOnceAndReadyWithResultNotBase() = runTest(UnconfinedTestDispatcher()) {
        val launches = mutableListOf<Int>()
        val e = engine(launches)
        e.submit(queenOfHearts)
        val s = e.state.value
        assertTrue("état : $s", s is ShowState.Ready)
        s as ShowState.Ready
        assertEquals("p1", s.predictionId)
        assertNotEquals(store.baseVideo.canonicalPath, s.video.canonicalPath)
        assertEquals(store.resultVideo.canonicalPath, s.video.canonicalPath)
        assertEquals(1, launches.size)
        assertEquals(1, renderer.requests.size)
        assertEquals(listOf("C:QH"), overlays.calls)
        assertNull("pending effacé après rendu", store.loadPending())
        assertEquals(ReceiverStatus.Ready, s.toReceiverStatus())
    }

    @Test
    fun renderingProgressIsExposed() = runTest(UnconfinedTestDispatcher()) {
        renderer.gate = Channel(1)
        val e = engine()
        e.submit(queenOfHearts)
        val s = e.state.value as ShowState.Rendering
        assertEquals(1f, s.fraction)
        assertNotNull(store.loadPending())
        renderer.gate!!.send(Unit)
        assertTrue(e.state.value is ShowState.Ready)
    }

    @Test
    fun duplicateSubmitWhileRenderingDoesNotStartASecondRender() = runTest(UnconfinedTestDispatcher()) {
        renderer.gate = Channel(1)
        val launches = mutableListOf<Int>()
        val e = engine(launches)
        e.submit(queenOfHearts)
        e.submit(queenOfHearts)
        launch { e.runPending() } // second appel concurrent (ex. START_STICKY) : ignoré
        renderer.gate!!.send(Unit)
        assertEquals(1, launches.size)
        assertEquals(1, renderer.requests.size)
    }

    @Test
    fun processKillResumesFromDisk() = runTest(UnconfinedTestDispatcher()) {
        store.savePending(queenOfHearts) // reçu puis process tué avant le rendu
        val launches = mutableListOf<Int>()
        val e = engine(launches)
        e.restore()
        assertEquals(1, launches.size)
        assertTrue(e.state.value is ShowState.Ready)
    }

    @Test
    fun restoreShowsLastResultWithoutRerendering() = runTest(UnconfinedTestDispatcher()) {
        engine().submit(queenOfHearts)
        renderer.requests.clear()
        val again = engine()
        again.restore()
        assertTrue(again.state.value is ShowState.Ready)
        assertEquals(0, renderer.requests.size)
        // Rejouer la même prédiction ne relance pas le rendu.
        again.submit(queenOfHearts)
        assertEquals(0, renderer.requests.size)
    }

    @Test
    fun failureKeepsPendingAndRetryWorks() = runTest(UnconfinedTestDispatcher()) {
        renderer.failWith = IllegalStateException("codec")
        val e = engine()
        e.submit(queenOfHearts)
        val s = e.state.value
        assertTrue(s is ShowState.Failed)
        assertEquals("codec", (s as ShowState.Failed).message)
        assertNotNull(store.loadPending())
        assertNull("jamais de vidéo à jouer après un échec", store.resultFor("p1"))
        renderer.failWith = null
        e.retry()
        assertTrue(e.state.value is ShowState.Ready)
    }

    @Test
    fun missingAnalysisFailsClearly() = runTest(UnconfinedTestDispatcher()) {
        store.invalidateAnalysis()
        val e = engine()
        e.submit(queenOfHearts)
        assertEquals("Vidéo non analysée", (e.state.value as ShowState.Failed).message)
        assertEquals(0, renderer.requests.size)
    }

    @Test
    fun resetReturnsToWaiting() = runTest(UnconfinedTestDispatcher()) {
        val e = engine()
        e.submit(queenOfHearts)
        e.reset()
        assertEquals(ShowState.Waiting, e.state.value)
        assertNull(store.resultFor(null))
    }

    /**
     * Régression du test réel du 17/12 (photo 2) : deux prédictions (4♠ et « 1994 ») dessinées sur
     * le même marqueur. Chaque prédiction doit partir sur son propre marqueur, même si deux
     * emplacements ont été réglés sur le même identifiant.
     */
    @Test
    fun twoPredictionsGoToTwoDifferentMarkers() = runTest(UnconfinedTestDispatcher()) {
        val q = com.vals34.magic.vision.Quad.rect(10f, 10f, 60f, 60f)
        val frame = FrameTrack(0, listOf(2, 3).map { com.vals34.magic.vision.MarkerSample(it, q, com.vals34.magic.vision.SampleSource.DETECTED) })
        store.saveAnalysis(TrackData(1920, 1080, 0, listOf(frame)), QualitySummary(emptyList(), emptyList()))
        val p = Prediction("p2", listOf(SlotContent(2, ContentType.CARD, "4S"), SlotContent(3, ContentType.NUMBER, "1994")))
        // Réglage par défaut (emplacement n ↔ marqueur n).
        store.saveSlots(SlotConfig.defaults().map { it.copy(enabled = true) })
        engine().submit(p)
        assertEquals(listOf(2, 3), renderer.requests.last().overlays.map { it.placement.markerId })
        assertTrue(renderer.requests.last().eraseUnassigned)
        // Mauvais réglage : les emplacements 3 et 4 tous deux sur le marqueur 3.
        store.saveSlots(SlotConfig.defaults().map { it.copy(enabled = true, markerId = if (it.slot >= 2) 3 else it.markerId) })
        engine().submit(p.copy(id = "p3"))
        val ids = renderer.requests.last().overlays.map { it.placement.markerId }
        assertEquals(2, ids.toSet().size)
        assertEquals(setOf(2, 3), ids.toSet())
    }

    @Test
    fun assignMarkersNeverDuplicates() {
        val slots = (0..3).map { SlotConfig(it, markerId = 1) }
        val ids = ShowEngine.assignMarkers(slots, setOf(0, 1, 2, 3))
        assertEquals(4, ids.toSet().size)
    }

    @Test
    fun slotEditorSwapsMarkersInsteadOfDuplicating() {
        val slots = SlotConfig.defaults().map { it.copy(enabled = true) }
        val next = com.vals34.magic.ui.receiver.SetupViewModel.withUniqueMarker(slots, slots[2].copy(markerId = 3))
        assertEquals(listOf(0, 1, 3, 2), next.map { it.markerId })
    }

    @Test
    fun resolveSlotsUsesSentValueElseDefaultAndSkipsEmpty() {
        val slots = listOf(
            SlotConfig(0, enabled = true, type = ContentType.TEXT, defaultValue = "Paris"),
            SlotConfig(1, enabled = true, type = ContentType.CARD, defaultValue = "AS"),
            SlotConfig(2, enabled = true, type = ContentType.TEXT, defaultValue = ""),
            SlotConfig(3, enabled = false, defaultValue = "caché"),
        )
        val p = Prediction("x", listOf(SlotContent(1, ContentType.CARD, "QH"), SlotContent(3, ContentType.TEXT, "ignoré")))
        val r = ShowEngine.resolveSlots(slots, p).map { Triple(it.first.slot, it.second, it.third) }
        // Revue PR #9 : toutes les valeurs envoyées sont conservées — y compris celle visant
        // l'emplacement désactivé (slot 3) — puis les défauts des emplacements actifs non envoyés.
        assertEquals(
            listOf(
                Triple(1, ContentType.CARD, "QH"),
                Triple(3, ContentType.TEXT, "ignoré"),
                Triple(0, ContentType.TEXT, "Paris"),
            ),
            r,
        )
    }
}
