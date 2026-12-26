package dev.bakizero.ledger

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What the server heard. It is only ever a suggestion: it becomes a draft or a question, never an entry. */
@Serializable
data class Reading(val transcript: String, val language: String? = null, val action: Action) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        fun parse(text: String): Reading = json.decodeFromString(text)
    }
}

@Serializable
sealed interface Action {
    @Serializable @SerialName("add_bill")
    data class AddBill(val amountPaise: Paise?, val title: String, val category: String, val paidBy: String?, val split: String, val people: List<String>) : Action
    @Serializable @SerialName("add_repayment")
    data class AddRepayment(val amountPaise: Paise?, val from: String?, val to: String?) : Action
    @Serializable @SerialName("ask_who_owes")
    data class AskWhoOwes(val person: String?, val problems: List<Problem> = emptyList()) : Action
    @Serializable @SerialName("ask_spending")
    data class AskSpending(val category: String?, val period: String) : Action
    @Serializable @SerialName("yes") data class Yes(val person: String? = null, val bill: String? = null, val problems: List<Problem> = emptyList()) : Action
    @Serializable @SerialName("no") data class No(val person: String? = null, val bill: String? = null, val problems: List<Problem> = emptyList()) : Action
    @Serializable @SerialName("unclear") data object Unclear : Action
}

@Serializable
data class Problem(val field: String, val detail: String)

/** Turns a heard name into a person in this flat, or null so that the user is asked. */
fun Ledger.personCalled(name: String?): String? = when {
    name == null -> null
    name.equals("me", ignoreCase = true) -> YOU
    else -> members.firstOrNull { it.name.equals(name, ignoreCase = true) }?.id
}

fun categoryOf(name: String?): Category? = Category.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }

fun Action.toDraft(ledger: Ledger, id: String, said: String): Draft? = when (this) {
    is Action.AddBill -> BillDraft(
        id = id,
        said = said,
        amount = amountPaise.typed(),
        title = title,
        category = categoryOf(category) ?: Category.OTHER,
        paidBy = ledger.personCalled(paidBy),
        people = when (split) {
            "everyone" -> setOf(YOU) + ledger.members.map { it.id }
            "only_me" -> setOf(YOU)
            else -> people.mapNotNull(ledger::personCalled).toSet()
        },
    )
    is Action.AddRepayment -> RepaymentDraft(id, said, amountPaise.typed(), ledger.personCalled(from), ledger.personCalled(to))
    else -> null
}

private fun Paise?.typed(): String = this?.let { rupees(it).removePrefix("₹").replace(",", "") } ?: ""
