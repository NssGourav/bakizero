package dev.bakizero.ledger

/** What someone still owes on one bill. */
data class OpenShare(val bill: Bill, val debtor: String, val left: Paise)

sealed interface AddResult {
    data class Added(val ledger: Ledger) : AddResult
    /** The same entry was already saved, for example after a double tap or a retry. */
    data object AlreadyThere : AddResult
    data class Refused(val reason: Reason) : AddResult
}

enum class Reason {
    NAME_MISSING, NAME_TAKEN, UNKNOWN_PERSON, AMOUNT_NOT_POSITIVE, SHARES_DO_NOT_ADD_UP, SAME_PERSON,
    UNKNOWN_BILL, MORE_THAN_OWED, MORE_THAN_PAID, NOTHING_TO_UNDO, PERSON_IN_USE,
}

/** [confirmed] is false when the match is only a shared first name, which is a suggestion and not proof. */
data class Payer(val person: String, val confirmed: Boolean)

internal fun nameKey(name: String): String = name.lowercase().replace(Regex("[^\\p{L}\\p{M}0-9@]+"), " ").trim()

/** What to suggest when a repayment is reported. Nothing here changes the ledger. */
sealed interface Match {
    /** Only one sensible reading. [extra] is money beyond what was owed. */
    data class Clear(val towards: Map<String, Paise>, val extra: Paise) : Match
    /** Several bills could fit, so the user has to choose. */
    data class Ask(val options: List<OpenShare>) : Match
    data object NothingOwed : Match
}

/** An immutable view over the entries. Every balance is worked out from them, so there is no total to get out of step. */
class Ledger private constructor(val entries: List<Entry>) {
    private val undone: Set<String> = entries.filterIsInstance<Undo>().mapTo(HashSet()) { it.target }
    private val live: List<Entry> = entries.filter { it.id !in undone && it !is Undo }

    val members: List<MemberAdded> = live.filterIsInstance<MemberAdded>()
    val bills: List<Bill> = live.filterIsInstance<Bill>()
    val repayments: List<Repayment> = live.filterIsInstance<Repayment>()

    /** Names seen on payments, as confirmed by the user. The latest answer wins. */
    private val payers: Map<String, String> = live.filterIsInstance<PayerKnown>().associate { nameKey(it.name) to it.person }

    private val people: Set<String> = members.mapTo(linkedSetOf(YOU)) { it.id }
    private val billsById: Map<String, Bill> = bills.associateBy { it.id }

    fun name(person: String): String? = members.firstOrNull { it.id == person }?.name

    val knowsYourName: Boolean = YOU in payers.values

    fun isLive(entryId: String): Boolean = live.any { it.id == entryId }

    /** Who a name on a payment belongs to. A first name only counts when exactly one roommate has it. */
    fun payer(name: String?): Payer? {
        val key = nameKey(name ?: return null)
        payers[key]?.let { return Payer(it, confirmed = true) }
        val words = key.split(' ')
        return members.filter { nameKey(it.name).split(' ').first() in words }.singleOrNull()?.let { Payer(it.id, confirmed = false) }
    }

    fun add(entry: Entry): AddResult {
        entries.firstOrNull { it.id == entry.id }?.let {
            require(it == entry) { "Two different entries share the id ${entry.id}" }
            return AddResult.AlreadyThere
        }
        val problem = when (entry) {
            is MemberAdded -> checkMember(entry)
            is Bill -> checkBill(entry)
            is Repayment -> checkRepayment(entry)
            is PayerKnown -> if (entry.person !in people) Reason.UNKNOWN_PERSON else if (nameKey(entry.name).isEmpty()) Reason.NAME_MISSING else null
            is Undo -> checkUndo(entry)
        }
        return if (problem == null) AddResult.Added(Ledger(entries + entry)) else AddResult.Refused(problem)
    }

    /** What [debtor] still owes on [bill], after the repayments confirmed for it. */
    fun left(bill: Bill, debtor: String): Paise {
        if (debtor == bill.paidBy) return 0
        val repaid = repayments.filter { it.from == debtor && it.to == bill.paidBy }.sumOf { it.towards[bill.id] ?: 0 }
        return (bill.shares[debtor] ?: 0) - repaid
    }

    /** Bills on which [debtor] still owes [creditor], oldest first. */
    fun open(debtor: String, creditor: String): List<OpenShare> = bills
        .filter { it.paidBy == creditor }
        .map { OpenShare(it, debtor, left(it, debtor)) }
        .filter { it.left > 0 }
        .sortedBy { it.bill.at }

    /** Positive when [person] owes you, negative when you owe them. Includes money not tied to a bill. */
    fun balance(person: String): Paise = owed(person, YOU) - owed(YOU, person)

    private fun owed(debtor: String, creditor: String): Paise =
        bills.filter { it.paidBy == creditor }.sumOf { it.shares[debtor] ?: 0 } -
            repayments.filter { it.from == debtor && it.to == creditor }.sumOf { it.amount }

