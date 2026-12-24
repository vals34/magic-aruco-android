package com.vals34.magic.ui

import android.content.Context
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.vals34.magic.MainDispatcherRule
import com.vals34.magic.data.AppSettings
import com.vals34.magic.data.CodeHash
import com.vals34.magic.data.InMemorySettingsStore
import com.vals34.magic.data.PrefsSettingsStore
import com.vals34.magic.data.QualitySummary
import com.vals34.magic.data.Role
import com.vals34.magic.data.SlotConfig
import com.vals34.magic.fakes.FakeDeps
import com.vals34.magic.link.ContentType
import com.vals34.magic.ui.emitter.EmitterViewModel
import com.vals34.magic.ui.gallery.TrickFlow
import com.vals34.magic.ui.gallery.VideoItem
import com.vals34.magic.ui.theme.MagicTheme
import com.vals34.magic.vision.FrameTrack
import com.vals34.magic.vision.TrackData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * PR ctl / code PIN :
 * - l'icône opérateur s'appelle « ctl » (ressource, erreurs émetteur, réglages, README) ;
 * - la carte « Code PIN de la Galerie » est en premier dans Réglages, pour les deux rôles ;
 * - code désactivé : la Galerie ouvre la vidéo du tour directement, sans dialogue ;
 * - désactiver puis réactiver conserve le code enregistré ;
 * - le réglage s'applique à une Galerie déjà ouverte (même magasin de réglages partagé).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
class CtlPinSettingsTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val compose = createComposeRule()

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    @Test
    fun ctlLabelEverywhere() {
        assertEquals("ctl", context().getString(com.vals34.magic.R.string.remote_name))
        val msgs = listOf("Pas de vidéo de base", "Vidéo non analysée", "Aucun slot à remplir")
            .map { EmitterViewModel.explainReceiverError(it) }
        for (m in msgs) {
            assertTrue(m, m.contains("ctl"))
            assertFalse(m, m.contains("Télécommande"))
        }
        // Réglages : libellé « ctl » (rôle Récepteur : option d'icône affichée).
        compose.setContent {
            MagicTheme {
                SettingsScreen(
                    AppSettings(role = Role.RECEIVER), true,
                    onRole = {}, onDim = {}, onAllowlist = {}, onBattery = {}, onResetProject = {},
                    onBack = {}, onSettings = {}, remoteIconVisible = true to {},
                )
            }
        }
        compose.onNodeWithText("Masquer l'icône « ctl » sur ce téléphone").assertExists()
    }

    @Test
    fun pinCardFirstAndVisibleForBothRoles() {
        val store = InMemorySettingsStore(AppSettings(role = Role.RECEIVER))
        compose.setContent {
            val s by store.settings.collectAsState()
            MagicTheme {
                SettingsScreen(
                    s, true,
                    onRole = {}, onDim = {}, onAllowlist = {}, onBattery = {}, onResetProject = {},
                    onBack = {}, onSettings = { t -> store.update(t) }, remoteIconVisible = true to {},
                )
            }
        }
        for (role in listOf(Role.RECEIVER, Role.EMITTER)) {
            store.update { it.copy(role = role) }
            compose.waitForIdle()
            compose.onNodeWithText("Code PIN de la Galerie").assertIsDisplayed()
            compose.onNodeWithTag("set-ask-code").assertIsDisplayed()
            val pinTop = compose.onNodeWithText("Code PIN de la Galerie").fetchSemanticsNode().boundsInRoot.top
            val roleTop = compose.onNodeWithText("Rôle de ce téléphone").fetchSemanticsNode().boundsInRoot.top
            assertTrue("rôle $role : PIN ($pinTop) doit précéder Rôle ($roleTop)", pinTop < roleTop)
        }
    }

    @Test
    fun switchDisablesWithoutLosingCodeAndReenablesSameCode() {
        val saved = CodeHash.of("2468")
        val store = InMemorySettingsStore(AppSettings(role = Role.RECEIVER, codeHash = saved))
        compose.setContent {
            val s by store.settings.collectAsState()
            MagicTheme {
                SettingsScreen(
                    s, true,
                    onRole = {}, onDim = {}, onAllowlist = {}, onBattery = {}, onResetProject = {},
                    onBack = {}, onSettings = { t -> store.update(t) }, remoteIconVisible = true to {},
                )
            }
        }
        compose.waitForIdle()
        assertTrue(store.settings.value.askCode)
        compose.onNodeWithTag("set-ask-code").performClick()
        compose.waitForIdle()
        assertFalse(store.settings.value.askCode)
        assertEquals(saved, store.settings.value.codeHash)
        compose.onNodeWithTag("set-ask-code").performClick()
        compose.waitForIdle()
        assertTrue(store.settings.value.askCode)
        assertEquals(saved, store.settings.value.codeHash)
        assertTrue(store.settings.value.codeMatches("2468"))
    }

    @Test
    fun defaultAsksCodeAndSettingSurvivesRestart() {
        val ctx = context()
        val first = PrefsSettingsStore(ctx)
        assertTrue("code demandé par défaut", first.settings.value.askCode)
        assertTrue(first.settings.value.codeMatches("1234"))
        first.update { it.copy(askCode = false, codeHash = CodeHash.of("2468")) }
        // Nouvelle instance = redémarrage : le réglage et le code sont relus depuis les prefs.
        val afterRestart = PrefsSettingsStore(ctx)
        assertFalse(afterRestart.settings.value.askCode)
        assertTrue(afterRestart.settings.value.codeMatches("2468"))
        afterRestart.update { it.copy(askCode = true) }
        val again = PrefsSettingsStore(ctx)
        assertTrue(again.settings.value.askCode)
        assertTrue("réactiver conserve le code", again.settings.value.codeMatches("2468"))
    }

    /** FakeDeps avec vidéo de base + analyse : la Galerie affiche la vidéo du tour (élément 0 sans médias). */
    private fun galleryDeps(settings: InMemorySettingsStore): FakeDeps {
        val d = FakeDeps(tmp.newFolder(), settings = settings)
        d.store.importBase("v".byteInputStream())
        d.store.saveAnalysis(TrackData(1080, 1920, 90, listOf(FrameTrack(0, emptyList()))), QualitySummary(emptyList(), emptyList()))
        d.store.saveSlots(listOf(SlotConfig(0, type = ContentType.CARD, defaultValue = "AS")))
        return d
    }

    private fun waitTrickTile() {
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("gallery-item-0").fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitTag(tag: String) {
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitText(text: String) {
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun disabledCodeOpensTrickVideoDirectlyWithoutDialog() {
        val settings = InMemorySettingsStore(AppSettings(role = Role.RECEIVER, askCode = false, codeHash = CodeHash.of("2468")))
        val d = galleryDeps(settings)
        compose.setContent { MagicApp(d, entry = Entry.GALLERY) }
        waitTrickTile()
        compose.onNodeWithTag("gallery-item-0").performClick()
        waitTag("library-scan")
        compose.onNodeWithTag("code-field").assertDoesNotExist()
    }

    @Test
    fun galleryAlreadyOpenPicksUpDisabledCodeFromSharedSettings() {
        val settings = InMemorySettingsStore(AppSettings(role = Role.RECEIVER, askCode = true, codeHash = CodeHash.of("2468")))
        val d = galleryDeps(settings)
        compose.setContent { MagicApp(d, entry = Entry.GALLERY) }
        waitTrickTile()
        val trick = VideoItem("trick", null, "x.mp4", 0, 0, 0, 0, "", trick = true)
        // Tant que le code est demandé, la Galerie ouvrirait le dialogue de code.
        assertTrue(TrickFlow.needsCode(trick, settings.settings.value))
        // Le réglage change dans ctl (même magasin partagé) pendant que la Galerie est ouverte.
        settings.update { it.copy(askCode = false) }
        compose.waitForIdle()
        assertFalse(TrickFlow.needsCode(trick, settings.settings.value))
        compose.onNodeWithTag("gallery-item-0").performClick()
        waitTag("library-scan")
        compose.onNodeWithTag("code-field").assertDoesNotExist()
    }

    @Test
    fun reenabledCodeIsStillTheSavedOneInGallery() {
        val settings = InMemorySettingsStore(AppSettings(role = Role.RECEIVER, askCode = false, codeHash = CodeHash.of("2468")))
        settings.update { it.copy(askCode = true) }
        val d = galleryDeps(settings)
        compose.setContent { MagicApp(d, entry = Entry.GALLERY) }
        waitTrickTile()
        // Réactivé : le code sauvegardé (2468) est conservé et la vidéo du tour redemande le code.
        val saved = settings.settings.value
        val trick = VideoItem("trick", null, "x.mp4", 0, 0, 0, 0, "", trick = true)
        assertTrue(saved.askCode)
        assertTrue(TrickFlow.needsCode(trick, saved))
        assertTrue(saved.codeMatches("2468"))
        assertFalse(saved.codeMatches("1234"))
    }
}
