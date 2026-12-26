package com.vals34.magic.show

/**
 * Rapport de diagnostic lisible par le magicien (v0.8). Il ne doit JAMAIS contenir la
 * prédiction, le code PIN, le code ou le secret d'appairage, un numéro de téléphone, une
 * adresse IP ni un nom de fichier de l'utilisateur : seuls les TEXTES LIBRES (messages
 * d'erreur, cause) sont expurgés par [sanitize] ; les champs connus (version, modèle,
 * Android, date, dimensions) sont écrits tels quels.
 */
data class DeviceInfo(
    val appVersion: String = "",
    val manufacturer: String = "",
    val model: String = "",
    val androidVersion: String = "",
)

data class VideoInfo(val width: Int = 0, val height: Int = 0, val codec: String = "")

data class FailureContext(
    val step: String,
    val errorType: String,
    val message: String,
    val causeType: String? = null,
    val causeMessage: String? = null,
    val errorCodeName: String? = null,
    val dateIso: String = "",
)

object ErrorReport {
    const val MAX_CHARS = 1000
    const val MAX_STACK_LINES = 15

    private val IPV4 = Regex("""\b(?:\d{1,3}\.){3}\d{1,3}\b""")
    private val PHONE_FR = Regex("""(?<!\d)(?:\+33|0[1-9])(?:[ .-]?\d{2}){4}(?!\d)""")
    private val PHONE_INTL = Regex("""\+\d[\d .-]{7,}\d""")
    private val FILE_EXT = Regex("""\b[\w.\-]+\.(?:mp4|mov|mkv|avi|jpg|jpeg|png|webp|pdf|json|bin|txt)\b""", RegexOption.IGNORE_CASE)
    private val PATH = Regex("""(?:/[\w.\-]+){2,}/?""")

    /**
     * Masque ce qui ne doit pas figurer dans un TEXTE LIBRE (message d'erreur, cause) :
     * valeurs fournies dans [redact] (y compris d'un seul caractère), adresses IP, numéros
     * de téléphone, chemins et noms de fichiers.
     */
    fun sanitize(text: String, redact: List<String> = emptyList()): String {
        var out = text
        for (value in redact.map { it.trim() }.filter { it.isNotEmpty() }.sortedByDescending { it.length }) {
            out = out.replace(value, "[masqué]")
        }
        out = IPV4.replace(out, "[masqué]")
        out = PHONE_FR.replace(out, "[masqué]")
        out = PHONE_INTL.replace(out, "[masqué]")
        out = PATH.replace(out, "[masqué]")
        out = FILE_EXT.replace(out, "[masqué]")
        return out.take(MAX_CHARS)
    }

    fun build(device: DeviceInfo, video: VideoInfo, ctx: FailureContext, redact: List<String> = emptyList()): String {
        val lines = buildList {
            add("Rapport Magic ArUco")
            add("Date : ${ctx.dateIso.ifBlank { "inconnue" }}")
            add("Application : ${device.appVersion.ifBlank { "inconnue" }}")
            add("Téléphone : ${listOf(device.manufacturer, device.model).filter { it.isNotBlank() }.joinToString(" ").ifBlank { "inconnu" }}")
            add("Android : ${device.androidVersion.ifBlank { "inconnu" }}")
            add("Étape : ${ctx.step}")
            add("Erreur : ${ctx.errorType}: ${sanitize(ctx.message, redact)}")
            if (ctx.errorCodeName != null) add("Code : ${ctx.errorCodeName}")
            if (ctx.causeType != null || ctx.causeMessage != null) {
                val causeMsg = ctx.causeMessage?.let { sanitize(it, redact) }
                add("Cause : ${listOfNotNull(ctx.causeType, causeMsg).joinToString(": ")}")
            }
            val dims = if (video.width > 0 && video.height > 0) "${video.width}x${video.height}" else "inconnues"
            add("Vidéo : $dims, codec ${video.codec.ifBlank { "inconnu" }}")
        }
        return lines.joinToString("\n").take(MAX_CHARS)
    }

    fun fromThrowable(step: String, error: Throwable, dateIso: String, errorCodeName: String? = null): FailureContext {
        val cause = error.cause
        return FailureContext(
            step = step,
            errorType = error.javaClass.simpleName,
            message = error.message ?: "",
            causeType = cause?.javaClass?.simpleName,
            causeMessage = cause?.message,
            errorCodeName = errorCodeName,
            dateIso = dateIso,
        )
    }

    /** Rapport de plantage : build + [MAX_STACK_LINES] premières lignes de pile (classe.méthode:ligne). */
    fun buildCrash(device: DeviceInfo, error: Throwable, dateIso: String, redact: List<String> = emptyList()): String {
        val head = build(device, VideoInfo(), fromThrowable("application", error, dateIso), redact)
        val stack = error.stackTrace.take(MAX_STACK_LINES).map { "${it.className}.${it.methodName}:${it.lineNumber}" }
        return if (stack.isEmpty()) head else head + "\nPile :\n" + stack.joinToString("\n")
    }
}
