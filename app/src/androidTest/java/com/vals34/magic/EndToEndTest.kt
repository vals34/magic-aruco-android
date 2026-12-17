package com.vals34.magic

import android.content.Context
import android.net.Uri
import android.os.Looper
import android.util.Log
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.vals34.magic.data.SlotConfig
import com.vals34.magic.link.ContentType
import com.vals34.magic.link.EmitterConfig
import com.vals34.magic.link.PairingInfo
import com.vals34.magic.link.Prediction
import com.vals34.magic.link.ReceiverStatus
import com.vals34.magic.link.SlotContent
import com.vals34.magic.link.TcpEmitterEndpoint
import com.vals34.magic.render.AnalysisProgress
import com.vals34.magic.render.AndroidBaseVideoAnalyzer
import com.vals34.magic.show.ShowState
import com.vals34.magic.ui.receiver.AnalysisUi
import com.vals34.magic.ui.receiver.SetupViewModel
import com.vals34.magic.ui.receiver.ShowViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import java.util.Collections

/**
 * Bout en bout sur l'émulateur, avec les VRAIS modules branchés par [AndroidDeps] (aucun faux) et une
 * VRAIE vidéo ArUco versionnée (nishant-1-5/aruco_detection, aruco2.mp4, BSD-2-Clause, 6x6 id 0) :
 * import → analyse (track.bin) → prédiction « Dame de cœur » → rendu par le service unique →
 * ré-analyse du résultat (marqueur caché) → le lecteur reçoit result.mp4, jamais base.mp4.
 * Aucune vidéo n'est générée.
 */
