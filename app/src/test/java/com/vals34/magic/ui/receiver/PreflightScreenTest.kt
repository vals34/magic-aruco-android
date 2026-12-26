package com.vals34.magic.ui.receiver

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.vals34.magic.show.CheckLevel
import com.vals34.magic.show.PreflightCheck
import com.vals34.magic.show.PreflightRules
import com.vals34.magic.ui.theme.MagicTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** PR v0.8 fiabilité : vérification avant spectacle (FAIL bloque + action, WARN non bloquant). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
class PreflightScreenTest {
    @get:Rule val compose = createComposeRule()

    private val fail = PreflightCheck("video", "Vidéo du tour", "Aucune vidéo.", CheckLevel.FAIL, "Importer une vidéo")
    private val warn = PreflightCheck("link", "Téléphone assistant", "Pas de liaison.", CheckLevel.WARN, "Relier les deux téléphones")
    private val ok = PreflightCheck("pin", "Code secret", "Vous avez votre propre code.", CheckLevel.OK)

    @Test
    fun failBlocksStartAndActionLeadsToFix() {
        var fixed: String? = null
        var started = false
        compose.setContent {
            MagicTheme {
                PreflightScreen(listOf(fail, ok), onFix = { fixed = it.id }, onStart = { started = true }, onBack = {})
            }
        }
        compose.onNodeWithTag("preflight-start").assertIsNotEnabled()
        compose.onNodeWithTag("preflight-action-video").performClick()
        compose.waitForIdle()
        assertEquals("video", fixed)
        assertTrue(!started)
    }

    @Test
    fun warnDoesNotBlockAndStartWorks() {
        var started = false
        compose.setContent {
            MagicTheme {
                PreflightScreen(listOf(warn, ok), onFix = {}, onStart = { started = true }, onBack = {})
            }
        }
        compose.onNodeWithTag("preflight-start").assertIsEnabled().performClick()
        compose.waitForIdle()
        assertTrue(started)
    }

    @Test
    fun allOkStartsWithOneTap() {
        var started = false
        compose.setContent {
            MagicTheme {
                PreflightScreen(listOf(ok), onFix = {}, onStart = { started = true }, onBack = {})
            }
        }
        compose.onNodeWithTag("preflight-start").assertIsEnabled().performClick()
        compose.waitForIdle()
        assertTrue(started)
    }

    @Test
    fun readyOnlyWhenNoFail() {
        assertTrue(PreflightRules.isShowReady(listOf(warn, ok)))
        assertTrue(!PreflightRules.isShowReady(listOf(fail, ok)))
    }

    @Test
    fun linkTargetStaysOnPreflightNeverShow() {
        assertTrue(com.vals34.magic.ui.receiver.preflightFixTarget("link") == null)
        val all = listOf("video", "track", "storage", "battery", "battery_optim", "pin", "link")
        for (id in all) {
            val target = com.vals34.magic.ui.receiver.preflightFixTarget(id)
            assertTrue("$id ne doit pas mener à SHOW", target != com.vals34.magic.ui.Routes.SHOW)
        }
        assertTrue(com.vals34.magic.ui.receiver.preflightFixTarget("video") == com.vals34.magic.ui.Routes.VIDEO)
    }

    @Test
    fun pairingQrAndCodeAreShown() {
        compose.setContent {
            MagicTheme {
                PreflightScreen(
                    listOf(ok), onFix = {}, onStart = {}, onBack = {},
                    pairing = com.vals34.magic.fakes.samplePairing(), qr = { null },
                )
            }
        }
        compose.onNodeWithTag("preflight-pairing").assertExists()
        compose.onNodeWithText("482 915").assertExists()
        compose.onNodeWithText("Relier le téléphone assistant").assertExists()
    }

    @Test
    fun levelLabelsInFrench() {
        assertEquals("OK", levelLabel(CheckLevel.OK))
        assertEquals("À vérifier", levelLabel(CheckLevel.WARN))
        assertEquals("Bloquant", levelLabel(CheckLevel.FAIL))
    }
}
