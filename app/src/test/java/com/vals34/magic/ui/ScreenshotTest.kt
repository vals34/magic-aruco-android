package com.vals34.magic.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.vals34.magic.data.AppSettings
import com.vals34.magic.data.QualitySummary
import com.vals34.magic.data.Role
import com.vals34.magic.data.SlotConfig
import com.vals34.magic.data.SlotQuality
import com.vals34.magic.fakes.sampleBits
import com.vals34.magic.fakes.samplePairing
import com.vals34.magic.link.ContentType
import com.vals34.magic.link.LinkState
import com.vals34.magic.link.Prediction
import com.vals34.magic.link.ReceiverStatus
import com.vals34.magic.link.SlotContent
import com.vals34.magic.show.ShowState
import com.vals34.magic.ui.emitter.Delivery
import com.vals34.magic.ui.emitter.EmitterConnectScreen
import com.vals34.magic.ui.emitter.EmitterInputScreen
import com.vals34.magic.ui.emitter.EmitterUi
import com.vals34.magic.ui.receiver.AnalysisScreen
import com.vals34.magic.ui.receiver.AnalysisUi
import com.vals34.magic.ui.receiver.ReceiverHomeScreen
import com.vals34.magic.ui.receiver.RecordOverlay
import com.vals34.magic.ui.receiver.SetupUi
import com.vals34.magic.ui.receiver.SheetScreen
import com.vals34.magic.ui.receiver.ShowScreen
import com.vals34.magic.ui.receiver.ShowUi
import com.vals34.magic.ui.receiver.SlotsScreen
import com.vals34.magic.ui.receiver.VideoScreen
import com.vals34.magic.ui.theme.MagicTheme
import android.graphics.BitmapFactory
import android.graphics.Bitmap
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Captures de chaque écran (Roborazzi + Robolectric, rendu natif), écrites dans build/screens/.
 * Les valeurs affichées (pourcentages, code) sont des EXEMPLES de mise en page, pas des mesures.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
class ScreenshotTest {
    @get:Rule val compose = createComposeRule()
    private val dir = File(System.getProperty("magic.screens.dir") ?: "build/screens").apply { mkdirs() }

    private fun shot(name: String, dim: Boolean = false, content: @Composable () -> Unit) {
        compose.setContent { MagicTheme(dim = dim) { content() } }
        compose.onRoot().captureRoboImage(File(dir, "$name.png").path)
    }

    private val summary = QualitySummary(
        listOf(SlotQuality(0, 0.97f, 120, 84f), SlotQuality(1, 0.74f, 520, 52f), SlotQuality(2, 0.21f, 2400, 31f)),
        listOf("Exemple de remarque : flou de mouvement vers 0:04."),
    )
    private val slots = listOf(
        SlotConfig(0, enabled = true, type = ContentType.CARD, defaultValue = "QH"),
        SlotConfig(1, enabled = true, type = ContentType.TEXT, defaultValue = "Paris", scale = 1.3f),
        SlotConfig(2, enabled = true, type = ContentType.NUMBER, defaultValue = "42"),
        SlotConfig(3, enabled = false),
    )
    private val setupDone = SetupUi(hasBaseVideo = true, analysis = AnalysisUi.Done(summary), slots = slots)

    private fun face(code: String) = runCatching {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        ctx.assets.open(com.vals34.magic.render.CardCodes.assetPath(code)!!).use { BitmapFactory.decodeStream(it).asImageBitmap() }
    }.getOrNull()

