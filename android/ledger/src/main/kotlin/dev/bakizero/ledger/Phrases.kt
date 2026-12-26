package dev.bakizero.ledger

import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

/** Every spoken or written reply is built here from the ledger, so no number ever comes from the language model. */
class Phrases(private val hindi: Boolean) {
    fun saved(entry: Entry, after: Ledger): String = when (entry) {
        is Bill -> {
            val yours = rupees(entry.shares[YOU] ?: 0)
            if (hindi) "${entry.title}, ${rupees(entry.total)} लिख दिया। आपका हिस्सा $yours है।"
            else "Saved ${entry.title}, ${rupees(entry.total)}. Your share is $yours."
        }
        is Repayment -> {
            val other = if (entry.from == YOU) entry.to else entry.from
            val done = if (hindi) "${rupees(entry.amount)} लिख दिए।" else "Saved ${rupees(entry.amount)}."
            "$done ${standing(other, after)}"
        }
        is MemberAdded, is PayerKnown, is Undo -> if (hindi) "हो गया।" else "Done."
    }

    fun whoOwes(ledger: Ledger, person: String?): String {
        if (person != null && person != YOU) return standing(person, ledger)
        val owing = ledger.members.filter { ledger.balance(it.id) > 0 }
        if (owing.isEmpty()) return if (hindi) "किसी का कुछ बाकी नहीं है।" else "Nobody owes you anything."
        return owing.joinToString(" ") { standing(it.id, ledger) }
    }

    fun spending(ledger: Ledger, category: Category?, period: String, now: Long, zone: ZoneId): String {
        val month = YearMonth.from(Instant.ofEpochMilli(now).atZone(zone))
        fun start(m: YearMonth) = m.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val (from, until) = when (period) {
            "last_month" -> start(month.minusMonths(1)) to start(month)
            "all_time" -> Long.MIN_VALUE to Long.MAX_VALUE
            else -> start(month) to start(month.plusMonths(1))
        }
        val amount = rupees(ledger.spent(from, until, category))
        val on = category?.let { if (hindi) "${it.label} पर " else " on ${it.label.lowercase()}" } ?: ""
        return if (hindi) {
            val whenText = when (period) { "last_month" -> "पिछले महीने"; "all_time" -> "अब तक"; else -> "इस महीने" }
            "$whenText ${on}आपका असली खर्च $amount है।"
        } else {
            val whenText = when (period) { "last_month" -> "last month"; "all_time" -> "so far"; else -> "this month" }
            "You really spent $amount$on $whenText."
        }
    }

    /** The question asked aloud when a found payment is opened. */
    fun ask(payment: Payment, draft: Draft, ledger: Ledger): String {
        val amount = rupees(payment.amount)
        if (draft is RepaymentDraft && draft.to == YOU) {
            val person = draft.from ?: return payment.who.let { who ->
                if (hindi) "$amount आए हैं${who?.let { ", $it से" } ?: ""}। यह किसने भेजे?" else if (who != null) "You got $amount from $who. Who is that?" else "You got $amount. Who sent it?"
            }
            val name = ledger.name(person)
            val opening = if (hindi) "$name ने $amount भेजे।" else "$name sent you $amount."
            return opening + " " + when (val match = draft.match(ledger)) {
                is Match.Clear -> match.towards.keys.mapNotNull { id -> ledger.bills.firstOrNull { it.id == id }?.title }.distinct().let { titles ->
                    if (hindi) "${titles.joinToString(" और ")} के लिए?" else "Is it for ${titles.joinToString(" and ")}?"
                }
                is Match.Ask -> match.options.map { it.bill.title }.distinct().let { titles ->
                    if (hindi) "यह किसके लिए है: ${titles.joinToString(" या ")}?" else "Which is it for: ${titles.joinToString(" or ")}?"
                }
                else -> if (hindi) "उनका कुछ बाकी नहीं था। फिर भी लिख दूँ?" else "They didn't owe you anything. Write it down anyway?"
            }
        }
        if (draft is RepaymentDraft) return ledger.name(draft.to ?: "").let { name ->
            if (hindi) "आपने $name को $amount दिए। हिसाब में लिख दूँ?" else "You paid $name $amount. Is that to settle up?"
        }
        return if (hindi) "आपने $amount दिए${payment.who?.let { ", $it को" } ?: ""}। यह सिर्फ आपका खर्च है या सबका?"
        else "You paid $amount${payment.who?.let { " to $it" } ?: ""}. Was it just for you, or shared?"
    }

    private fun standing(person: String, ledger: Ledger): String {
        val name = ledger.name(person) ?: return if (hindi) "यह नाम फ्लैट में नहीं है।" else "That person is not in your flat."
        val balance = ledger.balance(person)
        return when {
            balance > 0 -> if (hindi) "$name के ${rupees(balance)} बाकी हैं।" else "$name owes you ${rupees(balance)}."
            balance < 0 -> if (hindi) "आपको $name को ${rupees(-balance)} देने हैं।" else "You owe $name ${rupees(-balance)}."
            else -> if (hindi) "$name का हिसाब बराबर है।" else "You and $name are square."
        }
    }
}
