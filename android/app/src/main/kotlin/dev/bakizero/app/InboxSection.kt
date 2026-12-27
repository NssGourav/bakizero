package dev.bakizero.app

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.bakizero.ledger.Direction
import dev.bakizero.ledger.Ledger
import dev.bakizero.ledger.Match
import dev.bakizero.ledger.Payment
import dev.bakizero.ledger.RepaymentDraft
import dev.bakizero.ledger.Source
import dev.bakizero.ledger.YOU
import dev.bakizero.ledger.rupees
import dev.bakizero.ledger.suggest
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Payments that were found but not confirmed yet, with the ones from the flat first. */
fun LazyListScope.inbox(records: Records, model: BakiViewModel) {
    val (flat, others) = records.inbox.waiting.map { it.payment }.partition(records.inbox::fromFlat)
    item(key = "find") { FindPayments(model, nothingWaiting = flat.isEmpty() && others.isEmpty()) }
    items(flat, key = { it.id }) { FoundRow(it, records.ledger) { model.check(it) } }
    if (others.isNotEmpty()) item(key = "others") {
        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Not matched to a roommate", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            if (others.size > 1) SkipAll(others, model)
        }
    }
    items(others, key = { it.id }) { FoundRow(it, records.ledger) { model.check(it) } }
}

@Composable
private fun FindPayments(model: BakiViewModel, nothingWaiting: Boolean) {
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(model::share) }
    var explaining by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 4.dp)) {
        Text("Payments to check", style = MaterialTheme.typography.titleMedium)
        if (nothingWaiting) Text(
            "Share a payment screenshot or a statement, and I'll match it to who owes you.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (model.alertsOn) Text("Watching for payment alerts", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Row(Modifier.padding(horizontal = 12.dp)) {
        TextButton(onClick = { pick.launch(arrayOf("image/*", "application/pdf")) }) { Text("Add a file") }
        if (!model.alertsOn) TextButton(onClick = { explaining = true }) { Text("Turn on alerts") }
    }
    if (explaining) TurnOnAlerts { explaining = false }
}

private val Moment = DateTimeFormatter.ofPattern("d MMM, h:mm a", Locale.ENGLISH)
private val Day = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

internal fun Payment.whenFound(): String = (if (timeKnown) Moment else Day).format(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()))

internal val Source.label: String
    get() = when (this) { Source.ALERT -> "payment alert"; Source.BANK_MESSAGE -> "bank message"; Source.SCREENSHOT -> "screenshot"; Source.STATEMENT -> "statement" }

@Composable
private fun FoundRow(payment: Payment, ledger: Ledger, onClick: () -> Unit) = LedgerLine {
    val came = payment.direction == Direction.IN
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = "Check this payment", onClick = onClick).heightIn(min = 72.dp).padding(start = 24.dp, end = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(top = 10.dp, bottom = 10.dp, end = 12.dp)) {
            Text(payment.who ?: "Name not shown", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            guess(payment, ledger)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            Text("${payment.whenFound()} · ${payment.source.label}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(Modifier.width(AmountColumn - 32.dp), horizontalAlignment = Alignment.End) {
            Text(rupees(payment.amount), textAlign = TextAlign.End, style = MaterialTheme.typography.titleLarge, maxLines = 1)
            Text(if (came) "came in" else "went out", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun guess(payment: Payment, ledger: Ledger): String? {
    val draft = payment.suggest(ledger, payment.id) as? RepaymentDraft ?: return null
    val person = (if (draft.to == YOU) draft.from else draft.to)?.let(ledger::name) ?: return null
    val bills = (draft.match(ledger) as? Match.Clear)?.towards?.keys.orEmpty().mapNotNull { id -> ledger.bills.firstOrNull { it.id == id }?.title }.distinct()
    return "Probably $person" + if (bills.isEmpty()) "" else ", for ${bills.joinToString(" and ")}"
}

@Composable
private fun SkipAll(others: List<Payment>, model: BakiViewModel) {
    var asking by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { asking = true }) { Text("Skip all") }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text("Skip ${others.size} payments?") },
        text = { Text("Use this for your own shopping and other payments that have nothing to do with the flat.") },
        confirmButton = { TextButton(onClick = { asking = false; model.skip(others) }) { Text("Skip them") } },
        dismissButton = { TextButton(onClick = { asking = false }) { Text("Keep") } },
    )
}

@Composable
private fun TurnOnAlerts(onDone: () -> Unit) {
    val context = LocalContext.current
    fun settings() {
        onDone()
        try { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } catch (_: ActivityNotFoundException) { context.startActivity(Intent(Settings.ACTION_SETTINGS)) }
    }
    val notify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { settings() }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("Watch for payment alerts?") },
        text = {
            Text(
                "Android will ask you to give BakiZero notification access. That covers every notification, but BakiZero only looks at PhonePe, Google Pay, Paytm, BHIM, SBI's apps and bank messages, and reads them on this phone.\n\n" +
                    "Some payments never send an alert, so keep adding screenshots or a statement too.\n\n" +
                    "If the switch is greyed out, open App info for BakiZero, tap the three dots, and choose Allow restricted settings.",
            )
        },
        confirmButton = { TextButton(onClick = { if (Build.VERSION.SDK_INT >= 33) notify.launch(Manifest.permission.POST_NOTIFICATIONS) else settings() }) { Text("Open settings") } },
        dismissButton = { TextButton(onClick = onDone) { Text("Not now") } },
    )
}

/** Asked for every file, because one yes to a receipt is not a yes to a bank statement. */
@Composable
fun SendFile(uri: Uri, model: BakiViewModel) {
    val context = LocalContext.current
    val file by produceState<SharedFile.About?>(null, uri) { value = null; value = SharedFile.about(context, uri) }
    val about = file ?: return
    AlertDialog(
        onDismissRequest = model::forgetShared,
        title = { Text(if (about.pdf) "Send this PDF to Sarvam AI?" else "Send this picture to Sarvam AI?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                about.name?.let { Text(it, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                Text("Sarvam AI reads the payments in it and keeps the file for up to 45 days. A bank statement shows all your payments, not only the ones from your flat.")
                Text("BakiZero asks this for every file. You check each payment before it goes in your book.")
            }
        },
        confirmButton = { TextButton(onClick = { model.readShared(uri) }) { Text("Send this file") } },
        dismissButton = { TextButton(onClick = model::forgetShared) { Text("Don't send") } },
    )
}
