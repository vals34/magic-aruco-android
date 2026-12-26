package com.vals34.magic.vision

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CancellationException
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** TRACKED (ajouté en fin pour garder les ordinaux de track.bin) : position suivie par flux optique entre deux détections. */
enum class SampleSource { DETECTED, INTERPOLATED, EXTRAPOLATED, TRACKED }

data class MarkerSample(
    val id: Int,
    val corners: Quad,
    val source: SampleSource,
    /** 0..1 ; sert au fondu quand le marqueur est perdu longtemps. */
    val opacity: Float = 1f,
    /**
     * Gain de luminosité à appliquer au papier de l'overlay (1 = papier #F5F5F0 tel quel),
     * mesuré sur la marge blanche imprimée autour du marqueur.
     */
    val lumaGain: Float = 1f,
)

data class FrameTrack(val ptsUs: Long, val markers: List<MarkerSample>) {
    fun marker(id: Int): MarkerSample? = markers.firstOrNull { it.id == id }
}

/** Résultat de l'analyse de la vidéo de base, calculé une fois avant le show. */
data class TrackData(
    val width: Int,
    val height: Int,
    val rotationDegrees: Int,
    val frames: List<FrameTrack>,
) {
    /** Frame la plus proche de [ptsUs] (recherche binaire). */
    fun at(ptsUs: Long): FrameTrack? {
        if (frames.isEmpty()) return null
        var lo = 0
        var hi = frames.size - 1
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (frames[mid].ptsUs < ptsUs) lo = mid + 1 else hi = mid
        }
        if (lo > 0 && abs(frames[lo - 1].ptsUs - ptsUs) <= abs(frames[lo].ptsUs - ptsUs)) return frames[lo - 1]
        return frames[lo]
    }

    fun markerIds(): Set<Int> = frames.flatMapTo(sortedSetOf()) { f -> f.markers.map { it.id } }
}

/**
 * Qualité d'un marqueur. [detectedRatio] : images où il est réellement détecté / toutes les images.
 * [longestGapMs] : plus longue perte entre la 1re et la dernière détection.
 * [coveredRatio] : images où l'overlay est pleinement présent (détecté ou interpolé).
 * [jitterPx] : écart RMS entre coins détectés bruts et coins lissés (bruit de détection supprimé).
 */
data class MarkerQuality(
    val id: Int,
    val detectedRatio: Float,
    val longestGapMs: Long,
    val meanSidePx: Float,
    val coveredRatio: Float = detectedRatio,
    val jitterPx: Float = 0f,
)

data class AnalysisReport(
    val track: TrackData,
    val perMarker: Map<Int, MarkerQuality>,
    /** Messages en français à afficher (marqueur trop petit, trop de flou, etc.). */
    val warnings: List<String>,
)

/**
 * [maxGapMs] : pertes comblées par interpolation. [smoothing] : 0 = brut, 1 = très lisse.
 * [fadeMs] : au-delà d'une perte longue (ou avant la 1re / après la dernière détection),
 * l'overlay reste à la dernière position et s'efface en [fadeMs].
 * [paperLuma] : niveau (0-255, même échelle que le plan Y analysé) du papier blanc bien éclairé.
 * [minSidePx] : en dessous, avertissement « marqueur trop petit ».
 */
data class AnalyzerConfig(
    val maxGapMs: Long = 400,
    val smoothing: Float = 0.5f,
    val fadeMs: Long = 400,
    /** Après la dernière position connue : l'overlay reste plein [holdMs] (occultation brève), puis fondu [fadeMs]. */
    val holdMs: Long = 800,
    val paperLuma: Float = 245f,
    val minSidePx: Float = 40f,
    /** Durée max de suivi par flux optique après la dernière détection (0 = pas de suivi). */
    val maxTrackMs: Long = 4000,
)

/**
 * Analyse offline : détection frame par frame puis lissage aller-retour et
 * remplissage des trous (possible car toute la vidéo est connue à l'avance).
 */