    @Test fun s01_role() = shot("01-choix-du-role") { RoleScreen {} }
    @Test fun s02_receiverHomeEmpty() = shot("02-recepteur-accueil-vide") { ReceiverHomeScreen(SetupUi(), {}, {}, {}, {}, {}, {}) }
    @Test fun s03_receiverHomeReady() = shot("03-recepteur-accueil-pret") { ReceiverHomeScreen(setupDone, {}, {}, {}, {}, {}, {}) }
    @Test fun s04_sheet() = shot("04-feuille-marqueurs") { SheetScreen(::sampleBits, null, {}, {}, {}) }
    @Test fun s05_video() = shot("05-video-de-base") { VideoScreen(SetupUi(hasBaseVideo = true, message = "Vidéo importée. Lancez l'analyse."), {}, {}, {}, {}) }
    @Test fun s06_record() = shot("06-tournage-guidage") {
        Box(Modifier.fillMaxSize().background(Color(0xFF2B2B2B))) {
            Text("(aperçu caméra)", color = Color.Gray, modifier = Modifier.align(Alignment.Center))
            RecordOverlay(listOf(0, 1, 2), mapOf(0 to 120f, 2 to 31f), true, recording = true, locked = true, elapsedS = 12, onLock = {}, onRecord = {}, onBack = {})
        }
    }
    @Test fun s07_analysisRunning() = shot("07-analyse-en-cours") { AnalysisScreen(SetupUi(hasBaseVideo = true, analysis = AnalysisUi.Running(0.42f), slots = slots), {}, {}, {}, {}, {}) }
    @Test fun s08_analysisReport() = shot("08-analyse-rapport") { AnalysisScreen(setupDone, {}, {}, {}, {}, {}) }
    @Test fun s09_slots() = shot("09-emplacements") { SlotsScreen(slots, summary, ::sampleBits, ::face, {}, {}) }
    @Test fun s10_showPairing() = shot("10-show-appairage") {
        ShowScreen(ShowUi(pairing = samplePairing(), link = LinkState.Waiting(samplePairing())), { qrBitmap() }, {}, {}, {}) {}
    }
    @Test fun s11_showRendering() = shot("11-show-rendu-discret") {
        ShowScreen(ShowUi(pairing = samplePairing(), link = LinkState.Connected("émetteur"), show = ShowState.Rendering("p", 0.63f)), { null }, {}, {}, {}) {}
    }
    @Test fun s12_showFailed() = shot("12-show-echec") {
        ShowScreen(ShowUi(link = LinkState.Connected("émetteur"), show = ShowState.Failed("p", "Exemple : décodeur indisponible")), { null }, {}, {}, {}) {}
    }
    @Test fun s13_settings() = shot("13-reglages") { SettingsScreen(AppSettings(role = Role.RECEIVER), true, {}, {}, {}, {}, {}, {}, {}) }
    @Test fun s14_emitterConnect() = shot("14-emetteur-connexion", dim = true) { EmitterConnectScreen(EmitterUi(), {}, {}, {}) }
    @Test fun s15_emitterInput() = shot("15-emetteur-saisie-carte", dim = true) {
        EmitterInputScreen(
            EmitterUi(link = LinkState.Connected("récepteur"), contents = mapOf(0 to SlotContent(0, ContentType.CARD, "QH"))),
            {}, {}, {}, {}, {}, {}, {}, {}, dim = true,
        )
    }
    @Test fun s16_emitterStatus() = shot("16-emetteur-suivi-rendu", dim = true) {
        val p = Prediction("p", listOf(SlotContent(0, ContentType.CARD, "QH")))
        EmitterInputScreen(
            EmitterUi(link = LinkState.Connected("récepteur"), contents = mapOf(0 to p.slots[0]), delivery = Delivery.RECEIVED, lastSent = p, receiver = ReceiverStatus.Rendering(0.55f), eta = "8 s"),
            {}, {}, {}, {}, {}, {}, {}, {}, dim = true,
        )
    }
    @Test fun s17_emitterBright() = shot("17-emetteur-theme-normal") {
        EmitterInputScreen(
            EmitterUi(link = LinkState.Connected("récepteur"), selectedSlot = 1, contents = mapOf(1 to SlotContent(1, ContentType.TEXT, "Paris")), receiver = ReceiverStatus.Ready, delivery = Delivery.RECEIVED),
            {}, {}, {}, {}, {}, {}, {}, {}, dim = false,
        )
    }

    @Test fun s18_preflight() = shot("18-verification-avant-spectacle") {
        com.vals34.magic.ui.receiver.PreflightScreen(
            listOf(
                com.vals34.magic.show.PreflightCheck("video", "Vidéo du tour", "La vidéo est importée et prête.", com.vals34.magic.show.CheckLevel.OK),
                com.vals34.magic.show.PreflightCheck("pin", "Code secret", "Le code du dossier sécurisé est encore le code par défaut.", com.vals34.magic.show.CheckLevel.WARN, "Changer le code"),
                com.vals34.magic.show.PreflightCheck("storage", "Espace de rangement", "Presque plus de place pour enregistrer le résultat.", com.vals34.magic.show.CheckLevel.FAIL, "Libérer de l'espace"),
            ),
            onFix = {}, onStart = {}, onBack = {},
            pairing = com.vals34.magic.fakes.samplePairing(),
            qr = { qrBitmap() },
        )
    }
    @Test fun s19_emitterError() = shot("19-emetteur-erreur-recepteur", dim = true) {
        val p = Prediction("p", listOf(SlotContent(0, ContentType.CARD, "QH")))
        EmitterInputScreen(
            EmitterUi(
                link = LinkState.Connected("récepteur"), contents = mapOf(0 to p.slots[0]), delivery = Delivery.RECEIVED,
                lastSent = p, receiver = ReceiverStatus.Error("Pas de vidéo de base", "Rapport Magic ArUco\nÉtape : rendu\nErreur : disque plein"),
            ),
            {}, {}, {}, {}, {}, {}, {}, {}, dim = true,
        )
    }

    @Test fun s20_autoSendCountdown() = shot("20-emetteur-decompte-envoi", dim = true) {
        EmitterInputScreen(
            EmitterUi(
                link = LinkState.Connected("récepteur"),
                contents = mapOf(0 to SlotContent(0, ContentType.CARD, "QH")),
                autoSendRemainingMs = 1_500L,
            ),
            {}, {}, {}, {}, {}, {}, {}, {}, dim = true,
        )
    }

    @Test fun s21_fourContents() = shot("21-emetteur-quatre-contenus", dim = true) {
        EmitterInputScreen(
            EmitterUi(
                link = LinkState.Connected("récepteur"),
                contents = mapOf(
                    0 to SlotContent(0, ContentType.CARD, "QH"),
                    1 to SlotContent(1, ContentType.CARD, "AS"),
                    2 to SlotContent(2, ContentType.NUMBER, "42"),
                    3 to SlotContent(3, ContentType.TEXT, "Un texte très long qui doit tenir"),
                ),
            ),
            {}, {}, {}, {}, {}, {}, {}, {}, dim = true,
        )
    }

    private fun qrBitmap(): Bitmap? = runCatching {
        com.journeyapps.barcodescanner.BarcodeEncoder().encodeBitmap("magic://192.168.1.20:8742?c=482915&k=exemple", com.google.zxing.BarcodeFormat.QR_CODE, 512, 512)
    }.getOrNull()
}
