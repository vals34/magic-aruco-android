package com.vals34.magic.ui.receiver

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vals34.magic.data.QualitySummary
import com.vals34.magic.data.SlotConfig
import com.vals34.magic.ui.components.Dot
import com.vals34.magic.ui.components.InfoCard
import com.vals34.magic.ui.components.ScreenScaffold
import com.vals34.magic.ui.components.gradeColor
import com.vals34.magic.ui.components.gradeLabel

@Composable
fun AnalysisScreen(ui: SetupUi, onStart: () -> Unit, onCancel: () -> Unit, onSlots: () -> Unit, onRedo: () -> Unit, onBack: () -> Unit) {
    ScreenScaffold("Analyse", onBack = onBack) {
        Text("L'analyse repère les marqueurs sur toute la vidéo, une seule fois, avant le show. Le rendu du show ira ensuite beaucoup plus vite.", style = MaterialTheme.typography.bodyMedium)
        when (val a = ui.analysis) {
            AnalysisUi.NotStarted -> Button(onClick = onStart, enabled = ui.hasBaseVideo, modifier = Modifier.fillMaxWidth()) { Text("Lancer l'analyse") }
            is AnalysisUi.Running -> {
                Text("Analyse en cours… ${(a.fraction * 100).toInt()} %")
                LinearProgressIndicator(progress = { a.fraction }, modifier = Modifier.fillMaxWidth())
                OutlinedButton(onClick = onCancel) { Text("Annuler") }
            }
            is AnalysisUi.Failed -> {
                Text("L'analyse a échoué : ${a.message}", color = MaterialTheme.colorScheme.error)
                Button(onClick = onStart) { Text("Réessayer") }
            }
            is AnalysisUi.Done -> {
                QualityReport(a.summary, ui.slots)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = onSlots) { Text("Régler les prédictions") }
                    OutlinedButton(onClick = onRedo) { Text("Refaire la vidéo") }
                }
                OutlinedButton(onClick = onStart) { Text("Relancer l'analyse") }
            }
        }
    }
}

@Composable
fun QualityReport(summary: QualitySummary, slots: List<SlotConfig>) {
    val shown = slots.filter { it.enabled }.map { it.markerId }.ifEmpty { summary.markers.map { it.markerId } }.distinct()
    for (id in shown) {
        val q = summary.forMarker(id)
        val slot = slots.firstOrNull { it.enabled && it.markerId == id }
        InfoCard {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Dot(gradeColor(q.grade))
                Column(Modifier.weight(1f)) {
                    Text(
                        (slot?.let { "Emplacement ${it.slot + 1} · " } ?: "") + com.vals34.magic.markerLabel(id) + " : ${gradeLabel(q.grade)}",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        "Vu sur ${(q.detectedRatio * 100).toInt()} % des images · taille ~${q.meanSidePx.toInt()} px" +
                            if (q.longestGapMs in 1 until Long.MAX_VALUE) " · plus longue perte ${q.longestGapMs} ms" else "",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            q.advice?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = gradeColor(q.grade)) }
        }
    }
    if (summary.warnings.isNotEmpty()) {
        InfoCard {
            Text("Remarques de l'analyse", style = MaterialTheme.typography.titleSmall)
            summary.warnings.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
        }
    }
}
