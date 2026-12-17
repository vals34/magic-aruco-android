package com.vals34.magic

import android.content.Context
import android.os.Build
import com.vals34.magic.data.PrefsSettingsStore
import com.vals34.magic.data.ProjectStore
import com.vals34.magic.data.SettingsStore
import com.vals34.magic.link.EmitterConfig
import com.vals34.magic.link.EmitterEndpoint
import com.vals34.magic.link.LinkCrypto
import com.vals34.magic.link.NsdDiscovery
import com.vals34.magic.link.PairingInfo
import com.vals34.magic.link.Prediction
import com.vals34.magic.link.ReceiverConfig
import com.vals34.magic.link.ReceiverEndpoint
import com.vals34.magic.link.SmsResult
import com.vals34.magic.link.TcpEmitterEndpoint
import com.vals34.magic.link.TcpReceiverEndpoint
import com.vals34.magic.render.AndroidBaseVideoAnalyzer
import com.vals34.magic.render.AndroidOverlayFactory
import com.vals34.magic.render.BaseVideoAnalyzer
import com.vals34.magic.render.Media3PredictionRenderer
import com.vals34.magic.render.OverlayFactory
import com.vals34.magic.render.PredictionRenderer
import com.vals34.magic.show.RenderService
import com.vals34.magic.show.ShowEngine
import com.vals34.magic.vision.MarkerDetector
import com.vals34.magic.vision.MarkerSheet
import com.vals34.magic.vision.OpenCvArucoDetector
import org.opencv.android.OpenCVLoader
import java.io.File

/**
 * SEUL point de branchement des modules :vision, :render et :link dans l'appli (v0.6).
 * - analyse : [AndroidBaseVideoAnalyzer] (MediaCodec → plan Y → OpenCV ArUco + suivi LK → track.bin) ;
 * - rendu : [Media3PredictionRenderer] (Transformer + effet GL) avec les overlays de [AndroidOverlayFactory] ;
 * - liaison : [TcpReceiverEndpoint] / [TcpEmitterEndpoint] + découverte NSD avec secours UDP.
 */
class AndroidDeps(
    private val context: Context,
    projectDir: File = File(context.filesDir, "project"),
) : MagicDeps {
    override val store = ProjectStore(projectDir)
    override val settings: SettingsStore = PrefsSettingsStore(context)
    // Faces de cartes CC0 (AustinGabriel) + police Caveat (OFL), fournies par :render.
    override val overlays: OverlayFactory = AndroidOverlayFactory(context)
    override val engine = ShowEngine(store, renderer(), overlays, launcher = { RenderService.start(context) })
        .apply { debugCorners = { settings.settings.value.debugCorners } }
    override val analyzer: BaseVideoAnalyzer = AndroidBaseVideoAnalyzer(context)

    private val linkPrefs = context.getSharedPreferences(LINK_PREFS, Context.MODE_PRIVATE)
    @Volatile private var activeReceiver: TcpReceiverEndpoint? = null
    private val smsOnlyReceiver: TcpReceiverEndpoint by lazy {
        val code = pairingCode()
        TcpReceiverEndpoint(ReceiverConfig(code = code, secret = LinkCrypto.secretFromCode(code)))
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

    override fun receiverEndpoint(): ReceiverEndpoint {
        val r = TcpReceiverEndpoint(
            ReceiverConfig(code = pairingCode(), deviceName = Build.MODEL?.take(40) ?: "récepteur"),
            NsdDiscovery.withUdpFallback(context),
        )
        activeReceiver = r
        return MulticastLockedReceiver(r, context)
    }

    override fun emitterEndpoint(): EmitterEndpoint = MulticastLockedEmitter(
        TcpEmitterEndpoint(EmitterConfig(deviceName = Build.MODEL?.take(40) ?: "émetteur"), NsdDiscovery.withUdpFallback(context)),
        context,
    )

    override fun liveDetector(): MarkerDetector = OpenCvArucoDetector(allowedIds = MarkerSheet.DEFAULT_IDS.toSet())

    override fun markerBits(id: Int): Array<BooleanArray> {
        // MarkerSheet appelle OpenCV : la bibliothèque native doit être chargée avant.
        check(OpenCVLoader.initLocal()) { "OpenCV indisponible" }
        return MarkerSheet.markerBits(id)
    }

    override fun parsePairing(payload: String): PairingInfo? = runCatching { PairingInfo.fromQrPayload(payload) }.getOrNull()

    /** SMS de secours : vérifie la signature HMAC (secret d'appairage) et l'anti-rejeu de :link. */
    override fun deliverSms(body: String): Prediction? {
        val r = activeReceiver ?: smsOnlyReceiver
        return when (val res = r.deliverFromSms(body)) {
            is SmsResult.Accepted -> res.prediction
            else -> null
        }
    }

    private companion object {
        const val LINK_PREFS = "magic_link"
        const val KEY_CODE = "pairing_code"
    }
}

/** Verrou multicast Wi-Fi pendant l'écoute (certains téléphones filtrent NSD / broadcast UDP sinon). */
private class MulticastLockedReceiver(private val inner: TcpReceiverEndpoint, private val context: Context) : ReceiverEndpoint by inner {
    private var lock: AutoCloseable? = null

    override suspend fun start(): PairingInfo {
        synchronized(this) { if (lock == null) lock = NsdDiscovery.acquireMulticastLock(context) }
        return inner.start()
    }

    override fun stop() {
        inner.stop()
        synchronized(this) { lock?.close(); lock = null }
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
