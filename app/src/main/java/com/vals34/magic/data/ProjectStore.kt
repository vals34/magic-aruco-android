package com.vals34.magic.data

import com.vals34.magic.link.Prediction
import com.vals34.magic.show.AtomicOutput
import com.vals34.magic.vision.TrackCodec
import com.vals34.magic.vision.TrackData
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Projet persistant du récepteur, dans le stockage interne de l'appli :
 * base.mp4, track.bin (TrackCodec de :vision), report.json, slots.json,
 * pending.json (prédiction reçue pas encore rendue) et result.mp4 + result.json.
 * Tout survit à un kill du process : le rendu reprend depuis pending.json.
 */
/** Lecture/écriture de track.bin ; par défaut TrackCodec de :vision (remplaçable en test). */
interface TrackIo {
    fun write(track: TrackData, out: OutputStream)
    fun read(input: InputStream): TrackData
}

object VisionTrackIo : TrackIo {
    override fun write(track: TrackData, out: OutputStream) = TrackCodec.write(track, out)
    override fun read(input: InputStream): TrackData = TrackCodec.read(input)
}

class ProjectStore(val dir: File, private val trackIo: TrackIo = VisionTrackIo) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    init { dir.mkdirs() }

    val baseVideo: File get() = File(dir, "base.mp4")
    val trackFile: File get() = File(dir, "track.bin")
    private val reportFile get() = File(dir, "report.json")
    private val slotsFile get() = File(dir, "slots.json")
    private val pendingFile get() = File(dir, "pending.json")
    val resultVideo: File get() = File(dir, "result.mp4")
    private val resultMeta get() = File(dir, "result.json")

    fun hasBaseVideo(): Boolean = baseVideo.isFile && baseVideo.length() > 0

    /**
     * Remplace la vidéo de base ; l'analyse et le résultat précédents deviennent invalides.
     * Écriture atomique (via [AtomicOutput]) : si l'import est interrompu ou vide, l'ancienne
     * vidéo et son analyse restent intactes et l'exception est relancée.
     */
    fun importBase(input: InputStream) {
        AtomicOutput.write(baseVideo, minFreeBytes = 1) { tmp ->
            tmp.outputStream().use { out -> input.copyTo(out) }
        }
        invalidateAnalysis()
    }

    /** Pour CameraX : fichier où enregistrer, puis [commitRecorded]. */
    fun recordingTarget(): File = File(dir, "recording.mp4")

    /**
     * Remplace la vidéo de base par l'enregistrement, par DÉPLACEMENT atomique (même dossier,
     * aucun recopie). En cas d'échec, l'ancienne vidéo ET l'ancienne analyse restent intactes,
     * l'enregistrement est conservé, et la méthode renvoie false ; l'analyse n'est invalidée
     * qu'après un remplacement réussi.
     */
    fun commitRecorded(): Boolean {
        val rec = recordingTarget()
        if (!rec.isFile || rec.length() == 0L) return false
        return try {
            java.nio.file.Files.move(
                rec.toPath(), baseVideo.toPath(),
                java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            )
            invalidateAnalysis()
            true
        } catch (_: IOException) {
            false
        } catch (_: SecurityException) {
            false
        } catch (_: UnsupportedOperationException) {
            false
        }
    }

    fun invalidateAnalysis() {
        trackFile.delete(); reportFile.delete(); clearResult()
    }

    fun saveAnalysis(track: TrackData, summary: QualitySummary) {
        trackFile.outputStream().buffered().use { trackIo.write(track, it) }
        reportFile.writeText(json.encodeToString(QualitySummary.serializer(), summary))
        clearResult()
    }

    fun loadTrack(): TrackData? = if (trackFile.isFile) trackFile.inputStream().buffered().use { trackIo.read(it) } else null

    fun loadSummary(): QualitySummary? = readJson(reportFile) { json.decodeFromString(QualitySummary.serializer(), it) }

    fun loadSlots(): List<SlotConfig> =
        readJson(slotsFile) { json.decodeFromString(SlotsFile.serializer(), it).slots }?.takeIf { it.isNotEmpty() }
            ?: SlotConfig.defaults()

    fun saveSlots(slots: List<SlotConfig>) {
        writeAtomic(slotsFile, json.encodeToString(SlotsFile.serializer(), SlotsFile(slots.take(SlotConfig.MAX_SLOTS))))
        clearResult()
    }

    fun savePending(p: Prediction) = writeAtomic(pendingFile, json.encodeToString(Prediction.serializer(), p))
    fun loadPending(): Prediction? = readJson(pendingFile) { json.decodeFromString(Prediction.serializer(), it) }
    fun clearPending() { pendingFile.delete() }

    fun markResult(predictionId: String) = writeAtomic(resultMeta, json.encodeToString(ResultMeta.serializer(), ResultMeta(predictionId)))

    /** Vidéo rendue pour cette prédiction, jamais la vidéo de base. */
    fun resultFor(predictionId: String?): File? {
        val meta = readJson(resultMeta) { json.decodeFromString(ResultMeta.serializer(), it) } ?: return null
        if (predictionId != null && meta.predictionId != predictionId) return null
        return resultVideo.takeIf { it.isFile && it.length() > 0 && it.canonicalPath != baseVideo.canonicalPath }
    }

    fun lastResultId(): String? = readJson(resultMeta) { json.decodeFromString(ResultMeta.serializer(), it) }?.predictionId

    fun clearResult() { resultMeta.delete(); resultVideo.delete() }

    fun resetAll() { dir.listFiles()?.forEach { it.deleteRecursively() } }

    private fun <T> readJson(f: File, parse: (String) -> T): T? =
        if (f.isFile) runCatching { parse(f.readText()) }.getOrNull() else null

    private fun writeAtomic(f: File, text: String) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(f)) { f.writeText(text); tmp.delete() }
    }

    @Serializable private data class SlotsFile(val slots: List<SlotConfig>)
    @Serializable private data class ResultMeta(val predictionId: String)
}
