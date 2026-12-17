package com.vals34.magic.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GeometryTest {
    // Quad en perspective quelconque (valeurs choisies à la main, pas une détection).
    private val marker = Quad(Pt(371.2f, 141.5f), Pt(459.8f, 147.1f), Pt(452.6f, 233.9f), Pt(364.0f, 227.3f))

    @Test
    fun homographyMapsCornersAndInverts() {
        val h = Homography.fromQuads(Quad.UNIT, marker)
        for ((s, d) in Quad.UNIT.points().zip(marker.points())) {
            val p = Homography.apply(h, s)
            assertEquals(d.x, p.x, 1e-3f)
            assertEquals(d.y, p.y, 1e-3f)
        }
        val inv = Homography.invert(h)
        val back = Homography.apply(inv, marker.br)
        assertEquals(1f, back.x, 1e-4f)
        assertEquals(1f, back.y, 1e-4f)
        val id = Homography.multiply(h, inv)
        for (i in 0 until 9) assertEquals(if (i % 4 == 0) 1f else 0f, id[i] / id[8], 1e-4f)
    }

    @Test
    fun overlayAlwaysContainsMarkerAndQuietZone() {
        val cases = listOf(SlotPlacement(0), SlotPlacement(0, scale = 0.5f), SlotPlacement(0, scale = 2f, dx = 1.5f, dy = -0.7f))
        for (p in cases) {
            val toOverlay = SlotGeometry.imageToOverlay(marker, p)
            val mPlane = Homography.fromQuads(Quad.UNIT, marker)
            // Bord extérieur de la marge imprimée, en image, doit tomber dans [0,1]² de l'overlay.
            val m = p.coverMargin
            for (u in listOf(-m, 0.5f, 1 + m)) for (v in listOf(-m, 0.5f, 1 + m)) {
                val img = Homography.apply(mPlane, Pt(u, v))
                val o = Homography.apply(toOverlay, img)
                assertTrue("$p ($u,$v) -> $o", o.x in 0f..1f && o.y in 0f..1f)
            }
        }
    }

    @Test
    fun centeredSlotIsSquareInMarkerPlane() {
        val r = SlotGeometry.slotRectInMarkerPlane(SlotPlacement(0))
        assertEquals(r.tr.x - r.tl.x, r.bl.y - r.tl.y, 1e-6f)
        assertEquals(-(MarkerSheet.QUIET_ZONE_RATIO + SlotGeometry.BLEED), r.tl.x, 1e-6f)
    }
}