class TrackAnalyzer(
    private val detector: MarkerDetector,
    private val config: AnalyzerConfig = AnalyzerConfig(),
    /** Suivi des marqueurs entre deux détections ; null = interpolation seule. */
    private val tracker: GapTracker? = OpenCvGapTracker(),
) {
    fun analyze(source: FrameSource, onProgress: (Float) -> Unit = {}, isCancelled: () -> Boolean = { false }): AnalysisReport {
        val pts = ArrayList<Long>()
        val obs = ArrayList<List<TrackBuilder.Obs>>()
        var lastProgress = -1f
        var prev: GrayFrame? = null
        // Dernière position connue (détectée ou suivie) à l'image précédente, et si elle était suivie.
        var lastQuad = HashMap<Int, Quad>()
        var lastWasTracked = HashMap<Int, Boolean>()
        val lastDetectedUs = HashMap<Int, Long>()
        val detectedCount = HashMap<Int, Int>()
        // PROPRIÉTÉ DES TAMPONS : la source (FrameSource.nextGray) peut réutiliser et écraser son
        // tampon au prochain appel. TrackAnalyzer possède donc DEUX tampons (prev et le tampon
        // courant, échangés à chaque image) et y copie le plan Y reçu (System.arraycopy/par ligne,
        // aucune allocation par image). prev reste intact pendant tout le traitement de l'image
        // courante (détection, flux optique) puis devient le tampon libre de l'image suivante.
        var spare: ByteArray? = null
        while (true) {
            if (isCancelled()) throw CancellationException("analyse annulée")
            val (t, raw) = source.nextGray() ?: break
            val need = raw.width * raw.height
            val dest = spare?.takeIf { it.size == need } ?: ByteArray(need)
            if (raw.rowStride == raw.width && raw.data.size == need) {
                System.arraycopy(raw.data, 0, dest, 0, need)
            } else {
                for (y in 0 until raw.height) {
                    System.arraycopy(raw.data, y * raw.rowStride, dest, y * raw.width, raw.width)
                }
            }
            val frame = GrayFrame(raw.width, raw.height, dest, raw.width)
            val dets = detector.detect(frame)
            val list = ArrayList<TrackBuilder.Obs>(dets.size + 2)
            val nowQuad = HashMap<Int, Quad>()
            val nowTracked = HashMap<Int, Boolean>()
            for (d in dets) {
                // Détection juste après un suivi : position prédite par le suivi, pour corriger sa dérive.
                val pred = if (tracker != null && prev != null && lastWasTracked[d.id] == true) {
                    lastQuad[d.id]?.let { tracker.track(prev!!, frame, it) }?.toXy()
                } else {
                    null
                }
                list += TrackBuilder.Obs(d.id, d.corners.toXy(), ringLuma(frame, d.corners), tracked = false, pred = pred)
                nowQuad[d.id] = d.corners
                nowTracked[d.id] = false
                lastDetectedUs[d.id] = t
                detectedCount[d.id] = (detectedCount[d.id] ?: 0) + 1
            }
            if (tracker != null && prev != null) {
                for ((id, q) in lastQuad) {
                    if (id in nowQuad) continue
                    // Pas de suivi d'un identifiant vu moins de 3 fois : probable faux positif.
                    if ((detectedCount[id] ?: 0) < 3) continue
                    if (t - (lastDetectedUs[id] ?: continue) > config.maxTrackMs * 1000) continue
                    val tq = tracker.track(prev, frame, q) ?: continue
                    list += TrackBuilder.Obs(id, tq.toXy(), ringLuma(frame, tq), tracked = true)
                    nowQuad[id] = tq
                    nowTracked[id] = true
                }
            }
            lastQuad = nowQuad
            lastWasTracked = nowTracked
            spare = prev?.data?.takeIf { it.size == frame.data.size }
            prev = frame
            obs.add(list)
            pts.add(t)
            if (source.durationUs > 0) {
                val p = (t.toFloat() / source.durationUs).coerceIn(0f, 1f)
                if (p - lastProgress >= 0.01f) {
                    lastProgress = p
                    onProgress(p)
                }
            }
        }
        onProgress(1f)
        return TrackBuilder.build(source.width, source.height, source.rotationDegrees, pts.toLongArray(), obs, config)
    }

    companion object {
        /**
         * Médiane du gris sur un anneau à 12 % du côté autour du marqueur (dans la marge blanche
         * imprimée). NaN si l'anneau sort de l'image.
         */
        fun ringLuma(frame: GrayFrame, marker: Quad): Float {
            val h = Homography.fromQuads(Quad.UNIT, marker)
            val values = ArrayList<Int>(32)
            val d = 0.12f
            for (k in 0 until 8) {
                val t = (k + 0.5f) / 8f
                val ring = listOf(
                    Pt(t, -d), Pt(1 + d, t), Pt(1 - t, 1 + d), Pt(-d, 1 - t),
                )
                for (p in ring) {
                    val q = Homography.apply(h, p)
                    val x = q.x.roundToInt()
                    val y = q.y.roundToInt()
                    if (x in 0 until frame.width && y in 0 until frame.height) values.add(frame.at(x, y))
                }
            }
            if (values.size < 8) return Float.NaN
            values.sort()
            // 60e centile : robuste aux doigts qui tiennent la carte.
            return values[(values.size * 0.6f).toInt().coerceAtMost(values.size - 1)].toFloat()
        }
    }
}

