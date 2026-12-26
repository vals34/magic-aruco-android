package com.vals34.magic.ui.receiver

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.graphics.Bitmap
import com.vals34.magic.link.PairingInfo
import com.vals34.magic.show.CheckLevel
import com.vals34.magic.show.PreflightCheck
import com.vals34.magic.show.PreflightRules
import com.vals34.magic.ui.Routes
import com.vals34.magic.ui.components.ScreenScaffold

/** Cible de navigation de l'action d'un point de vérification (null = rester sur cet écran). */
fun preflightFixTarget(checkId: String): String? = when (checkId) {
    "video" -> Routes.VIDEO
    "track" -> Routes.ANALYSIS
    "pin" -> Routes.SETTINGS
    "storage" -> "storage_settings"
    "battery", "battery_optim" -> "battery_settings"
    // « link » : le QR et le code d'appairage sont sur cet écran, rien à naviguer.
    else -> null
}

/**
 * « Vérification avant spectacle » (v0.8) : affiche le résultat de [PreflightRules.evaluate]
 * avec les vraies données. Un point FAIL bloque le départ et son bouton mène à la correction ;
 * un WARN ne bloque pas ; tout OK : un seul appui sur « Démarrer le spectacle ».
 * L'écoute est déjà démarrée : [pairing] permet d'afficher QR et code d'appairage.
 */
@Composable
fun PreflightScreen(
    checks: List<PreflightCheck>,
    onFix: (PreflightCheck) -> Unit,
    onStart: () -> Unit,
    onBack: () -> Unit,
    pairing: PairingInfo? = null,
    qr: ((PairingInfo) -> Bitmap?)? = null,
) {
    val ready = PreflightRules.isShowReady(checks)
    ScreenScaffold("Vérification avant spectacle", onBack = onBack) {
        for (check in checks) {
            ElevatedCard(Modifier.fillMaxWidth().testTag("preflight-check-${check.id}")) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val (icon, color) = when (check.level) {
                        CheckLevel.OK -> Icons.Filled.CheckCircle to Color(0xFF2E7D32)
                        CheckLevel.WARN -> Icons.Filled.Warning to Color(0xFFB26A00)
                        CheckLevel.FAIL -> Icons.Filled.Error to Color(0xFFC62828)
                    }
                    Icon(icon, contentDescription = levelLabel(check.level), tint = color)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(check.title, style = MaterialTheme.typography.titleMedium)
                        Text(check.detail, style = MaterialTheme.typography.bodySmall)
                        check.action?.let { action ->
                            TextButton(
                                onClick = { onFix(check) },
                                modifier = Modifier.testTag("preflight-action-${check.id}"),
                            ) { Text(action) }
                        }
                    }
                }
            }
        }
        // La carte QR est sous la liste des points ; l'appelant la retire quand l'émetteur est connecté.
        if (pairing != null) {
            ElevatedCard(Modifier.fillMaxWidth().testTag("preflight-pairing")) {
                Column(
                    Modifier.fillMaxWidth().padding(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Relier le téléphone assistant", style = MaterialTheme.typography.titleMedium)
                    qr?.let { gen -> gen(pairing)?.let { bmp -> Image(bmp.asImageBitmap(), contentDescription = "QR d'appairage", modifier = Modifier.size(180.dp)) } }
                    Text(pairing.code.chunked(3).joinToString(" "), fontSize = 32.sp, fontFamily = FontFamily.Monospace)
                    Text("Sur l'émetteur : scannez le QR ou tapez ce code.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (!ready) {
            Text(
                "Un point bloquant doit être corrigé avant de lancer le spectacle.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Button(
            onClick = onStart,
            enabled = ready,
            modifier = Modifier.fillMaxWidth().height(56.dp).testTag("preflight-start"),
        ) { Text("Démarrer le spectacle") }
    }
}

fun levelLabel(level: CheckLevel): String = when (level) {
    CheckLevel.OK -> "OK"
    CheckLevel.WARN -> "À vérifier"
    CheckLevel.FAIL -> "Bloquant"
}
