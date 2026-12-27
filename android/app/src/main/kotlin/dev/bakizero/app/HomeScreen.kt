package dev.bakizero.app

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.bakizero.ledger.Bill
import dev.bakizero.ledger.BillDraft
import dev.bakizero.ledger.Entry
import dev.bakizero.ledger.Ledger
import dev.bakizero.ledger.Repayment
import dev.bakizero.ledger.RepaymentDraft
import dev.bakizero.ledger.YOU
import dev.bakizero.ledger.rupees
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Where the red margin rule sits, measured from the right edge of the page. */
internal val AmountColumn = 128.dp

@Composable
fun HomeScreen(records: Records, model: BakiViewModel) {
    val ledger = records.ledger
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        LazyColumn(Modifier.weight(1f)) {
            item { Totals(ledger) }
            inbox(records, model)
            item { Text("Your flat", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 24.dp, top = 20.dp, bottom = 4.dp)) }
            items(ledger.members, key = { it.id }) { PersonRow(it.name, ledger.balance(it.id)) }
            item { AddByHand(ledger, model) }
            val written = (ledger.bills + ledger.repayments).sortedByDescending { it.at }
            if (written.isNotEmpty()) item {
                Text("Written down", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 24.dp, top = 20.dp, bottom = 4.dp))
            }
            items(written, key = { it.id }) { EntryRow(it, ledger) { model.undo(it.id) } }
        }
        VoiceBar(model)
    }
    val payment = model.checking
    model.draft?.let {
        if (payment != null) PaymentSheet(payment, it, records, model)
        else DraftSheet(it, ledger, onChange = { next -> model.draft = next }, onSave = model::confirm, onClose = model::cancel)
    }
    model.shared?.let { SendFile(it, model) }
}

@Composable
private fun Totals(ledger: Ledger) {
    val balances = ledger.members.map { ledger.balance(it.id) }
    val owedToYou = balances.filter { it > 0 }.sum()
    val youOwe = -balances.filter { it < 0 }.sum()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 28.dp, bottom = 24.dp)) {
        Text(rupees(owedToYou), style = MaterialTheme.typography.displayLarge, color = if (owedToYou > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
        Text(
            when {
                owedToYou > 0 -> "still owed to you"
                youOwe > 0 -> "owed to you"
                ledger.bills.isEmpty() -> "owed to you. Add your first bill below."
                else -> "Baki zero. Everyone is square."
            },
            style = MaterialTheme.typography.titleMedium,
        )
        if (youOwe > 0) Text("You owe ${rupees(youOwe)}", style = MaterialTheme.typography.bodyLarge, color = muted)

        val month = remember { YearMonth.now() }
        val start = month.atDay(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val paid = ledger.paidOut(from = start)
        val spent = ledger.spent(from = start)
        if (paid > 0 || spent > 0) Column(Modifier.padding(top = 20.dp)) {
            Text("You really spent ${rupees(spent)} this month", style = MaterialTheme.typography.titleMedium)
            if (paid != spent) Text("${rupees(paid)} left your account", style = MaterialTheme.typography.bodyMedium, color = muted)
        }
    }
}

/** One line of the account book: names on the left of the red rule, money on the right. */
@Composable
internal fun LedgerLine(content: @Composable () -> Unit) {
    val rule = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
    val line = MaterialTheme.colorScheme.outlineVariant
    Box(
        Modifier.fillMaxWidth().drawBehind {
            val x = size.width - AmountColumn.toPx()
            for (gap in listOf(0f, 3.dp.toPx())) drawLine(rule, Offset(x + gap, 0f), Offset(x + gap, size.height), 1.dp.toPx())
            drawLine(line, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
        },
    ) { content() }
}

@Composable
private fun PersonRow(name: String, balance: Long) = LedgerLine {
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 24.dp, end = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
            Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                when { balance > 0 -> "owes you"; balance < 0 -> "you owe"; else -> "square" },
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            rupees(kotlin.math.abs(balance)), textAlign = TextAlign.End, style = MaterialTheme.typography.titleLarge, maxLines = 1,
            color = when { balance > 0 -> MaterialTheme.colorScheme.primary; balance == 0L -> MaterialTheme.colorScheme.onSurfaceVariant; else -> MaterialTheme.colorScheme.onSurface },
            modifier = Modifier.width(AmountColumn - 32.dp),
        )
    }
}

@Composable
private fun AddByHand(ledger: Ledger, model: BakiViewModel) = Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
    TextButton(onClick = { model.draft = BillDraft(BakiViewModel.newId(), people = setOf(YOU) + ledger.members.map { it.id }) }) { Text("Add a bill") }
    TextButton(onClick = { model.draft = RepaymentDraft(BakiViewModel.newId()) }) { Text("Add a repayment") }
}

private val DayFormat = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

