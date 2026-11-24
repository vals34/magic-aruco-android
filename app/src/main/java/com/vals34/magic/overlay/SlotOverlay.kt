package com.vals34.magic.overlay

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface

/**
 * Produit, pour un [Slot] rempli, une image plane (texte ou carte) destinée
 * à être projetée dans le plan du marqueur via [org.opencv.imgproc.Imgproc.warpPerspective].
 *
 * TODO: typographie soignée, cartes illustrées, fond transparent / pré-multiplié,
 * et variant « flou de mouvement » selon le déplacement des coins (voir ARCHITECTURE.md).
 */
class SlotOverlay(
    private val widthPx: Int = 512,
    private val heightPx: Int = 512,
) {
    fun render(slot: Slot): Bitmap? {
        val content = slot.content ?: return null
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.TRANSPARENT)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
            textSize = if (slot.type == SlotType.CARD) 96f else 64f
        }
        // TODO: césure, ombre portée, texture de carte, padding selon le ratio du marqueur.
        canvas.drawText(content, widthPx / 2f, heightPx / 2f, paint)
        return bitmap
    }
}
