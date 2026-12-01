package com.vals34.magic.overlay

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint

/**
 * Produit, pour un [Slot] rempli, une image plane destinée à être projetée
 * dans le plan du marqueur (voir [OverlayCompositor]).
 *
 * - TEXT : texte blanc multi-ligne, taille auto-ajustée, ombre douce pour la lisibilité.
 * - CARD : face de carte (fond blanc arrondi, valeur en rouge pour ♥/♦).
 *
 * [prepare] renvoie directement les pixels RGBA **prémultipliés** avec bords
 * adoucis, rendus une seule fois par slot puis réutilisés à chaque frame.
 */
class SlotOverlay(
    private val widthPx: Int = 512,
    private val heightPx: Int = 512,
    /** Largeur du fondu de bord, en fraction du plus petit côté. */
    private val featherFraction: Float = 0.03f,
) {
    /** Pixels prêts à warper : RGBA prémultiplié, [width]×[height]. */
    class Prepared(val width: Int, val height: Int, val rgbaPremultiplied: ByteArray)

    fun render(slot: Slot): Bitmap? {
        val content = slot.content?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.TRANSPARENT)
        when (slot.type) {
            SlotType.CARD -> drawCard(canvas, content)
            SlotType.TEXT -> drawFittedText(canvas, content, Color.WHITE, shadow = true, maxSize = 140f, inset = 0.06f)
        }
        return bitmap
    }

    fun prepare(slot: Slot): Prepared? {
        val bitmap = render(slot) ?: return null
        return try {
            val pixels = IntArray(widthPx * heightPx)
            bitmap.getPixels(pixels, 0, widthPx, 0, 0, widthPx, heightPx)
            val out = ByteArray(widthPx * heightPx * 4)
            val feather = minOf(widthPx, heightPx) * featherFraction
            AlphaBlend.premultiplyArgb(pixels, widthPx, heightPx, feather, out)
            Prepared(widthPx, heightPx, out)
        } finally {
            bitmap.recycle()
        }
    }

    private fun drawCard(canvas: Canvas, content: String) {
        val margin = widthPx * 0.04f
        val rect = RectF(margin, margin, widthPx - margin, heightPx - margin)
        val radius = widthPx * 0.07f
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        canvas.drawRoundRect(rect, radius, radius, bg)
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = widthPx * 0.008f
            color = Color.rgb(60, 60, 60)
        }
        canvas.drawRoundRect(rect, radius, radius, border)
        val red = content.any { it == '♥' || it == '♦' } ||
            content.contains("coeur", ignoreCase = true) || content.contains("cœur", ignoreCase = true) ||
            content.contains("carreau", ignoreCase = true)
        val ink = if (red) Color.rgb(200, 20, 30) else Color.rgb(20, 20, 20)
        drawFittedText(canvas, content, ink, shadow = false, maxSize = 220f, inset = 0.14f)
    }

    /**
     * Texte centré, coupé sur plusieurs lignes, dont la taille diminue jusqu'à
     * tenir dans le cadre (moins [inset] de marge de chaque côté).
     */
    private fun drawFittedText(canvas: Canvas, text: String, color: Int, shadow: Boolean, maxSize: Float, inset: Float) {
        val boxW = (widthPx * (1 - 2 * inset)).toInt().coerceAtLeast(1)
        val boxH = heightPx * (1 - 2 * inset)
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            typeface = Typeface.DEFAULT_BOLD
            if (shadow) setShadowLayer(widthPx * 0.012f, 0f, widthPx * 0.006f, Color.argb(160, 0, 0, 0))
        }
        var size = maxSize
        var layout: StaticLayout
        while (true) {
            paint.textSize = size
            layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, boxW)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setIncludePad(false)
                .build()
            val widest = (0 until layout.lineCount).maxOfOrNull { layout.getLineWidth(it) } ?: 0f
            if ((layout.height <= boxH && widest <= boxW) || size <= MIN_TEXT_SIZE) break
            size *= 0.9f
        }
        canvas.save()
        canvas.translate(widthPx * inset, (heightPx - layout.height) / 2f)
        layout.draw(canvas)
        canvas.restore()
    }

    private companion object {
        const val MIN_TEXT_SIZE = 18f
    }
}
