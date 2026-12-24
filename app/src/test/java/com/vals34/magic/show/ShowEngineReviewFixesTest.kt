package com.vals34.magic.show

import com.vals34.magic.data.ProjectStore
import com.vals34.magic.data.SlotConfig
import com.vals34.magic.fakes.FakeOverlays
import com.vals34.magic.fakes.FakeRenderer
import com.vals34.magic.fakes.FakeTrackIo
import com.vals34.magic.link.ContentType
import com.vals34.magic.link.Prediction
import com.vals34.magic.link.SlotContent
import com.vals34.magic.render.PredictionRenderer
import com.vals34.magic.render.RenderProgress
import com.vals34.magic.render.RenderRequest
import com.vals34.magic.vision.FrameTrack
import com.vals34.magic.vision.TrackData
import com.vals34.magic.data.QualitySummary
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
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
 * Revue 2 : reprise sans changement de dispatcher (boucle dans le contexte appelant),
 * commits atomiques face à submit() concurrent (commitLock), étapes par id sans résidu,
 * dédoublonnage resolveSlots par emplacement (dernière valeur gagnante).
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

    /** Instance d'un moteur avec un renderer scripté (revue 2). */
    private fun TestScope.engineWith(
        r: PredictionRenderer,
        launches: MutableList<Int> = mutableListOf(),
    ): ShowEngine {
        lateinit var e: ShowEngine
        e = ShowEngine(store, r, overlays, launcher = { launches += 1; launch { e.runPending() } })
        return e
    }

    /** Identifiant de prédiction déduit du nom du fichier d'étape (result-&lt;id&gt;.part.mp4). */
    private fun RenderRequest.predictionId(): String =
        output.nameWithoutExtension.removePrefix("result-").removeSuffix(".part")

    /** Aucune étape résiduelle : les fichiers result-&lt;id&gt;.part.mp4 sont tous consommés ou nettoyés. */
    private fun assertNoStagingResidue() {
        val residues = store.dir.listFiles()?.filter { it.name.endsWith(".part.mp4") }?.map { it.name }.orEmpty()
        assertEquals("résidus d'étape : $residues", emptyList<String>(), residues)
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

    // ---- Revue 2 PR #9 : reprise sans changement de dispatcher, commits atomiques ----

    /**
     * Revue 2 (TEST 1) : B arrive PENDANT que le job de rendu de A tourne encore — son
     * launcher heurte le mutex (runPending ignoré). B ne doit jamais rester orpheline :
     * le job actif revérifie la file et la rend → état final Ready(B), chaque id rendu
     * exactement une fois, aucune étape résiduelle.
     */
    @Test
    fun bArrivingWhileJobActiveIsStillRendered() = runTest(UnconfinedTestDispatcher()) {
        val resume = Channel<Unit>(1)
        val r = PausedAfterDoneRenderer(resume, pauseOnly = "pa")
        val launches = mutableListOf<Int>()
        val e = engineWith(r, launches)
        val pa = Prediction("pa", listOf(SlotContent(0, ContentType.CARD, "QH")))
        val pb = Prediction("pb", listOf(SlotContent(0, ContentType.CARD, "KS")))
        e.submit(pa) // runPending#1 : rend pa, committe, puis se met en PAUSE (mutex détenu)
        assertTrue(e.state.value is ShowState.Ready)
        assertNull(store.loadPending())
        e.submit(pb) // B arrive job actif : launcher → runPending#2 heurte le mutex (ignoré)
        assertEquals("pb", store.loadPending()?.id) // B persisté, pas avalé
        assertEquals(2, launches.size)
        assertEquals(listOf("pa"), r.renderedIds)
        resume.send(Unit) // le job #1 reprend : la file est revérifiée → pb est rendu
        val s = e.state.value
        assertTrue("état final : $s", s is ShowState.Ready)
        assertEquals("pb", (s as ShowState.Ready).predictionId)
        assertEquals("pb", store.lastResultId())
        assertNull("remplacé par B", store.resultFor("pa"))
        assertNotNull(store.resultFor("pb"))
        assertNull(store.loadPending())
        assertEquals(listOf("pa", "pb"), r.renderedIds)
        assertEquals(2, launches.size)
        assertNoStagingResidue()
    }

    /**
     * Revue 2 (TEST 2) : échec (RenderProgress.Failed) sur la prédiction PÉRIMÉE A — B est
     * déjà en attente. L'échec de A ne touche ni l'état ni la file de B : B finit rendue
     * (Ready(B)), l'état n'est jamais Failed, et l'étape PARTIELLE écrite par A est nettoyée.
     */
    @Test
    fun failureOnStalePredictionDoesNotAffectPendingB() = runTest(UnconfinedTestDispatcher()) {
        val gate = Channel<Unit>(1)
        val r = WriteThenFailRenderer(gate, failing = "pa")
        val e = engineWith(r)
        e.submit(Prediction("pa", listOf(SlotContent(0, ContentType.CARD, "QH")))) // écrit une étape puis se bloque
        assertEquals("pa", store.loadPending()?.id)
        e.submit(Prediction("pb", listOf(SlotContent(0, ContentType.CARD, "KS")))) // B remplace A en file
        assertEquals("pb", store.loadPending()?.id)
        gate.trySend(Unit) // A échoue : PÉRIMÉ → échec ignoré (failIfPending), état de B intact
        val s = e.state.value
        assertTrue("B doit finir rendue, pas Failed : $s", s is ShowState.Ready)
        assertEquals("pb", (s as ShowState.Ready).predictionId)
        assertEquals("pb", store.lastResultId())
        assertNull(store.resultFor("pa"))
        assertNotNull(store.resultFor("pb"))
        assertNull(store.loadPending())
        assertNoStagingResidue() // étape partielle de A supprimée (!committed → delete)
    }

    /**
     * Revue 2 (TEST 3) : submit(B) à la FRONTIÈRE du commit de A (juste après publication,
     * job pas encore terminé). B ne doit jamais être avalé par le clearPending de A : il
     * reste en attente et finit rendue. NOTE : l'entrelacement strict « savePending PENDANT
     * le bloc verrouillé » n'est pas rejouable en single-thread ; ce test prouve le contrat
     * (B survit à la frontière du commit) — l'atomicité est garantie par commitLock côté code.
     */
    @Test
    fun submitAtCommitBoundaryOfASurvivesAndIsRendered() = runTest(UnconfinedTestDispatcher()) {
        var pendingAtBoundary: String? = null
        var stateAtBoundary: ShowState? = null
        lateinit var e: ShowEngine
        val r = HookAfterDoneRenderer { id ->
            if (id == "pa") {
                e.submit(Prediction("pb", listOf(SlotContent(0, ContentType.CARD, "KS"))))
                pendingAtBoundary = store.loadPending()?.id
                stateAtBoundary = e.state.value
            }
        }
        val launches = mutableListOf<Int>()
        e = engineWith(r, launches)
        e.submit(Prediction("pa", listOf(SlotContent(0, ContentType.CARD, "QH"))))
        assertEquals("pb", pendingAtBoundary) // B a survécu au clearPending de A
        assertTrue(stateAtBoundary is ShowState.Rendering)
        assertEquals("pb", (stateAtBoundary as ShowState.Rendering).predictionId)
        val s = e.state.value
        assertTrue("état final : $s", s is ShowState.Ready)
        assertEquals("pb", (s as ShowState.Ready).predictionId)
        assertNull(store.loadPending())
        assertNotNull(store.resultFor("pb"))
        assertEquals(listOf("pa", "pb"), r.renderedIds)
        assertEquals(2, launches.size)
        assertNoStagingResidue()
    }

    /** Revue 2 (amélioration) : un emplacement envoyé plusieurs fois ne garde que la DERNIÈRE valeur. */
    @Test
    fun resolveSlotsDeduplicatesBySlotKeepingLastSentValue() {
        val slots = listOf(
            SlotConfig(0, enabled = true, type = ContentType.TEXT, defaultValue = "Paris"),
            SlotConfig(1, enabled = true, type = ContentType.CARD, defaultValue = ""),
        )
        val p = Prediction("d", listOf(
            SlotContent(0, ContentType.TEXT, "premier"),
            SlotContent(0, ContentType.TEXT, "dernier"), // même emplacement : la dernière gagne
            SlotContent(1, ContentType.NUMBER, "42"),
        ))
        val r = ShowEngine.resolveSlots(slots, p).map { Triple(it.first.slot, it.second, it.third) }
        assertEquals(listOf(Triple(0, ContentType.TEXT, "dernier"), Triple(1, ContentType.NUMBER, "42")), r)
    }

    /** Revue 2 (À VÉRIFIER) : chaque prédiction rend dans SON fichier d'étape (result-<id>.part.mp4) ;
     *  result.mp4 n'est publié que par le commit, et aucune étape ne traîne après coup. */
    @Test
    fun sequentialRendersUsePerIdStagingWithoutResidue() = runTest(UnconfinedTestDispatcher()) {
        val e = engine()
        e.submit(Prediction("seq1", listOf(SlotContent(0, ContentType.CARD, "QH"))))
        assertTrue(e.state.value is ShowState.Ready)
        e.submit(Prediction("seq2", listOf(SlotContent(0, ContentType.CARD, "KS"))))
        assertTrue(e.state.value is ShowState.Ready)
        assertEquals(
            listOf("seq1", "seq2"),
            renderer.requests.map { it.output.nameWithoutExtension.removePrefix("result-").removeSuffix(".part") },
        )
        assertEquals("seq2", store.lastResultId())
        assertNoStagingResidue()
    }
}

