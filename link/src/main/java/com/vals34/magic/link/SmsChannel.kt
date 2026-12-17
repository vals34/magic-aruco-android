package com.vals34.magic.link

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Telephony
import android.telephony.SmsManager

/**
 * SMS de secours, côté Android. Le format et la signature sont dans [SmsFormat] (testés sur JVM).
 *
 * Politique Google Play : SEND_SMS / RECEIVE_SMS sont des permissions « restreintes », réservées
 * aux applis SMS par défaut ou à des exceptions déclarées. :link ne les déclare donc PAS : l'app
 * les ajoute seulement dans une variante hors Play (APK GitHub). Sans SEND_SMS, [send] ouvre
 * l'appli SMS avec le message pré-rempli (ACTION_SENDTO, aucune permission). Sans RECEIVE_SMS,
 * le récepteur ne peut pas lire le SMS tout seul : le magicien peut coller le texte reçu.
 */
object SmsChannel {
    sealed interface SendResult {
        data object SentDirectly : SendResult
        data object OpenedSmsApp : SendResult
        data class Failed(val reason: String) : SendResult
    }

    data class IncomingSms(val sender: String, val body: String)

    fun canSendDirectly(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED &&
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)

    @SuppressLint("MissingPermission") // vérifiée à l'exécution par canSendDirectly ; déclarée par l'app hors Play.
    fun send(context: Context, phoneNumber: String, body: String): SendResult {
        if (canSendDirectly(context)) {
            return try {
                val manager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    context.getSystemService(SmsManager::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    SmsManager.getDefault()
                }
                manager.sendMultipartTextMessage(phoneNumber, null, manager.divideMessage(body), null, null)
                SendResult.SentDirectly
            } catch (e: Exception) {
                SendResult.Failed(e.message ?: "envoi SMS impossible")
            }
        }
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(phoneNumber)))
            .putExtra("sms_body", body)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            SendResult.OpenedSmsApp
        } catch (_: ActivityNotFoundException) {
            SendResult.Failed("aucune appli SMS")
        }
    }

    /** À appeler depuis le BroadcastReceiver SMS_RECEIVED de l'app (repris de SmsReceiver 0.5.1). */
    fun readIncoming(intent: Intent): IncomingSms? {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return null
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return null
        if (messages.isEmpty()) return null
        val origin = messages.first().originatingAddress?.filter { it.isDigit() || it == '+' }.orEmpty()
        return IncomingSms(origin, messages.joinToString("") { it.messageBody ?: "" })
    }

    /** Liste blanche d'expéditeurs (vide = tous), comme SmsReceiver 0.5.1. */
    fun isAllowed(sender: String, allowlist: Set<String>): Boolean {
        if (allowlist.isEmpty()) return true
        val norm = sender.filter { it.isDigit() || it == '+' }
        return allowlist.any { it.filter { ch -> ch.isDigit() || ch == '+' } == norm }
    }
}
