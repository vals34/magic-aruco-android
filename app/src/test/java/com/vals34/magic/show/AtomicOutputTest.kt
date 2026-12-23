package com.vals34.magic.show

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class AtomicOutputTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun tempFileFor_sameDirWithDotPartSuffix() {
        val target = File(tmp.root, "result.mp4")
        val part = AtomicOutput.tempFileFor(target)
        assertEquals(File(tmp.root, "result.mp4.part"), part)
        assertEquals(target.parentFile, part.parentFile)
    }

    @Test
    fun write_createsTargetWithBlockContentAndNoLeftoverPart() {
        val target = File(tmp.root, "output.bin")
        val value = AtomicOutput.write(target, minFreeBytes = 0) { f ->
            assertTrue(f.name.endsWith(".part"))
            f.writeText("contenu complet")
            "ok"
        }
        assertEquals("ok", value)
        assertTrue(target.isFile)
        assertEquals("contenu complet", target.readText())
        assertFalse(AtomicOutput.tempFileFor(target).exists()) // .part nettoyé
    }

    @Test
    fun write_overwritesExistingTargetOnSuccess() {
        val target = File(tmp.root, "existing.bin")
        target.writeText("ANCIENNE_VALUE")
        AtomicOutput.write(target, minFreeBytes = 0) { it.writeText("NOUVELLE_VALUE") }
        assertEquals("NOUVELLE_VALUE", target.readText())
        assertFalse(AtomicOutput.tempFileFor(target).exists())
    }

    @Test
    fun write_blockFailure_rethrowsAndRemovesPartAndKeepsOldTarget() {
        val target = File(tmp.root, "kept.bin")
        target.writeText("ANCIENNE")
        val boom = RuntimeException("panne pendant l'écriture")
        try {
            AtomicOutput.write(target, minFreeBytes = 0) { f ->
                f.writeText("partiellement écrit")
                throw boom
            }
            fail("L'exception aurait dû être relancée")
        } catch (e: RuntimeException) {
            assertEquals(boom, e)
        }
        assertEquals("ANCIENNE", target.readText()) // cible préservée intacte
        assertFalse(AtomicOutput.tempFileFor(target).exists()) // .part supprimé
    }

    @Test
    fun write_ioFailureInsideBlock_cleansUpPart() {
        val target = File(tmp.root, "io.bin")
        try {
            AtomicOutput.write(target, minFreeBytes = 0) { f ->
                f.outputStream().use { throw IOException("disque plein") }
            }
            fail("IOException attendue")
        } catch (e: IOException) {
            assertEquals("disque plein", e.message)
        }
        assertFalse(target.exists())
        assertFalse(AtomicOutput.tempFileFor(target).exists())
    }

    @Test
    fun write_insufficientSpace_throwsIoExceptionWithoutTouchingAnything() {
        val target = File(tmp.root, "no-space.bin")
        target.writeText("ANCIENNE")
        try {
            AtomicOutput.write(target, minFreeBytes = Long.MAX_VALUE / 2) { it.writeText("jamais atteint") }
            fail("IOException espace insuffisant attendue")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("Espace insuffisant"))
        }
        assertEquals("ANCIENNE", target.readText())
        assertFalse(AtomicOutput.tempFileFor(target).exists())
    }

    @Test
    fun hasSpaceFor_honoursThreshold() {
        val target = File(tmp.root, "x.bin")
        assertTrue(AtomicOutput.hasSpaceFor(target, minFreeBytes = 0))
        assertTrue(AtomicOutput.hasSpaceFor(target, minFreeBytes = 1))
        // Demande déraisonnable : pas assez d'espace réservé aux tests.
        assertFalse(AtomicOutput.hasSpaceFor(target, minFreeBytes = Long.MAX_VALUE / 2))
    }

    @Test
    fun write_residualPartFromPreviousAttempt_isReplacedNotAppended() {
        val target = File(tmp.root, "residuel.bin")
        val part = AtomicOutput.tempFileFor(target)
        part.writeText("GARBAGE D'UNE TENTATIVE PRÉCÉDENTE TRÈS LONGUE ".repeat(10))
        AtomicOutput.write(target, minFreeBytes = 0) { it.writeText("PROPRE") }
        assertEquals("PROPRE", target.readText())
        assertFalse(part.exists())
    }

    @Test
    fun write_defaultMinFreeBytesIs500Mb() {
        assertEquals(500L * 1024 * 1024, AtomicOutput.MIN_FREE_BYTES_DEFAULT)
    }

    @Test
    fun write_emptyContentBlock_stillRenamesAndCreatesEmptyTarget() {
        val target = File(tmp.root, "vide.bin")
        // Le block doit produire le fichier ; un block qui n'écrit rien fait échouer le renommage.
        val r = AtomicOutput.write(target, minFreeBytes = 0) { it.writeText("") }
        assertEquals(Unit, r)
        assertTrue(target.isFile)
        assertEquals(0L, target.length())
        assertFalse(AtomicOutput.tempFileFor(target).exists())
    }

    @Test
    fun write_blockThatProducesNothing_failsRenameAndKeepsOldTarget() {
        val target = File(tmp.root, "silencieux.bin")
        target.writeText("ANCIENNE")
        try {
            AtomicOutput.write(target, minFreeBytes = 0) { /* ne crée rien */ }
            fail("IOException attendue : aucun fichier produit par le block")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("renommage"))
        }
        assertEquals("ANCIENNE", target.readText()) // cible préservée
        assertFalse(AtomicOutput.tempFileFor(target).exists()) // .part nettoyé
    }

    @Test
    fun write_nestedDirectoriesAreCreated() {
        val target = File(tmp.root, "sous/dossier/resultat.bin")
        AtomicOutput.write(target, minFreeBytes = 0) { it.writeText("v") }
        assertTrue(target.isFile)
    }
}