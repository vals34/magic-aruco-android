package com.vals34.magic.overlay

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Produit, pour un [Slot] rempli, une image plane (texte ou carte) destinée
 * à être projetée dans le plan du marqueur via [org.opencv.imgproc.Imgproc.warpPerspective].
 *
 * Le flou de mouvement est appliqué dans le plan de l'overlay, d'après le
 * déplacement des coins entre deux frames, pour que l'incrustation ne « flotte »
 * pas sur un plan bougé-caméra.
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

    /**
     * Flou de mouvement directionnel simple (accumulateur le long du vecteur
     * [dx], [dy] en pixels overlay). Si le déplacement est négligeable, renvoie
     * [source] sans copie.
     */
    fun applyMotionBlur(source: Bitmap, dx: Float, dy: Float): Bitmap {
        val length = hypot(dx.toDouble(), dy.toDouble()).toFloat()
        if (length < 0.75f) return source
        val steps = length.coerceIn(2f, 24f).roundToInt()
        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        paint.alpha = (255f / steps).roundToInt().coerceIn(8, 255)
        val denom = (steps - 1).coerceAtLeast(1).toFloat()
        for (i in 0 until steps) {
            val t = i / denom - 0.5f
            canvas.drawBitmap(source, t * dx, t * dy, paint)
        }
        return out
    }
}
