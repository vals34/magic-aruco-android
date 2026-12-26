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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.vals34.magic.data.CodeHash
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vals34.magic.data.AppSettings
import com.vals34.magic.data.Role
import com.vals34.magic.show.CrashLog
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
    /** Réglages de la galerie (v0.7) : mode galerie, code, diagnostic. */
    onSettings: ((AppSettings) -> AppSettings) -> Unit = {},
    /** Icône « Télécommande » visible ? + action pour la masquer / l'afficher (null = masqué). */
    remoteIconVisible: Pair<Boolean, (Boolean) -> Unit>? = null,
) {
    var confirm by remember { mutableStateOf(false) }
    var newCode by remember { mutableStateOf("") }
    var codeMessage by remember { mutableStateOf<String?>(null) }
    var crashMessage by remember { mutableStateOf<String?>(null) }
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    ScreenScaffold("Réglages", onBack = onBack) {
        // Code PIN de la Galerie : visible quel que soit le rôle, en premier dans les réglages.
        InfoCard {
            Text("Code PIN de la Galerie", style = MaterialTheme.typography.titleSmall)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Demander le code PIN", modifier = Modifier.weight(1f))
                Switch(
                    checked = settings.askCode, onCheckedChange = { v -> onSettings { it.copy(askCode = v) } },
                    modifier = Modifier.testTag("set-ask-code"),
                )
            }
            OutlinedTextField(
                value = newCode, onValueChange = { newCode = it.filter(Char::isDigit).take(8); codeMessage = null },
                label = { Text("Nouveau code (4 à 8 chiffres ; par défaut 1234)") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth().testTag("set-code"),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    if (CodeHash.isValid(newCode)) {
                        val h = CodeHash.of(newCode)
                        onSettings { it.copy(codeHash = h) }
                        newCode = ""
                        codeMessage = "Code enregistré"
                    } else {
                        codeMessage = "4 à 8 chiffres"
                    }
                }) { Text("Enregistrer le code") }
                TextButton(onClick = { onSettings { it.copy(codeHash = CodeHash.of(CodeHash.DEFAULT_CODE)) }; codeMessage = "Code remis à 1234" }) { Text("Remettre 1234") }
            }
            codeMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Envoi automatique de la carte", modifier = Modifier.weight(1f))
                Switch(
                    checked = settings.autoSendCard,
                    onCheckedChange = { v -> onSettings { it.copy(autoSendCard = v) } },
                    modifier = Modifier.testTag("set-auto-send"),
                )
            }
            Text(
                "Quand une seule carte est choisie, l'envoi part après 2 secondes. Un grand bouton « Annuler » permet d'arrêter avant.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        InfoCard {
            Text("SMS de secours (récepteur)", style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(
                value = settings.smsAllowlist, onValueChange = onAllowlist, modifier = Modifier.fillMaxWidth(),
                label = { Text("Numéros autorisés, séparés par des virgules") }, singleLine = true,
            )
            Text("Vide = tout SMS au bon format est accepté.", style = MaterialTheme.typography.bodySmall)
        }
        if (settings.role == Role.RECEIVER) {
            InfoCard {
                Text("Galerie (mode spectacle)", style = MaterialTheme.typography.titleSmall)
                Text(
                    "L'icône « Galerie » ouvre directement la galerie (la vidéo du tour en 3e position). " +
                        "Menu opérateur depuis la galerie : appui long sur le titre « Vidéos ».",
                    style = MaterialTheme.typography.bodySmall,
                )
                if (remoteIconVisible != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Masquer l'icône « ctl » sur ce téléphone", modifier = Modifier.weight(1f))
                        Switch(
                            checked = !remoteIconVisible.first, onCheckedChange = { hide -> remoteIconVisible.second(!hide) },
                            modifier = Modifier.testTag("set-hide-remote"),
                        )
                    }
                    Text(
                        "Pour la retrouver : Galerie → appui long sur « Vidéos » → Réglages → décocher.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Diagnostic : dessiner les coins suivis dans la vidéo rendue", modifier = Modifier.weight(1f))
                    Switch(checked = settings.debugCorners, onCheckedChange = { v -> onSettings { it.copy(debugCorners = v) } })
                }
            }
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
            Text("Plantage", style = MaterialTheme.typography.titleSmall)
            Text(
                "Copie le dernier rapport de plantage pour le montrer au technicien. Rien n'est envoyé sur Internet.",
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedButton(
                onClick = {
                    val txt = CrashLog.read(ctx)
                    if (txt != null) {
                        clipboard.setText(AnnotatedString(txt))
                        crashMessage = "Dernier rapport copié."
                    } else {
                        crashMessage = "Aucun plantage enregistré."
                    }
                },
                modifier = Modifier.testTag("copy-last-crash"),
            ) { Text("Copier le dernier rapport") }
            crashMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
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
