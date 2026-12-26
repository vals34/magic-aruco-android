package com.vals34.magic.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import com.vals34.magic.MainDispatcherRule
import com.vals34.magic.data.AppSettings
import com.vals34.magic.data.InMemorySettingsStore
import com.vals34.magic.data.QualitySummary
import com.vals34.magic.data.Role
import com.vals34.magic.data.SlotConfig
import com.vals34.magic.fakes.FakeDeps
import com.vals34.magic.link.ContentType
import com.vals34.magic.ui.emitter.EmitterInputScreen
import com.vals34.magic.ui.emitter.EmitterViewModel
import com.vals34.magic.ui.receiver.SlotsScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Corrections lot 2 — point 1 : les quatre pastilles de marqueur tiennent dans 360 dp avec police
 * 1,3, ne sont jamais écrasées (>= 48 dp), gardent « Marqueur N » en accessibilité, et un appui
 * sur la 4e sélectionne bien le 4e emplacement (résultat vérifié dans l'état).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h800dp-xxhdpi")
class MarkerChipsLayoutTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val sans = "Un texte très long qui doit tenir dans la pastille sans écraser les autres boutons"

    @Test
    fun emitterFourSlotsAt360dpFont13AllChipsAtLeast48dpAndFourthSelectsSlot4() {
        val d = FakeDeps(tmp.newFolder(), InMemorySettingsStore(AppSettings(role = Role.EMITTER)))
        var n = 0
        val vm = EmitterViewModel(d, newId = { "id${++n}" })
        vm.connectCode("482915")
        vm.pickCard("QH")
        vm.selectSlot(1); vm.pickCard("AS")
        vm.selectSlot(2); vm.pickCard("KD")
        vm.selectSlot(3); vm.setText(sans)
        assertEquals(4, vm.ui.value.contents.size)

        compose.setContent {
            val ui by vm.ui.collectAsState()
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 1.3f)) {
                EmitterInputScreen(
                    ui, onSlot = vm::selectSlot, onCard = vm::pickCard, onText = vm::setText,
                    onNumber = vm::setNumber, onSend = vm::send, onReplay = vm::replay,
                    onReset = vm::reset, onSettings = {}, dim = true,
                )
            }
        }
        compose.waitForIdle()
        val density = compose.activity.resources.displayMetrics.density

        // Avec contenu, le lecteur d'écran lit « Marqueur N, contenu » (pas seulement le numéro).
        val slot1Desc = compose.onNodeWithTag("emitter-slot-1").fetchSemanticsNode()
            .config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].single()
        assertEquals("Marqueur 1, Dame de cœur", slot1Desc)
        val slot4Desc = compose.onNodeWithTag("emitter-slot-4").fetchSemanticsNode()
            .config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].single()
        assertTrue("contenu texte annoncé : $slot4Desc", slot4Desc.startsWith("Marqueur 4, Un texte"))
        for (i in 1..4) {
            compose.onNodeWithContentDescription("Marqueur $i", substring = true).assertExists()
            val widthPx = compose.onNodeWithTag("emitter-slot-$i").fetchSemanticsNode().boundsInRoot.width
            assertTrue("pastille $i : ${widthPx / density} dp", widthPx >= 48f * density - 0.5f)
        }
        compose.onNodeWithTag("emitter-slot-4").performClick()
        compose.waitForIdle()
        assertEquals("l'appui sur la 4e pastille sélectionne l'emplacement 4", 3, vm.ui.value.selectedSlot)
    }

    @Test
    fun slotsScreenAt360dpFont13AllChipsAtLeast48dpAndFourthSelectsMarker4() {
        var slots by mutableStateOf(
            listOf(0, 1, 2, 3).map { i ->
                SlotConfig(
                    slot = i,
                    markerId = i,
                    enabled = true,
                    type = if (i == 3) ContentType.TEXT else ContentType.CARD,
                    defaultValue = if (i == 3) sans else "AH",
                )
            },
        )
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 1.3f)) {
                SlotsScreen(
                    slots, null as QualitySummary?, { null }, { null },
                    onUpdate = { new -> slots = slots.map { if (it.slot == new.slot) new else it } },
                    onBack = {},
                )
            }
        }
        compose.waitForIdle()
        val density = compose.activity.resources.displayMetrics.density

        compose.onNodeWithTag("slot-0-marker-1").performScrollTo()
        for (i in 1..4) {
            compose.onNodeWithTag("slot-0-marker-$i").assertExists()
            assertEquals(
                "un bouton $i par emplacement",
                4,
                compose.onAllNodesWithContentDescription("Marqueur $i").fetchSemanticsNodes().size,
            )
            val widthPx = compose.onNodeWithTag("slot-0-marker-$i").fetchSemanticsNode().boundsInRoot.width
            assertTrue("pastille marqueur $i : ${widthPx / density} dp", widthPx >= 48f * density - 0.5f)
        }
        compose.onNodeWithTag("slot-0-marker-4").performClick()
        compose.waitForIdle()
        assertEquals("le marqueur 4 est choisi pour l'emplacement 1", 3, slots[0].markerId)
        // Le choix diffère de son marqueur : la phrase le dit et rappelle le bouton de la télécommande.
        compose.onNodeWithText("Sur la télécommande : bouton 1.", substring = true).assertIsDisplayed()
    }
}
