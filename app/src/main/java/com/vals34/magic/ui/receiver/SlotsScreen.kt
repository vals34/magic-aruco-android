package com.vals34.magic.ui.receiver

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vals34.magic.data.QualitySummary
import com.vals34.magic.data.SlotConfig
import com.vals34.magic.link.ContentType
import com.vals34.magic.overlay.Cards
import com.vals34.magic.ui.components.CardPicker
import com.vals34.magic.ui.components.InfoCard
import com.vals34.magic.ui.components.MarkerGrid
import com.vals34.magic.ui.components.ScreenScaffold
import com.vals34.magic.ui.components.StatusLine
import com.vals34.magic.ui.components.gradeColor
import com.vals34.magic.ui.components.gradeLabel
import com.vals34.magic.ui.theme.Handwriting
import com.vals34.magic.vision.MarkerSheet

@Composable
fun SlotsScreen(
    slots: List<SlotConfig>,
    summary: QualitySummary?,
    bits: (Int) -> Array<BooleanArray>?,
    cardFace: (String) -> ImageBitmap?,
    onUpdate: (SlotConfig) -> Unit,
    onBack: () -> Unit,
    onSolo: (() -> Unit)? = null,
) {
    ScreenScaffold("Prédictions", onBack = onBack) {
        Text("Jusqu'à 4 emplacements, un par marqueur. Le contenu par défaut sert si l'émetteur n'envoie rien pour cet emplacement.", style = MaterialTheme.typography.bodyMedium)
        for (s in slots) SlotCard(s, summary, bits, cardFace, onUpdate)
        if (onSolo != null) {
            Button(onClick = onSolo, modifier = Modifier.fillMaxWidth().testTag("slots-solo")) {
                Text("Aperçu et test en mode solo")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SlotCard(
    s: SlotConfig,
    summary: QualitySummary?,
    bits: (Int) -> Array<BooleanArray>?,
    cardFace: (String) -> ImageBitmap?,
    onUpdate: (SlotConfig) -> Unit,
) {
    var picking by remember { mutableStateOf(false) }
    InfoCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Emplacement ${s.slot + 1}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Switch(checked = s.enabled, onCheckedChange = { onUpdate(s.copy(enabled = it)) })
        }
        if (!s.enabled) return@InfoCard
        Text("Marqueur", style = MaterialTheme.typography.labelLarge)
        Text(
            if (s.markerId == s.slot) "Marqueur de cet emplacement : ${com.vals34.magic.markerLabel(s.slot)}"
            else "Marqueur choisi : ${com.vals34.magic.markerLabel(s.markerId)} (au lieu de ${com.vals34.magic.markerLabel(s.slot)} pour l'emplacement ${s.slot + 1}). Sur la télécommande : bouton ${s.slot + 1}.",
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.testTag("slot-marker-${s.slot}"),
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (id in MarkerSheet.DEFAULT_IDS) {
                FilterChip(
                    selected = s.markerId == id,
                    onClick = { onUpdate(s.copy(markerId = id)) },
                    label = { Text("${id + 1}") },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .semantics { contentDescription = com.vals34.magic.markerLabel(id) }
                        .testTag("slot-${s.slot}-marker-${id + 1}"),
                )
            }
        }
        if (summary != null) {
            val q = summary.forMarker(s.markerId)
            StatusLine(gradeColor(q.grade), "Analyse : ${gradeLabel(q.grade)} (vu sur ${(q.detectedRatio * 100).toInt()} %)")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = s.type == ContentType.TEXT, onClick = { onUpdate(s.copy(type = ContentType.TEXT, defaultValue = "")) }, label = { Text("Texte") })
            FilterChip(selected = s.type == ContentType.CARD, onClick = { onUpdate(s.copy(type = ContentType.CARD, defaultValue = "")) }, label = { Text("Carte") })
            FilterChip(selected = s.type == ContentType.NUMBER, onClick = { onUpdate(s.copy(type = ContentType.NUMBER, defaultValue = "")) }, label = { Text("Nombre") })
        }
        when (s.type) {
            ContentType.CARD -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (Cards.isValid(s.defaultValue)) "Par défaut : ${Cards.frenchName(s.defaultValue)}" else "Pas de carte par défaut",
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { picking = !picking }) { Text(if (picking) "Fermer" else "Choisir") }
                }
                if (picking) CardPicker(s.defaultValue, { onUpdate(s.copy(defaultValue = it)); picking = false }, target = 48.dp)
            }
            else -> OutlinedTextField(
                value = s.defaultValue,
                onValueChange = { onUpdate(s.copy(defaultValue = it.take(40))) },
                label = { Text(if (s.type == ContentType.NUMBER) "Nombre par défaut" else "Texte par défaut") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Text("Taille ${"%.2f".format(s.scale)}", style = MaterialTheme.typography.labelLarge)
        Slider(value = s.scale, onValueChange = { onUpdate(s.copy(scale = it)) }, valueRange = 0.8f..3f)
        Text("Décalage horizontal ${"%.2f".format(s.dx)}", style = MaterialTheme.typography.labelLarge)
        Slider(value = s.dx, onValueChange = { onUpdate(s.copy(dx = it)) }, valueRange = -2f..2f)
        Text("Décalage vertical ${"%.2f".format(s.dy)}", style = MaterialTheme.typography.labelLarge)
        Slider(value = s.dy, onValueChange = { onUpdate(s.copy(dy = it)) }, valueRange = -2f..2f)
        SlotPreview(s, bits(s.markerId), cardFace)
    }
}

/**
 * Aperçu : marqueur imprimé (avec sa marge) et, par-dessus, la zone que l'overlay recouvrira
 * (marqueur + marge × taille, décalée). Le rendu final est fait par :render.
 */
@Composable
private fun SlotPreview(s: SlotConfig, bits: Array<BooleanArray>?, cardFace: (String) -> ImageBitmap?) {
    val side = 64.dp // côté du carré noir dans l'aperçu
    val cover = side * (1f + 2 * MarkerSheet.QUIET_ZONE_RATIO) * s.scale
    Box(Modifier.fillMaxWidth().padding(top = 4.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.size(260.dp).background(Color(0xFF6D5B4B)), contentAlignment = Alignment.Center) {
            MarkerGrid(bits, Modifier.size(side * 1.5f))
            Box(
                Modifier.offset(x = side * s.dx, y = side * s.dy).size(cover).alpha(0.92f)
                    .background(Color(0xFFF5F5F0)).border(1.dp, MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center,
            ) {
                val face = if (s.type == ContentType.CARD && Cards.isValid(s.defaultValue)) cardFace(Cards.normalize(s.defaultValue)) else null
                if (face != null) {
                    Image(face, contentDescription = Cards.frenchName(s.defaultValue), contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                } else {
                    Text(
                        s.defaultValue.ifBlank { if (s.type == ContentType.CARD) "?" else "Votre texte" },
                        fontFamily = Handwriting, fontSize = 30.sp, color = Color(0xFF1A1A1A), textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
    Text("Aperçu : le papier clair recouvre le marqueur et sa marge blanche.", style = MaterialTheme.typography.bodySmall)
}
