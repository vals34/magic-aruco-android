package com.vals34.magic.overlay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.res.ResourcesCompat
import com.vals34.magic.R
import com.vals34.magic.render.OverlayFactory
import com.vals34.magic.render.TextStyle

/**
 * Overlays carrés (le slot recouvre un marqueur carré + sa marge) :
 * - carte : faces CC0 d'AustinGabriel/Public-Domain-and-CC0-Playing-Cards (assets/cards),
 *   posées pleine page sur un papier opaque pour cacher entièrement le marqueur ;
 * - texte : police Caveat (Google Fonts, OFL-1.1), encre sombre sur papier.
 */
class AssetOverlayFactory(private val context: Context, private val size: Int = 512) : OverlayFactory {

    override fun text(text: String, style: TextStyle): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(style.paperArgb)
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = style.inkArgb
            typeface = if (style.handwriting) handwriting() else Typeface.DEFAULT
        }
        val margin = size * 0.08f
        val width = (size - 2 * margin).toInt()
        var textSize = size * 0.45f
        var layout: StaticLayout
        do {
            paint.textSize = textSize
            layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
                .setAlignment(Layout.Alignment.ALIGN_CENTER).build()
            textSize *= 0.9f
        } while ((layout.height > size - 2 * margin || maxLineWidth(layout) > width) && textSize > 8f)
        canvas.save()
        canvas.translate(margin, (size - layout.height) / 2f)
        layout.draw(canvas)
        canvas.restore()
        return bmp
    }

    override fun card(code: String): Bitmap {
        val face = cardFace(code) ?: return text(code, TextStyle())
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(TextStyle().paperArgb)
        val scale = size.toFloat() / maxOf(face.width, face.height)
        val w = face.width * scale
        val h = face.height * scale
        val dst = android.graphics.RectF((size - w) / 2, (size - h) / 2, (size + w) / 2, (size + h) / 2)
        canvas.drawBitmap(face, null, dst, Paint(Paint.FILTER_BITMAP_FLAG))
        return bmp
    }

    fun cardFace(code: String): Bitmap? = runCatching {
        context.assets.open("cards/${Cards.normalize(code)}.webp").use { BitmapFactory.decodeStream(it) }
    }.getOrNull()

    private fun handwriting(): Typeface = runCatching { ResourcesCompat.getFont(context, R.font.caveat) }.getOrNull() ?: Typeface.DEFAULT

    private fun maxLineWidth(l: StaticLayout): Float = (0 until l.lineCount).maxOfOrNull { l.getLineWidth(it) } ?: 0f

    @Suppress("unused")
    private val ink = Color.BLACK
}
