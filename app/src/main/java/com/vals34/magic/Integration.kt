package com.vals34.magic

import android.content.Context
import android.os.Build
import android.util.Log
import com.vals34.magic.data.PrefsSettingsStore
import com.vals34.magic.data.ProjectStore
import com.vals34.magic.data.SettingsStore
import com.vals34.magic.link.EmitterConfig
import com.vals34.magic.link.EmitterEndpoint
import com.vals34.magic.link.LinkCrypto
import com.vals34.magic.link.LinkState
import com.vals34.magic.link.NsdDiscovery
import com.vals34.magic.link.PairingInfo
import com.vals34.magic.link.Prediction
import com.vals34.magic.link.ReceiverConfig
import com.vals34.magic.link.ReceiverEndpoint
import com.vals34.magic.link.ReceiverStatus
import com.vals34.magic.link.SmsResult
import com.vals34.magic.link.TcpEmitterEndpoint
import com.vals34.magic.link.TcpReceiverEndpoint
import com.vals34.magic.render.AndroidBaseVideoAnalyzer
import com.vals34.magic.render.AndroidOverlayFactory
import com.vals34.magic.render.BaseVideoAnalyzer
import com.vals34.magic.render.Media3PredictionRenderer
import com.vals34.magic.render.OverlayFactory
import com.vals34.magic.render.PredictionRenderer
import com.vals34.magic.show.DeviceInfo
import com.vals34.magic.show.RenderService
import com.vals34.magic.show.ShowEngine
import com.vals34.magic.show.VideoInfo
import com.vals34.magic.vision.MarkerDetector
import com.vals34.magic.vision.MarkerSheet
import com.vals34.magic.vision.OpenCvArucoDetector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.opencv.android.OpenCVLoader
import java.io.File

/**
 * SEUL point de branchement des modules :vision, :render et :link dans l'appli (v0.6+).
 * - analyse : [AndroidBaseVideoAnalyzer] (MediaCodec → plan Y → OpenCV ArUco + suivi LK → track.bin) ;
 * - rendu : [Media3PredictionRenderer] (Transformer + effet GL) avec les overlays de [AndroidOverlayFactory] ;
 * - liaison : [TcpReceiverEndpoint] / [TcpEmitterEndpoint] + découverte NSD avec secours UDP.
 */