/** Post-traitement pur (testable) : rejet des aberrations, trous, lissage aller-retour, fondus, qualité. */
internal object TrackBuilder {
    class Obs(val id: Int, val xy: FloatArray, val luma: Float, val tracked: Boolean = false, val pred: FloatArray? = null)

    private class Filled(val xy: FloatArray, val source: SampleSource, val luma: Float)

    fun build(width: Int, height: Int, rotation: Int, pts: LongArray, perFrame: List<List<Obs>>, config: AnalyzerConfig): AnalysisReport {
        val n = pts.size
        val ids = perFrame.flatMapTo(sortedSetOf()) { f -> f.map { it.id } }
        val perIdSamples = HashMap<Int, Array<MarkerSample?>>()
        val quality = LinkedHashMap<Int, MarkerQuality>()
        val warnings = ArrayList<String>()
        for (id in ids) {
            val raw = arrayOfNulls<FloatArray>(n)
            val trk = arrayOfNulls<FloatArray>(n)
            val pred = arrayOfNulls<FloatArray>(n)
            val luma = FloatArray(n) { Float.NaN }
            for (i in 0 until n) for (o in perFrame[i]) {
                if (o.id != id) continue
                if (o.tracked) trk[i] = o.xy else { raw[i] = o.xy; pred[i] = o.pred }
                luma[i] = o.luma
            }
            val rawCount = raw.count { it != null }
            val det = rejectOutliers(raw)
            if (rawCount < 5) trk.fill(null) // faux positif probable : on ne prolonge pas
            correctDrift(trk, det, pred)
            val isTracked = BooleanArray(n) { det[it] == null && trk[it] != null }
            for (i in 0 until n) if (isTracked[i]) det[i] = trk[i]
            // Une détection isolée n'est gardée que si ce marqueur est vu ailleurs (sinon : faux positif probable).
            val segments = segments(det, pts, config.maxGapMs, keepSingles = rawCount >= 5)
            val filled = arrayOfNulls<Filled>(n)
            for ((s, e) in segments) fillAndSmooth(det, luma, pts, s, e, config, filled, isTracked)
            val samples = arrayOfNulls<MarkerSample>(n)
            for (i in 0 until n) filled[i]?.let { samples[i] = sample(id, it, 1f, config) }
            addFades(id, filled, pts, segments, config, samples)
            perIdSamples[id] = samples

            // Qualité
            val first = raw.indexOfFirst { it != null }
            val last = raw.indexOfLast { it != null }
            var longestGap = 0L
            var prev = -1
            // Trou = ni détecté ni suivi (le suivi garde l'overlay en place).
            for (i in first..last) if (raw[i] != null || isTracked[i]) {
                if (prev >= 0) longestGap = max(longestGap, (pts[i] - pts[prev]) / 1000 - frameMs(pts))
                prev = i
            }
            longestGap = max(0L, longestGap)
            var sideSum = 0.0
            var jit = 0.0
            var jitN = 0
            for (i in 0 until n) {
                val r = raw[i] ?: continue
                sideSum += Quad.fromXy(r).meanSide()
                val f = filled[i] ?: continue
                for (k in 0 until 4) {
                    jit += sq(r[2 * k] - f.xy[2 * k]) + sq(r[2 * k + 1] - f.xy[2 * k + 1])
                    jitN++
                }
            }
            val covered = filled.count { it != null }
            val q = MarkerQuality(
                id = id,
                detectedRatio = if (n == 0) 0f else rawCount.toFloat() / n,
                longestGapMs = longestGap,
                meanSidePx = if (rawCount == 0) 0f else (sideSum / rawCount).toFloat(),
                coveredRatio = if (n == 0) 0f else covered.toFloat() / n,
                jitterPx = if (jitN == 0) 0f else sqrt(jit / jitN).toFloat(),
            )
            quality[id] = q
            if (q.meanSidePx < config.minSidePx) {
                warnings += "Marqueur ${id} trop petit (environ ${q.meanSidePx.roundToInt()} px) : imprimez-le plus grand ou filmez plus près."
            }
            if (q.detectedRatio < 0.5f) {
                warnings += "Marqueur ${id} reconnu sur seulement ${(q.detectedRatio * 100).roundToInt()} % des images."
            }
            if (q.longestGapMs > config.maxGapMs) {
                warnings += "Marqueur ${id} perdu pendant ${q.longestGapMs} ms : la prédiction s'effacera en fondu à ce moment-là."
            }
        }
        if (ids.isEmpty()) warnings += "Aucun marqueur trouvé dans la vidéo : vérifiez la feuille imprimée, la lumière et la netteté."
        val frames = List(n) { i ->
            FrameTrack(pts[i], ids.mapNotNull { perIdSamples[it]!![i] })
        }
        return AnalysisReport(TrackData(width, height, rotation, frames), quality, warnings)
    }

