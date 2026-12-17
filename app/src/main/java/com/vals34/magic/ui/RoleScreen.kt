package com.vals34.magic.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.vals34.magic.data.Role

@Composable
fun RoleScreen(onPick: (Role) -> Unit) {
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Magic ArUco", style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.primary)
            Text("Quel rôle pour ce téléphone ? Vous pourrez changer dans les réglages.", style = MaterialTheme.typography.bodyLarge)
            RoleCard(
                "Récepteur",
                "Le téléphone qui montre la vidéo. Il imprime les marqueurs, filme la vidéo de base, puis affiche la prédiction reçue.",
            ) { onPick(Role.RECEIVER) }
            RoleCard(
                "Émetteur",
                "Le téléphone discret. Il envoie le choix du spectateur (carte, mot, nombre) au récepteur.",
            ) { onPick(Role.EMITTER) }
        }
    }
}

@Composable
private fun RoleCard(title: String, text: String, onClick: () -> Unit) {
    ElevatedCard(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
