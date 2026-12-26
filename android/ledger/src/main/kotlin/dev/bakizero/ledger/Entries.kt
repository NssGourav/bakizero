package dev.bakizero.ledger

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** All money is whole paise. There is no floating point anywhere in the ledger. */
typealias Paise = Long

const val YOU = "you"

@Serializable
enum class Category { GROCERIES, RENT, ELECTRICITY, WIFI, FOOD, TRANSPORT, HOUSEHOLD, SHOPPING, SUBSCRIPTIONS, OTHER }

/**
 * One confirmed fact. Entries are never edited or deleted: a mistake is fixed by adding [Undo].
 * [id] is made once, when the user is asked to confirm, so saving the same confirmation twice has no effect.
 */
@Serializable
sealed interface Entry {
    val id: String
    val at: Long
}

@Serializable
@SerialName("member")
data class MemberAdded(override val id: String, override val at: Long, val name: String) : Entry

/** [shares] says what each person used. A personal expense is a bill you paid with only your own share. */
@Serializable
@SerialName("bill")
data class Bill(
    override val id: String,
    override val at: Long,
    val title: String,
    val category: Category,
    val paidBy: String,
    val total: Paise,
    val shares: Map<String, Paise>,
) : Entry

/** Money that already moved outside the app. [towards] is what the user confirmed it was for. */
@Serializable
@SerialName("repayment")
data class Repayment(
    override val id: String,
    override val at: Long,
    val from: String,
    val to: String,
    val amount: Paise,
    val towards: Map<String, Paise> = emptyMap(),
) : Entry

/** The user confirmed that payments showing [name] come from this [person]. */
@Serializable
@SerialName("payer")
data class PayerKnown(override val id: String, override val at: Long, val name: String, val person: String) : Entry

@Serializable
@SerialName("undo")
data class Undo(override val id: String, override val at: Long, val target: String) : Entry
