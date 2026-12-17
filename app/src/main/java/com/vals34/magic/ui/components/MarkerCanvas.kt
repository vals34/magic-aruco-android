package com.vals34.magic.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color

/** Dessine une grille de marqueur (bits fournis par :vision MarkerSheet.markerBits). */
@Composable
fun MarkerGrid(bits: Array<BooleanArray>?, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        drawRect(Color.White)
        if (bits == null || bits.isEmpty()) {
            drawRect(Color.Black, topLeft = Offset(size.width * 0.2f, size.height * 0.2f), size = Size(size.width * 0.6f, size.height * 0.6f))
            return@Canvas
        }
        val n = bits.size
        val q = size.width / 6f // marge blanche : 0,25 côté sur une case de 1,5 côté
        val m = (size.width - 2 * q) / n
        for (y in 0 until n) for (x in 0 until n) if (bits[y][x]) {
            drawRect(Color.Black, topLeft = Offset(q + x * m, q + y * m), size = Size(m + 0.5f, m + 0.5f))
        }
    }
}
