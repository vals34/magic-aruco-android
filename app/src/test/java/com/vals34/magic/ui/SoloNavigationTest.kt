package com.vals34.magic.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.vals34.magic.MainDispatcherRule
import com.vals34.magic.data.AppSettings
import com.vals34.magic.data.InMemorySettingsStore
import com.vals34.magic.data.ProjectStore
import com.vals34.magic.data.QualitySummary
import com.vals34.magic.data.Role
import com.vals34.magic.data.SlotConfig
import com.vals34.magic.fakes.FakeDeps
import com.vals34.magic.fakes.FakeOverlays
import com.vals34.magic.fakes.FakeTrackIo
import com.vals34.magic.link.ContentType
import com.vals34.magic.link.Prediction
import com.vals34.magic.link.SlotContent
import com.vals34.magic.render.PredictionRenderer
import com.vals34.magic.render.RenderProgress
import com.vals34.magic.render.RenderRequest
import com.vals34.magic.show.ShowEngine
import com.vals34.magic.show.ShowState
import com.vals34.magic.vision.FrameTrack
import com.vals34.magic.vision.TrackData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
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
 * Revue PR #9 — navigation du mode solo et remontée des échecs de rendu :
 * - depuis l'émetteur, « mode solo » empile RECEIVER puis MANUAL : le retour ne doit plus
 *   tomber sur une pile vide (écran blanc) mais sur l'accueil Récepteur ;
 * - l'accueil Récepteur fournit onSolo (bouton home-solo) ;
 * - une exception du renderer passe par ShowState.Failed au lieu de laisser Rendering bloqué ;
 * - quitter le mode show après un rendu revient à l'accueil Récepteur.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
class SoloNavigationTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val compose = createComposeRule()

    private fun deps(role: Role): FakeDeps =
        FakeDeps(tmp.newFolder(), settings = InMemorySettingsStore(AppSettings(role = role)))

    /** FakeDeps prêt pour le rendu : vidéo de base + analyse + un slot carte « AS ». */
    private fun readyDeps(role: Role): FakeDeps {
        val d = deps(role)
        d.store.importBase("v".byteInputStream())
        d.store.saveAnalysis(TrackData(1080, 1920, 90, listOf(FrameTrack(0, emptyList()))), QualitySummary(emptyList(), emptyList()))
        d.store.saveSlots(listOf(SlotConfig(0, type = ContentType.CARD, defaultValue = "AS")))
        d.engine.launcher = { CoroutineScope(Dispatchers.Main).launch { d.engine.runPending() } }
        return d
    }

    @Test
    fun emitterSoloGoesToManualThenBackReturnsToReceiver() {
        val d = deps(Role.EMITTER)
        compose.setContent { MagicApp(d) }
        compose.onNodeWithText("Utiliser en mode solo sur ce téléphone").performClick()
        compose.waitForIdle()
        // Écran Mode solo atteint avec une pile non vide derrière.
        compose.onNodeWithText("Mode solo").assertIsDisplayed()
        compose.onNodeWithContentDescription("Retour").performClick()
        compose.waitForIdle()
        // Le retour retombe sur l'accueil Récepteur, jamais sur un écran blanc.
        compose.onNodeWithText("Feuille de marqueurs").assertIsDisplayed()
        assertEquals(Role.RECEIVER, d.settings.settings.value.role)
    }

    @Test
    fun receiverSoloAndBack() {
        val d = deps(Role.RECEIVER)
        compose.setContent { MagicApp(d) }
        // L'accueil Récepteur fournit bien onSolo (le bouton n'existe que si le callback est fourni).
        compose.onNodeWithTag("home-solo").assertIsDisplayed()
        compose.onNodeWithTag("home-solo").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Mode solo").assertIsDisplayed()
        compose.onNodeWithContentDescription("Retour").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Feuille de marqueurs").assertIsDisplayed()
    }

    @Test
    fun echecDeRenduAfficheUneErreur() {
        // Variante 1 : le renderer renvoie RenderProgress.Failed.
        val d = readyDeps(Role.RECEIVER)
        d.fakeRenderer.failWith = IllegalStateException("décodeur indisponible")
        d.engine.submit(Prediction("p1", listOf(SlotContent(0, ContentType.CARD, "QH"))))
        val s1 = d.engine.state.value
        assertTrue("état attendu Failed, reçu $s1", s1 is ShowState.Failed)
        assertEquals("décodeur indisponible", (s1 as ShowState.Failed).message)

        // Variante 2 : le renderer lève une exception dans son flow — ShowEngine seul.
        val store = ProjectStore(tmp.newFolder(), FakeTrackIo())
        store.importBase("v".byteInputStream())
        store.saveAnalysis(TrackData(1080, 1920, 90, listOf(FrameTrack(0, emptyList()))), QualitySummary(emptyList(), emptyList()))
        store.saveSlots(listOf(SlotConfig(0, type = ContentType.CARD, defaultValue = "AS")))
        val rendererQuiLeve = object : PredictionRenderer {
            override fun render(request: RenderRequest): Flow<RenderProgress> = flow {
                throw IllegalStateException("boom")
            }
        }
        val engine = ShowEngine(store, rendererQuiLeve, FakeOverlays())
        engine.submit(Prediction("p2", listOf(SlotContent(0, ContentType.TEXT, "Lyon"))))
        runBlocking { engine.runPending() }
        val s2 = engine.state.value
        assertTrue("état attendu Failed, reçu $s2", s2 is ShowState.Failed)
        assertFalse("l'état ne doit pas rester bloqué sur Rendering", s2 is ShowState.Rendering)
        assertEquals("boom", (s2 as ShowState.Failed).message)
    }

    @Test
    fun retourApresUnRendu() {
        val d = readyDeps(Role.RECEIVER)
        // Rendu maintenu en cours (gate) : l'écran SHOW reste visible avec son bouton « Quitter ».
        d.fakeRenderer.gate = kotlinx.coroutines.channels.Channel(kotlinx.coroutines.channels.Channel.UNLIMITED)
        compose.setContent { MagicApp(d) }
        compose.onNodeWithTag("home-solo").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("manual-apply").performClick()
        compose.waitForIdle()
        // Écran show atteint (bouton « Quitter » présent), pas d'écran noir figé ni de crash.
        compose.onNodeWithText("Quitter").assertIsDisplayed()
        compose.onNodeWithText("Quitter").performClick()
        compose.waitForIdle()
        // Retour à l'accueil Récepteur : la pile garde RECEIVER sous SHOW.
        compose.onNodeWithText("Feuille de marqueurs").assertIsDisplayed()
    }
}