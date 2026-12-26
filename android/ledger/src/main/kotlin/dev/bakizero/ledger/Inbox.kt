package dev.bakizero.ledger

import java.security.MessageDigest
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.abs
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable enum class Direction { IN, OUT }
@Serializable enum class Source { ALERT, BANK_MESSAGE, SCREENSHOT, STATEMENT }
@Serializable enum class PaymentState { NEW, SAVED, IGNORED }

/**
 * A payment that was seen somewhere. It is evidence, not a fact in the ledger: nothing changes until the user confirms it.
 * [timeKnown] is false when only the day is known, or when [at] is just when it was found.
 */
@Serializable
data class Payment(
    val id: String,
    val direction: Direction,
    val amount: Paise,
    val who: String?,
    val note: String?,
    val reference: String?,
    val at: Long,
    val timeKnown: Boolean,
    val source: Source,
    /** Whose receipt or statement it is, if that was shown. */
    val owner: String? = null,
    /** The user's answer when asked whose receipt this is. Null if never asked. */
    val theirs: Boolean? = null,
    /** Set only on skipped payments, in place of the name and note. */
    val mark: String? = null,
) {
    /** What is kept of a skipped payment: enough to know it again, without who it was or what it said. */
    fun forgotten(): Payment = copy(who = null, owner = null, note = null, mark = fingerprint())

    internal fun fingerprint(): String = mark ?: MessageDigest.getInstance("SHA-256")
        .digest(listOf(source, direction, amount, who?.let(::nameKey), note, at, timeKnown, reference).joinToString("|").toByteArray())
        .joinToString("") { "%02x".format(it) }
}

data class InboxItem(val payment: Payment, val state: PaymentState, val entryId: String? = null)

/** New payments, and how many were left out because they were already here. */
data class Sorted(val fresh: List<Payment>, val repeats: Int)

/**
 * A roommate's own screenshot says "paid to you". Told from the user's side, that is money coming in.
 * Only [Inbox] does this, so a payment is never turned around twice.
 */
private fun Payment.fromYourSide(ledger: Ledger): Payment =
    if (!(theirs ?: (ledger.payer(who)?.person == YOU))) this
    else copy(direction = if (direction == Direction.IN) Direction.OUT else Direction.IN, who = owner, owner = who, theirs = true)

/** [items] are stored as they were found. [waiting] and the checks tell them from the user's side. */
class Inbox(val items: List<InboxItem>, private val ledger: Ledger) {
    private val seen = items.map { it.payment.fromYourSide(ledger) }

    /** Undoing an entry brings its payment back to be checked again. */
    val waiting: List<InboxItem> = items
        .filter { it.state == PaymentState.NEW || (it.state == PaymentState.SAVED && it.entryId?.let(ledger::isLive) == false) }
        .map { it.copy(payment = it.payment.fromYourSide(ledger)) }
        .sortedByDescending { it.payment.at }

    /** Leaves out payments that are certainly here already. Likely repeats are kept, and flagged by [maybeRepeat]. */
    fun sort(found: List<Payment>): Sorted {
        val fresh = mutableListOf<Payment>()
        val known = items.map { it.payment }
        val rowsKnown = known.groupingBy { it.fingerprint() }.eachCount()
        val rowsUsed = HashMap<String, Int>()
        for (payment in found) {
            // One reference is one transfer, so a roommate's receipt and your statement count as the same.
            val repeat = if ((known + fresh).any { it.id == payment.id }) true else if (payment.reference != null) {
                (known + fresh).any { it.reference == payment.reference && it.amount == payment.amount }
            } else {
                // Without a reference, two equal rows in one statement can be two real payments.
                // So the same statement added again is recognised by counting equal rows, not by dropping them.
                val row = payment.fingerprint()
                val nth = rowsUsed.merge(row, 1, Int::plus)!!
                (rowsKnown[row] ?: 0) >= nth
            }
            if (!repeat) fresh += payment
        }
        return Sorted(fresh, found.size - fresh.size)
    }

    /** An earlier-found payment that could be this one seen again, such as an alert and then the statement. */
    fun maybeRepeat(payment: Payment): Payment? = seen.takeWhile { it.id != payment.id }.firstOrNull { couldBeSame(it, payment) }

    private fun couldBeSame(a: Payment, b: Payment): Boolean = (a.source != b.source || postedTwice(a, b)) &&
        a.direction == b.direction && a.amount == b.amount &&
        (a.reference == null || b.reference == null || a.reference == b.reference) &&
        near(a.at, b.at, if (a.timeKnown && b.timeKnown) TEN_MINUTES else DAY) && sameName(a.who, b.who)

