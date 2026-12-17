package com.vals34.magic.communication

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Telephony
import android.util.Log
import com.vals34.magic.MagicApplication
import com.vals34.magic.data.Role

/**
 * Canal de secours SMS (format compact de :link, ex. « MA1 0:C:QH 1:T:Paris »).
 * Liste blanche d'expéditeurs reprise de la 0.5.1 (vide = tous acceptés).
 * La prédiction est confiée au ShowEngine, qui la persiste avant de lancer le rendu.
 */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)) return
        val app = context.applicationContext as? MagicApplication ?: return
        val settings = app.deps.settings.settings.value
        if (settings.role != Role.RECEIVER) return
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        if (messages.isEmpty()) return

        val origin = messages.first().originatingAddress?.filter { it.isDigit() || it == '+' }.orEmpty()
        if (!SmsAllowlist.accepts(settings.smsAllowlist, origin)) {
            Log.i(TAG, "SMS ignoré (expéditeur hors liste)")
            return
        }
        val body = messages.joinToString(separator = "") { it.messageBody ?: "" }
        // Signature HMAC (secret d'appairage) + fenêtre de temps + anti-rejeu : voir :link deliverFromSms.
        val prediction = app.deps.deliverSms(body) ?: run {
            Log.i(TAG, "SMS ignoré (non signé, périmé ou déjà reçu)")
            return
        }
        app.deps.engine.submit(prediction)
    }

    companion object { private const val TAG = "SmsReceiver" }
}

object SmsAllowlist {
    fun parse(raw: String): Set<String> =
        raw.split(',').map { it.filter { ch -> ch.isDigit() || ch == '+' } }.filter { it.isNotEmpty() }.toSet()

    fun accepts(raw: String, origin: String): Boolean = parse(raw).let { it.isEmpty() || origin in it }
}
