package com.vals34.magic.ui.receiver

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vals34.magic.ui.components.InfoCard
import com.vals34.magic.ui.components.ScreenScaffold
import com.vals34.magic.ui.components.StatusLine
import com.vals34.magic.ui.theme.Ok
import com.vals34.magic.ui.theme.Warn

@Composable
fun VideoScreen(ui: SetupUi, onRecord: () -> Unit, onImport: () -> Unit, onAnalyze: () -> Unit, onBack: () -> Unit) {
    ScreenScaffold("Vidéo de base", onBack = onBack) {
        StatusLine(if (ui.hasBaseVideo) Ok else Warn, if (ui.hasBaseVideo) "Vidéo de base enregistrée" else "Pas encore de vidéo de base")
        Button(onClick = onRecord, modifier = Modifier.fillMaxWidth().height(56.dp)) { Text("Filmer avec l'appareil photo") }
        OutlinedButton(onClick = onImport, enabled = !ui.importing, modifier = Modifier.fillMaxWidth().height(56.dp)) { Text("Importer une vidéo") }
        if (ui.importing) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (ui.message != null) Text(ui.message, color = MaterialTheme.colorScheme.primary)
        if (ui.hasBaseVideo) Button(onClick = onAnalyze, modifier = Modifier.fillMaxWidth()) { Text("Analyser la vidéo") }
        InfoCard {
            Text("Pour un tournage réussi", style = MaterialTheme.typography.titleSmall)
            Text("• Tous les marqueurs bien visibles, entiers, assez grands à l'écran.\n• Bonne lumière, téléphone stable (exposition et mise au point verrouillées).\n• Évitez de passer la main devant un marqueur.\n• Changer la vidéo efface l'analyse : il faudra la relancer.")
        }
    }
}
