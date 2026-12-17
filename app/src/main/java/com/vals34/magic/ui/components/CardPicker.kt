package com.vals34.magic.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vals34.magic.overlay.Cards

/**
 * Sélecteur de carte en 2 taps : la couleur (4 gros boutons) puis la valeur (13 boutons).
 * Grandes cibles tactiles pour une saisie à l'aveugle ou presque.
 */
@Composable
fun CardPicker(selected: String?, onPick: (String) -> Unit, modifier: Modifier = Modifier, target: Dp = 64.dp, dimRed: Boolean = false) {
    var suit by rememberSaveable { mutableStateOf(selected?.takeIf(Cards::isValid)?.let(Cards::suit) ?: "S") }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            for (s in Cards.SUITS) {
                val red = s == "H" || s == "D"
                val color = if (red) (if (dimRed) Color(0xFF8A4A4A) else Color(0xFFE53935)) else MaterialTheme.colorScheme.onSurface
                val label = Cards.SUIT_SYMBOL.getValue(s)
                if (s == suit) {
                    FilledTonalButton(onClick = { suit = s }, modifier = Modifier.weight(1f).height(target), contentPadding = PaddingValues(0.dp)) { Text(label, fontSize = 28.sp, color = color) }
                } else {
                    OutlinedButton(onClick = { suit = s }, modifier = Modifier.weight(1f).height(target), contentPadding = PaddingValues(0.dp)) { Text(label, fontSize = 28.sp, color = color) }
                }
            }
        }
        Cards.RANKS.chunked(5).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                for (r in row) {
                    val code = r + suit
                    val name = Cards.frenchName(code)
                    val isSel = selected != null && Cards.isValid(selected) && Cards.normalize(selected) == code
                    val mod = Modifier.weight(1f).height(target).semantics { contentDescription = name }
                    if (isSel) {
                        FilledTonalButton(onClick = { onPick(code) }, modifier = mod, contentPadding = PaddingValues(0.dp)) { Text(r, fontSize = 22.sp, maxLines = 1) }
                    } else {
                        OutlinedButton(onClick = { onPick(code) }, modifier = mod, contentPadding = PaddingValues(0.dp)) { Text(r, fontSize = 22.sp, maxLines = 1) }
                    }
                }
                repeat(5 - row.size) { androidx.compose.foundation.layout.Spacer(Modifier.weight(1f)) }
            }
        }
    }
}
