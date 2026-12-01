package com.vals34.magic.video

import java.nio.ByteBuffer

/**
 * Conversions de *layout* YUV 4:2:0, en Kotlin pur (testable sur JVM).
 *
 * Format pivot interne : **I420 compact** (Y plein, puis U w/2×h/2, puis V w/2×h/2,
 * sans padding). C'est le format attendu par `Imgproc.COLOR_YUV2RGBA_I420` /
 * produit par `COLOR_RGBA2YUV_I420`, donc une seule conversion couleur par sens.
 *
 * Les décodeurs/encodeurs Android exposent leurs plans avec un `rowStride`
 * (octets par ligne, padding compris) et un `pixelStride` (1 = planaire I420,
 * 2 = semi-planaire NV12/NV21 où U et V sont entrelacés dans le même buffer).
 * Toutes les lectures/écritures ici sont en positions **absolues** : les
 * buffers des [android.media.Image] ne sont jamais déplacés.
 *
 * Les dimensions traitées doivent être paires (voir [evenFloor]) : on rogne
 * d'un pixel une vidéo impaire plutôt que de mal sous-échantillonner la chroma.
 */
object YuvConverter {

    /** Description d'un plan : buffer + pas en octets. */
    class Plane(val buffer: ByteBuffer, val rowStride: Int, val pixelStride: Int)

    /** Taille en octets d'une frame I420 compacte. */
    fun i420Size(width: Int, height: Int): Int = width * height * 3 / 2

    /** Plus grand entier pair ≤ [value] (minimum 2). */
    fun evenFloor(value: Int): Int = (value and 1.inv()).coerceAtLeast(2)

    /**
     * Copie un plan strié vers [dst] compact (largeur [width] octets par ligne).
     * [cropX]/[cropY] sont exprimés en échantillons de CE plan.
     */
    fun readPlane(
        plane: Plane,
        width: Int,
        height: Int,
        dst: ByteArray,
        dstOffset: Int,
        cropX: Int = 0,
        cropY: Int = 0,
        rowScratch: ByteArray? = null,
    ) {
        val src = plane.buffer
        val ps = plane.pixelStride
        require(ps >= 1) { "pixelStride invalide: $ps" }
        var out = dstOffset
        if (ps == 1) {
            val view = src.duplicate()
            for (row in 0 until height) {
                view.position((cropY + row) * plane.rowStride + cropX)
                view.get(dst, out, width)
                out += width
            }
            return
        }
        // Semi-planaire : on lit le segment utile de la ligne d'un bloc puis on décime.
        val span = (width - 1) * ps + 1
        val scratch = if (rowScratch != null && rowScratch.size >= span) rowScratch else ByteArray(span)
        val view = src.duplicate()
        for (row in 0 until height) {
            view.position((cropY + row) * plane.rowStride + cropX * ps)
            view.get(scratch, 0, span)
            var s = 0
            for (col in 0 until width) {
                dst[out++] = scratch[s]
                s += ps
            }
        }
    }

    /**
     * Plans Y/U/V (API Image, `YUV_420_888` / COLOR_FormatYUV420Flexible) → I420 compact.
     * Gère NV12, NV21 et I420 indifféremment : seul compte le couple strides.
     */
    fun planesToI420(
        y: Plane,
        u: Plane,
        v: Plane,
        width: Int,
        height: Int,
        out: ByteArray,
        cropX: Int = 0,
        cropY: Int = 0,
        rowScratch: ByteArray? = null,
    ) {
        require(width % 2 == 0 && height % 2 == 0) { "dimensions paires requises" }
        require(out.size >= i420Size(width, height)) { "buffer I420 trop petit" }
        val cw = width / 2
        val ch = height / 2
        val ySize = width * height
        readPlane(y, width, height, out, 0, cropX, cropY, rowScratch)
        readPlane(u, cw, ch, out, ySize, cropX / 2, cropY / 2, rowScratch)
        readPlane(v, cw, ch, out, ySize + cw * ch, cropX / 2, cropY / 2, rowScratch)
    }

