package com.vals34.magic.show

import com.vals34.magic.data.ProjectStore
import com.vals34.magic.data.SlotConfig
import com.vals34.magic.fakes.FakeOverlays
import com.vals34.magic.fakes.FakeRenderer
import com.vals34.magic.fakes.FakeTrackIo
import com.vals34.magic.link.ContentType
import com.vals34.magic.link.Prediction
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Corrections de revue PR #9 (v0.7.1) côté moteur :
 * - rendu concurrent : une prédiction soumise pendant un rendu rend finalement Ready(latest) ;
 * - même id soumis deux fois : un seul appel au renderer ;
 * - resolveSlots : toute valeur envoyée est rendue, même vers un emplacement désactivé.
 * S'inspire de ShowEngineTest et des faux partagés (app/src/sharedTest/.../fakes/Fakes.kt).
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ShowEngineReviewFixesTest {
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

    /**
     * Défauts 2+3 : B soumis pendant le rendu de A. Le résultat de A (Running/Done/Failed,
     * copie de fichier comprise) doit être entièrement ignoré ; la boucle reprend avec la
     * dernière prédiction en attente -> Ready(B), jamais Ready(A).
     */
    @Test
    fun predictionSubmittedDuringRenderEndsReadyWithLatest() = runTest(UnconfinedTestDispatcher()) {
        val gate = Channel<Unit>(1)
        renderer.gate = gate
        val e = engine()
        val a = Prediction("pa", listOf(SlotContent(0, ContentType.CARD, "QH")))
        val b = Prediction("pb", listOf(SlotContent(0, ContentType.CARD, "KS")))
        e.submit(a) // rendu de pa démarré, bloqué sur la gate
        assertTrue(e.state.value is ShowState.Rendering)
        e.submit(b) // pb arrive pendant le rendu de pa
        assertEquals("pb", (e.state.value as ShowState.Rendering).predictionId)
        renderer.gate = null // pb se rendra sans blocage
        gate.send(Unit) // pa se termine : son résultat doit être ignoré, puis la boucle prend pb
        val s = e.state.value
        assertTrue("état final : $s", s is ShowState.Ready)
        assertEquals("pb", (s as ShowState.Ready).predictionId)
        assertEquals("pb", store.lastResultId()) // pa jamais marqué comme résultat
        assertNull("aucune vidéo marquée pour pa", store.resultFor("pa"))
        assertNotNull("vidéo marquée pour pb", store.resultFor("pb"))
        assertNull("pending vidé", store.loadPending())
        assertEquals(listOf("C:QH", "C:KS"), overlays.calls)
        assertEquals(2, renderer.requests.size) // pa rendu une fois, pb une fois
    }

    /**
     * Même id soumis deux fois (pendant le rendu, puis après Ready) : un seul appel au
     * renderer, aucun second lancement.
     */
    @Test
    fun duplicateSubmissionOfSameIdCallsRendererOnce() = runTest(UnconfinedTestDispatcher()) {
        val gate = Channel<Unit>(1)
        renderer.gate = gate
        val launches = mutableListOf<Int>()
        val e = engine(launches)
        e.submit(queenOfHearts)
        e.submit(queenOfHearts) // même id pendant le rendu : ignoré
        launch { e.runPending() } // appel concurrent supplémentaire (ex. START_STICKY) : ignoré (mutex)
        renderer.gate = null
        gate.send(Unit)
        assertEquals(1, renderer.requests.size)
        assertEquals(1, launches.size)
        assertTrue(e.state.value is ShowState.Ready)
        // Renvoi du même id après Ready : le résultat existe déjà, aucun nouveau rendu.
        e.submit(queenOfHearts)
        assertEquals(1, renderer.requests.size)
        assertEquals(1, launches.size)
        assertTrue(e.state.value is ShowState.Ready)
    }

    /**
     * Défaut 4 : emplacement 1 (index 0) activé AVEC valeur par défaut, envoi sur
     * l'emplacement 2 (index 1, désactivé par défaut). Le choix envoyé doit bien être
     * rendu (il était perdu autrefois derrière le défaut de l'emplacement actif), et le
     * défaut de l'emplacement actif non envoyé vient compléter.
     */
    @Test
    fun choiceSentToInactiveSlotIsRenderedAlongsideActiveDefault() = runTest(UnconfinedTestDispatcher()) {
        store.saveSlots(SlotConfig.defaults().map { if (it.slot == 0) it.copy(defaultValue = "AS") else it })
        val e = engine()
        e.submit(Prediction("px", listOf(SlotContent(1, ContentType.CARD, "QH"))))
        val s = e.state.value
        assertTrue("état : $s", s is ShowState.Ready)
        assertTrue("le choix envoyé doit être rendu : ${overlays.calls}", overlays.calls.contains("C:QH"))
        assertTrue("le défaut de l'emplacement actif complète : ${overlays.calls}", overlays.calls.contains("T:AS"))
        assertEquals(2, renderer.requests.single().overlays.size)
    }

    /** Contrat complet de resolveSlots après revue : envoyées d'abord (toutes), puis défauts actifs. */
    @Test
    fun resolveSlotsIncludesEverySentValueThenActiveDefaults() {
        val slots = listOf(
            SlotConfig(0, enabled = true, type = ContentType.TEXT, defaultValue = "Paris"),
            SlotConfig(1, enabled = true, type = ContentType.CARD, defaultValue = "AS"),
            SlotConfig(2, enabled = true, type = ContentType.TEXT, defaultValue = ""),
            SlotConfig(3, enabled = false, defaultValue = "caché"),
        )
        val p = Prediction("x", listOf(
            SlotContent(1, ContentType.CARD, "QH"),
            SlotContent(3, ContentType.TEXT, "ignoré"), // emplacement désactivé : conservé depuis la revue
            SlotContent(2, ContentType.TEXT, "   "), // valeur vide : ignorée des deux côtés
        ))
        val r = ShowEngine.resolveSlots(slots, p).map { Triple(it.first.slot, it.second, it.third) }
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