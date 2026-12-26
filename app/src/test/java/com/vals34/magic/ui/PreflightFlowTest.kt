package com.vals34.magic.ui

import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.vals34.magic.MainDispatcherRule
import com.vals34.magic.data.AppSettings
import com.vals34.magic.data.InMemorySettingsStore
import com.vals34.magic.data.QualitySummary
import com.vals34.magic.data.Role
import com.vals34.magic.data.SlotConfig
import com.vals34.magic.data.SlotQuality
import com.vals34.magic.fakes.FakeDeps
import com.vals34.magic.link.ContentType
import com.vals34.magic.link.LinkState
import com.vals34.magic.vision.FrameTrack
import com.vals34.magic.vision.TrackData
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * PR v0.8 fiabilité — relecture : la vérification démarre l'écoute (QR + code, même serveur),
 * ne mène plus à SHOW par l'action liaison, et relit la batterie en direct (plus d'état figé).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
class PreflightFlowTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val compose = createComposeRule()

    private fun readyDeps(): FakeDeps {
        val d = FakeDeps(tmp.newFolder(), InMemorySettingsStore(AppSettings(role = Role.RECEIVER, askCode = false)))
        d.store.importBase("v".byteInputStream())
        d.store.saveAnalysis(
            TrackData(1080, 1920, 90, listOf(FrameTrack(0, emptyList()))),
            QualitySummary(listOf(SlotQuality(0, 0.95f, 100, 85f)), emptyList()),
        )
        d.store.saveSlots(listOf(SlotConfig(0, type = ContentType.CARD, defaultValue = "AS")))
        return d
    }

    private fun battery(level: Int, charging: Boolean) = Intent(Intent.ACTION_BATTERY_CHANGED)
        .putExtra(BatteryManager.EXTRA_LEVEL, level)
        .putExtra(BatteryManager.EXTRA_SCALE, 100)
        .putExtra(BatteryManager.EXTRA_STATUS, if (charging) BatteryManager.BATTERY_STATUS_CHARGING else BatteryManager.BATTERY_STATUS_DISCHARGING)
        .putExtra(BatteryManager.EXTRA_PLUGGED, if (charging) BatteryManager.BATTERY_PLUGGED_AC else 0)

    @Test
    fun preflightStartsListeningShowsPairingAndUpdatesBatteryLive() {
        val d = readyDeps()
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        ctx.sendStickyBroadcast(battery(10, charging = false))

        compose.setContent { MagicApp(d) }
        compose.onNodeWithText("5. Mode show").performClick()
        compose.waitForIdle()

        // Écoute démarrée par la vérification elle-même (FakeReceiverEndpoint.start -> Waiting).
        assertTrue("l'écoute doit être démarrée", d.receiver.state.value is LinkState.Waiting)
        compose.onNodeWithTag("preflight-pairing").assertExists()
        compose.onNodeWithText("482 915").assertExists()

        // Batterie 10 % débranchée : point bloquant, départ impossible.
        compose.onNodeWithTag("preflight-start").performScrollTo().assertIsNotEnabled()

        // Le téléphone est branché pendant que l'écran est affiché : l'état est relu en direct.
        ctx.sendStickyBroadcast(battery(80, charging = true))
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("preflight-start").fetchSemanticsNodes().isNotEmpty()
        }
        compose.waitForIdle()
        compose.onNodeWithTag("preflight-start").performScrollTo().assertIsEnabled()

        // Émetteur connecté : la carte QR disparaît de la vérification.
        d.receiver.state.value = LinkState.Connected("émetteur")
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("preflight-pairing").fetchSemanticsNodes().isEmpty()
        }
    }
}
