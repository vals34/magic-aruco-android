package com.vals34.magic.ui.receiver

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.vals34.magic.link.ContentType
import com.vals34.magic.link.Prediction
import com.vals34.magic.link.PredictionRules
import com.vals34.magic.link.SlotContent
import com.vals34.magic.overlay.Cards
import com.vals34.magic.ui.components.CardPicker
import com.vals34.magic.ui.components.ScreenScaffold

/**
 * Mode test du téléphone de show : le magicien saisit lui-même la prédiction (mêmes choix que
 * l'émetteur : emplacement, Carte / Texte / Nombre, valeur), sans l'émetteur.
 * [onApply] reçoit une prédiction validée, confiée au même ShowEngine qu'une prédiction reçue.
 */
@Composable
fun ManualTestScreen(
    onApply: (Prediction) -> Unit,
    onBack: () -> Unit,
) {
    var slot by rememberSaveable { mutableStateOf(0) }
    var mode by rememberSaveable(slot) { mutableStateOf(ContentType.CARD) }
    val contents = remember { mutableStateMapOf<Int, SlotContent>() }
    var error by remember { mutableStateOf<String?>(null) }

    fun put(type: ContentType, value: String) {
        if (value.isBlank()) contents.remove(slot) else contents[slot] = SlotContent(slot, type, value)
        error = null
    }

    ScreenScaffold("Test sans émetteur", onBack = onBack) {
        Text(
            "Saisissez la prédiction comme sur l'émetteur, puis lancez le test : la vidéo est préparée " +
                "exactement comme si le choix venait de l'émetteur. Ensuite le mode show s'ouvre.",
            style = MaterialTheme.typography.bodyMedium,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (i in 0 until 4) {
                val c = contents[i]
                FilterChip(
                    selected = slot == i, onClick = { slot = i },
                    label = {
                        Text("${i + 1}" + (c?.let { " · " + if (it.type == ContentType.CARD) Cards.short(it.value) else it.value.take(8) } ?: ""))
                    },
                    modifier = Modifier.testTag("manual-slot-$i"),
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
        Button(
            onClick = {
                val p = Prediction(PredictionRules.newId(), contents.values.sortedBy { it.slot })
                val err = PredictionRules.validate(p)
                if (err != null) error = "Choix refusé : $err" else onApply(p)
            },
            enabled = contents.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().height(64.dp).testTag("manual-apply"),
        ) { Text("Lancer le test") }
    }
}