@RunWith(AndroidJUnit4::class)
class EndToEndTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val context: Context = inst.targetContext
    private val testContext: Context = inst.context
    private val deps: MagicDeps get() = (context.applicationContext as MagicApplication).deps

    @Before
    fun prepare() = runBlocking {
        assertTrue("l'appli doit utiliser les vrais modules", deps is AndroidDeps)
        if (prepared) return@runBlocking
        deps.engine.reset()
        deps.store.resetAll()
        val vmStore = ViewModelStore()
        lateinit var setup: SetupViewModel
        inst.runOnMainSync {
            setup = ViewModelProvider(vmStore, viewModelFactory { initializer { SetupViewModel(deps) } })[SetupViewModel::class.java]
        }
        setup.importVideo { testContext.assets.open("footage/$CLIP") }
        withTimeout(60_000) { setup.ui.first { it.hasBaseVideo && !it.importing } }
        // Slot 0 = marqueur 0 en carte ; les autres slots désactivés.
        for (cfg in setup.ui.value.slots) {
            setup.updateSlot(if (cfg.slot == 0) cfg.copy(enabled = true, markerId = 0, type = ContentType.CARD, defaultValue = "") else cfg.copy(enabled = false))
        }
        val t0 = System.nanoTime()
        setup.analyze()
        val done = withTimeout(300_000) { setup.ui.first { it.analysis is AnalysisUi.Done || it.analysis is AnalysisUi.Failed } }
        val analysis = done.analysis
        if (analysis is AnalysisUi.Failed) throw AssertionError("analyse en échec : ${analysis.message}")
        val q = (analysis as AnalysisUi.Done).summary.forMarker(0)
        val track = deps.store.loadTrack() ?: throw AssertionError("track.bin absent")
        log("analyse $CLIP : ${track.frames.size} images, marqueur 0 détecté ${pct(q.detectedRatio)} %, ${(System.nanoTime() - t0) / 1_000_000} ms")
        assertTrue("détection trop faible : $q", q.detectedRatio > 0.8f)
        assertTrue(done.readyForShow)
        inst.runOnMainSync { vmStore.clear() }
        prepared = true
    }

    @Test
    fun analysisRenderHidesMarkerAndPlayerGetsResult() = runBlocking {
        val store = deps.store
        val seen = Collections.synchronizedList(mutableListOf<ShowState>())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        scope.launch { deps.engine.state.collect { seen += it } }
        val id = "e2e-dame-" + System.nanoTime()
        val t0 = System.nanoTime()
        deps.engine.submit(Prediction(id, listOf(SlotContent(0, ContentType.CARD, "QH")))) // Dame de cœur
        val end = withTimeout(600_000) { deps.engine.state.first { (it is ShowState.Ready && it.predictionId == id) || it is ShowState.Failed } }
        val renderMs = (System.nanoTime() - t0) / 1_000_000
        scope.cancel()
        if (end is ShowState.Failed) throw AssertionError("rendu en échec : ${end.message}")
        val ready = end as ShowState.Ready
        assertEquals(store.resultVideo.canonicalPath, ready.video.canonicalPath)
        assertNotEquals(store.baseVideo.canonicalPath, ready.video.canonicalPath)
        assertTrue("la vidéo de base doit rester intacte", store.hasBaseVideo())
        assertNotEquals("le résultat ne doit pas être une copie de la base", sha(store.baseVideo), sha(ready.video))
        synchronized(seen) {
            for (s in seen) if (s is ShowState.Ready) assertNotEquals(store.baseVideo.canonicalPath, s.video.canonicalPath)
        }

        // Ré-analyse du résultat : la carte opaque couvre le marqueur et sa marge.
        val after = analyze(ready.video)
        val residual = after.perMarker[0]?.detectedRatio ?: 0f
        log("rendu « Dame de cœur » $renderMs ms ; sortie ${ready.video.length()} octets ; ré-détection du marqueur 0 sur ${pct(residual)} % des ${after.track.frames.size} images")
        assertTrue("marqueur encore visible sur ${pct(residual)} % des images", residual < 0.03f)

        // Ce que l'écran show passe au lecteur : ShowViewModel → ShowState.Ready.video.
        val vmStore = ViewModelStore()
        lateinit var show: ShowViewModel
        inst.runOnMainSync { show = ViewModelProvider(vmStore, viewModelFactory { initializer { ShowViewModel(deps) } })[ShowViewModel::class.java] }
        val shown = show.ui.value.show
        assertTrue("écran show : $shown", shown is ShowState.Ready)
        assertEquals(store.resultVideo.canonicalPath, (shown as ShowState.Ready).video.canonicalPath)
        val durationMs = playable(shown.video)
        log("ExoPlayer prêt sur result.mp4 ($durationMs ms)")
        assertTrue(durationMs > 1000)
        inst.runOnMainSync { vmStore.clear() }
    }

    @Test
    fun emitterToReceiverOverLoopbackRendersAndReachesReady() = runBlocking {
        deps.engine.reset()
        val vmStore = ViewModelStore()
        lateinit var show: ShowViewModel
        inst.runOnMainSync { show = ViewModelProvider(vmStore, viewModelFactory { initializer { ShowViewModel(deps) } })[ShowViewModel::class.java] }
        val emitter = TcpEmitterEndpoint(EmitterConfig(deviceName = "émetteur-test"))
        val statuses = Collections.synchronizedList(mutableListOf<ReceiverStatus>())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val pairing = withTimeout(30_000) { show.ui.first { it.pairing != null || it.linkError != null } }
            val info = pairing.pairing ?: throw AssertionError("écoute impossible : ${pairing.linkError}")
            assertEquals(6, info.code.length)
            val t0 = System.nanoTime()
            val c = emitter.connect(PairingInfo("127.0.0.1", info.port, info.code, info.secret))
            assertTrue("connexion : ${c.exceptionOrNull()}", c.isSuccess)
            scope.launch { emitter.receiverStatus.collect { statuses += it } }
            val id = "e2e-link-" + System.nanoTime()
            val sent = emitter.send(Prediction(id, listOf(SlotContent(0, ContentType.CARD, "QH"))))
            val ackMs = (System.nanoTime() - t0) / 1_000_000
            assertTrue("accusé : ${sent.exceptionOrNull()}", sent.isSuccess)
            val last = withTimeout(600_000) { emitter.receiverStatus.first { it == ReceiverStatus.Ready || it is ReceiverStatus.Error } }
            val readyMs = (System.nanoTime() - t0) / 1_000_000
            assertEquals(ReceiverStatus.Ready, last)
            val s = deps.engine.state.value
            assertTrue("état récepteur : $s", s is ShowState.Ready && s.predictionId == id)
            assertEquals(deps.store.resultVideo.canonicalPath, (s as ShowState.Ready).video.canonicalPath)
            withTimeout(10_000) { show.ui.first { it.show is ShowState.Ready } }
            show.onPlaying()
            withTimeout(10_000) { emitter.receiverStatus.first { it == ReceiverStatus.Playing } }
            val rendering = synchronized(statuses) { statuses.count { it is ReceiverStatus.Rendering } }
            log("liaison 127.0.0.1:${info.port} : accusé en $ackMs ms, « prêt » en $readyMs ms, $rendering statuts de rendu, puis « en lecture »")
            assertTrue("aucun statut de rendu reçu : $statuses", rendering > 0)
        } finally {
            scope.cancel()
            emitter.close()
            inst.runOnMainSync { vmStore.clear() }
        }
    }

    private suspend fun analyze(f: File) = withTimeout(300_000) {
        val last = AndroidBaseVideoAnalyzer(context).analyze(Uri.fromFile(f)).last()
        if (last is AnalysisProgress.Failed) throw AssertionError("analyse en échec", last.error)
        (last as AnalysisProgress.Done).report
    }

    /** Prépare result.mp4 dans ExoPlayer (comme ResultPlayer) et renvoie sa durée. */
    private fun playable(f: File): Long {
        var player: ExoPlayer? = null
        inst.runOnMainSync {
            player = ExoPlayer.Builder(context).setLooper(Looper.getMainLooper()).build().apply {
                setMediaItem(MediaItem.fromUri(Uri.fromFile(f)))
                playWhenReady = false
                prepare()
            }
        }
        val deadline = System.currentTimeMillis() + 20_000
        var state = Player.STATE_IDLE
        var duration = 0L
        while (System.currentTimeMillis() < deadline) {
            inst.runOnMainSync { state = player!!.playbackState; duration = player!!.duration }
            if (state == Player.STATE_READY) break
            Thread.sleep(100)
        }
        inst.runOnMainSync { player!!.release() }
        assertEquals("ExoPlayer n'a pas pu préparer le résultat", Player.STATE_READY, state)
        return duration
    }

    private fun sha(f: File): String = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }
    private fun pct(r: Float) = "%.1f".format(r * 100)
    private fun log(msg: String) = Log.i(TAG, msg)

    private companion object {
        const val TAG = "MagicE2E"
        const val CLIP = "nishant-aruco2.mp4"
        @Volatile var prepared = false
    }
}
