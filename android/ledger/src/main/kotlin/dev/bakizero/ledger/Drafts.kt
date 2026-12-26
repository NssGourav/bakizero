package dev.bakizero.ledger

/** Something the user is about to confirm. The same drafts are filled in by voice or by hand. */
sealed interface Draft {
    val id: String
    val said: String?
    /** The finished entry, or null while something is still missing. */
    fun toEntry(ledger: Ledger, now: Long): Entry?
}

data class BillDraft(
    override val id: String,
    override val said: String? = null,
    val amount: String = "",
    val title: String = "",
    val category: Category = Category.OTHER,
    val paidBy: String? = YOU,
    val people: Set<String> = emptySet(),
) : Draft {
    override fun toEntry(ledger: Ledger, now: Long): Entry? {
        val total = parseRupees(amount) ?: return null
        val payer = paidBy ?: return null
        if (people.isEmpty() || total < people.size) return null
        // The payer comes first, so any spare paisa falls on them and not on a roommate.
        val order = people.sortedByDescending { it == payer }
        return Bill(id, now, title.trim().ifEmpty { category.label }, category, payer, total, Split.equal(total, order))
    }
}

data class RepaymentDraft(
    override val id: String,
    override val said: String? = null,
    val amount: String = "",
    val from: String? = null,
    val to: String? = YOU,
    val chosenBill: String? = null,
) : Draft {
    fun match(ledger: Ledger): Match? {
        val paid = parseRupees(amount) ?: return null
        if (from == null || to == null || from == to) return null
        return ledger.match(from, to, paid)
    }

    override fun toEntry(ledger: Ledger, now: Long): Entry? {
        val match = match(ledger) ?: return null
        val paid = parseRupees(amount) ?: return null
        val chosen = chosenBill?.takeIf { id -> ledger.open(from!!, to!!).any { it.bill.id == id } }
        val towards = when {
            chosen != null -> ledger.allocate(from!!, to!!, paid, chosen)
            match is Match.Clear -> match.towards
            match is Match.Ask -> return null
            else -> emptyMap()
        }
        return Repayment(id, now, from!!, to!!, paid, towards)
    }
}

val Category.label: String
    get() = if (this == Category.WIFI) "Wi-Fi" else name.lowercase().replaceFirstChar(Char::uppercase)