    /** An entry already written by voice or by hand that looks like this payment. */
    fun maybeWritten(payment: Payment): Entry? {
        val linked = items.mapNotNullTo(HashSet()) { it.entryId }
        val person = ledger.payer(payment.who)?.person
        return ledger.repayments.firstOrNull {
            it.id !in linked && it.amount == payment.amount && near(it.at, payment.at, 3 * DAY) &&
                if (payment.direction == Direction.IN) it.to == YOU && (person == null || person == it.from)
                else it.from == YOU && (person == null || person == it.to)
        } ?: ledger.bills.firstOrNull {
            payment.direction == Direction.OUT && it.id !in linked && it.paidBy == YOU && it.total == payment.amount && near(it.at, payment.at, 3 * DAY)
        }
    }

    /** Apps sometimes post the same alert again to update it. */
    private fun postedTwice(a: Payment, b: Payment) =
        (a.source == Source.ALERT || a.source == Source.BANK_MESSAGE) && near(a.at, b.at, 2 * 60_000L)

    /** Asked once, for the first "paid to" screenshot. After that the user's own name is known. */
    fun mightBeTheirs(payment: Payment): Boolean =
        payment.source == Source.SCREENSHOT && payment.direction == Direction.OUT && payment.theirs == null && ledger.payer(payment.who) == null && !ledger.knowsYourName

    /** Payments with a roommate's name on them. The rest of a statement is usually the user's own shopping. */
    fun fromFlat(payment: Payment): Boolean = ledger.payer(payment.who) != null

    private fun near(a: Long, b: Long, within: Long) = abs(a - b) <= within

    private fun sameName(a: String?, b: String?): Boolean =
        a == null || b == null || nameKey(a).split(' ').intersect(nameKey(b).split(' ').toSet()).isNotEmpty()

    private companion object { const val TEN_MINUTES = 10 * 60_000L; const val DAY = 24 * 60 * 60_000L }
}

/** The form to show for a found payment. It is a suggestion, and the user can change any part of it. */
fun Payment.suggest(ledger: Ledger, draftId: String): Draft {
    val person = ledger.payer(who)?.person?.takeIf { it != YOU }
    val typed = rupees(amount).removePrefix("₹").replace(",", "")
    return when {
        direction == Direction.IN -> RepaymentDraft(draftId, amount = typed, from = person, to = YOU)
        person != null && ledger.balance(person) < 0 -> RepaymentDraft(draftId, amount = typed, from = YOU, to = person)
        else -> BillDraft(draftId, amount = typed, title = (note ?: who.orEmpty()).take(40), paidBy = YOU, people = setOf(YOU))
    }
}

/** The server's reading of a screenshot or statement. */
@Serializable
data class FoundPayments(val payments: List<Row>, val skipped: Int) {
    @Serializable
    data class Row(val direction: Direction, val amountPaise: Paise, val who: String?, val note: String?, val date: String?, val time: String?, val reference: String?, val owner: String? = null)

    fun toPayments(now: Long, zone: ZoneId, newId: () -> String): List<Payment> = payments.map { row ->
        val day = row.date?.let(LocalDate::parse)
        val time = row.time?.let(LocalTime::parse)
        // Noon keeps a payment with no time on the right day, and "within a day" still finds it.
        val at = day?.atTime(time ?: LocalTime.NOON)?.atZone(zone)?.toInstant()?.toEpochMilli()?.coerceAtMost(now) ?: now
        val source = if (payments.size == 1 && skipped == 0) Source.SCREENSHOT else Source.STATEMENT
        Payment(newId(), row.direction, row.amountPaise, row.who, row.note, row.reference, at, day != null && time != null, source, row.owner)
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        fun parse(text: String): FoundPayments = json.decodeFromString(text)
    }
}

/** Applies a spoken answer. A name or bill that was not said, or does not fit, leaves the draft as it was. */
fun RepaymentDraft.answered(ledger: Ledger, person: String?, bill: String?): RepaymentDraft {
    val sender = ledger.personCalled(person)?.takeIf { it != YOU } ?: from
    val chosen = if (sender == null || bill == null) null else ledger.open(sender, YOU).firstOrNull { it.bill.title.equals(bill, ignoreCase = true) }?.bill?.id
    return copy(from = sender, chosenBill = chosen ?: chosenBill.takeIf { sender == from })
}

/** What a confirmed payment teaches: whose name was on it and, on a roommate's receipt, which name is the user's own. */
fun Ledger.learn(payment: Payment, entry: Entry, now: Long, newId: () -> String): List<PayerKnown> {
    val roommate = (entry as? Repayment)?.let { if (payment.direction == Direction.IN) it.from else it.to }?.takeIf { it != YOU }
    val names = listOf(payment.who to roommate, payment.owner to YOU.takeIf { payment.theirs == true })
    return names.mapNotNull { (name, person) ->
        if (name == null || person == null || nameKey(name).isEmpty() || payer(name) == Payer(person, confirmed = true)) null
        else PayerKnown(newId(), now, name, person)
    }
}
