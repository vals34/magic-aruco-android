package com.vals34.magic.communication

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Telephony
import android.util.Log
import com.vals34.magic.MagicApplication

/**
 * Réception SMS de la prédiction. Canal de secours quand le réseau local
 * n'est pas disponible. Le corps est validé par [PredictionParser] ; les SMS
 * hors protocole sont ignorés. Une liste blanche d'expéditeurs peut être
 * configurée (vide = tous acceptés, à resserrer en usage réel).
 */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)) return
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        if (messages.isEmpty()) return

        val origin = messages.first().originatingAddress?.filter { it.isDigit() || it == '+' }.orEmpty()
        val allowlist = senderAllowlist(context)
        if (allowlist.isNotEmpty() && origin !in allowlist) {
            Log.i(TAG, "SMS ignoré (expéditeur hors liste)")
            return
        }

        val body = messages.joinToString(separator = "") { it.messageBody ?: "" }
        val app = context.applicationContext as? MagicApplication ?: return
        when (val result = app.predictionReceiver.applyPrediction(body)) {
            is PredictionReceiver.ApplyResult.Accepted -> Log.i(TAG, "prédiction SMS slot=${result.slot.index}")
            is PredictionReceiver.ApplyResult.Rejected -> Log.i(TAG, "SMS ignoré (protocole)")
        }
    }

    private fun senderAllowlist(context: Context): Set<String> {
        // TODO: persister la liste blanche (réglages). Vide par défaut.
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_ALLOWLIST, "")
            .orEmpty()
        return raw.split(',')
            .map { it.filter { ch -> ch.isDigit() || ch == '+' } }
            .filter { it.isNotEmpty() }
            .toSet()
    }

    companion object {
        private const val TAG = "SmsReceiver"
        const val PREFS = "magic_sms"
        const val KEY_ALLOWLIST = "sender_allowlist"
    }
}