    /** Your own share of everything, whoever paid. Repayments never count, so nothing is counted twice. */
    fun spent(from: Long = Long.MIN_VALUE, until: Long = Long.MAX_VALUE, category: Category? = null): Paise = bills
        .filter { it.at in from..<until && (category == null || it.category == category) }
        .sumOf { it.shares[YOU] ?: 0 }

    /** Everything you paid, before anyone paid you back. This is the "spent" figure a UPI app shows. */
    fun paidOut(from: Long = Long.MIN_VALUE, until: Long = Long.MAX_VALUE): Paise =
        bills.filter { it.paidBy == YOU && it.at in from..<until }.sumOf { it.total } +
            repayments.filter { it.from == YOU && it.at in from..<until }.sumOf { it.amount }

    /** Money that left your account, less what roommates sent back. */
    fun netPaidOut(from: Long = Long.MIN_VALUE, until: Long = Long.MAX_VALUE): Paise =
        bills.filter { it.paidBy == YOU && it.at in from..<until }.sumOf { it.total } +
            repayments.filter { it.at in from..<until }.sumOf {
                when (YOU) { it.from -> it.amount; it.to -> -it.amount; else -> 0L }
            }

    /** Works out what a repayment is probably for, and says so when it cannot tell. */
    fun match(from: String, to: String, amount: Paise): Match {
        require(amount > 0) { "The amount must be more than zero" }
        val open = open(from, to)
        val owed = open.sumOf { it.left }
        return when {
            open.isEmpty() -> Match.NothingOwed
            amount >= owed -> Match.Clear(open.associate { it.bill.id to it.left }, extra = amount - owed)
            open.size == 1 -> Match.Clear(mapOf(open.single().bill.id to amount), extra = 0)
            else -> open.filter { it.left == amount }.let { exact ->
                if (exact.size == 1) Match.Clear(mapOf(exact.single().bill.id to amount), extra = 0)
                else Match.Ask(exact.ifEmpty { open })
            }
        }
    }

    /** Puts [amount] towards the bill the user chose, then any other open bills, oldest first. */
    fun allocate(from: String, to: String, amount: Paise, chosenBill: String?): Map<String, Paise> {
        var rest = amount
        return open(from, to).sortedByDescending { it.bill.id == chosenBill }.mapNotNull { share ->
            val part = minOf(rest, share.left)
            rest -= part
            if (part > 0) share.bill.id to part else null
        }.toMap()
    }

    private fun checkMember(e: MemberAdded): Reason? = when {
        e.name.isBlank() -> Reason.NAME_MISSING
        members.any { it.name.equals(e.name.trim(), ignoreCase = true) } -> Reason.NAME_TAKEN
        else -> null
    }

    private fun checkBill(e: Bill): Reason? = when {
        e.total <= 0 || e.shares.values.any { it <= 0 } -> Reason.AMOUNT_NOT_POSITIVE
        e.paidBy !in people || !people.containsAll(e.shares.keys) -> Reason.UNKNOWN_PERSON
        e.shares.values.sum() != e.total -> Reason.SHARES_DO_NOT_ADD_UP
        else -> null
    }

    private fun checkRepayment(e: Repayment): Reason? {
        if (e.amount <= 0 || e.towards.values.any { it <= 0 }) return Reason.AMOUNT_NOT_POSITIVE
        if (e.from !in people || e.to !in people) return Reason.UNKNOWN_PERSON
        if (e.from == e.to) return Reason.SAME_PERSON
        if (e.towards.values.sum() > e.amount) return Reason.MORE_THAN_PAID
        for ((billId, part) in e.towards) {
            val bill = billsById[billId]?.takeIf { it.paidBy == e.to } ?: return Reason.UNKNOWN_BILL
            if (part > left(bill, e.from)) return Reason.MORE_THAN_OWED
        }
        return null
    }

    private fun checkUndo(e: Undo): Reason? {
        val target = live.firstOrNull { it.id == e.target } ?: return Reason.NOTHING_TO_UNDO
        val inUse = target is MemberAdded && (
            bills.any { it.paidBy == target.id || target.id in it.shares } ||
                repayments.any { it.from == target.id || it.to == target.id }
            )
        return if (inUse) Reason.PERSON_IN_USE else null
    }

    companion object {
        val EMPTY = Ledger(emptyList())

        /** Rebuilds the ledger from saved entries, checking each one again. */
        fun replay(entries: List<Entry>): Ledger = entries.fold(EMPTY) { ledger, entry ->
            when (val result = ledger.add(entry)) {
                is AddResult.Added -> result.ledger
                AddResult.AlreadyThere -> ledger
                is AddResult.Refused -> error("Saved entry ${entry.id} is not valid: ${result.reason}")
            }
        }
    }
}
