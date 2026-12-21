package com.vals34.magic.ui.receiver

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.vals34.magic.link.ContentType
import com.vals34.magic.link.Prediction
import com.vals34.magic.link.PredictionRules
import com.vals34.magic.link.SlotContent
import com.vals34.magic.overlay.Cards
import com.vals34.magic.ui.components.CardPicker
import com.vals34.magic.ui.components.InfoCard
import com.vals34.magic.ui.components.ScreenScaffold
import kotlinx.coroutines.launch

/**
 * Mode solo (sans second téléphone) : saisir des prédictions, voir un aperçu immédiat sur une
 * vraie image de la vidéo (avec remplacement de marqueur réel), puis lancer le rendu complet
 * (lecture façon VLC ou préparation pour la Galerie).
 */
@Composable
fun ManualTestScreen(
    onApply: (Prediction) -> Unit,
    onBack: () -> Unit,
    hasBaseVideo: Boolean = true,
    hasAnalysis: Boolean = true,
    initialContents: Map<Int, SlotContent> = emptyMap(),
    onPreview: (suspend (Prediction) -> Bitmap?)? = null,
    onApplyForGallery: ((Prediction) -> Unit)? = null,
    onPickVideo: (() -> Unit)? = null,
    onAnalyze: (() -> Unit)? = null,
) {
    var slot by rememberSaveable { mutableStateOf(initialContents.keys.minOrNull() ?: 0) }
    var contents by remember { mutableStateOf(initialContents) }
    var mode by rememberSaveable(slot) { mutableStateOf(contents[slot]?.type ?: ContentType.CARD) }
    var error by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var previewing by remember { mutableStateOf(false) }
    var previewError by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val ready = hasBaseVideo && hasAnalysis

    fun put(type: ContentType, value: String) {
        val clean = when (type) {
            ContentType.CARD -> Cards.normalize(value)
            ContentType.TEXT -> value.filterNot { it.isISOControl() }
            ContentType.NUMBER -> value
        }
        contents = if (clean.isBlank()) contents - slot else contents + (slot to SlotContent(slot, type, clean))
        error = null
    }

    fun buildPrediction(): Prediction? {
        val normalized = contents.values.sortedBy { it.slot }.map { sc ->
            when (sc.type) {
                ContentType.NUMBER -> sc.copy(value = sc.value.trim().trimEnd('.', ','))
                ContentType.TEXT -> sc.copy(value = sc.value.filterNot { it.isISOControl() }.trim())
                ContentType.CARD -> sc.copy(value = Cards.normalize(sc.value))
            }
        }
        val p = Prediction(PredictionRules.newId(), normalized)
        val err = PredictionRules.validate(p)
        if (err != null) {
            error = "Choix refusé : $err"
            return null
        }
        error = null
        return p
    }

    ScreenScaffold("Mode solo", onBack = onBack) {
        if (!hasBaseVideo) {
            InfoCard {
                Text("Aucune vidéo préparée", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Importez ou filmez d'abord une vidéo avec vos marqueurs pour voir un aperçu et lancer le rendu en solo.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (onPickVideo != null) {
                    Button(onClick = onPickVideo, modifier = Modifier.fillMaxWidth().testTag("solo-pick-video")) {
                        Text("Choisir ou filmer une vidéo")
                    }
                }
            }
        } else if (!hasAnalysis) {
            InfoCard {
                Text("Vidéo non analysée", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Lancez l'analyse une seule fois pour détecter les marqueurs et activer l'aperçu comme le rendu solo.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (onAnalyze != null) {
                    Button(onClick = onAnalyze, modifier = Modifier.fillMaxWidth().testTag("solo-analyze")) {
                        Text("Lancer l'analyse")
                    }
                }
            }
        } else {
            Text(
                "Saisissez vos prédictions sans autre téléphone : prévisualisez le résultat sur une vraie image de votre vidéo, puis lancez le rendu complet.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (i in 0 until 4) {
                val c = contents[i]
                val tag = c?.let { if (it.type == ContentType.CARD) Cards.short(it.value) else it.value.take(8) }
                FilterChip(
                    selected = slot == i,
                    onClick = { slot = i },
                    label = { Text("${i + 1}" + (tag?.let { " · $it" } ?: "")) },
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = mode == ContentType.CARD, onClick = { mode = ContentType.CARD }, label = { Text("Carte") })
            FilterChip(selected = mode == ContentType.TEXT, onClick = { mode = ContentType.TEXT }, label = { Text("Texte") })
            FilterChip(selected = mode == ContentType.NUMBER, onClick = { mode = ContentType.NUMBER }, label = { Text("Nombre") })
        }
        val current = contents[slot]
        when (mode) {
            ContentType.CARD -> CardPicker(current?.value?.takeIf { current.type == ContentType.CARD }, { put(ContentType.CARD, it) }, target = 64.dp)
            ContentType.TEXT -> OutlinedTextField(
                value = current?.value?.takeIf { current.type == ContentType.TEXT }.orEmpty(),
                onValueChange = { put(ContentType.TEXT, it.take(40)) },
                label = { Text("Mot ou phrase courte") }, singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("manual-text"),
            )
            ContentType.NUMBER -> OutlinedTextField(
                value = current?.value?.takeIf { current.type == ContentType.NUMBER }.orEmpty(),
                onValueChange = { put(ContentType.NUMBER, it.filter { ch -> ch.isDigit() || ch == '-' || ch == ',' || ch == '.' }.take(12)) },
                label = { Text("Nombre") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth().testTag("manual-number"),
            )
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        if (onPreview != null) {
            OutlinedButton(
                onClick = {
                    val p = buildPrediction() ?: return@OutlinedButton
                    previewing = true
                    previewError = null
                    scope.launch {
                        val bmp = runCatching { onPreview(p) }.getOrNull()
                        previewing = false
                        if (bmp != null) {
                            preview = bmp
                        } else {
                            previewError = "Aperçu impossible : vérifiez que la vidéo est analysée et qu'au moins un marqueur a été détecté."
                        }
                    }
                },
                enabled = ready && contents.isNotEmpty() && !previewing,
                modifier = Modifier.fillMaxWidth().height(56.dp).testTag("solo-preview"),
            ) {
                Text(if (preview == null) "Voir un aperçu sur ma vidéo" else "Actualiser l'aperçu")
            }
            if (previewing) LinearProgressIndicator(Modifier.fillMaxWidth())
            previewError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            preview?.let { bmp ->
                InfoCard {
                    Text("Aperçu du résultat", style = MaterialTheme.typography.titleMedium)
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "Aperçu de la prédiction sur la vidéo",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(bmp.width.toFloat() / bmp.height.coerceAtLeast(1))
                            .clip(RoundedCornerShape(8.dp))
                            .testTag("solo-preview-image"),
                    )
                    Text(
                        "Image réelle de votre vidéo avec le même remplacement papier + encre que le rendu final.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        Button(
            onClick = { buildPrediction()?.let(onApply) },
            enabled = ready && contents.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().height(64.dp).testTag("manual-apply"),
        ) { Text("Rendre et lire la vidéo") }

        if (onApplyForGallery != null) {
            OutlinedButton(
                onClick = { buildPrediction()?.let(onApplyForGallery) },
                enabled = ready && contents.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().height(52.dp).testTag("solo-gallery"),
            ) { Text("Préparer pour la Galerie (spectacle)") }
        }
    }
}