    private fun frameMs(pts: LongArray): Long =
        if (pts.size < 2) 0 else (pts.last() - pts.first()) / 1000 / (pts.size - 1)

    private fun sq(v: Float): Double = (v * v).toDouble()

    private fun sample(id: Int, f: Filled, opacity: Float, config: AnalyzerConfig): MarkerSample {
        val gain = if (f.luma.isNaN()) 1f else (f.luma / config.paperLuma).coerceIn(0.25f, 1.15f)
        return MarkerSample(id, Quad.fromXy(f.xy), f.source, opacity, gain)
    }

    /** Écarte une détection isolée qui saute loin de ses voisines immédiates (faux coin, mauvaise orientation). */
    private fun rejectOutliers(raw: Array<FloatArray?>): Array<FloatArray?> {
        val out = raw.copyOf()
        for (i in raw.indices) {
            val cur = raw[i] ?: continue
            var j = i - 1
            while (j >= 0 && i - j <= 3 && raw[j] == null) j--
            var k = i + 1
            while (k < raw.size && k - i <= 3 && raw[k] == null) k++
            val a = if (j >= 0 && i - j <= 3) raw[j] else null
            val b = if (k < raw.size && k - i <= 3) raw[k] else null
            if (a == null || b == null) continue
            val t = (i - j).toFloat() / (k - j)
            val interp = FloatArray(8) { a[it] + (b[it] - a[it]) * t }
            val side = Quad.fromXy(interp).meanSide()
            // Cohérence des voisines entre elles, sinon c'est un vrai mouvement rapide.
            val neighbours = maxCornerDist(a, b)
            val err = maxCornerDist(cur, interp)
            if (err > 0.35f * side && err > 2f * neighbours) out[i] = null
        }
        return out
    }

    private fun maxCornerDist(a: FloatArray, b: FloatArray): Float {
        var m = 0f
        for (k in 0 until 4) m = max(m, hypot(a[2 * k] - b[2 * k], a[2 * k + 1] - b[2 * k + 1]))
        return m
    }

    /** Segments [début, fin] de détections séparées d'au plus maxGap ; un segment d'une seule image est ignoré sauf si [keepSingles]. */
    private fun segments(det: Array<FloatArray?>, pts: LongArray, maxGapMs: Long, keepSingles: Boolean): List<Pair<Int, Int>> {
        val minCount = if (keepSingles) 1 else 2
        val out = ArrayList<Pair<Int, Int>>()
        var start = -1
        var last = -1
        var count = 0
        for (i in det.indices) {
            if (det[i] == null) continue
            if (start < 0) {
                start = i; last = i; count = 1
            } else if ((pts[i] - pts[last]) / 1000 <= maxGapMs + 1) {
                last = i; count++
            } else {
                if (count >= minCount) out += start to last
                start = i; last = i; count = 1
            }
        }
        if (start >= 0 && count >= minCount) out += start to last
        return out
    }

