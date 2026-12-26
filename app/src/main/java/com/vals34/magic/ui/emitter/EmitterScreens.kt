package com.vals34.magic.ui.emitter

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vals34.magic.link.ContentType
import com.vals34.magic.link.LinkState
import com.vals34.magic.link.ReceiverStatus
import com.vals34.magic.markerLabel
import com.vals34.magic.overlay.Cards
import com.vals34.magic.show.ErrorReport
import com.vals34.magic.ui.components.CardPicker
import com.vals34.magic.ui.components.StatusLine
import com.vals34.magic.ui.theme.LocalStatusColors
import com.vals34.magic.ui.theme.StatusColors

@Composable
fun EmitterConnectScreen(
    ui: EmitterUi,
    onScan: () -> Unit,
    onCode: (String) -> Unit,
    onSettings: () -> Unit,
    onSolo: (() -> Unit)? = null,
) {
    var code by rememberSaveable { mutableStateOf("") }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.padding(24.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Émetteur", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, contentDescription = "Réglages") }
            }
            Text("Les deux téléphones doivent être sur le même Wi-Fi (ou le partage de connexion de l'un d'eux).", style = MaterialTheme.typography.bodyMedium)
            Button(onClick = onScan, enabled = !ui.connecting, modifier = Modifier.fillMaxWidth().height(64.dp)) { Text("Scanner le QR du récepteur") }
            Text("ou", modifier = Modifier.align(Alignment.CenterHorizontally))
            OutlinedTextField(
                value = code,
                onValueChange = { code = it.filter(Char::isDigit).take(6) },
                label = { Text("Code à 6 chiffres") },
                singleLine = true,
                textStyle = MaterialTheme.typography.headlineSmall,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                modifier = Modifier.fillMaxWidth().testTag("code"),
            )
            OutlinedButton(onClick = { onCode(code) }, enabled = code.length == 6 && !ui.connecting, modifier = Modifier.fillMaxWidth().height(56.dp)) { Text("Se connecter") }
            if (ui.connecting) LinearProgressIndicator(Modifier.fillMaxWidth())
            ui.connectError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (onSolo != null) {
                Spacer(Modifier.height(4.dp))
                TextButton(onClick = onSolo, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Text("Utiliser en mode solo sur ce téléphone")
                }
            }
        }
    }
}

