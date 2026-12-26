package com.vals34.magic.ui.receiver

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.vals34.magic.sheet.SheetLayout
import com.vals34.magic.ui.components.InfoCard
import com.vals34.magic.ui.components.ScreenScaffold

@Composable
fun SheetScreen(
    bits: (Int) -> Array<BooleanArray>?,
    message: String?,
    onExport: () -> Unit,
    onShare: () -> Unit,
    onBack: () -> Unit,
) {
    ScreenScaffold("Feuille de marqueurs", onBack = onBack) {
        Text("A4, 4 marqueurs ArUco 6x6 (Marqueur 1 à Marqueur 4). Côté du carré noir recommandé : ${SheetLayout.RECOMMENDED_SIDE_CM.toInt()} cm.", style = MaterialTheme.typography.bodyMedium)
        Text(com.vals34.magic.OLD_SHEET_LEGEND, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("sheet-old-legend"))
        SheetPreview(bits)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
            Button(onClick = onExport, modifier = Modifier.weight(1f)) { Text("Enregistrer le PDF") }
            OutlinedButton(onClick = onShare, modifier = Modifier.weight(1f)) { Text("Partager / imprimer") }
        }
        if (message != null) Text(message, color = MaterialTheme.colorScheme.primary)
        InfoCard {
            Text("Conseils d'impression", style = MaterialTheme.typography.titleSmall)
            Text("• Imprimez à 100 %, sans « ajuster à la page ».\n• Papier mat de préférence (moins de reflets).\n• Découpez sur les pointillés en gardant la marge blanche : elle sera cachée aussi.\n• Collez le marqueur bien à plat, là où apparaîtra la prédiction.")
        }
    }
}

@Composable
private fun SheetPreview(bits: (Int) -> Array<BooleanArray>?) {
    val cells = remember { SheetLayout.cells() }
    val grids = remember { cells.associate { it.id to bits(it.id) } }
    Canvas(Modifier.fillMaxWidth().aspectRatio(SheetLayout.A4_W / SheetLayout.A4_H.toFloat())) {
        val k = size.width / SheetLayout.A4_W
        drawRect(Color.White)
        for (c in cells) {
            val g = grids[c.id]
            if (g != null && g.isNotEmpty()) {
                val m = c.markerSide / g.size * k
                for (y in g.indices) for (x in g.indices) if (g[y][x]) {
                    drawRect(Color.Black, Offset(c.markerLeft * k + x * m, c.markerTop * k + y * m), Size(m + 0.5f, m + 0.5f))
                }
            } else {
                drawRect(Color.Black, Offset(c.markerLeft * k, c.markerTop * k), Size(c.markerSide * k, c.markerSide * k))
            }
            drawRect(
                Color.Gray, Offset(c.left * k, c.top * k), Size(c.size * k, c.size * k),
                style = Stroke(width = 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 5f))),
            )
        }
    }
}
