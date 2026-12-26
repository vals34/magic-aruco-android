package com.vals34.magic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Lot 2 — point 6 : un seul numéro par marqueur, affichage seulement. */
class MarkerLabelTest {
    @Test
    fun markerIdsMapToMarqueur1To4() {
        assertEquals("Marqueur 1", markerLabel(0))
        assertEquals("Marqueur 2", markerLabel(1))
        assertEquals("Marqueur 3", markerLabel(2))
        assertEquals("Marqueur 4", markerLabel(3))
    }

    @Test
    fun oldSheetLegendExplainsLegacyIds() {
        assertTrue(OLD_SHEET_LEGEND.startsWith("Feuille déjà imprimée : ID 0 = Marqueur 1"))
        assertTrue(OLD_SHEET_LEGEND.contains("ID 1 = Marqueur 2"))
        assertTrue(OLD_SHEET_LEGEND.contains("ID 2 = Marqueur 3"))
        assertTrue(OLD_SHEET_LEGEND.contains("ID 3 = Marqueur 4"))
    }

    @Test
    fun noVisibleTextUsesIdExceptOldSheetLegend() {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val literalWithId = Regex("\"([^\"\\n]*\\bID [^\"\\n]*)\"")
        val offenders = mutableListOf<String>()
        root.walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }.forEach { f ->
            f.readLines().forEachIndexed { i, line ->
                val m = literalWithId.find(line) ?: return@forEachIndexed
                val literal = m.groupValues[1]
                val allowed = f.name == "MarkerLabel.kt" && literal == OLD_SHEET_LEGEND
                if (!allowed) offenders += "${f.relativeTo(root)}:${i + 1}: $literal"
            }
        }
        assertTrue("Textes visibles contenant encore « ID » : $offenders", offenders.isEmpty())
    }
}
