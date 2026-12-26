package dev.bakizero.ledger

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlinx.serialization.json.Json

/** Follows the test table in the BakiZero brief. Names and amounts are made up. */
class LedgerTest {
    private val everyone = listOf(YOU, "rahul", "aman", "kiran")
    private val flat = Ledger.replay(listOf(
        MemberAdded("rahul", 1, "Rahul"), MemberAdded("aman", 1, "Aman"), MemberAdded("kiran", 1, "Kiran"),
    ))

    private fun Ledger.plus(entry: Entry): Ledger = assertIs<AddResult.Added>(add(entry)).ledger
    private fun Ledger.refuses(entry: Entry, reason: Reason) = assertEquals(AddResult.Refused(reason), add(entry))
    private fun bill(id: String, rupees: Long, by: String = YOU, among: List<String> = everyone, category: Category = Category.GROCERIES, at: Long = 10) =
        Bill(id, at, id, category, by, rupees * 100, Split.equal(rupees * 100, among))
    private fun paid(id: String, rupees: Long, vararg towards: Pair<String, Long>, from: String = "rahul", to: String = YOU) =
        Repayment(id, 20, from, to, rupees * 100, towards.associate { it.first to it.second * 100 })

    private val groceries = flat.plus(bill("groceries", 1200))

    @Test fun `a shared bill counts only your share as spending`() {
        assertEquals(300_00, groceries.spent())
        assertEquals(1200_00, groceries.netPaidOut())
        assertEquals(listOf(300_00L, 300_00L, 300_00L), listOf("rahul", "aman", "kiran").map(groceries::balance))
    }

    @Test fun `a repayment clears the debt and is not income`() {
        val after = groceries.plus(paid("p1", 300, "groceries" to 300))
        assertEquals(0, after.balance("rahul"))
        assertEquals(600_00, after.balance("aman") + after.balance("kiran"))
        assertEquals(900_00, after.netPaidOut())
        assertEquals(300_00, after.spent())
    }

    @Test fun `once everyone repays, money out equals your own share`() {
        val after = listOf("rahul", "aman", "kiran").fold(groceries) { l, who -> l.plus(paid("p-$who", 300, "groceries" to 300, from = who)) }
        assertEquals(300_00, after.netPaidOut())
        assertEquals(300_00, after.spent())
    }

    @Test fun `a part payment leaves the rest due`() {
        val after = groceries.plus(paid("p1", 200, "groceries" to 200))
        assertEquals(100_00, after.balance("rahul"))
        assertEquals(100_00, after.open("rahul", YOU).single().left)
    }

    @Test fun `saving the same confirmation twice changes nothing`() {
        val payment = paid("p1", 300, "groceries" to 300)
        assertEquals(AddResult.AlreadyThere, groceries.plus(payment).add(payment))
    }

    @Test fun `two separate payments of the same amount both count`() {
        val two = groceries.plus(bill("wifi", 1200, category = Category.WIFI))
            .plus(paid("p1", 300, "groceries" to 300)).plus(paid("p2", 300, "wifi" to 300))
        assertEquals(0, two.balance("rahul"))
        assertEquals(2, two.repayments.size)
    }

    @Test fun `one share cannot be settled twice`() =
        groceries.plus(paid("p1", 300, "groceries" to 300)).refuses(paid("p2", 300, "groceries" to 300), Reason.MORE_THAN_OWED)

    @Test fun `two equal debts make it ask`() {
        val two = groceries.plus(bill("electricity", 1200, category = Category.ELECTRICITY, at = 11))
        assertEquals(listOf("groceries", "electricity"), assertIs<Match.Ask>(two.match("rahul", YOU, 300_00)).options.map { it.bill.id })
        assertIs<Match.Ask>(two.match("rahul", YOU, 100_00))
    }

    @Test fun `it suggests a match only when there is one sensible reading`() {
        assertEquals(Match.Clear(mapOf("groceries" to 200_00L), 0), groceries.match("rahul", YOU, 200_00))
        val two = groceries.plus(bill("wifi", 800, at = 11))
        assertEquals(Match.Clear(mapOf("wifi" to 200_00L), 0), two.match("rahul", YOU, 200_00))
        assertEquals(Match.Clear(mapOf("groceries" to 300_00L, "wifi" to 200_00L), 50_00), two.match("rahul", YOU, 550_00))
        assertEquals(Match.NothingOwed, flat.match("rahul", YOU, 300_00))
    }

