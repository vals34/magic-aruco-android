package com.vals34.magic.ui.receiver

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.vals34.magic.data.Grade
import com.vals34.magic.ui.components.Dot
import com.vals34.magic.ui.components.ScreenScaffold
import com.vals34.magic.ui.components.gradeColor
import com.vals34.magic.ui.theme.Ok

@Composable
fun ReceiverHomeScreen(
    ui: SetupUi,
    onSheet: () -> Unit,
    onVideo: () -> Unit,
    onAnalysis: () -> Unit,
    onSlots: () -> Unit,
    onShow: () -> Unit,
    onSettings: () -> Unit,
    /** Retour à la galerie (mode spectacle v0.7) ; null = masqué. */
    onGallery: (() -> Unit)? = null,
    /** Mode solo : aperçu sur image réelle + rendu sans second téléphone ; null = masqué. */
    onSolo: (() -> Unit)? = null,
) {
    ScreenScaffold("Récepteur", actions = {
        IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, contentDescription = "Réglages") }
    }) {
        Text("Préparez le tour une fois, puis lancez le mode show.", style = MaterialTheme.typography.bodyMedium)
        Step(1, "Feuille de marqueurs", "PDF A4 à imprimer : 4 marqueurs, lignes de coupe.", null, onSheet)
        Step(
            2, "Vidéo de base",
            if (ui.hasBaseVideo) "Vidéo prête. Vous pouvez la refaire." else "Filmez avec les marqueurs dans le champ, ou importez une vidéo.",
            if (ui.hasBaseVideo) Ok else null, onVideo,
        )
        val analysisColor = when (val a = ui.analysis) {
            is AnalysisUi.Done -> gradeColor(worst(a, ui))
            else -> null
        }
        Step(
            3, "Analyse",
            when (val a = ui.analysis) {
                is AnalysisUi.Done -> "Analyse faite : voir le rapport."
                is AnalysisUi.Running -> "Analyse en cours… ${(a.fraction * 100).toInt()} %"
                is AnalysisUi.Failed -> "Échec : ${a.message}"
                AnalysisUi.NotStarted -> if (ui.hasBaseVideo) "À lancer (une seule fois par vidéo)." else "Après la vidéo de base."
            },
            analysisColor, onAnalysis, enabled = ui.hasBaseVideo,
        )
        Step(4, "Prédictions", "${ui.enabledSlots.size} emplacement(s) actif(s) : texte manuscrit ou carte.", null, onSlots)
        Button(onClick = onShow, enabled = ui.readyForShow, modifier = Modifier.fillMaxWidth().height(56.dp)) {
            Text("5. Mode show")
        }
        if (onSolo != null) {
            OutlinedButton(onClick = onSolo, modifier = Modifier.fillMaxWidth().testTag("home-solo")) {
                Text("Mode solo : aperçu et test sans 2e téléphone")
            }
        }
        if (onGallery != null) {
            OutlinedButton(onClick = onGallery, modifier = Modifier.fillMaxWidth().testTag("home-gallery")) {
                Text("Galerie (spectacle) : la vidéo du tour en 3e position")
            }
        }
        if (!ui.readyForShow) {
            Text("Le mode show s'active quand la vidéo est analysée et qu'au moins un emplacement est actif.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun worst(a: AnalysisUi.Done, ui: SetupUi): Grade =
    ui.enabledSlots.map { a.summary.forMarker(it.markerId).grade }.maxByOrNull { it.ordinal } ?: Grade.GREEN

@Composable
private fun Step(n: Int, title: String, text: String, dot: androidx.compose.ui.graphics.Color?, onClick: () -> Unit, enabled: Boolean = true) {
    ElevatedCard(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("$n", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(text, style = MaterialTheme.typography.bodySmall)
            }
            if (dot != null) Dot(dot)
        }
    }
}
