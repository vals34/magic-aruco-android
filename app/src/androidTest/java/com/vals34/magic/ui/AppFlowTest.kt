package com.vals34.magic.ui

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.activity.ComponentActivity
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import com.vals34.magic.data.AppSettings
import com.vals34.magic.data.InMemorySettingsStore
import com.vals34.magic.data.QualitySummary
import com.vals34.magic.data.Role
import com.vals34.magic.data.SlotConfig
import com.vals34.magic.data.SlotQuality
import com.vals34.magic.fakes.FakeDeps
import com.vals34.magic.link.ContentType
import com.vals34.magic.link.Prediction
import com.vals34.magic.link.SlotContent
import com.vals34.magic.vision.FrameTrack
import com.vals34.magic.vision.TrackData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Parcours UI sur émulateur avec des faux vision/render/link (W1/W2 pas encore fusionnés). */
@RunWith(AndroidJUnit4::class)
class AppFlowTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val perm: GrantPermissionRule = GrantPermissionRule.grant(com.vals34.magic.ui.gallery.TrickFlow.videoPermission())

    private fun deps(role: Role? = null): FakeDeps {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(ctx.cacheDir, "flow-" + System.nanoTime())
        return FakeDeps(dir, InMemorySettingsStore(AppSettings(role = role)))
    }

    @Test
    fun firstLaunchRoleChoiceLeadsToReceiverHome() {
        val d = deps()
        rule.setContent { MagicApp(d) }
        rule.onNodeWithText("Récepteur").performClick()
        rule.onNodeWithText("Feuille de marqueurs").assertExists()
        assertEquals(Role.RECEIVER, d.settings.settings.value.role)
        rule.onNodeWithText("5. Mode show").assertIsNotEnabled()
    }

    @Test
    fun emitterConnectsByCodeAndSendsQueenOfHearts() {
        val d = deps(Role.EMITTER)
        rule.setContent { MagicApp(d) }
        rule.onNodeWithTag("code").performTextInput("482915")
        rule.onNodeWithText("Se connecter").performClick()
        rule.onNodeWithTag("send").assertIsNotEnabled()
        rule.onNodeWithText("♥").performClick()
        rule.onNodeWithContentDescription("Dame de cœur").performClick()
        rule.onNodeWithTag("send").assertIsEnabled().performClick()
        rule.waitForIdle()
        assertEquals(listOf(SlotContent(0, ContentType.CARD, "QH")), d.emitter.sent.single().slots)
        rule.onNodeWithText("Reçu par le récepteur").assertExists()
    }

    @Test
    fun receiverShowRendersPredictionAndShowsPlayer() {
        val d = deps(Role.RECEIVER)
        d.store.importBase("v".byteInputStream())
        d.store.saveAnalysis(TrackData(1080, 1920, 0, listOf(FrameTrack(0, emptyList()))), QualitySummary(listOf(SlotQuality(0, 0.95f, 100, 85f)), emptyList()))
        d.store.saveSlots(listOf(SlotConfig(0, type = ContentType.CARD, defaultValue = "AS")))
        d.engine.launcher = { CoroutineScope(Dispatchers.Main).launch { d.engine.runPending() } }
        rule.setContent { MagicApp(d) }
        rule.onNodeWithText("5. Mode show").assertIsEnabled().performClick()
        // v0.8 : « Mode show » ouvre la vérification avant spectacle, puis un appui démarre.
        rule.onNodeWithText("Vérification avant spectacle").assertExists()
        rule.onNodeWithTag("preflight-start").performScrollTo().assertIsEnabled().performClick()
        rule.onNodeWithText("482 915").assertExists()
        d.receiver.deliver(Prediction("p1", listOf(SlotContent(0, ContentType.CARD, "QH"))))
        rule.waitUntil(5_000) { d.engine.state.value is com.vals34.magic.show.ShowState.Ready }
        assertEquals(listOf("C:QH"), d.fakeOverlays.calls)
        rule.onNodeWithText("482 915").assertDoesNotExist()
    }

    /**
     * v0.7 : l'icône « Galerie » ouvre directement la galerie (jamais le menu opérateur) ; la vidéo du
     * tour → code 1234 → « Analyse de la médiathèque… » (sans pourcentage) → lecteur façon VLC.
     */
    @Test
    fun galleryEntryOpensGalleryThenCodeThenScanThenPlayer() {
        val d = deps(Role.RECEIVER)
        d.store.importBase("v".byteInputStream())
        d.store.saveAnalysis(TrackData(1080, 1920, 0, listOf(FrameTrack(0, emptyList()), FrameTrack(4_000_000, emptyList()))), QualitySummary(emptyList(), emptyList()))
        d.store.saveSlots(listOf(SlotConfig(0, type = ContentType.CARD, defaultValue = "AS")))
        d.engine.launcher = { CoroutineScope(Dispatchers.Main).launch { d.engine.runPending() } }
        rule.setContent { MagicApp(d, Entry.GALLERY) }
        rule.onNodeWithTag("gallery-title").assertExists()
        rule.onNodeWithText("Feuille de marqueurs").assertDoesNotExist()
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("gallery-item-0").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("gallery-item-0").performClick()
        rule.onNodeWithTag("code-field").performTextInput("0000")
        rule.onNodeWithTag("code-ok").performClick()
        rule.onNodeWithText("Code incorrect").assertExists()
        rule.onNodeWithTag("code-field").performTextClearance()
        rule.onNodeWithTag("code-field").performTextInput("1234")
        rule.onNodeWithTag("code-ok").performClick()
        rule.onNodeWithTag("library-scan").assertExists()
        rule.onNodeWithText("%", substring = true).assertDoesNotExist()
        d.receiver.deliver(Prediction("p1", listOf(SlotContent(0, ContentType.CARD, "QH"))))
        rule.waitUntil(10_000) { rule.onAllNodesWithTag("vlc-player").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("player-back").performClick()
        rule.onNodeWithTag("gallery-title").performTouchInput { longClick() }
        rule.onNodeWithText("Feuille de marqueurs").assertExists()
    }
}