    @Test fun `extra money becomes something you owe back`() {
        val after = groceries.plus(paid("p1", 350, "groceries" to 300))
        assertEquals(-50_00, after.balance("rahul"))
    }

    @Test fun `paying back a roommate is not a second expense`() {
        val owing = flat.plus(bill("rent", 4000, by = "aman", category = Category.RENT))
        assertEquals(-1000_00, owing.balance("aman"))
        assertEquals(1000_00, owing.spent())
        val after = owing.plus(paid("p1", 1000, "rent" to 1000, from = YOU, to = "aman"))
        assertEquals(0, after.balance("aman"))
        assertEquals(1000_00, after.spent())
        assertEquals(1000_00, after.netPaidOut())
    }

    @Test fun `a personal expense is all yours`() {
        val lunch = flat.plus(bill("lunch", 250, among = listOf(YOU), category = Category.FOOD))
        assertEquals(250_00, lunch.spent(category = Category.FOOD))
        assertEquals(0, lunch.spent(category = Category.RENT))
        assertEquals(0, lunch.balance("rahul"))
    }

    @Test fun `spending respects the dates asked for`() {
        val l = flat.plus(bill("old", 100, among = listOf(YOU), at = 5)).plus(bill("new", 200, among = listOf(YOU), at = 50))
        assertEquals(200_00, l.spent(from = 50, until = 60))
        assertEquals(100_00, l.spent(from = 5, until = 50))
    }

    @Test fun `undoing a repayment brings the debt back`() {
        val after = groceries.plus(paid("p1", 300, "groceries" to 300)).plus(Undo("u1", 30, "p1"))
        assertEquals(300_00, after.balance("rahul"))
        after.refuses(Undo("u2", 31, "p1"), Reason.NOTHING_TO_UNDO)
    }

    @Test fun `undoing a repaid bill leaves the money owed back`() {
        val after = groceries.plus(paid("p1", 300, "groceries" to 300)).plus(Undo("u1", 30, "groceries"))
        assertEquals(-300_00, after.balance("rahul"))
        assertEquals(0, after.spent())
    }

    @Test fun `bad entries are refused`() {
        groceries.refuses(bill("b", 100, among = listOf(YOU, "stranger")), Reason.UNKNOWN_PERSON)
        groceries.refuses(Bill("b", 1, "b", Category.OTHER, YOU, 100, mapOf(YOU to 99L)), Reason.SHARES_DO_NOT_ADD_UP)
        groceries.refuses(paid("p", 0), Reason.AMOUNT_NOT_POSITIVE)
        groceries.refuses(paid("p", 10, from = "rahul", to = "rahul"), Reason.SAME_PERSON)
        groceries.refuses(paid("p", 100, "groceries" to 200), Reason.MORE_THAN_PAID)
        groceries.refuses(paid("p", 100, "nothing" to 100), Reason.UNKNOWN_BILL)
        groceries.refuses(MemberAdded("x", 1, " rahul "), Reason.NAME_TAKEN)
        groceries.refuses(Undo("u", 1, "rahul"), Reason.PERSON_IN_USE)
        assertFailsWith<IllegalArgumentException> { groceries.add(bill("groceries", 500)) }
    }

    @Test fun `equal splits always add up`() {
        for (total in listOf(1L, 2L, 100_00L, 999_99L, 1200_00L)) for (n in 1..7) {
            val shares = Split.equal(total, (1..n).map { "p$it" }).values
            assertEquals(total, shares.sum())
            assertEquals(true, shares.max() - shares.min() <= 1)
        }
    }

    @Test fun `saved entries come back the same`() {
        val full = groceries.plus(paid("p1", 300, "groceries" to 300)).plus(Undo("u1", 30, "p1"))
        val text = Json.encodeToString<List<Entry>>(full.entries)
        assertEquals(full.entries, Ledger.replay(Json.decodeFromString<List<Entry>>(text)).entries)
    }

    @Test fun `money is read and written the Indian way`() {
        assertEquals(listOf("₹0", "₹300", "₹1,200", "₹1,20,000", "₹33.05", "-₹1,00,00,000"),
            listOf(0L, 300_00L, 1200_00L, 120000_00L, 33_05L, -10000000_00L).map(::rupees))
        assertEquals(listOf(1200_00L, 33_50L, null, null, null), listOf("₹1,200", "33.5", "0", "-5", "abc").map(::parseRupees))
    }
}
