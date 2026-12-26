package com.vals34.magic.ui.receiver

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vals34.magic.link.LinkState
import com.vals34.magic.link.PairingInfo
import com.vals34.magic.show.ShowState
import java.io.File

/** Texte d'état discret du mode show (null = rien à afficher). */
fun showStatusLabel(show: ShowState, connected: Boolean): String? = when (show) {
    ShowState.Waiting -> if (connected) "• En attente · émetteur connecté" else "• En attente de l'émetteur"
    is ShowState.Rendering -> "• Préparation…"
    // Échec : rien ne doit trahir le problème côté public, même texte neutre que l'attente.
    is ShowState.Failed -> "• En attente"
    is ShowState.Ready -> null
}

/**
 * Mode show. Écran neutre (noir) tant que rien n'est prêt ; l'appairage n'est visible
 * qu'avant la connexion de l'émetteur. Une fois l'émetteur connecté, un petit texte gris
 * en bas à gauche (« • En attente · émetteur connecté ») montre au magicien que l'appli
 * tourne ; un tap sur l'écran noir affiche ou masque le détail (état, code d'appairage,
 * accès au test sans émetteur). Quand le rendu est fini, [player] affiche
 * result.mp4 en plein écran (jamais la vidéo de base : ShowState.Ready ne porte que le résultat).
 */
@Composable
fun ShowScreen(
    ui: ShowUi,
    qr: (PairingInfo) -> Bitmap?,
    onReset: () -> Unit,
    onRetry: () -> Unit,
    onExit: () -> Unit,
    onManualTest: (() -> Unit)? = null,
    player: @Composable (File) -> Unit,
) {
    val show = ui.show
    if (show is ShowState.Ready) {
        Box(Modifier.fillMaxSize().background(Color.Black).testTag("show-player")) {
            player(show.video)
        }
        return
    }
    var details by remember { mutableStateOf(false) }
    val connected = ui.link is LinkState.Connected
    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { details = !details }
            .padding(20.dp),
    ) {
        if (!connected) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("Appairage", style = MaterialTheme.typography.titleLarge, color = Color.White)
                val pairing = ui.pairing
                when {
                    pairing != null -> {
                        val bmp = qr(pairing)
                        if (bmp != null) Image(bmp.asImageBitmap(), contentDescription = "QR d'appairage", modifier = Modifier.size(220.dp))
                        Text(pairing.code.chunked(3).joinToString(" "), fontSize = 44.sp, fontFamily = FontFamily.Monospace, color = Color.White)
                        Text("Sur l'émetteur : scannez le QR ou tapez ce code.", color = Color(0xFFBDBDBD))
                        Text("${pairing.host}:${pairing.port}", color = Color(0xFF757575), style = MaterialTheme.typography.bodySmall)
                    }
                    ui.linkError != null -> Text(ui.linkError, color = MaterialTheme.colorScheme.error)
                    else -> Text("Ouverture de l'écoute…", color = Color(0xFFBDBDBD))
                }
            }
        } else if (details) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val dim = Color(0xFF8A8A8A)
                Text(
                    when (show) {
                        is ShowState.Rendering -> "Prédiction reçue · préparation de la vidéo…"
                        is ShowState.Failed -> "La préparation de la vidéo n'a pas abouti."
                        else -> "Émetteur connecté · en attente d'une prédiction"
                    },
                    color = dim,
                )
                if (show is ShowState.Failed) {
                    Text(show.message, color = dim, modifier = Modifier.testTag("show-failed-detail"))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = onRetry, modifier = Modifier.testTag("show-retry")) {
                            Text("Réessayer", color = dim)
                        }
                        TextButton(onClick = onReset, modifier = Modifier.testTag("show-cancel")) {
                            Text("Annuler", color = dim)
                        }
                    }
                }
                ui.pairing?.let { Text("Code d'appairage : ${it.code.chunked(3).joinToString(" ")}", color = dim, fontFamily = FontFamily.Monospace) }
                if (onManualTest != null && show is ShowState.Waiting) {
                    TextButton(onClick = onManualTest, modifier = Modifier.testTag("show-manual")) { Text("Test sans émetteur", color = dim) }
                }
                Text("Touchez l'écran pour masquer.", color = Color(0xFF555555), style = MaterialTheme.typography.bodySmall)
            }
        }
        // Indicateur discret en bas : visible pour le magicien, anodin pour le public.
        Row(Modifier.align(Alignment.BottomStart), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            showStatusLabel(show, connected)?.let {
                Text(it, color = Color(0xFF6E6E6E), fontSize = 13.sp, modifier = Modifier.testTag("show-status"))
            }
        }
        TextButton(onClick = onExit, modifier = Modifier.align(Alignment.TopEnd)) { Text("Quitter", color = Color(0xFF444444)) }
    }
}