class AndroidDeps(
    private val context: Context,
    projectDir: File = File(context.filesDir, "project"),
) : MagicDeps {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override val store = ProjectStore(projectDir)
    override val settings: SettingsStore = PrefsSettingsStore(context)
    // Faces de cartes CC0 (AustinGabriel) + police Caveat (OFL), fournies par :render.
    override val overlays: OverlayFactory = AndroidOverlayFactory(context)
    override val engine: ShowEngine = ShowEngine(store, renderer(), overlays).apply {
        launcher = { launchRender() }
        debugCorners = { settings.settings.value.debugCorners }
    }
    override val analyzer: BaseVideoAnalyzer = AndroidBaseVideoAnalyzer(context)

    private val linkPrefs = context.getSharedPreferences(LINK_PREFS, Context.MODE_PRIVATE)
    private val receiverLock = Any()
    @Volatile private var sharedReceiver: SharedReceiverHost? = null
    private val smsOnlyReceiver: TcpReceiverEndpoint by lazy {
        val code = pairingCode()
        TcpReceiverEndpoint(ReceiverConfig(code = code, secret = LinkCrypto.secretFromCode(code)))
    }

    /**
     * Démarre le service de premier plan ; si Android 12+ refuse (appli en arrière-plan ou écran
     * éteint au moment où la prédiction arrive), bascule en coroutine dans le process actif.
     */
    private fun launchRender() {
        runCatching { RenderService.start(context) }.onFailure { e ->
            Log.w(TAG, "RenderService bloqué en arrière-plan, repli coroutine", e)
            appScope.launch {
                runCatching { engine.runPending() }.onFailure {
                    Log.e(TAG, "rendu (repli)", it)
                    engine.failPending(it)
                }
            }
        }
    }

    /**
     * Code d'appairage à 6 chiffres conservé d'un show à l'autre : l'émetteur se reconnecte avec le
     * même code et les SMS signés restent valides après un redémarrage de l'appli.
     */
    @Synchronized
    fun pairingCode(): String =
        linkPrefs.getString(KEY_CODE, null)?.takeIf(LinkCrypto::isValidCode)
            ?: LinkCrypto.randomCode().also { linkPrefs.edit().putString(KEY_CODE, it).apply() }

    override fun renderer(): PredictionRenderer = Media3PredictionRenderer(context)

    override fun deviceInfo(): DeviceInfo = DeviceInfo(
        appVersion = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
        }.getOrDefault(""),
        manufacturer = Build.MANUFACTURER?.take(40).orEmpty(),
        model = Build.MODEL?.take(40).orEmpty(),
        androidVersion = "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
    )

    override fun videoInfo(): VideoInfo {
        val base = store.baseVideo
        val fromVideo = if (base.isFile) runCatching {
            val mmr = android.media.MediaMetadataRetriever()
            try {
                mmr.setDataSource(base.absolutePath)
                VideoInfo(
                    width = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0,
                    height = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0,
                    codec = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_MIMETYPE).orEmpty(),
                )
            } finally {
                runCatching { mmr.release() }
            }
        }.getOrNull() else null
        if (fromVideo != null && fromVideo.width > 0 && fromVideo.height > 0) return fromVideo
        val track = runCatching { store.loadTrack() }.getOrNull()
        return VideoInfo(track?.width ?: 0, track?.height ?: 0, fromVideo?.codec.orEmpty())
    }

    override fun redactionValues(): List<String> = buildList {
        val code = pairingCode()
        add(code)
        add(com.vals34.magic.data.CodeHash.DEFAULT_CODE)
        add(runCatching { com.vals34.magic.link.LinkCrypto.b64url(com.vals34.magic.link.LinkCrypto.secretFromCode(code)) }.getOrDefault(""))
        runCatching { store.loadPending()?.slots?.map { it.value } }.getOrNull()?.let(::addAll)
        runCatching { store.loadSlots().map { it.defaultValue } }.getOrNull()?.let(::addAll)
    }.filter { it.isNotBlank() }

    /**
     * Un SEUL serveur TCP partagé entre les deux activités (Galerie et Télécommande / Mode show).
     * Évite le conflit de port 8742 / NSD et empêche la fermeture de Télécommande de couper la
     * connexion active pendant que la Galerie est ouverte.
     */
    override fun receiverEndpoint(): ReceiverEndpoint {
        val host = synchronized(receiverLock) {
            sharedReceiver ?: SharedReceiverHost(
                TcpReceiverEndpoint(
                    ReceiverConfig(code = pairingCode(), deviceName = Build.MODEL?.take(40) ?: "récepteur"),
                    NsdDiscovery.withUdpFallback(context),
                ),
                context,
            ).also { sharedReceiver = it }
        }
        return host.acquire()
    }

    override fun emitterEndpoint(): EmitterEndpoint = MulticastLockedEmitter(
        TcpEmitterEndpoint(EmitterConfig(deviceName = Build.MODEL?.take(40) ?: "émetteur"), NsdDiscovery.withUdpFallback(context)),
        context,
    )

    override fun liveDetector(): MarkerDetector {
        check(OpenCVLoader.initLocal()) { "OpenCV indisponible" }
        return OpenCvArucoDetector()
    }

    override fun markerBits(id: Int): Array<BooleanArray> {
        // MarkerSheet appelle OpenCV : la bibliothèque native doit être chargée avant.
        check(OpenCVLoader.initLocal()) { "OpenCV indisponible" }
        return MarkerSheet.markerBits(id)
    }

    override fun parsePairing(payload: String): PairingInfo? = runCatching { PairingInfo.fromQrPayload(payload) }.getOrNull()

    /** SMS de secours : vérifie la signature HMAC (secret d'appairage) et l'anti-rejeu de :link. */
    override fun deliverSms(body: String): Prediction? {
        val r = sharedReceiver?.inner ?: smsOnlyReceiver
        return when (val res = r.deliverFromSms(body)) {
            is SmsResult.Accepted -> res.prediction
            else -> null
        }
    }

    private companion object {
        const val TAG = "AndroidDeps"
        const val LINK_PREFS = "magic_link"
        const val KEY_CODE = "pairing_code"
    }
}

/**
 * Hôte partagé du serveur récepteur : comptage de références pour que [GalleryActivity] et
 * [MainActivity] partagent le même port, le même QR et la même connexion active.
 */
internal class SharedReceiverHost(
    val inner: TcpReceiverEndpoint,
    private val context: Context? = null,
) {
    private var refs = 0
    private var lock: AutoCloseable? = null

    fun acquire(): ReceiverEndpoint {
        synchronized(this) { refs += 1 }
        return Handle()
    }

    private inner class Handle : ReceiverEndpoint {
        private var released = false

        override val state: StateFlow<LinkState> get() = inner.state
        override val predictions: Flow<Prediction> get() = inner.predictions

        override suspend fun start(): PairingInfo {
            synchronized(this@SharedReceiverHost) {
                if (lock == null && context != null) lock = NsdDiscovery.acquireMulticastLock(context)
            }
            return inner.start()
        }

        override suspend fun publishStatus(status: ReceiverStatus) = inner.publishStatus(status)

        override fun stop() {
            val shouldStop = synchronized(this@SharedReceiverHost) {
                if (released) return
                released = true
                refs = (refs - 1).coerceAtLeast(0)
                if (refs == 0) {
                    lock?.close()
                    lock = null
                    true
                } else {
                    false
                }
            }
            if (shouldStop) inner.stop()
        }
    }
}

private class MulticastLockedEmitter(private val inner: TcpEmitterEndpoint, private val context: Context) : EmitterEndpoint by inner {
    private var lock: AutoCloseable? = null

    override suspend fun connectByCode(code: String): Result<Unit> {
        synchronized(this) { if (lock == null) lock = NsdDiscovery.acquireMulticastLock(context) }
        return inner.connectByCode(code)
    }

    override fun close() {
        inner.close()
        synchronized(this) { lock?.close(); lock = null }
    }
}
