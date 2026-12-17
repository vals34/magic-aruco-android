package com.vals34.magic.ui

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.activity.ComponentActivity
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vals34.magic.data.AppSettings
import com.vals34.magic.data.InMemorySettingsStore
import com.vals34.magic.data.QualitySummary
import com.vals34.magic.data.Role
import com.vals34.magic.data.SlotConfig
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
        d.store.saveAnalysis(TrackData(1080, 1920, 0, listOf(FrameTrack(0, emptyList()))), QualitySummary(emptyList(), emptyList()))
        d.store.saveSlots(listOf(SlotConfig(0, type = ContentType.CARD, defaultValue = "AS")))
        d.engine.launcher = { CoroutineScope(Dispatchers.Main).launch { d.engine.runPending() } }
        rule.setContent { MagicApp(d) }
        rule.onNodeWithText("5. Mode show").assertIsEnabled().performClick()
        rule.onNodeWithText("482 915").assertExists()
        d.receiver.deliver(Prediction("p1", listOf(SlotContent(0, ContentType.CARD, "QH"))))
        rule.waitUntil(5_000) { d.engine.state.value is com.vals34.magic.show.ShowState.Ready }
        assertEquals(listOf("C:QH"), d.fakeOverlays.calls)
        rule.onNodeWithText("482 915").assertDoesNotExist()
    }
}
