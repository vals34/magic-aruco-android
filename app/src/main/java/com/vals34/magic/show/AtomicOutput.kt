package com.vals34.magic.show

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Écriture atomique d'un fichier de sortie vidéo (v0.8) : on écrit dans
 * `<cible>.part`, puis on renomme vers la cible seulement si tout s'est bien
 * passé ; le .part est supprimé en cas d'échec, et l'ancienne cible (si elle
 * existe) reste intacte tant que le renommage n'a pas réussi.
 *
 * Logique pure JVM (java.nio / java.io), testable hors Android. Même esprit
 * que [com.vals34.magic.data.ProjectStore.writeAtomic] et importBase (.part),
 * mais avec vérification d'espace libre et sémantique stricte.
 */
object AtomicOutput {
    /** Espace minimal par défaut pour tenter l'écriture (500 Mo). */
    const val MIN_FREE_BYTES_DEFAULT = 500L * 1024 * 1024

    /** Fichier temporaire associé à [target] : même dossier, suffixe `.part`. */
    fun tempFileFor(target: File): File {
        val parent = target.absoluteFile.parentFile ?: error("Fichier cible sans dossier : $target")
        return File(parent, target.name + ".part")
    }

    /** Y a-t-il au moins [minFreeBytes] d'espace libre sur le volume de [target] ? */
    fun hasSpaceFor(target: File, minFreeBytes: Long = MIN_FREE_BYTES_DEFAULT): Boolean {
        val dir = target.absoluteFile.parentFile ?: return false
        return runCatching { dir.usableSpace >= minFreeBytes }.getOrDefault(false)
    }

    /**
     * Exécute [block] qui écrit le fichier dans [tempFileFor], puis renomme
     * atomiquement vers [target]. En cas d'exception (y compris espace
     * insuffisant), le .part est supprimé et l'exception est relancée ; si la
     * cible existait déjà, elle conserve son ancien contenu intact.
     *
     * @return la valeur retournée par [block].
     * @throws IOException si l'espace libre est insuffisant, si le block ne produit
     *   aucun contenu (un .part vide est refusé), ou si le renommage échoue.
     */
    @Throws(IOException::class)
    fun <T> write(
        target: File,
        minFreeBytes: Long = MIN_FREE_BYTES_DEFAULT,
        block: (File) -> T,
    ): T {
        val dest = target.absoluteFile
        val dir = dest.parentFile ?: error("Fichier cible sans dossier : $dest")
        dir.mkdirs() // le dossier peut ne pas exister encore (ex. sous-dossier de résultat)
        if (!hasSpaceFor(dest, minFreeBytes)) {
            throw IOException("Pas assez de place : libérez au moins ${minFreeBytes / (1024 * 1024)} Mo.")
        }
        val tmp = tempFileFor(dest)
        // Nettoyage défensif d'un .part résiduel d'une tentative précédente interrompue.
        if (tmp.exists() && !tmp.delete()) {
            throw IOException("Impossible de supprimer le fichier temporaire ${tmp.name}")
        }
        try {
            val result = block(tmp)
            if (tmp.length() <= 0L) {
                // Un .part vide ne doit jamais remplacer une cible existante : on refuse.
                throw IOException("Fichier de sortie vide : ${dest.name} n'a pas été écrit")
            }
            renameIntoPlace(tmp, dest)
            return result
        } catch (e: Throwable) {
            runCatching { if (tmp.exists()) tmp.delete() }
            throw e
        }
    }

    /** Renommage atomique si possible ; repli sur [File.renameTo] ; échec → IOException. */
    private fun renameIntoPlace(tmp: File, dest: File) {
        try {
            Files.move(tmp.toPath(), dest.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            return
        } catch (_: Exception) {
            // ATOMIC_MOVE non supporté (ou autre souci NIO) : repli classique.
        }
        if (!tmp.renameTo(dest)) {
            throw IOException("Échec du renommage de ${tmp.name} vers ${dest.name}")
        }
    }
}