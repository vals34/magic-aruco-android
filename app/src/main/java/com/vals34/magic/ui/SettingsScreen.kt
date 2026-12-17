package com.vals34.magic.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vals34.magic.data.AppSettings
import com.vals34.magic.data.Role
import com.vals34.magic.ui.components.InfoCard
import com.vals34.magic.ui.components.ScreenScaffold

@Composable
fun SettingsScreen(
    settings: AppSettings,
    aggressiveOem: Boolean,
    onRole: (Role) -> Unit,
    onDim: (Boolean) -> Unit,
    onAllowlist: (String) -> Unit,
    onBattery: () -> Unit,
    onResetProject: () -> Unit,
    /** Téléphone de show : ouvre la saisie manuelle de la prédiction (null = masqué, côté émetteur). */
    onManualTest: (() -> Unit)? = null,
    onBack: () -> Unit,
) {
    var confirm by remember { mutableStateOf(false) }
    ScreenScaffold("Réglages", onBack = onBack) {
        InfoCard {
            Text("Rôle de ce téléphone", style = MaterialTheme.typography.titleSmall)
            for ((role, label) in listOf(Role.RECEIVER to "Récepteur (montre la vidéo)", Role.EMITTER to "Émetteur (envoie le choix)")) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = settings.role == role, onClick = { onRole(role) })
                    Text(label)
                }
            }
        }
        InfoCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Émetteur : thème noir discret", modifier = Modifier.weight(1f))
                Switch(checked = settings.dimEmitter, onCheckedChange = onDim)
            }
        }
        InfoCard {
            Text("SMS de secours (récepteur)", style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(
                value = settings.smsAllowlist, onValueChange = onAllowlist, modifier = Modifier.fillMaxWidth(),
                label = { Text("Numéros autorisés, séparés par des virgules") }, singleLine = true,
            )
            Text("Vide = tout SMS au bon format est accepté.", style = MaterialTheme.typography.bodySmall)
        }
        if (onManualTest != null) {
            InfoCard {
                Text("Test", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Saisissez vous-même la prédiction (emplacement, carte, texte ou nombre) pour tester le spectacle sans l'émetteur.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedButton(onClick = onManualTest, modifier = Modifier.fillMaxWidth()) { Text("Test sans émetteur") }
            }
        }
        InfoCard {
            Text("Arrière-plan", style = MaterialTheme.typography.titleSmall)
            Text(
                if (aggressiveOem) "Sur ce téléphone, la marque coupe souvent les applis en arrière-plan : autorisez l'appli dans les réglages batterie."
                else "Si le rendu s'arrête écran éteint, autorisez l'appli dans les réglages batterie.",
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedButton(onClick = onBattery) { Text("Ouvrir les réglages batterie") }
        }
        InfoCard {
            Text("Projet", style = MaterialTheme.typography.titleSmall)
            OutlinedButton(onClick = { confirm = true }) { Text("Tout effacer (vidéo, analyse, réglages des emplacements)") }
        }
        InfoCard {
            Text("Crédits", style = MaterialTheme.typography.titleSmall)
            Text(
                "Cartes : AustinGabriel/Public-Domain-and-CC0-Playing-Cards (CC0). Police Caveat (Google Fonts, OFL-1.1). " +
                    "OpenCV (Apache-2.0), AndroidX Media3, CameraX et Compose (Apache-2.0), zxing-android-embedded (Apache-2.0).",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Tout effacer ?") },
            text = { Text("La vidéo de base, l'analyse, les emplacements et la dernière vidéo rendue seront supprimés.") },
            confirmButton = { TextButton(onClick = { confirm = false; onResetProject() }) { Text("Effacer") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Annuler") } },
        )
    }
}