    /**
     * Buffer de sortie décodeur « legacy » (quand `getOutputImage` renvoie null).
     * [semiPlanar] : COLOR_FormatYUV420SemiPlanar (NV12, U puis V entrelacés) ;
     * sinon COLOR_FormatYUV420Planar (I420). [stride] et [sliceHeight] viennent
     * du MediaFormat de sortie ("stride", "slice-height").
     */
    fun bufferToI420(
        buffer: ByteBuffer,
        stride: Int,
        sliceHeight: Int,
        width: Int,
        height: Int,
        semiPlanar: Boolean,
        out: ByteArray,
        cropX: Int = 0,
        cropY: Int = 0,
    ) {
        val base = buffer.position()
        val chromaBase = base + stride * sliceHeight
        val yPlane = Plane(slice(buffer, base), stride, 1)
        if (semiPlanar) {
            val u = Plane(slice(buffer, chromaBase), stride, 2)
            val v = Plane(slice(buffer, chromaBase + 1), stride, 2)
            planesToI420(yPlane, u, v, width, height, out, cropX, cropY)
        } else {
            val cStride = stride / 2
            val u = Plane(slice(buffer, chromaBase), cStride, 1)
            val v = Plane(slice(buffer, chromaBase + cStride * (sliceHeight / 2)), cStride, 1)
            planesToI420(yPlane, u, v, width, height, out, cropX, cropY)
        }
    }

    /** Écrit un plan compact de [src] vers un plan strié (encodeur, API Image). */
    fun writePlane(src: ByteArray, srcOffset: Int, width: Int, height: Int, plane: Plane) {
        val dst = plane.buffer
        val ps = plane.pixelStride
        var s = srcOffset
        if (ps == 1) {
            val view = dst.duplicate()
            for (row in 0 until height) {
                view.position(row * plane.rowStride)
                view.put(src, s, width)
                s += width
            }
            return
        }
        // En semi-planaire, U et V partagent la mémoire : écriture absolue octet par octet
        // pour ne jamais écraser l'autre composante.
        for (row in 0 until height) {
            var p = row * plane.rowStride
            for (col in 0 until width) {
                dst.put(p, src[s++])
                p += ps
            }
        }
    }

    /** I420 compact → plans Y/U/V striés (encodeur en COLOR_FormatYUV420Flexible). */
    fun i420ToPlanes(src: ByteArray, width: Int, height: Int, y: Plane, u: Plane, v: Plane) {
        val cw = width / 2
        val ch = height / 2
        val ySize = width * height
        writePlane(src, 0, width, height, y)
        writePlane(src, ySize, cw, ch, u)
        writePlane(src, ySize + cw * ch, cw, ch, v)
    }

    /**
     * I420 compact → ByteBuffer d'entrée encodeur « legacy » ([semiPlanar] = NV12,
     * sinon I420), avec [stride]/[sliceHeight] éventuellement plus grands que la frame.
     * @return nombre d'octets significatifs à déclarer dans queueInputBuffer.
     */
    fun i420ToBuffer(
        src: ByteArray,
        width: Int,
        height: Int,
        buffer: ByteBuffer,
        stride: Int,
        sliceHeight: Int,
        semiPlanar: Boolean,
    ): Int {
        val chromaBase = stride * sliceHeight
        writePlane(src, 0, width, height, Plane(slice(buffer, 0), stride, 1))
        val ySize = width * height
        val cw = width / 2
        val ch = height / 2
        return if (semiPlanar) {
            writePlane(src, ySize, cw, ch, Plane(slice(buffer, chromaBase), stride, 2))
            writePlane(src, ySize + cw * ch, cw, ch, Plane(slice(buffer, chromaBase + 1), stride, 2))
            chromaBase + stride * (ch - 1) + width
        } else {
            val cStride = stride / 2
            val vBase = chromaBase + cStride * (sliceHeight / 2)
            writePlane(src, ySize, cw, ch, Plane(slice(buffer, chromaBase), cStride, 1))
            writePlane(src, ySize + cw * ch, cw, ch, Plane(slice(buffer, vBase), cStride, 1))
            vBase + cStride * (ch - 1) + cw
        }
    }

    private fun slice(buffer: ByteBuffer, offset: Int): ByteBuffer {
        val d = buffer.duplicate()
        d.position(offset)
        return d.slice()
    }
}
