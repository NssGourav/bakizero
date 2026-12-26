package dev.bakizero.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.bakizero.ledger.Bill
import dev.bakizero.ledger.BillDraft
import dev.bakizero.ledger.Category
import dev.bakizero.ledger.Draft
import dev.bakizero.ledger.Entry
import dev.bakizero.ledger.Ledger
import dev.bakizero.ledger.Match
import dev.bakizero.ledger.RepaymentDraft
import dev.bakizero.ledger.YOU
import dev.bakizero.ledger.label
import dev.bakizero.ledger.parseRupees
import dev.bakizero.ledger.rupees

/** Nothing is written in the book until Save is pressed here. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DraftSheet(draft: Draft, ledger: Ledger, onChange: (Draft) -> Unit, onSave: (Entry) -> Unit, onClose: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).imePadding().navigationBarsPadding().padding(start = 24.dp, end = 24.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                when { draft.said != null -> "Is this right?"; draft is BillDraft -> "Add a bill"; else -> "Add a repayment" },
                style = MaterialTheme.typography.headlineSmall,
            )
            draft.said?.let { Text("“$it”", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            when (draft) {
                is BillDraft -> BillFields(draft, ledger, onChange)
                is RepaymentDraft -> RepaymentFields(draft, ledger, onChange)
            }
            val entry = draft.toEntry(ledger, BakiViewModel.now())
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(onClick = onClose, modifier = Modifier.heightIn(min = 52.dp)) { Text("Cancel") }
                Button(onClick = { entry?.let(onSave) }, enabled = entry != null, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) { Text("Save") }
            }
        }
    }
}

@Composable
internal fun BillFields(draft: BillDraft, ledger: Ledger, onChange: (Draft) -> Unit) {
    AmountField(draft.amount) { onChange(draft.copy(amount = it)) }
    OutlinedTextField(
        value = draft.title, onValueChange = { onChange(draft.copy(title = it.take(40))) }, label = { Text("What for") }, singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences), modifier = Modifier.fillMaxWidth(),
    )
    People("Paid by", ledger, setOfNotNull(draft.paidBy), missing = draft.paidBy == null) { onChange(draft.copy(paidBy = it)) }
    People("Shared by", ledger, draft.people, missing = draft.people.isEmpty()) {
        onChange(draft.copy(people = if (it in draft.people) draft.people - it else draft.people + it))
    }
    (draft.toEntry(ledger, 0) as? Bill)?.takeIf { it.shares.size > 1 }?.let { bill ->
        val shares = bill.shares.values
        Text(if (shares.distinct().size == 1) "${rupees(shares.first())} each" else "About ${rupees(shares.min())} each", style = MaterialTheme.typography.titleMedium)
    }
    Choices("Category") {
        Category.entries.forEach { FilterChip(selected = it == draft.category, onClick = { onChange(draft.copy(category = it)) }, label = { Text(it.label) }) }
    }
}

@Composable
private fun RepaymentFields(draft: RepaymentDraft, ledger: Ledger, onChange: (Draft) -> Unit) {
    AmountField(draft.amount) { onChange(draft.copy(amount = it, chosenBill = null)) }
    People("Who paid", ledger, setOfNotNull(draft.from), missing = draft.from == null) {
        onChange(draft.copy(from = it, to = if (it != YOU && draft.to == it) YOU else draft.to.takeIf { to -> to != it }, chosenBill = null))
    }
    People("Who got it", ledger, setOfNotNull(draft.to), missing = draft.to == null) {
        onChange(draft.copy(to = it, from = draft.from.takeIf { from -> from != it }, chosenBill = null))
    }
    fun title(id: String) = ledger.bills.first { it.id == id }.title
    when (val match = draft.match(ledger)) {
        null -> Unit
        is Match.Clear -> {
            Text("For ${match.towards.keys.joinToString { title(it) }}", style = MaterialTheme.typography.titleMedium)
            if (match.extra > 0) Note("That is ${rupees(match.extra)} more than was owed. The extra is kept as money to give back.")
        }
        Match.NothingOwed -> Note("Nothing was owed here, so this is kept as money to give back.")
        is Match.Ask -> Choices("Which bill is it for?") {
            match.options.forEach { option ->
                FilterChip(
                    selected = option.bill.id == draft.chosenBill,
                    onClick = { onChange(draft.copy(chosenBill = option.bill.id)) },
                    label = { Text("${option.bill.title}, ${rupees(option.left)} due") },
                )
            }
        }
    }
}

@Composable
private fun AmountField(value: String, onChange: (String) -> Unit) {
    val wrong = value.isNotEmpty() && parseRupees(value) == null
    OutlinedTextField(
        value = value, onValueChange = { typed -> onChange(typed.filter { it.isDigit() || it == '.' }.take(12)) },
        label = { Text("Amount") }, prefix = { Text("₹") }, singleLine = true, isError = wrong,
        supportingText = if (wrong) ({ Text("Enter an amount like 300 or 33.50") }) else null,
        textStyle = MaterialTheme.typography.titleLarge,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun People(label: String, ledger: Ledger, chosen: Set<String>, missing: Boolean, onPick: (String) -> Unit) =
    Choices(if (missing) "$label (choose)" else label, highlight = missing) {
        FilterChip(selected = YOU in chosen, onClick = { onPick(YOU) }, label = { Text("You") })
        ledger.members.forEach { FilterChip(selected = it.id in chosen, onClick = { onPick(it.id) }, label = { Text(it.name) }) }
    }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Choices(label: String, highlight: Boolean = false, chips: @Composable () -> Unit) = Column {
    Text(label, style = MaterialTheme.typography.bodyMedium, color = if (highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { chips() }
}

@Composable
internal fun Note(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
