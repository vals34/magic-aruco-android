package com.vals34.magic.communication

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony

/**
 * Réception SMS de la prédiction. Canal de secours quand le réseau local
 * n'est pas disponible (scène, salle isolée, etc.).
 *
 * TODO: filtrer l'expéditeur (liste blanche), partager l'instance de
 * [PredictionReceiver] (injection / singleton applicatif), ignorer les SMS hors protocole.
 */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        val body = messages.joinToString(separator = "") { it.messageBody ?: "" }
        // TODO: PredictionReceiver.applyPrediction(body)
        if (body.isBlank()) return
    }
}
