package com.vals34.magic

import com.vals34.magic.data.ProjectStore
import com.vals34.magic.data.SettingsStore
import com.vals34.magic.link.EmitterEndpoint
import com.vals34.magic.link.PairingInfo
import com.vals34.magic.link.Prediction
import com.vals34.magic.link.ReceiverEndpoint
import com.vals34.magic.render.BaseVideoAnalyzer
import com.vals34.magic.render.OverlayFactory
import com.vals34.magic.render.PredictionRenderer
import com.vals34.magic.show.ShowEngine
import com.vals34.magic.vision.MarkerDetector

/** Tout ce dont l'UI a besoin ; les tests passent des faux (vision, render, link). */
interface MagicDeps {
    val store: ProjectStore
    val settings: SettingsStore
    val engine: ShowEngine
    val analyzer: BaseVideoAnalyzer
    val overlays: OverlayFactory
    fun receiverEndpoint(): ReceiverEndpoint
    fun emitterEndpoint(): EmitterEndpoint
    fun liveDetector(): MarkerDetector
    fun markerBits(id: Int): Array<BooleanArray>
    fun parsePairing(payload: String): PairingInfo?
    fun renderer(): PredictionRenderer
    /** SMS de secours reçu : prédiction si la signature et l'anti-rejeu de :link l'acceptent. */
    fun deliverSms(body: String): Prediction? = null
    /** Informations du téléphone pour le rapport d'erreur (v0.8). */
    fun deviceInfo(): com.vals34.magic.show.DeviceInfo = com.vals34.magic.show.DeviceInfo()
    /** Dimensions et codec de la vidéo de base, si connus. */
    fun videoInfo(): com.vals34.magic.show.VideoInfo = com.vals34.magic.show.VideoInfo()
    /** Valeurs à masquer dans un rapport (prédictions, code d'appairage…). */
    fun redactionValues(): List<String> = emptyList()
}