/** Rend normalement (étape écrite, Running, Done) puis se met en PAUSE APRÈS le Done — donc
 *  APRÈS le commit — uniquement pour l'id « pauseOnly » : le mutex reste détenu, le job vit. */
private class PausedAfterDoneRenderer(
    private val resume: Channel<Unit>,
    private val pauseOnly: String,
) : PredictionRenderer {
    val renderedIds = mutableListOf<String>()
    override fun render(request: RenderRequest): Flow<RenderProgress> = flow {
        val id = request.output.nameWithoutExtension.removePrefix("result-").removeSuffix(".part")
        renderedIds += id
        request.output.writeText("rendu:$id")
        emit(RenderProgress.Running(0.5f))
        emit(RenderProgress.Done(request.output, 5))
        if (id == pauseOnly) resume.receive() // commit déjà fait ; job toujours vivant
    }
}

/** Écrit une étape partielle puis se bloque sur une gate ; échoue (Failed) si l'id est « failing ». */
private class WriteThenFailRenderer(
    private val gate: Channel<Unit>,
    private val failing: String,
) : PredictionRenderer {
    override fun render(request: RenderRequest): Flow<RenderProgress> = flow {
        val id = request.output.nameWithoutExtension.removePrefix("result-").removeSuffix(".part")
        request.output.writeText("partiel:$id")
        emit(RenderProgress.Running(0.5f))
        if (id == failing) {
            gate.receive()
            emit(RenderProgress.Failed(IllegalStateException("panne $id")))
        } else {
            emit(RenderProgress.Done(request.output, 5))
        }
    }
}

/** Hook invoqué APRÈS l'émission de Done (donc après traitement du commit par le collecteur) :
 *  point d'injection pour soumettre B à la frontière du commit de A. */
private class HookAfterDoneRenderer(private val hook: (String) -> Unit) : PredictionRenderer {
    val renderedIds = mutableListOf<String>()
    override fun render(request: RenderRequest): Flow<RenderProgress> = flow {
        val id = request.output.nameWithoutExtension.removePrefix("result-").removeSuffix(".part")
        renderedIds += id
        request.output.writeText("rendu:$id")
        emit(RenderProgress.Running(0.5f))
        emit(RenderProgress.Done(request.output, 5))
        hook(id)
    }
}