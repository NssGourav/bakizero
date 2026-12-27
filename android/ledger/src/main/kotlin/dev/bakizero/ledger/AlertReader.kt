package dev.bakizero.ledger

/** What a payment alert said. The alert's own words are never kept. */
data class Alert(val direction: Direction, val amount: Paise, val who: String?, val reference: String?)

/**
 * Reads payment alerts on the phone, with fixed rules and no network.
 * Anything that is not clearly a completed payment gives null, and a name that is not clear is left out.
 */
object AlertReader {
    private fun words(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)

    private val amount = words("""(?:₹|\bRs\b\.?|\bINR\b)\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)""")
    /** SBI writes "debited by 20.0", with no rupee sign. */
    private val bareAmount = words("""\b(?:credited|debited) (?:by|with|for) ([0-9][0-9,]*(?:\.[0-9]{1,2})?)(?![0-9])""")
    private val balanceBefore = words("""\b(?:bal|balance|limit|avl)\b[^0-9]{0,20}$""")
    private val warning = words("""\b(?:do not|don't|never) (?:share|disclose)[^.\n]*""")
    private val reference = Regex("""(?<![0-9])[0-9]{12}(?![0-9])""")
    private val code = words("""\botp\b|one[- ]time|verification code|password""")
    private val notPaid = words("""\brequest(?:ed|ing|s)?\b|\bfailed\b|\bdeclined\b|\bpending\b|\breminder\b|\bdue\b|\bwill be\b|\bcashback\b|\boffer\b|\bloan\b|\bapply\b|\beligible\b|\bpre-?approved\b""")
    private val out = words("""\bdebited\b|\bspent\b|\b(?:paid|sent) to\b(?! your?\b)|\byou(?:'ve| have)? (?:paid|sent)\b|\b(?:paid|sent) (?:₹|rs|inr)[0-9., ]*to\b(?! your?\b)|(?:^|\n)\s*(?:paid|sent) (?:₹|rs|inr)(?!.* to your?\b)""")
    private val into = words("""\bcredited\b|\breceived\b|\bdeposited\b|\b(?:sent|paid) you\b|\b(?:sent|paid) (?:₹|rs|inr).* to your?\b|\b(?:sent|paid) to your?\b""")
    private val account = words("""\ba/?c\b|\bacct\b|\baccount\b|\bupi\b|\bbank\b|\bimps\b|\bneft\b""")
    private val senderCode = Regex("""[A-Za-z]{2}-[A-Za-z0-9]{3,11}(?:-[A-Za-z])?|[A-Z]{3,9}(?:-[A-Z])?""")

    private const val NAME = """([\w.\-]+@[a-z]+|(?:[\p{L}][\p{L}\p{M}.']*)(?: [\p{L}][\p{L}\p{M}.']*){0,3}?)"""
    private const val END = """(?=\s+(?:on|via|to|for|in|has|is|with|ref|refno|rrn|utr|txn|upi|using|towards)\b|\s*[.,;:(\n]|\s*$)"""
    private val nameIn = listOf(words("""^\s*$NAME (?:has )?(?:sent|paid) (?:you|₹|rs|inr)"""), words("""\b(?:from|by)(?: vpa)? $NAME$END"""))
    private val nameOut = listOf(words("""\b(?:to|at)(?: vpa)? $NAME$END"""), words("""; $NAME credited"""))
    private val notAName = words("""\b(?:a/?c|acct|account|bank|upi|your|you|neft|imps|phonepe|google pay|paytm|transfer|payment|rs|inr|sbi|yono)\b""")

    fun fromPaymentApp(title: String, text: String): Alert? = read("$title\n$text")

    /** Only messages that come from a bank-style sender and talk about an account are looked at. */
    fun fromMessage(sender: String, text: String): Alert? =
        if ((senderCode.matches(sender.trim()) || sender.contains("bank", ignoreCase = true)) && account.containsMatchIn(text)) read(text) else null

    private fun read(whole: String): Alert? {
        // "Never share your OTP" at the end of a payment alert does not make it an OTP message.
        val all = whole.replace(warning, "")
        if (code.containsMatchIn(all) || notPaid.containsMatchIn(all)) return null
        val paid = amountIn(all) ?: return null
        // "Your a/c is debited; RAHUL credited" is money going out, so that is checked first.
        val direction = if (out.containsMatchIn(all)) Direction.OUT else if (into.containsMatchIn(all)) Direction.IN else return null
        val who = (if (direction == Direction.IN) nameIn else nameOut).firstNotNullOfOrNull { pattern ->
            all.lines().firstNotNullOfOrNull { line -> pattern.findAll(line).map { it.groupValues[1] }.firstOrNull { !notAName.containsMatchIn(it) } }
        }
        return Alert(direction, paid, who, reference.find(all)?.value)
    }

    /** The amount paid, never the balance left. */
    private fun amountIn(all: String): Paise? =
        (amount.findAll(all).firstOrNull { !balanceBefore.containsMatchIn(all.substring(0, it.range.first)) } ?: bareAmount.find(all))
            ?.groupValues?.get(1)?.let(::parseRupees)
}
