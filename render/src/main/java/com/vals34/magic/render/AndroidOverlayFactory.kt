package com.vals34.magic.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint

/**
 * Overlays carrés à fond TRANSPARENT depuis la v0.7 : le shader efface le marqueur avec le papier
 * filmé, puis « imprime » l'encre en mode produit (le blanc de la carte devient le papier réel) :
 * - texte « manuscrit » : police Caveat (Google Fonts, OFL-1.1) sur papier [TextStyle.paperArgb] ;
 * - carte : face CC0 (AustinGabriel, CC0-1.0) centrée sur le même papier.
 */
class AndroidOverlayFactory(private val context: Context, private val size: Int = 512) : OverlayFactory {
    private val handwriting: Typeface by lazy { Typeface.createFromAsset(context.assets, "fonts/Caveat.ttf") }

    override fun text(text: String, style: TextStyle): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        if ((style.paperArgb ushr 24) != 0) canvas.drawColor(style.paperArgb)
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = style.inkArgb
            typeface = if (style.handwriting) handwriting else Typeface.DEFAULT
        }
        val maxW = (size * 0.86f).toInt()
        var textSize = size * 0.32f
        var layout: StaticLayout
        while (true) {
            paint.textSize = textSize
            layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, maxW)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setIncludePad(false)
                .build()
            val widest = (0 until layout.lineCount).maxOfOrNull { layout.getLineWidth(it) } ?: 0f
            if ((layout.height <= size * 0.86f && widest <= maxW && !brokeInsideWord(text, layout)) || textSize < 14f) break
            textSize *= 0.92f
        }
        canvas.save()
        canvas.translate((size - maxW) / 2f, (size - layout.height) / 2f)
        layout.draw(canvas)
        canvas.restore()
        return bmp
    }

    private fun brokeInsideWord(text: String, layout: StaticLayout): Boolean {
        for (i in 0 until layout.lineCount - 1) {
            val end = layout.getLineEnd(i)
            if (end in 1 until text.length && !text[end - 1].isWhitespace() && !text[end].isWhitespace()) return true
        }
        return false
    }

    override fun card(code: String): Bitmap {
        val path = CardCodes.assetPath(code) ?: throw IllegalArgumentException("carte inconnue : $code")
        val face = context.assets.open(path).use { BitmapFactory.decodeStream(it) }
            ?: throw IllegalStateException("impossible de lire $path")
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paper = TextStyle().paperArgb
        if ((paper ushr 24) != 0) canvas.drawColor(paper)
        val h = size * 0.96f
        val w = h * face.width / face.height
        val dst = RectF((size - w) / 2f, (size - h) / 2f, (size + w) / 2f, (size + h) / 2f)
        canvas.drawBitmap(face, Rect(0, 0, face.width, face.height), dst, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        face.recycle()
        return bmp
    }
}
