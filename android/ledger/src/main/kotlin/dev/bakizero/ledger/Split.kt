package dev.bakizero.ledger

object Split {
    /**
     * Equal shares that always add up to [total]. Spare paise go one each to the first people in [people],
     * so ₹100 between three is 33.34, 33.33 and 33.33.
     */
    fun equal(total: Paise, people: List<String>): Map<String, Paise> {
        require(total > 0) { "The total must be more than zero" }
        require(people.isNotEmpty() && people.distinct().size == people.size) { "Each person must appear once" }
        val each = total / people.size
        val spare = (total % people.size).toInt()
        return people.withIndex().associate { (i, person) -> person to each + if (i < spare) 1 else 0 }
    }
}
