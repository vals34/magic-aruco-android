package com.vals34.magic.sheet

import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import com.vals34.magic.vision.MarkerSheet
import java.io.OutputStream

/** Géométrie de la feuille A4 (points PDF : 1 pt = 1/72 pouce). Logique pure, testée en JVM. */
object SheetLayout {
    const val A4_W = 595
    const val A4_H = 842
    const val PT_PER_CM = 72f / 2.54f
    /** Côté recommandé du carré noir : 6 cm (≥ 40 px dans une vidéo 1080p filmée à ~1,5 m). */
    const val RECOMMENDED_SIDE_CM = 6f

    data class Cell(val id: Int, val left: Float, val top: Float, val size: Float, val markerLeft: Float, val markerTop: Float, val markerSide: Float)

    fun cells(ids: List<Int> = MarkerSheet.DEFAULT_IDS, sideCm: Float = RECOMMENDED_SIDE_CM): List<Cell> {
        val side = sideCm * PT_PER_CM
        val quiet = side * MarkerSheet.QUIET_ZONE_RATIO
        val cell = side + 2 * quiet
        val cols = 2
        val rows = (ids.size + cols - 1) / cols
        val gapX = (A4_W - cols * cell) / (cols + 1)
        val headerH = 70f
        val gapY = (A4_H - headerH - rows * cell) / (rows + 1)
        return ids.take(4).mapIndexed { i, id ->
            val c = i % cols
            val r = i / cols
            val left = gapX + c * (cell + gapX)
            val top = headerH + gapY + r * (cell + gapY)
            Cell(id, left, top, cell, left + quiet, top + quiet, side)
        }
    }
}

/**
 * Feuille de marqueurs : android.graphics.pdf.PdfDocument (plateforme) + grille des bits
 * fournie par :vision (MarkerSheet.markerBits → Objdetect.generateImageMarker).
 * Même rendu que tools/generate_markers.py (cv2.aruco), mais généré sur le téléphone.
 */
class MarkerSheetPdf(private val bits: (Int) -> Array<BooleanArray>) {

    fun write(out: OutputStream, ids: List<Int> = MarkerSheet.DEFAULT_IDS, sideCm: Float = SheetLayout.RECOMMENDED_SIDE_CM) {
        val doc = PdfDocument()
        try {
            val page = doc.startPage(PdfDocument.PageInfo.Builder(SheetLayout.A4_W, SheetLayout.A4_H, 1).create())
            val c = page.canvas
            val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 14f }
            val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.DKGRAY; textSize = 9f }
            c.drawText("Marqueurs ArUco 6x6 (DICT_6X6_250)", 36f, 34f, text)
            c.drawText("Imprimer à 100 % (sans « ajuster à la page »). Côté du carré noir : ${fmt(sideCm)} cm. Découper sur les pointillés, garder la marge blanche.", 36f, 52f, small)
            val black = Paint().apply { color = Color.BLACK; style = Paint.Style.FILL }
            val cut = Paint().apply {
                color = Color.GRAY; style = Paint.Style.STROKE; strokeWidth = 0.6f
                pathEffect = DashPathEffect(floatArrayOf(4f, 3f), 0f)
            }
            for (cell in SheetLayout.cells(ids, sideCm)) {
                val grid = bits(cell.id)
                val n = grid.size
                val m = cell.markerSide / n
                for (y in 0 until n) for (x in 0 until n) {
                    if (grid[y][x]) {
                        c.drawRect(cell.markerLeft + x * m, cell.markerTop + y * m, cell.markerLeft + (x + 1) * m, cell.markerTop + (y + 1) * m, black)
                    }
                }
                c.drawRect(cell.left, cell.top, cell.left + cell.size, cell.top + cell.size, cut)
                c.drawText(com.vals34.magic.markerLabel(cell.id), cell.left + 4f, cell.top + cell.size - 4f, small)
            }
            doc.finishPage(page)
            doc.writeTo(out)
        } finally {
            doc.close()
        }
    }

    private fun fmt(v: Float) = if (v % 1f == 0f) v.toInt().toString() else v.toString().replace('.', ',')

    companion object { const val FILE_NAME = "marqueurs-aruco-6x6-A4.pdf" }
}