/** Couleur d'état selon le registre courant (`LocalStatusColors`) : discrétion en Dim, turquoise en Operator. */
fun receiverLine(ui: EmitterUi, status: StatusColors): Pair<androidx.compose.ui.graphics.Color, String> = when {
    !ui.connected -> status.danger to ((ui.link as? LinkState.Failed)?.reason ?: "Récepteur déconnecté")
    ui.delivery == Delivery.SENDING -> status.warning to "Envoi…"
    ui.delivery == Delivery.FAILED -> status.danger to "Échec de l'envoi : ${ui.deliveryError ?: ""}"
    else -> when (val r = ui.receiver) {
        is ReceiverStatus.Rendering -> status.warning to "Reçu · préparation…"
        ReceiverStatus.Ready -> status.ok to "Prêt : la vidéo peut être lancée"
        ReceiverStatus.Playing -> status.ok to "En lecture"
        is ReceiverStatus.Error -> status.danger to "Erreur du récepteur : ${EmitterViewModel.explainReceiverError(r.message)}"
        ReceiverStatus.Idle, null -> if (ui.delivery == Delivery.RECEIVED) status.ok to "Reçu par le récepteur" else status.ok to "Connecté, en attente du choix"
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EmitterInputScreen(
    ui: EmitterUi,
    onSlot: (Int) -> Unit,
    onCard: (String) -> Unit,
    onText: (String) -> Unit,
    onNumber: (String) -> Unit,
    onSend: () -> Unit,
    onReplay: () -> Unit,
    onReset: () -> Unit,
    onSettings: () -> Unit,
    dim: Boolean,
    onCancelAutoSend: () -> Unit = {},
) {
    var mode by rememberSaveable(ui.selectedSlot) { mutableStateOf(ui.contents[ui.selectedSlot]?.type ?: ContentType.CARD) }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val (color, text) = receiverLine(ui, LocalStatusColors.current)
                StatusLine(color, text, Modifier.weight(1f))
                IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, contentDescription = "Réglages") }
            }
            if (ui.receiver is ReceiverStatus.Rendering) {
                LinearProgressIndicator(progress = { (ui.receiver as ReceiverStatus.Rendering).fraction }, modifier = Modifier.fillMaxWidth())
                ui.eta?.let { eta ->
                    Text(eta, style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag("emitter-eta"))
                }
            }
            ui.autoSendRemainingMs?.let { ms ->
                val seconds = ((ms + 999) / 1000).coerceAtLeast(1)
                val only = ui.contents.values.singleOrNull()
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth().testTag("auto-send-panel"),
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Envoi automatique dans $seconds s", style = MaterialTheme.typography.titleLarge)
                        only?.let { sc ->
                            Text(
                                if (sc.type == ContentType.CARD && Cards.isValid(sc.value)) Cards.frenchName(sc.value) else label(sc.type, sc.value),
                                style = MaterialTheme.typography.headlineSmall,
                            )
                        }
                        Button(
                            onClick = onCancelAutoSend,
                            modifier = Modifier.fillMaxWidth().height(72.dp).testTag("auto-send-cancel"),
                        ) { Text("Annuler", fontSize = 22.sp) }
                    }
                }
            }
            (ui.receiver as? ReceiverStatus.Error)?.let { err ->
                val clipboard = LocalClipboardManager.current
                var copied by remember(err) { mutableStateOf(false) }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth().testTag("emitter-error-panel"),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Le téléphone de show n'a pas pu préparer la vidéo", style = MaterialTheme.typography.titleSmall)
                        Text(
                            EmitterViewModel.explainReceiverError(err.message),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.testTag("emitter-error-cause"),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = onReplay,
                                enabled = ui.lastSent != null && ui.connected,
                                modifier = Modifier.testTag("emitter-retry"),
                            ) { Text("Relancer") }
                            TextButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(emitterErrorReportText(err)))
                                    copied = true
                                },
                                modifier = Modifier.testTag("emitter-copy-report"),
                            ) { Text(if (copied) "Rapport copié" else "Copier le rapport") }
                        }
                    }
                }
            }
            Text("Marqueur", style = MaterialTheme.typography.labelLarge)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (i in 0 until 4) {
                    val c = ui.contents[i]
                    val valueLabel = c?.let { sc ->
                        if (sc.type == ContentType.CARD && Cards.isValid(sc.value)) Cards.frenchName(sc.value) else label(sc.type, sc.value)
                    }
                    FilterChip(
                        selected = ui.selectedSlot == i, onClick = { onSlot(i) },
                        label = { Text("${i + 1}" + (c?.let { " · " + label(it.type, it.value) } ?: "")) },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics {
                                contentDescription = markerLabel(i) + (valueLabel?.let { ", $it" } ?: "")
                            }
                            .testTag("emitter-slot-${i + 1}"),
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = mode == ContentType.CARD, onClick = { mode = ContentType.CARD }, label = { Text("Carte") })
                FilterChip(selected = mode == ContentType.TEXT, onClick = { mode = ContentType.TEXT }, label = { Text("Texte") })
                FilterChip(selected = mode == ContentType.NUMBER, onClick = { mode = ContentType.NUMBER }, label = { Text("Nombre") })
            }
            val current = ui.contents[ui.selectedSlot]
            when (mode) {
                ContentType.CARD -> CardPicker(current?.value?.takeIf { current.type == ContentType.CARD }, onCard, target = 64.dp, dimRed = dim)
                ContentType.TEXT -> OutlinedTextField(
                    value = current?.value?.takeIf { current.type == ContentType.TEXT }.orEmpty(), onValueChange = onText,
                    label = { Text("Mot ou phrase courte") }, singleLine = true, textStyle = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.fillMaxWidth(),
                )
                ContentType.NUMBER -> OutlinedTextField(
                    value = current?.value?.takeIf { current.type == ContentType.NUMBER }.orEmpty(), onValueChange = onNumber,
                    label = { Text("Nombre") }, singleLine = true, textStyle = MaterialTheme.typography.headlineSmall,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(4.dp))
            Button(onClick = onSend, enabled = ui.canSend, modifier = Modifier.fillMaxWidth().height(72.dp).testTag("send")) {
                Text("Envoyer", fontSize = 22.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = onReplay, enabled = ui.lastSent != null && ui.connected, modifier = Modifier.weight(1f).height(56.dp)) { Text("Rejouer") }
                OutlinedButton(onClick = onReset, modifier = Modifier.weight(1f).height(56.dp)) { Text("Remettre à zéro") }
            }
        }
    }
}

private fun label(type: ContentType, value: String) = when (type) {
    ContentType.CARD -> Cards.short(value)
    else -> value.take(8)
}

/**
 * Texte copié par « Copier le rapport » sur une erreur du récepteur. Même quand le rapport est
 * vide (ancien récepteur 0.7.0), le texte passe par [ErrorReport.sanitize] (IP, téléphone,
 * chemins, noms de fichiers masqués).
 */
fun emitterErrorReportText(err: ReceiverStatus.Error): String =
    ErrorReport.sanitize(err.report.ifBlank { EmitterViewModel.explainReceiverError(err.message) })
