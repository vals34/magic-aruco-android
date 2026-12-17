package com.vals34.magic.vision

import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/**
 * Overlays des tests desktop, faits comme render/AndroidOverlayFactory : carré de papier opaque
 * #F5F5F0, texte en police Caveat (OFL-1.1, Google Fonts) ou carte CC0 (AustinGabriel), ressources
 * réelles du module render.
 */
object TestOverlays {
    private const val SIZE = 512
    private val assets get() = File(Footage.repoDir(), "render/src/main/assets")

    fun text(text: String, paper: Boolean = true): ArgbImage {
        val img = BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        if (paper) {
            g.color = Color(0xF5, 0xF5, 0xF0)
            g.fillRect(0, 0, SIZE, SIZE)
        }
        val base = Font.createFont(Font.TRUETYPE_FONT, File(assets, "fonts/Caveat.ttf"))
        val lines = text.split(' ')
        var size = 160f
        var font = base.deriveFont(size)
        while (size > 20f) {
            font = base.deriveFont(size)
            val fm = g.getFontMetrics(font)
            if (lines.all { fm.stringWidth(it) < SIZE * 0.86 } && fm.height * lines.size < SIZE * 0.86) break
            size -= 6f
        }
        g.font = font
        g.color = Color(0x1A, 0x1A, 0x1A)
        val fm = g.fontMetrics
        var y = (SIZE - fm.height * lines.size) / 2 + fm.ascent
        for (l in lines) {
            g.drawString(l, (SIZE - fm.stringWidth(l)) / 2, y)
            y += fm.height
        }
        g.dispose()
        return toArgb(img)
    }

    fun card(code: String, paper: Boolean = true): ArgbImage {
        // ImageIO ne lit pas le WebP : ffmpeg (déjà requis par les tests) le convertit en PNG.
        val src = File(assets, "cards/$code.webp")
        val png = File.createTempFile("card-$code", ".png")
        ProcessBuilder("ffmpeg", "-v", "error", "-y", "-i", src.path, png.path).redirectErrorStream(true).start().apply { inputStream.readBytes(); waitFor() }
        val card = ImageIO.read(png) ?: error("carte $code illisible")
        png.delete()
        val img = BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        if (paper) {
            g.color = Color(0xF5, 0xF5, 0xF0)
            g.fillRect(0, 0, SIZE, SIZE)
        }
        val h = (SIZE * 0.96).toInt()
        val w = h * card.width / card.height
        g.drawImage(card, (SIZE - w) / 2, (SIZE - h) / 2, w, h, null)
        g.dispose()
        return toArgb(img)
    }

    private fun toArgb(img: BufferedImage): ArgbImage {
        val out = ArgbImage(img.width, img.height)
        img.getRGB(0, 0, img.width, img.height, out.pixels, 0, img.width)
        return out
    }
}