@Composable
private fun EntryRow(entry: Entry, ledger: Ledger, onUndo: () -> Unit) {
    fun who(id: String) = if (id == YOU) "You" else ledger.name(id) ?: "Someone"
    val (title, detail) = when (entry) {
        is Bill -> entry.title to "${who(entry.paidBy)} paid ${rupees(entry.total)}" + when {
            entry.shares.keys == setOf(YOU) -> ", just for you"
            entry.shares.size == 1 -> ", for ${who(entry.shares.keys.single())}"
            else -> ", split ${entry.shares.size} ways"
        }
        is Repayment -> "${who(entry.from)} paid ${if (entry.to == YOU) "you" else who(entry.to)} back" to
            rupees(entry.amount) + (ledger.bills.filter { it.id in entry.towards }.joinToString { it.title }.takeIf { it.isNotEmpty() }?.let { " for $it" } ?: "")
        else -> return
    }
    val day = DayFormat.format(Instant.ofEpochMilli(entry.at).atZone(ZoneId.systemDefault()))
    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text("$detail · $day", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TextButton(onClick = onUndo) { Text("Undo") }
    }
}

/** Busy with something that a tap should stop. */
internal val Stage.busy: Boolean get() = this == Stage.Thinking || this == Stage.ReadingFile || this is Stage.Asking

/** Asks for the microphone the first time, then reports whether it can be used. */
@Composable
internal fun rememberMic(onAnswer: (Boolean) -> Unit): () -> Unit {
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission(), onAnswer)
    return {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) onAnswer(true)
        else permission.launch(Manifest.permission.RECORD_AUDIO)
    }
}

@Composable
private fun VoiceBar(model: BakiViewModel) {
    var typing by rememberSaveable { mutableStateOf(false) }
    var sentence by rememberSaveable { mutableStateOf("") }
    var refused by rememberSaveable { mutableStateOf(false) }
    val listen = rememberMic { granted ->
        refused = !granted
        @Suppress("MissingPermission") if (granted) model.listen() else typing = true
    }
    val stage = model.stage

    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).navigationBarsPadding().imePadding().padding(horizontal = 24.dp, vertical = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }) {
                val muted = MaterialTheme.colorScheme.onSurfaceVariant
                when (stage) {
                    Stage.Idle -> {
                        Text(if (refused) "The microphone is off" else "Tap and say it", style = MaterialTheme.typography.titleMedium)
                        Text(if (refused) "Allow it in Android settings, or type below." else "“Rahul ne 300 bhej diye”", style = MaterialTheme.typography.bodyMedium, color = muted)
                    }
                    Stage.Listening -> {
                        Text("Listening", style = MaterialTheme.typography.titleMedium)
                        Text("Tap again when you're done", style = MaterialTheme.typography.bodyMedium, color = muted)
                    }
                    is Stage.Asking -> Text(stage.question, style = MaterialTheme.typography.titleMedium)
                    Stage.Thinking -> Text("Working it out…", style = MaterialTheme.typography.titleMedium)
                    Stage.ReadingFile -> Text("Reading the payments…", style = MaterialTheme.typography.titleMedium)
                    is Stage.Reply -> {
                        stage.said?.let { Text("“$it”", style = MaterialTheme.typography.bodyMedium, color = muted) }
                        Text(stage.text, style = MaterialTheme.typography.titleMedium)
                    }
                    is Stage.Trouble -> Text(stage.text, style = MaterialTheme.typography.bodyLarge)
                }
            }
            MicButton(stage) {
                when {
                    stage == Stage.Listening -> model.stopListening()
                    stage.busy -> model.cancel()
                    else -> listen()
                }
            }
        }
        if (typing) {
            val send = { if (sentence.isNotBlank()) { model.type(sentence); sentence = "" } }
            OutlinedTextField(
                value = sentence, onValueChange = { sentence = it.take(300) }, singleLine = true,
                placeholder = { Text("Type a sentence") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { send() }),
                trailingIcon = { TextButton(onClick = send, enabled = sentence.isNotBlank()) { Text("Send") } },
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            )
        } else TextButton(onClick = { typing = true }, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text("Type instead") }
    }
}

@Composable
internal fun MicButton(stage: Stage, onClick: () -> Unit) {
    val listening = stage == Stage.Listening
    val pulse = if (!listening) 1f else rememberInfiniteTransition(label = "listening")
        .animateFloat(1f, 1.08f, infiniteRepeatable(tween(600), RepeatMode.Reverse), label = "pulse").value
    val label = when { listening -> "Stop"; stage.busy -> "Cancel"; else -> "Speak" }
    Box(
        Modifier.scale(pulse).size(68.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary)
            .clickable(onClickLabel = label, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (listening || stage.busy) Box(Modifier.size(22.dp).background(MaterialTheme.colorScheme.onPrimary, MaterialTheme.shapes.extraSmall).semantics { }) 
        else Icon(painterResource(R.drawable.ic_mic), contentDescription = label, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(32.dp))
    }
}
