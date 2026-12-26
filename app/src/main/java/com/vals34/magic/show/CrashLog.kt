package com.vals34.magic.show

import android.content.Context
import java.io.File
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

/**
 * Dernier plantage (v0.8) : écrit dans un fichier privé de l'appli, puis rend la main au
 * gestionnaire précédent. Rien n'est envoyé sur Internet. Le texte est expurgé comme tout
 * rapport ([ErrorReport.sanitize]) : jamais de prédiction, code PIN, code/secret d'appairage,
 * numéro de téléphone, adresse IP ni nom de fichier de l'utilisateur.
 */
object CrashLog {
    const val FILE_NAME = "last-crash.txt"

    fun fileFor(context: Context): File = File(context.filesDir, FILE_NAME)

    fun read(context: Context): String? = runCatching {
        fileFor(context).takeIf { it.isFile }?.readText()?.takeIf { it.isNotBlank() }
    }.getOrNull()

    fun handler(
        file: File,
        device: () -> DeviceInfo,
        redactions: () -> List<String>,
        previous: Thread.UncaughtExceptionHandler?,
        now: () -> String = { OffsetDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME) },
    ): Thread.UncaughtExceptionHandler = Thread.UncaughtExceptionHandler { thread, error ->
        runCatching {
            val dev = runCatching { device() }.getOrDefault(DeviceInfo())
            val redact = runCatching { redactions() }.getOrDefault(emptyList())
            val cause = error.cause
            val ctx = FailureContext(
                step = "application",
                errorType = error.javaClass.simpleName,
                message = error.message ?: "",
                causeType = cause?.javaClass?.simpleName,
                causeMessage = cause?.message,
                dateIso = now(),
            )
            val text = ErrorReport.build(dev, VideoInfo(), ctx, redact) +
                "\nThread : " + ErrorReport.sanitize(thread.name, redact)
            file.parentFile?.mkdirs()
            file.writeText(text)
        }
        if (previous != null) previous.uncaughtException(thread, error) else throw error
    }

    /** Installe le gestionnaire (idempotent) au-dessus de celui déjà présent. */
    fun install(context: Context, device: () -> DeviceInfo, redactions: () -> List<String>) {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        if (prev is CrashLogHandler) return
        val h = handler(fileFor(context), device, redactions, prev)
        Thread.setDefaultUncaughtExceptionHandler(CrashLogHandler(h))
    }

    /** Marqueur interne pour ne pas empiler les gestionnaires. */
    private class CrashLogHandler(private val delegate: Thread.UncaughtExceptionHandler) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(t: Thread, e: Throwable) = delegate.uncaughtException(t, e)
    }
}
