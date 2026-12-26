package dev.bakizero.ledger

import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class DraftsTest {
    private val flat = Ledger.replay(listOf(MemberAdded("r1", 1, "Rahul"), MemberAdded("a1", 1, "Aman"), MemberAdded("k1", 1, "Kiran")))
    private fun Ledger.save(draft: Draft): Ledger = assertIs<AddResult.Added>(add(assertIs<Entry>(draft.toEntry(this, 10)))).ledger
    private fun read(action: String) = Reading.parse("""{"transcript":"t","language":"hi-IN","action":$action}""").action

    private val groceries = """{"type":"add_bill","amountPaise":120000,"title":"Groceries","category":"groceries","paidBy":"me","split":"everyone","people":[],"problems":[]}"""

    @Test fun `a heard bill becomes a complete draft`() {
        val after = flat.save(read(groceries).toDraft(flat, "b1", "said")!!)
        assertEquals(300_00, after.balance("r1"))
        assertEquals(300_00, after.spent())
        assertEquals(1200_00, after.paidOut())
    }

    @Test fun `a heard repayment is matched to the bill`() {
        val before = flat.save(read(groceries).toDraft(flat, "b1", "said")!!)
        val draft = read("""{"type":"add_repayment","amountPaise":30000,"from":"Rahul","to":"me","problems":[]}""").toDraft(before, "p1", "said")!!
        val after = before.save(draft)
        assertEquals(0, after.balance("r1"))
        assertEquals("Saved ₹300. You and Rahul are square.", Phrases(false).saved(after.repayments.single(), after))
        assertEquals("₹300 लिख दिए। Rahul का हिसाब बराबर है।", Phrases(true).saved(after.repayments.single(), after))
    }

    @Test fun `missing details cannot be saved`() {
        val unknown = read("""{"type":"add_repayment","amountPaise":30000,"from":null,"to":"me","problems":[{"field":"payer","detail":"Rohit"}]}""")
        assertNull(unknown.toDraft(flat, "p1", "said")!!.toEntry(flat, 10))
        assertNull(BillDraft("b", amount = "100", people = emptySet()).toEntry(flat, 10))
        assertNull(BillDraft("b", amount = "", people = setOf(YOU)).toEntry(flat, 10))
        assertNull(BillDraft("b", amount = "100", paidBy = null, people = setOf(YOU)).toEntry(flat, 10))
        assertNull(RepaymentDraft("p", amount = "10", from = YOU, to = YOU).toEntry(flat, 10))
    }

    @Test fun `with two bills open the user must choose, and the rest carries over`() {
        val two = flat.save(BillDraft("b1", amount = "1200", people = setOf(YOU, "r1", "a1", "k1")))
            .save(BillDraft("b2", amount = "800", people = setOf(YOU, "r1", "a1", "k1")))
        val draft = RepaymentDraft("p1", amount = "400", from = "r1")
        assertNull(draft.toEntry(two, 10))
        assertEquals(mapOf("b2" to 200_00L, "b1" to 200_00L), (draft.copy(chosenBill = "b2").toEntry(two, 10) as Repayment).towards)
        assertEquals(100_00, two.save(draft.copy(chosenBill = "b2")).balance("r1"))
    }

    @Test fun `spare paise fall on the payer`() {
        val bill = BillDraft("b", amount = "100", people = setOf("r1", "a1", YOU)).toEntry(flat, 10) as Bill
        assertEquals(33_34, bill.shares[YOU])
    }

    @Test fun `answers come from the ledger`() {
        val l = flat.save(BillDraft("b1", amount = "1200", category = Category.GROCERIES, people = setOf(YOU, "r1", "a1", "k1")))
        assertEquals("Rahul owes you ₹300.", Phrases(false).whoOwes(l, "r1"))
        assertEquals("Nobody owes you anything.", Phrases(false).whoOwes(flat, null))
        val zone = ZoneId.of("Asia/Kolkata")
        assertEquals("You really spent ₹300 on groceries this month.", Phrases(false).spending(l, Category.GROCERIES, "this_month", 10, zone))
        assertEquals("You really spent ₹0 last month.", Phrases(false).spending(l, null, "last_month", 10, zone))
    }

    @Test fun `every kind of action can be read`() {
        assertEquals(Action.Unclear, read("""{"type":"unclear","problems":[]}"""))
        assertEquals(Action.Yes("Rahul", "Wi-Fi"), read("""{"type":"yes","person":"Rahul","bill":"Wi-Fi","problems":[]}"""))
        assertIs<Action.AskWhoOwes>(read("""{"type":"ask_who_owes","person":null,"problems":[]}"""))
        assertIs<Action.AskSpending>(read("""{"type":"ask_spending","category":null,"period":"this_month","problems":[]}"""))
    }
}
