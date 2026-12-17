package com.vals34.magic.ui.receiver

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vals34.magic.link.LinkState
import com.vals34.magic.link.PairingInfo
import com.vals34.magic.show.ShowState
import java.io.File

/**
 * Mode show. Écran neutre (noir) tant que rien n'est prêt ; l'appairage n'est visible
 * qu'avant la connexion de l'émetteur. Quand le rendu est fini, [player] affiche
 * result.mp4 en plein écran (jamais la vidéo de base : ShowState.Ready ne porte que le résultat).
 */
@Composable
fun ShowScreen(
    ui: ShowUi,
    qr: (PairingInfo) -> Bitmap?,
    onReset: () -> Unit,
    onRetry: () -> Unit,
    onExit: () -> Unit,
    player: @Composable (File) -> Unit,
) {
    val show = ui.show
    if (show is ShowState.Ready) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            player(show.video)
        }
        return
    }
    Box(Modifier.fillMaxSize().background(Color.Black).padding(20.dp)) {
        val connected = ui.link is LinkState.Connected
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
        }
        // Indicateur discret en bas : visible pour le magicien, anodin pour le public.
        Row(Modifier.align(Alignment.BottomStart), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val dim = Color(0xFF5A5A5A)
            Text(
                when (show) {
                    ShowState.Waiting -> if (connected) "•" else ""
                    is ShowState.Rendering -> "${(show.fraction * 100).toInt()}"
                    is ShowState.Failed -> "!"
                    is ShowState.Ready -> ""
                },
                color = dim, fontSize = 14.sp,
            )
        }
        if (show is ShowState.Failed) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Le rendu a échoué", color = Color.White, style = MaterialTheme.typography.titleMedium)
                Text(show.message, color = Color(0xFFBDBDBD))
                Button(onClick = onRetry) { Text("Réessayer") }
                OutlinedButton(onClick = onReset) { Text("Annuler la prédiction") }
            }
        }
        TextButton(onClick = onExit, modifier = Modifier.align(Alignment.TopEnd)) { Text("Quitter", color = Color(0xFF444444)) }
    }
}
