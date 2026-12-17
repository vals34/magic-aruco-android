package com.vals34.magic.vision

import java.io.File

/**
 * Vérité terrain du kit de test (testkit/gt/<clip>.gt.json, produite par l'autre agent à partir
 * d'OpenCV + suivi Lucas-Kanade sur les vraies vidéos). Coordonnées dans l'image CODÉE :
 * converties ici en orientation d'affichage (celle de TrackData).
 */
class GroundTruth(val frames: Map<Int, List<Marker>>) {
    data class Marker(val id: Int, val corners: Quad, val partiallyOut: Boolean)

    companion object {
        fun find(clipName: String): File? = listOf(
            File("/workspace/magic-aruco-testkit/testkit/gt"),
            File("/workspace/magic-aruco-testkit/gt"),
        ).map { File(it, clipName.substringBeforeLast('.') + ".gt.json") }.firstOrNull { it.isFile }

        private val num = Regex("-?[0-9.]+(?:[eE]-?[0-9]+)?")
        private val markerRe = Regex("\\{\"id\":(\\d+),\"corners\":\\[\\[(.*?)\\]\\],\"visible\":(true|false),\"partially_out_of_frame\":(true|false)")

        fun parse(f: File): GroundTruth {
            val text = f.readText()
            fun intField(k: String) = Regex("\"$k\":(-?\\d+)").find(text)?.groupValues?.get(1)?.toInt()
            val w = intField("width")!!.toFloat()
            val h = intField("height")!!.toFloat()
            val rot = intField("rotation_clockwise") ?: 0
            val frames = HashMap<Int, List<Marker>>()
            for (chunk in text.split("{\"frame\":").drop(1)) {
                val idx = chunk.takeWhile { it.isDigit() }.toInt()
                val markers = markerRe.findAll(chunk).filter { it.groupValues[3] == "true" }.map { m ->
                    val v = num.findAll(m.groupValues[2]).map { it.value.toFloat() }.toList()
                    val pts = (0 until 4).map { k -> toDisplay(v[2 * k], v[2 * k + 1], w, h, rot) }
                    Marker(m.groupValues[1].toInt(), Quad(pts[0], pts[1], pts[2], pts[3]), m.groupValues[4] == "true")
                }.toList()
                frames[idx] = markers
            }
            return GroundTruth(frames)
        }

        /** Image codée (we x he) → affichage, rotation horaire [rot]. */
        fun toDisplay(x: Float, y: Float, we: Float, he: Float, rot: Int): Pt = when (((rot % 360) + 360) % 360) {
            90 -> Pt(he - y, x)
            180 -> Pt(we - x, he - y)
            270 -> Pt(y, we - x)
            else -> Pt(x, y)
        }
    }
}

/** Point dans un quadrilatère convexe (ordre horaire ou anti-horaire). */
fun Quad.containsPoint(p: Pt): Boolean {
    val q = points()
    var sign = 0
    for (i in 0 until 4) {
        val a = q[i]
        val b = q[(i + 1) % 4]
        val cross = (b.x - a.x) * (p.y - a.y) - (b.y - a.y) * (p.x - a.x)
        val s = if (cross > 0) 1 else if (cross < 0) -1 else 0
        if (s != 0) {
            if (sign == 0) sign = s else if (s != sign) return false
        }
    }
    return true
}
