package com.vals34.magic.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.vals34.magic.MainDispatcherRule
import com.vals34.magic.data.QualitySummary
import com.vals34.magic.data.SlotConfig
import com.vals34.magic.fakes.FakeDeps
import com.vals34.magic.link.ContentType
import com.vals34.magic.link.LinkState
import com.vals34.magic.link.Prediction
import com.vals34.magic.link.PredictionRules
import com.vals34.magic.link.ReceiverStatus
import com.vals34.magic.link.SlotContent
import com.vals34.magic.show.ShowState
import com.vals34.magic.ui.emitter.Delivery
import com.vals34.magic.ui.emitter.EmitterInputScreen
import com.vals34.magic.ui.emitter.EmitterUi
import com.vals34.magic.ui.emitter.EmitterViewModel
import com.vals34.magic.ui.receiver.ManualTestScreen
import com.vals34.magic.ui.receiver.ShowScreen
import com.vals34.magic.ui.receiver.ShowUi
import com.vals34.magic.ui.receiver.ShowViewModel
import com.vals34.magic.ui.receiver.showStatusLabel
import com.vals34.magic.ui.theme.MagicTheme
import com.vals34.magic.vision.FrameTrack
import com.vals34.magic.vision.TrackData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.RobolectricTestRunner
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
class ManualTestAndStatusTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val compose = createComposeRule()

    private fun readyDeps(): FakeDeps {
        val d = FakeDeps(tmp.newFolder())
        d.store.importBase("v".byteInputStream())
        d.store.saveAnalysis(TrackData(1080, 1920, 90, listOf(FrameTrack(0, emptyList()))), QualitySummary(emptyList(), emptyList()))
        d.store.saveSlots(listOf(SlotConfig(0, type = ContentType.CARD, defaultValue = "AS")))
        d.engine.launcher = { CoroutineScope(Dispatchers.Main).launch { d.engine.runPending() } }
        return d
    }

    @Test
    fun generatedIdsAreAcceptedByLinkRules() {
        repeat(200) {
            val id = PredictionRules.newId()
            assertTrue(id, PredictionRules.isValidId(id))
        }
        // L'ancien identifiant (UUID, 36 caractères) était refusé : c'était le bug de la 0.6.0.
        assertTrue(!PredictionRules.isValidId(java.util.UUID.randomUUID().toString()))
    }

    @Test
    fun sendErrorsAreExplainedInFrench() {
        val m = EmitterViewModel.explainSendError(IllegalArgumentException("code carte invalide"))
        assertTrue(m, m.contains("carte") && m.contains("Choisissez"))
        assertTrue(EmitterViewModel.explainSendError(IllegalStateException("pas connecté")).contains("Reconnectez"))
        assertTrue(EmitterViewModel.explainSendError(IOException()).contains("Wi-Fi"))
        assertEquals("Récepteur introuvable", EmitterViewModel.explainSendError(IOException("Récepteur introuvable")))
    }

    @Test
    fun manualPredictionFollowsSamePathAsReceivedOne() {
        val d = readyDeps()
        val vm = ShowViewModel(d)
        // Comme une prédiction reçue par :link : ShowEngine.submit → rendu → Ready.
        d.engine.submit(Prediction(PredictionRules.newId(), listOf(SlotContent(0, ContentType.CARD, "QH"))))
        val s = vm.ui.value.show
        assertTrue("état : $s", s is ShowState.Ready)
        assertEquals(listOf("C:QH"), d.fakeOverlays.calls)
        assertEquals(ReceiverStatus.Ready, d.receiver.published.last())
        assertNotNull(d.store.resultFor(d.store.lastResultId()))
    }

    @Test
    fun manualScreenBuildsPredictionFromChoices() {
        var applied: Prediction? = null
        compose.setContent { MagicTheme { ManualTestScreen(onApply = { applied = it }, onBack = {}) } }
        compose.onNodeWithTag("manual-apply").assertIsDisplayed()
        // Aucun choix : le bouton est désactivé, rien n'est appliqué.
        compose.onNodeWithTag("manual-apply").performClick()
        assertEquals(null, applied)
        compose.onNodeWithText("Texte").performClick()
        compose.onNodeWithTag("manual-text").performTextInput("Paris")
        compose.onNodeWithTag("manual-apply").performClick()
        val p = applied
        assertNotNull(p)
        assertEquals(listOf(SlotContent(0, ContentType.TEXT, "Paris")), p!!.slots)
        assertEquals(null, PredictionRules.validate(p))
    }

    @Test
    fun showFailedStaysNeutralUntilTapThenOffersRetryAndCancel() {
        assertEquals("• En attente", showStatusLabel(ShowState.Failed("p", "disque plein"), connected = true))
        var retried = 0
        var reset = 0
        compose.setContent {
            MagicTheme {
                ShowScreen(
                    ShowUi(link = LinkState.Connected("émetteur"), show = ShowState.Failed("p", "disque plein")),
                    { null }, onReset = { reset++ }, onRetry = { retried++ }, onExit = {},
                ) {}
            }
        }
        // Écran noir neutre : pas de détail ni de mot « Erreur » avant de toucher.
        compose.onNodeWithText("disque plein").assertDoesNotExist()
        compose.onNodeWithText("• En attente").assertIsDisplayed()
        compose.onNodeWithText("Erreur", substring = true).assertDoesNotExist()
        compose.onRoot().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("disque plein").assertIsDisplayed()
        compose.onNodeWithTag("show-retry").performClick()
        compose.onNodeWithTag("show-cancel").performClick()
        compose.waitForIdle()
        assertEquals(1, retried)
        assertEquals(1, reset)
    }

    @Test
    fun emitterErrorPanelShowsCauseReplayAndReport() {
        var replays = 0
        val p = Prediction("p", listOf(SlotContent(0, ContentType.TEXT, "Paris")))
        val ui = EmitterUi(
            link = LinkState.Connected("récepteur"),
            contents = mapOf(0 to p.slots[0]),
            delivery = Delivery.RECEIVED,
            lastSent = p,
            receiver = ReceiverStatus.Error("Pas de vidéo de base", "Rapport Magic ArUco\nÉtape : rendu"),
        )
        compose.setContent {
            MagicTheme(dim = true) {
                EmitterInputScreen(
                    ui, onSlot = {}, onCard = {}, onText = {}, onNumber = {}, onSend = {},
                    onReplay = { replays++ }, onReset = {}, onSettings = {}, dim = true,
                )
            }
        }
        compose.onNodeWithTag("emitter-error-panel").assertIsDisplayed()
        compose.onNodeWithTag("emitter-error-cause").assertIsDisplayed()
        compose.onNodeWithTag("emitter-retry").performClick()
        compose.waitForIdle()
        assertEquals(1, replays)
        compose.onNodeWithTag("emitter-copy-report").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Rapport copié").assertExists()
    }

    @Test
    fun copiedEmptyReportIsStillSanitized() {
        val text = com.vals34.magic.ui.emitter.emitterErrorReportText(
            ReceiverStatus.Error("échec sur 192.168.1.42 fichier /storage/emulated/0/DCIM/secret_video.mp4"),
        )
        assertTrue(text.contains("[masqué]"))
        assertTrue(!text.contains("192.168.1.42"))
        assertTrue(!text.contains("secret_video.mp4"))
        assertTrue(!text.contains("/storage/emulated/0/DCIM"))
    }

    @Test
    fun showStatusTellsPerformerTheAppIsAlive() {
        assertEquals("• En attente · émetteur connecté", showStatusLabel(ShowState.Waiting, connected = true))
        assertEquals("• Préparation…", showStatusLabel(ShowState.Rendering("p", 0.63f), connected = true))
        compose.setContent {
            MagicTheme {
                ShowScreen(ShowUi(link = LinkState.Connected("émetteur"), show = ShowState.Waiting), { null }, {}, {}, {}, {}) {}
            }
        }
        
        compose.onNodeWithText("• En attente · émetteur connecté").assertIsDisplayed()
    }
}
