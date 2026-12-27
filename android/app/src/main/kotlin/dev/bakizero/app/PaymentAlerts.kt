package dev.bakizero.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import dev.bakizero.ledger.Alert
import dev.bakizero.ledger.AlertReader
import dev.bakizero.ledger.Payment
import dev.bakizero.ledger.Phrases
import dev.bakizero.ledger.Source
import dev.bakizero.ledger.rupees
import dev.bakizero.ledger.suggest
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Watches for payment alerts, once the user has turned this on in Android settings.
 * Android hands over every notification, so the sender is checked first and all others are dropped unread.
 * Alerts are read on the phone and never sent anywhere.
 */
class PaymentAlerts : NotificationListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onListenerConnected() { activeNotifications?.forEach(::handle) }

    override fun onListenerDisconnected() = requestRebind(ComponentName(this, PaymentAlerts::class.java))

    override fun onNotificationPosted(sbn: StatusBarNotification) = handle(sbn)

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    private fun handle(sbn: StatusBarNotification) {
        val source = when {
            sbn.packageName in PAYMENT_APPS || (BuildConfig.DEBUG && sbn.packageName == PRETEND) -> Source.ALERT
            sbn.packageName == Telephony.Sms.getDefaultSmsPackage(this) -> Source.BANK_MESSAGE
            else -> return
        }
        val notification = sbn.notification
        if (notification.flags and (Notification.FLAG_GROUP_SUMMARY or Notification.FLAG_ONGOING_EVENT) != 0) return
        val extras = notification.extras
        val title = extras.text(Notification.EXTRA_TITLE)
        val message = extras.latestMessage()
        val body = message?.text("text") ?: extras.text(Notification.EXTRA_BIG_TEXT).ifEmpty { extras.text(Notification.EXTRA_TEXT) }
        val alert = (if (source == Source.ALERT) AlertReader.fromPaymentApp(title, body) else AlertReader.fromMessage(title, body)) ?: return
        // The message's own time stays the same when an app posts the same alert again.
        val at = message?.getLong("time")?.takeIf { it > 0 } ?: notification.`when`.takeIf { it > 0 } ?: sbn.postTime
        scope.launch { receive(alert.toPayment(source, at, sbn.key)) }
    }

    private suspend fun receive(payment: Payment) {
        if (book.load().ledger.members.isEmpty()) return
        if (book.receive(listOf(payment)).fresh.isEmpty()) return
        val now = book.load()
        val fresh = now.inbox.waiting.firstOrNull { it.payment.id == payment.id }?.payment ?: return
        if (now.inbox.maybeRepeat(fresh) == null) tell(fresh, Phrases(hindi = false).ask(fresh, fresh.suggest(now.ledger, fresh.id), now.ledger))
    }

    private fun tell(payment: Payment, question: String) {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Payments to check", NotificationManager.IMPORTANCE_DEFAULT))
        val open = Intent(this, MainActivity::class.java).putExtra(MainActivity.PAYMENT, payment.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val tap = PendingIntent.getActivity(this, payment.id.hashCode(), open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notice = Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_zero).setContentTitle("${rupees(payment.amount)} to check")
            .setContentText(question).setStyle(Notification.BigTextStyle().bigText(question)).setContentIntent(tap)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true).build()
        manager.notify(payment.id, 1, notice)
    }

    private fun Alert.toPayment(source: Source, at: Long, key: String) =
        Payment(idOf("$key|$at|$amount|$direction"), direction, amount, who, note = null, reference, at, timeKnown = true, source)

    private fun idOf(text: String) = "alert-" + MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).take(12).joinToString("") { "%02x".format(it) }

    private fun Bundle.text(key: String) = getCharSequence(key)?.toString().orEmpty()

    @Suppress("DEPRECATION")
    private fun Bundle.latestMessage(): Bundle? = getParcelableArray(Notification.EXTRA_MESSAGES)?.lastOrNull() as? Bundle

    companion object {
        private const val CHANNEL = "payments"
        /** Debug builds also accept `adb shell cmd notification post`, to practise without real money. */
        private const val PRETEND = "com.android.shell"
        private val PAYMENT_APPS = setOf(
            "com.phonepe.app", "com.google.android.apps.nbu.paisa.user", "net.one97.paytm", "in.org.npci.upiapp",
            // YONO SBI and BHIM SBI Pay.
            "com.sbi.lotusintouch", "com.sbi.upi",
        )

        fun isOn(context: Context): Boolean = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
            .orEmpty().split(':').any { ComponentName.unflattenFromString(it)?.packageName == context.packageName }

        fun forget(context: Context, paymentId: String) = context.getSystemService(NotificationManager::class.java).cancel(paymentId, 1)
    }
}