    /**
     * Le suivi dérive un peu : quand le marqueur est re-détecté, l'écart entre la position prédite
     * par le suivi et la détection est réparti linéairement sur la période suivie.
     */
    private fun correctDrift(trk: Array<FloatArray?>, det: Array<FloatArray?>, pred: Array<FloatArray?>) {
        var i = 0
        while (i < trk.size) {
            if (trk[i] == null || det[i] != null) { i++; continue }
            val a = i
            while (i < trk.size && trk[i] != null && det[i] == null) i++
            val b = i - 1
            val k = i
            val d = if (k < det.size) det[k] else null
            val p = if (k < pred.size) pred[k] else null
            if (d != null && p != null) {
                val len = (k - a + 1).toFloat()
                for (m in a..b) {
                    val w = (m - a + 1) / len
                    val t = trk[m]!!
                    trk[m] = FloatArray(8) { c -> t[c] + (d[c] - p[c]) * w }
                }
            }
        }
    }

    private fun fillAndSmooth(det: Array<FloatArray?>, luma: FloatArray, pts: LongArray, s: Int, e: Int, config: AnalyzerConfig, out: Array<Filled?>, tracked: BooleanArray) {
        val len = e - s + 1
        val xy = Array(len) { FloatArray(8) }
        val lu = FloatArray(len)
        val src = Array(len) { SampleSource.DETECTED }
        var prev = s
        for (i in s..e) {
            if (det[i] == null) continue
            if (i > prev + 1) {
                val a = det[prev]!!
                val b = det[i]!!
                for (m in prev + 1 until i) {
                    val t = (pts[m] - pts[prev]).toFloat() / (pts[i] - pts[prev]).coerceAtLeast(1)
                    for (c in 0 until 8) xy[m - s][c] = a[c] + (b[c] - a[c]) * t
                    src[m - s] = SampleSource.INTERPOLATED
                }
            }
            det[i]!!.copyInto(xy[i - s])
            if (tracked[i]) src[i - s] = SampleSource.TRACKED
            prev = i
        }
        // Luminosité : interpolation des mesures valides puis moyenne glissante.
        var lastL = Float.NaN
        for (i in 0 until len) {
            val v = if (det[s + i] != null && !tracked[s + i]) luma[s + i] else Float.NaN
            if (!v.isNaN()) lastL = v
            lu[i] = lastL
        }
        val firstValid = lu.firstOrNull { !it.isNaN() } ?: Float.NaN
        for (i in 0 until len) if (lu[i].isNaN()) lu[i] = firstValid
        val luS = movingAverage(lu, 7)

        val sm = smoothBidirectional(xy, pts, s, config.smoothing)
        for (i in 0 until len) out[s + i] = Filled(sm[i], src[i], luS[i])
    }

    private fun movingAverage(v: FloatArray, radius: Int): FloatArray = FloatArray(v.size) { i ->
        var sum = 0f
        var c = 0
        for (k in max(0, i - radius)..minOf(v.size - 1, i + radius)) if (!v[k].isNaN()) { sum += v[k]; c++ }
        if (c == 0) Float.NaN else sum / c
    }

    /**
     * Lissage One Euro dans les deux sens puis moyenne : les retards (de signe opposé) s'annulent.
     * Les paramètres sont relatifs à la taille du marqueur (côté moyen) pour se comporter pareil
     * en 720p et en 4K.
     */
    private fun smoothBidirectional(xy: Array<FloatArray>, pts: LongArray, offset: Int, smoothing: Float): Array<FloatArray> {
        val len = xy.size
        if (smoothing <= 0f || len < 3) return xy
        val side = xy.map { Quad.fromXy(it).meanSide() }.average().toFloat().coerceAtLeast(1f)
        val sNorm = smoothing.coerceIn(0f, 1f)
        val minCutoff = 4.0 - 3.5 * sNorm // Hz : 4 (peu lissé) .. 0.5 (très lissé)
        val beta = 0.5 / side // relâche à environ un côté de marqueur par seconde
        val fwd = Array(len) { FloatArray(8) }
        val bwd = Array(len) { FloatArray(8) }
        for (c in 0 until 8) {
            val f = OneEuroFilter(minCutoff, beta, 1.0)
            for (i in 0 until len) fwd[i][c] = f.filter(xy[i][c].toDouble(), pts[offset + i] / 1e6).toFloat()
            val b = OneEuroFilter(minCutoff, beta, 1.0)
            for (i in len - 1 downTo 0) bwd[i][c] = b.filter(xy[i][c].toDouble(), pts[offset + i] / 1e6).toFloat()
        }
        return Array(len) { i -> FloatArray(8) { c -> (fwd[i][c] + bwd[i][c]) / 2f } }
    }

