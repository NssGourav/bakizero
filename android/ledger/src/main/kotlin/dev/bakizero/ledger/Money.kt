package dev.bakizero.ledger

import kotlin.math.abs

/** ₹1,20,000 or ₹33.33, with Indian digit grouping. */
fun rupees(paise: Paise): String {
    val whole = (abs(paise) / 100).toString()
    val grouped = if (whole.length <= 3) whole else
        whole.dropLast(3).reversed().chunked(2).joinToString(",").reversed() + "," + whole.takeLast(3)
    val part = abs(paise) % 100
    return (if (paise < 0) "-" else "") + "₹" + grouped + if (part == 0L) "" else "." + part.toString().padStart(2, '0')
}

/** Reads what someone typed, such as "1,200" or "33.5". Null when it is not a positive amount. */
fun parseRupees(text: String): Paise? {
    val match = Regex("""(\d{1,9})(?:\.(\d{1,2}))?""").matchEntire(text.replace(",", "").removePrefix("₹").trim()) ?: return null
    val (whole, part) = match.destructured
    return (whole.toLong() * 100 + part.padEnd(2, '0').toLong()).takeIf { it > 0 }
}
