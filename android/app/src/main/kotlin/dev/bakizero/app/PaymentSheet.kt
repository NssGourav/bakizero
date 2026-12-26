package dev.bakizero.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.bakizero.ledger.Bill
import dev.bakizero.ledger.BillDraft
import dev.bakizero.ledger.Direction
import dev.bakizero.ledger.Draft
import dev.bakizero.ledger.Ledger
import dev.bakizero.ledger.Match
import dev.bakizero.ledger.Payment
import dev.bakizero.ledger.Phrases
import dev.bakizero.ledger.Repayment
import dev.bakizero.ledger.RepaymentDraft
import dev.bakizero.ledger.Source
import dev.bakizero.ledger.YOU
import dev.bakizero.ledger.rupees

/** One found payment and one question. Nothing goes in the book until the user says yes. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PaymentSheet(payment: Payment, draft: Draft, records: Records, model: BakiViewModel) {
    val ledger = records.ledger
    var different by rememberSaveable(payment.id) { mutableStateOf(false) }
    val repeat = records.inbox.maybeRepeat(payment).takeIf { !different }
    val written = records.inbox.maybeWritten(payment).takeIf { !different }

    ModalBottomSheet(onDismissRequest = model::cancel, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).imePadding().navigationBarsPadding().padding(start = 24.dp, end = 24.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            val muted = MaterialTheme.colorScheme.onSurfaceVariant
            when {
                written != null -> Same(
                    "Is this already in your book?",
                    "You wrote down ${rupees(payment.amount)}${(written as? Repayment)?.let { " with ${ledger.name(if (it.from == YOU) it.to else it.from)}" } ?: (written as? Bill)?.let { " for ${it.title}" } ?: ""}. " +
                        "This ${payment.source.label} is from ${payment.whenFound()}.",
                    onSame = { model.alreadyWritten(payment, written) }, onDifferent = { different = true },
                )
                repeat != null -> Same(
                    "Is this the same payment?",
                    "You already have ${rupees(repeat.amount)}${repeat.who?.let { " from $it" } ?: ""}, found in a ${repeat.source.label}, ${repeat.whenFound()}. This ${payment.source.label} is from ${payment.whenFound()}.",
                    onSame = { model.skip(listOf(payment)) }, onDifferent = { different = true },
                )
                records.inbox.mightBeTheirs(payment) -> {
                    Text("Whose receipt is this?", style = MaterialTheme.typography.headlineSmall)
                    Text("It shows ${rupees(payment.amount)} paid${payment.who?.let { " to $it" } ?: ""}.", style = MaterialTheme.typography.bodyLarge)
                    TwoChoices(
                        "A roommate's, they paid me", { model.whose(payment, theirs = true) },
                        "Mine, I paid this", { model.whose(payment, theirs = false) },
                    )
                }
                else -> {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(Phrases(hindi = false).ask(payment, draft, ledger), style = MaterialTheme.typography.headlineSmall)
                        Text(
                            listOfNotNull(payment.who?.let { "Shown as $it" }, payment.note?.let { "“$it”" }, "${payment.whenFound()}, from a ${payment.source.label}").joinToString(" · "),
                            style = MaterialTheme.typography.bodyMedium, color = muted,
                        )
                    }
                    if (draft is RepaymentDraft && payment.direction == Direction.IN) VoiceAnswer(model)
                    if (payment.direction == Direction.OUT) Choices("What was it?") {
                        FilterChip(selected = draft is BillDraft, onClick = { model.draft = asBill(payment, draft) }, label = { Text("Something you bought") })
                        FilterChip(selected = draft is RepaymentDraft, onClick = { model.draft = asRepayment(payment, draft) }, label = { Text("Paying a roommate back") })
                    }
                    when (draft) {
                        is BillDraft -> BillFields(draft, ledger) { model.draft = it }
                        is RepaymentDraft -> WhoAndWhat(payment, draft, ledger) { model.draft = it }
                    }
                    if (payment.source == Source.SCREENSHOT) TextButton(onClick = { model.whose(payment, theirs = payment.theirs != true) }, contentPadding = PaddingValues(0.dp)) {
                        Text(if (payment.direction == Direction.IN) "This was money I paid" else "This was money I got")
                    }
                    val entry = draft.toEntry(ledger, payment.at)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TextButton(onClick = { model.skip(listOf(payment)) }, modifier = Modifier.heightIn(min = 52.dp)) { Text("Skip") }
                        Button(onClick = { entry?.let { model.confirm(it, aloud = false) } }, enabled = entry != null, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) { Text("Save") }
                    }
                }
            }
        }
    }
}

private fun typed(payment: Payment) = rupees(payment.amount).removePrefix("₹").replace(",", "")

private fun asBill(payment: Payment, now: Draft): Draft =
    now as? BillDraft ?: BillDraft(now.id, amount = typed(payment), title = (payment.note ?: payment.who.orEmpty()).take(40), paidBy = YOU, people = setOf(YOU))

private fun asRepayment(payment: Payment, now: Draft): Draft = now as? RepaymentDraft ?: RepaymentDraft(now.id, amount = typed(payment), from = YOU, to = null)

@Composable
private fun Same(title: String, detail: String, onSame: () -> Unit, onDifferent: () -> Unit) {
    Text(title, style = MaterialTheme.typography.headlineSmall)
    Text(detail, style = MaterialTheme.typography.bodyLarge)
    TwoChoices("Yes, count it once", onSame, "No, it's a different payment", onDifferent)
}

@Composable
private fun TwoChoices(first: String, onFirst: () -> Unit, second: String, onSecond: () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Button(onClick = onFirst, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(first) }
    OutlinedButton(onClick = onSecond, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(second) }
}

@Composable
private fun VoiceAnswer(model: BakiViewModel) {
    var refused by rememberSaveable { mutableStateOf(false) }
    val ask = rememberMic { granted ->
        refused = !granted
        @Suppress("MissingPermission") if (granted) model.askAloud()
    }
    val stage = model.stage
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        MicButton(stage) {
            when {
                stage == Stage.Listening -> model.stopListening()
                stage.busy -> model.stopAsking()
                else -> ask()
            }
        }
        Column(Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }) {
            val muted = MaterialTheme.colorScheme.onSurfaceVariant
            when (stage) {
                is Stage.Asking -> Text(stage.question, style = MaterialTheme.typography.titleMedium)
                Stage.Listening -> {
                    Text("Listening", style = MaterialTheme.typography.titleMedium)
                    Text("Say “haan” or “nahi”, then tap again", style = MaterialTheme.typography.bodyMedium, color = muted)
                }
                Stage.Thinking, Stage.ReadingFile -> Text("Working it out…", style = MaterialTheme.typography.titleMedium)
                is Stage.Trouble -> Text(stage.text, style = MaterialTheme.typography.bodyLarge)
                Stage.Idle, is Stage.Reply -> {
                    Text(if (refused) "The microphone is off" else "Answer by voice", style = MaterialTheme.typography.titleMedium)
                    Text(if (refused) "Allow it in Android settings, or tap Save." else "I'll ask you aloud first", style = MaterialTheme.typography.bodyMedium, color = muted)
                }
            }
        }
    }
}

@Composable
private fun WhoAndWhat(payment: Payment, draft: RepaymentDraft, ledger: Ledger, onChange: (Draft) -> Unit) {
    val came = payment.direction == Direction.IN
    val person = if (came) draft.from else draft.to
    val label = if (came) "Who sent it" else "Who got it"
    Choices(if (person == null) "$label (choose)" else label, highlight = person == null) {
        ledger.members.forEach {
            FilterChip(selected = it.id == person, label = { Text(it.name) }, onClick = {
                onChange(if (came) draft.copy(from = it.id, chosenBill = null) else draft.copy(to = it.id, chosenBill = null))
            })
        }
    }
    val open = if (person == null) emptyList() else ledger.open(draft.from!!, draft.to!!)
    val match = draft.match(ledger)
    val chosen = (draft.toEntry(ledger, payment.at) as? Repayment)?.towards?.keys.orEmpty()
    if (open.size > 1) Choices(if (match is Match.Ask && draft.chosenBill == null) "Which bill is it for? (choose)" else "For", highlight = match is Match.Ask && draft.chosenBill == null) {
        open.forEach { FilterChip(selected = it.bill.id in chosen, onClick = { onChange(draft.copy(chosenBill = it.bill.id)) }, label = { Text("${it.bill.title}, ${rupees(it.left)} due") }) }
    }
    if (match is Match.Clear && match.extra > 0) Note("That is ${rupees(match.extra)} more than was owed. The extra is kept as money to give back.")
    if (match == Match.NothingOwed) Note("Nothing was owed here, so this is kept as money to give back.")
    val name = person?.let(ledger::name)
    if (payment.who != null && name != null && ledger.payer(payment.who)?.takeIf { it.confirmed }?.person != person) Note("Saving remembers that “${payment.who}” is $name.")
}
