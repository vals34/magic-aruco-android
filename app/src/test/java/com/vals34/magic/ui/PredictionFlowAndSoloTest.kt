package com.vals34.magic.ui

import android.graphics.Bitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.vals34.magic.MagicDeps
import com.vals34.magic.MainDispatcherRule
import com.vals34.magic.SharedReceiverHost
import com.vals34.magic.data.QualitySummary
import com.vals34.magic.data.SlotConfig
import com.vals34.magic.fakes.FakeDeps
import com.vals34.magic.link.ContentType
import com.vals34.magic.link.EmitterConfig
import com.vals34.magic.link.PairingInfo
import com.vals34.magic.link.Prediction
import com.vals34.magic.link.PredictionRules
import com.vals34.magic.link.ReceiverConfig
import com.vals34.magic.link.ReceiverStatus
import com.vals34.magic.link.SlotContent
import com.vals34.magic.link.TcpEmitterEndpoint
import com.vals34.magic.link.TcpReceiverEndpoint
import com.vals34.magic.show.ShowEngine
import com.vals34.magic.show.ShowState
import com.vals34.magic.show.SoloPreview
import com.vals34.magic.ui.emitter.Delivery
import com.vals34.magic.ui.emitter.EmitterViewModel
import com.vals34.magic.ui.receiver.ManualTestScreen
import com.vals34.magic.ui.receiver.ShowViewModel
import com.vals34.magic.ui.theme.MagicTheme
import com.vals34.magic.vision.ArgbImage
import com.vals34.magic.vision.FrameTrack
import com.vals34.magic.vision.MarkerSample
import com.vals34.magic.vision.Quad
import com.vals34.magic.vision.SampleSource
import com.vals34.magic.vision.TrackData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Tests de non-régression v0.7.1 :
 * - partage d'un seul serveur récepteur entre Galerie et Télécommande (pas de coupure à la fermeture d'une activité) ;
 * - envoi sur un emplacement non activé par défaut (emplacements 2–4) sans erreur « Aucun slot à remplir » ;
 * - nettoyage de saisie côté émetteur (retour à la ligne, virgule finale) ;
 * - mode solo : aperçu image réelle par CpuCompositor + guidage si vidéo manquante + préparation Galerie.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
class PredictionFlowAndSoloTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val compose = createComposeRule()

    private val closers = mutableListOf<() -> Unit>()

    @After
    fun tearDown() = closers.reversed().forEach { runCatching { it() } }

    private suspend fun waitFor(timeoutMs: Long = 8_000, block: () -> Boolean) =
        withTimeout(timeoutMs) { while (!block()) delay(20) }

    @Test
    fun sharedReceiverSurvivesSecondActivityCloseAndDeliversMultiplePredictions() = runBlocking<Unit> {
        val raw = TcpReceiverEndpoint(
            ReceiverConfig(port = 0, bindHost = "127.0.0.1", advertisedHost = "127.0.0.1", code = "482915", readTimeoutMs = 4_000),
        ).also { closers += it::stop }
        val host = SharedReceiverHost(raw)
        val galleryHandle = host.acquire().also { closers += it::stop }
        val operatorHandle = host.acquire()

        val info1 = galleryHandle.start()
        val info2 = operatorHandle.start()
        assertEquals("même port et même QR pour les deux activités", info1, info2)

        val d = FakeDeps(tmp.newFolder())
        d.store.importBase("base".byteInputStream())
        val frame = FrameTrack(0, listOf(0, 1).map { MarkerSample(it, Quad.rect(10f, 10f, 60f, 60f), SampleSource.DETECTED) })
        d.store.saveAnalysis(TrackData(1920, 1080, 0, listOf(frame)), QualitySummary(emptyList(), emptyList()))
        // Réglage par défaut : seul l'emplacement 1 (index 0) est activé !
        d.store.saveSlots(SlotConfig.defaults())
        d.engine.launcher = { CoroutineScope(Dispatchers.IO).launch { d.engine.runPending() } }

        val receiverDeps = object : MagicDeps by d {
            override fun receiverEndpoint() = galleryHandle
        }
        val showVm = ShowViewModel(receiverDeps)
        waitFor { showVm.ui.value.pairing != null }

        val emitterEndpoint = TcpEmitterEndpoint(
            EmitterConfig(connectTimeoutMs = 2_000, readTimeoutMs = 4_000, pingIntervalMs = 500, ackTimeoutMs = 2_000),
        ).also { closers += it::close }
        val emitterDeps = object : MagicDeps by FakeDeps(tmp.newFolder()) {
            override fun emitterEndpoint() = emitterEndpoint
            override fun parsePairing(payload: String) = PairingInfo.fromQrPayload(payload)
        }
        val emitterVm = EmitterViewModel(emitterDeps)
        emitterVm.connectQr(info2.toQrPayload())
        waitFor { emitterVm.ui.value.connected }

        // Fermeture de l'activité Télécommande après scan du QR : la Galerie doit garder le serveur vivant !
        operatorHandle.stop()

        // 1re prédiction : envoyée sur l'emplacement 2 (désactivé par défaut) -> doit réussir sans erreur !
        emitterVm.selectSlot(1)
        emitterVm.pickCard("4S")
        emitterVm.send()
        waitFor { emitterVm.ui.value.delivery == Delivery.RECEIVED && d.engine.state.value is ShowState.Ready }
        assertNull("aucune erreur attendue", emitterVm.ui.value.deliveryError)
        assertEquals(listOf("C:4S"), d.fakeOverlays.calls)

        // Active l'emplacement 2 puis 2e prédiction : texte avec retour à la ligne + nombre avec virgule finale -> nettoyés et acceptés !
        d.store.saveSlots(SlotConfig.defaults().map { if (it.slot <= 1) it.copy(enabled = true) else it })
        emitterVm.selectSlot(0)
        emitterVm.setText("Paris\n")
        emitterVm.selectSlot(1)
        emitterVm.setNumber("1994,")
        emitterVm.send()
        waitFor { emitterVm.ui.value.delivery == Delivery.RECEIVED && d.fakeOverlays.calls.contains("T:Paris") }
        waitFor { d.engine.state.value is ShowState.Ready }
        assertNull(emitterVm.ui.value.deliveryError)
        assertTrue(d.fakeOverlays.calls.contains("T:Paris"))
        assertTrue(d.fakeOverlays.calls.contains("T:1994"))
    }

    @Test
    fun resolveSlotsFallsBackToSentDisabledSlotInsteadOfFailing() {
        val defaults = SlotConfig.defaults() // seul slot 0 activé, defaultValue = ""
        val p = Prediction("p1", listOf(SlotContent(2, ContentType.NUMBER, "42")))
        val r = ShowEngine.resolveSlots(defaults, p)
        assertEquals(1, r.size)
        assertEquals(2, r.single().first.slot)
        assertEquals("42", r.single().third)
    }

    @Test
    fun explainReceiverErrorGivesClearFrenchGuidance() {
        assertTrue(EmitterViewModel.explainReceiverError("Pas de vidéo de base").contains("Télécommande"))
        assertTrue(EmitterViewModel.explainReceiverError("Vidéo non analysée").contains("analyse"))
        assertTrue(EmitterViewModel.explainReceiverError("Aucun slot à remplir").contains("Prédictions"))
    }

    @Test
    fun soloPreviewPicksBestFrameAndReplacesMarkerWithRealPaperCompositor() {
        val f0 = FrameTrack(0, emptyList())
        val f1 = FrameTrack(1_000_000, listOf(MarkerSample(0, Quad.rect(20f, 20f, 60f, 60f), SampleSource.DETECTED)))
        val f2 = FrameTrack(
            2_000_000,
            listOf(
                MarkerSample(0, Quad.rect(20f, 20f, 60f, 60f), SampleSource.DETECTED),
                MarkerSample(1, Quad.rect(90f, 20f, 130f, 60f), SampleSource.DETECTED),
            ),
        )
        val track = TrackData(160, 100, 0, listOf(f0, f1, f2))
        assertEquals(2_000_000L, SoloPreview.bestFrameTimeUs(track, setOf(0, 1)))
        assertTrue(SoloPreview.bestFrameTimeUs(track, setOf(0)) in setOf(1_000_000L, 2_000_000L))

        // Image papier clair (240,235,225) avec deux carrés noirs (marqueurs 0 et 1).
        val w = 160
        val h = 100
        val paper = (0xFF shl 24) or (240 shl 16) or (235 shl 8) or 225
        val black = (0xFF shl 24)
        val px = IntArray(w * h) { paper }
        for (y in 20 until 60) {
            for (x in 20 until 60) px[y * w + x] = black
            for (x in 90 until 130) px[y * w + x] = black
        }
        // Encre bleue au centre de l'overlay (fond transparent autour).
        val ink = ArgbImage(32, 32, IntArray(32 * 32) { i ->
            val x = i % 32
            val y = i / 32
            if (x in 10..21 && y in 10..21) (0xFF shl 24) or (20 shl 16) or (40 shl 8) or 180 else 0
        })
        val out = SoloPreview.compositeFrame(
            frame = ArgbImage(w, h, px),
            frameTrack = f2,
            trackWidth = w,
            trackHeight = h,
            slots = SlotConfig.defaults(),
            seenMarkers = setOf(0, 1),
            prediction = Prediction("solo1", listOf(SlotContent(0, ContentType.TEXT, "Paris"))),
            overlayPixels = { _, _ -> ink },
            eraseUnassigned = true,
        )
        // Marqueur 0 : son bord remplacé par le papier clair, son centre porte l'encre bleue (canal B > R).
        val center0 = out.pixels[40 * w + 40]
        val r0 = (center0 shr 16) and 0xFF
        val b0 = center0 and 0xFF
        assertTrue("encre bleue attendue sur marqueur 0 (r=$r0, b=$b0)", b0 > r0 + 40)
        // Marqueur 1 (non attribué) : effacé par le papier clair (luma > 200 au lieu de 0).
        val center1 = out.pixels[40 * w + 110]
        val r1 = (center1 shr 16) and 0xFF
        assertTrue("marqueur 1 non attribué doit être effacé (r=$r1)", r1 > 200)
        assertNotEquals(black, center1)
    }

    @Test
    fun soloScreenGuidesUserWithoutVideoAndShowsPreviewWhenReady() {
        var pickedVideo = false
        compose.setContent {
            MagicTheme {
                ManualTestScreen(
                    onApply = {},
                    onBack = {},
                    hasBaseVideo = false,
                    hasAnalysis = false,
                    onPickVideo = { pickedVideo = true },
                )
            }
        }
        compose.onNodeWithText("Aucune vidéo préparée").assertIsDisplayed()
        compose.onNodeWithTag("solo-pick-video").performClick()
        assertTrue(pickedVideo)
    }

    @Test
    fun soloScreenRendersPreviewAndSupportsGalleryTarget() {
        var previewRequested: Prediction? = null
        var galleryApplied: Prediction? = null
        val dummy = Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888)
        compose.setContent {
            MagicTheme {
                ManualTestScreen(
                    onApply = {},
                    onBack = {},
                    hasBaseVideo = true,
                    hasAnalysis = true,
                    onPreview = { p -> previewRequested = p; dummy },
                    onApplyForGallery = { galleryApplied = it },
                )
            }
        }
        compose.onNodeWithText("Texte").performClick()
        compose.onNodeWithTag("manual-text").performTextInput("Lyon")
        compose.onNodeWithTag("solo-preview").performScrollTo().performClick()
        compose.waitForIdle()
        assertNotNull(previewRequested)
        assertEquals("Lyon", previewRequested!!.slots.single().value)
        compose.onNodeWithTag("solo-preview-image").performScrollTo().assertIsDisplayed()

        compose.onNodeWithTag("solo-gallery").performScrollTo().performClick()
        assertNotNull(galleryApplied)
        assertEquals("Lyon", galleryApplied!!.slots.single().value)
        assertNull(PredictionRules.validate(galleryApplied!!))
    }
}