    private fun addFades(id: Int, filled: Array<Filled?>, pts: LongArray, segments: List<Pair<Int, Int>>, config: AnalyzerConfig, out: Array<MarkerSample?>) {
        if (config.fadeMs <= 0) return
        val fadeUs = config.fadeMs * 1000
        val holdUs = config.holdMs * 1000
        fun opacity(dt: Long): Float = if (dt <= holdUs) 1f else 1f - (dt - holdUs).toFloat() / fadeUs
        for ((s, e) in segments) {
            val tail = filled[e]!!
            var i = e + 1
            while (i < pts.size && filled[i] == null && pts[i] - pts[e] < holdUs + fadeUs) {
                val op = opacity(pts[i] - pts[e])
                if ((out[i]?.opacity ?: 0f) < op) out[i] = sample(id, Filled(tail.xy, SampleSource.EXTRAPOLATED, tail.luma), op, config)
                i++
            }
            val head = filled[s]!!
            i = s - 1
            while (i >= 0 && filled[i] == null && pts[s] - pts[i] < holdUs + fadeUs) {
                val op = opacity(pts[s] - pts[i])
                if ((out[i]?.opacity ?: 0f) < op) out[i] = sample(id, Filled(head.xy, SampleSource.EXTRAPOLATED, head.luma), op, config)
                i--
            }
        }
    }
}

/** Sérialisation versionnée de [TrackData] (fichier track.bin à côté de base.mp4). */
object TrackCodec {
    const val VERSION: Int = 1
    private const val MAGIC: Int = 0x4D54524B // "MTRK"

    fun write(track: TrackData, out: OutputStream) {
        val d = DataOutputStream(out.buffered())
        d.writeInt(MAGIC)
        d.writeInt(VERSION)
        d.writeInt(track.width)
        d.writeInt(track.height)
        d.writeInt(track.rotationDegrees)
        d.writeInt(track.frames.size)
        for (f in track.frames) {
            d.writeLong(f.ptsUs)
            d.writeByte(f.markers.size)
            for (m in f.markers) {
                d.writeShort(m.id)
                d.writeByte(m.source.ordinal)
                d.writeFloat(m.opacity)
                d.writeFloat(m.lumaGain)
                for (v in m.corners.toXy()) d.writeFloat(v)
            }
        }
        d.flush()
    }

    fun read(input: InputStream): TrackData {
        val d = DataInputStream(input.buffered())
        if (d.readInt() != MAGIC) throw IOException("track.bin invalide")
        val v = d.readInt()
        if (v != VERSION) throw IOException("version de track.bin non gérée : $v")
        val w = d.readInt()
        val h = d.readInt()
        val rot = d.readInt()
        val n = d.readInt()
        if (n < 0 || n > 10_000_000) throw IOException("track.bin corrompu")
        val sources = SampleSource.entries
        val frames = ArrayList<FrameTrack>(n)
        repeat(n) {
            val pts = d.readLong()
            val count = d.readUnsignedByte()
            val markers = ArrayList<MarkerSample>(count)
            repeat(count) {
                val id = d.readUnsignedShort()
                val src = sources[d.readUnsignedByte()]
                val op = d.readFloat()
                val gain = d.readFloat()
                val xy = FloatArray(8) { d.readFloat() }
                markers += MarkerSample(id, Quad.fromXy(xy), src, op, gain)
            }
            frames += FrameTrack(pts, markers)
        }
        return TrackData(w, h, rot, frames)
    }
}
