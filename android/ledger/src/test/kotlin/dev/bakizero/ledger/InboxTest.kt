package dev.bakizero.ledger

import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** All names, amounts and wording are made up. */
class InboxTest {
    private val hour = 3_600_000L
    private val all = setOf(YOU, "r", "a")
    private val flat = Ledger.replay(listOf(MemberAdded("r", 1, "Rahul"), MemberAdded("a", 1, "Aman")))
        .plus(BillDraft("groceries", amount = "900", title = "Groceries", people = all).toEntry(Ledger.replay(listOf(MemberAdded("r", 1, "Rahul"), MemberAdded("a", 1, "Aman"))), 100 * hour)!!)
    private fun Ledger.plus(e: Entry) = assertIs<AddResult.Added>(add(e)).ledger

    private fun pay(id: String, rupees: Long = 300, who: String? = "RAHUL SHARMA", ref: String? = null, at: Long = 100 * hour, timeKnown: Boolean = true, source: Source = Source.SCREENSHOT, direction: Direction = Direction.IN) =
        Payment(id, direction, rupees * 100, who, null, ref, at, timeKnown, source)
    private fun inbox(vararg p: Payment, ledger: Ledger = flat) = Inbox(p.map { InboxItem(it, PaymentState.NEW) }, ledger)

    @Test fun `a found payment is matched to the roommate and the bill`() {
        val draft = assertIs<RepaymentDraft>(pay("1").suggest(flat, "d1"))
        assertEquals("r", draft.from)
        assertEquals("Rahul sent you ₹300. Is it for Groceries?", Phrases(false).ask(pay("1"), draft, flat))
        assertEquals("Rahul ने ₹300 भेजे। Groceries के लिए?", Phrases(true).ask(pay("1"), draft, flat))
        assertEquals(0, flat.plus(draft.toEntry(flat, 1)!!).balance("r"))
    }

    @Test fun `an unknown payer is asked about, then remembered`() {
        val stranger = pay("1", who = "R K SHARMA")
        val draft = assertIs<RepaymentDraft>(stranger.suggest(flat, "d1"))
        assertNull(draft.from)
        assertNull(draft.toEntry(flat, 1))
        assertEquals("You got ₹300 from R K SHARMA. Who is that?", Phrases(false).ask(stranger, draft, flat))
        val taught = flat.plus(PayerKnown("k1", 2, "R K Sharma", "r"))
        assertEquals(Payer("r", confirmed = true), taught.payer("R  K. SHARMA"))
    }

    @Test fun `a roommate's own receipt is money coming in`() {
        var ids = 0
        val receipt = pay("1", who = "MEERA NAIR", direction = Direction.OUT)
        assertEquals(true, inbox(receipt).mightBeTheirs(receipt))
        val told = Inbox(listOf(InboxItem(receipt.copy(theirs = true), PaymentState.NEW)), flat).waiting.single().payment
        assertEquals(Direction.IN, told.direction)
        val asked = told.suggest(flat, "d1") as RepaymentDraft
        assertEquals("You got ₹300. Who sent it?", Phrases(false).ask(told, asked, flat))
        val entry = asked.copy(from = "r").toEntry(flat, 1)!!
        val lessons = flat.learn(told, entry, 5) { "k${ids++}" }
        assertEquals(listOf("MEERA NAIR" to YOU), lessons.map { it.name to it.person })

        // From now on the user's own name is known, and a sender shown on the receipt is matched straight away.
        val taught = lessons.fold(flat.plus(entry)) { ledger, lesson -> ledger.plus(lesson) }
        val next = pay("2", who = "Meera Nair", direction = Direction.OUT).copy(owner = "Aman Verma")
        val seen = Inbox(listOf(InboxItem(next, PaymentState.NEW)), taught).waiting.single().payment
        assertEquals(Direction.IN to "Aman Verma", seen.direction to seen.who)
        assertEquals("a", (seen.suggest(taught, "d2") as RepaymentDraft).from)
        assertEquals(true, seen.theirs)
        val corrected = Inbox(listOf(InboxItem(next.copy(theirs = false), PaymentState.NEW)), taught).waiting.single().payment
        assertEquals(Direction.OUT to "Meera Nair", corrected.direction to corrected.who)
        assertEquals(false, inbox(ledger = taught).mightBeTheirs(pay("3", who = "BIG STORE", direction = Direction.OUT)))
    }

    @Test fun `a roommate's receipt and your statement with one reference count once`() {
        val receipt = pay("1", who = "Meera Nair", ref = "123456789012", direction = Direction.OUT)
        assertEquals(1, inbox(receipt).sort(listOf(pay("2", ref = "123456789012", source = Source.STATEMENT))).repeats)
    }

    @Test fun `a first name shared by two roommates is never guessed`() {
        val two = flat.plus(MemberAdded("r2", 1, "Rahul K"))
        assertNull(two.payer("Rahul Sharma"))
    }

    @Test fun `the same reference is only counted once`() {
        val first = pay("1", ref = "123456789012", source = Source.ALERT)
        assertEquals(Sorted(emptyList(), 1), inbox(first).sort(listOf(pay("2", ref = "123456789012", who = null, source = Source.STATEMENT))))
        assertEquals(1, inbox().sort(listOf(first, first.copy(id = "2"))).fresh.size)
        assertEquals(1, inbox(first).sort(listOf(pay("3", ref = "999999999999"))).fresh.size)
    }

    @Test fun `without a reference a likely repeat is flagged, not dropped`() {
        val alert = pay("1", source = Source.ALERT)
        val row = pay("2", source = Source.STATEMENT, timeKnown = false, at = 105 * hour)
        assertEquals(listOf(row), inbox(alert).sort(listOf(row)).fresh)
        assertEquals(alert, inbox(alert, row).maybeRepeat(row))
        assertNull(inbox(alert).maybeRepeat(row.copy(who = "Aman Verma")))
        assertNull(inbox(alert).maybeRepeat(row.copy(at = 200 * hour)))
    }

    @Test fun `adding the same statement again adds nothing, but two equal rows both count`() {
        val rows = listOf("1", "2").map { pay(it, source = Source.STATEMENT, timeKnown = false) }
        val first = inbox().sort(rows)
        assertEquals(2, first.fresh.size)
        val again = rows.map { it.copy(id = it.id + "x") }
        assertEquals(Sorted(emptyList(), 2), inbox(*rows.toTypedArray()).sort(again))
        assertEquals(1, inbox(*rows.toTypedArray()).sort(again + again.first().copy(id = "3")).fresh.size)
    }

    @Test fun `an alert posted twice is flagged, but a later equal payment is not`() {
        val first = pay("1", source = Source.ALERT)
        val again = first.copy(id = "2", at = first.at + 5_000)
        val later = first.copy(id = "3", at = first.at + hour)
        val box = inbox(first, again, later)
        assertEquals(listOf(null, first, null), listOf(first, again, later).map(box::maybeRepeat))
        assertEquals(Sorted(emptyList(), 1), box.sort(listOf(first)))
    }

    @Test fun `a skipped payment loses its name but is still recognised`() {
        val row = pay("1", source = Source.STATEMENT, timeKnown = false)
        val kept = row.forgotten()
        assertNull(kept.who)
        assertEquals(1, Inbox(listOf(InboxItem(kept, PaymentState.IGNORED)), flat).sort(listOf(row.copy(id = "2"))).repeats)
    }

    @Test fun `a payment already written by voice is pointed out`() {
        val spoken = flat.plus(RepaymentDraft("p1", amount = "300", from = "r").toEntry(flat, 101 * hour)!!)
        assertNotNull(Inbox(listOf(InboxItem(pay("1"), PaymentState.NEW)), spoken).maybeWritten(pay("1")))
        assertNull(Inbox(listOf(InboxItem(pay("1"), PaymentState.SAVED, "p1")), spoken).maybeWritten(pay("2")))
    }

    @Test fun `undoing the entry brings the payment back`() {
        val saved = flat.plus(pay("1").suggest(flat, "d1").toEntry(flat, 1)!!)
        val items = listOf(InboxItem(pay("1"), PaymentState.SAVED, "d1"), InboxItem(pay("2"), PaymentState.IGNORED))
        assertEquals(0, Inbox(items, saved).waiting.size)
        assertEquals(listOf("1"), Inbox(items, saved.plus(Undo("u", 2, "d1"))).waiting.map { it.payment.id })
    }

    @Test fun `money going out is your own expense unless you owed that roommate`() {
        assertIs<BillDraft>(pay("1", who = "BIG STORE", direction = Direction.OUT).suggest(flat, "d")).let { assertEquals(setOf(YOU), it.people) }
        val owing = flat.plus(BillDraft("rent", amount = "3000", title = "Rent", paidBy = "a", people = all).toEntry(flat, 1)!!)
        assertEquals("a", assertIs<RepaymentDraft>(pay("1", who = "Aman V", direction = Direction.OUT).suggest(owing, "d")).to)
    }

    @Test fun `a chosen bill overrides the suggested one`() {
        val two = flat.plus(BillDraft("wifi", amount = "600", title = "Wi-Fi", people = all).toEntry(flat, 101 * hour)!!)
        val draft = pay("1").suggest(two, "d1") as RepaymentDraft
        assertEquals(mapOf("groceries" to 300_00L), (draft.toEntry(two, 1) as Repayment).towards)
        assertEquals(mapOf("wifi" to 200_00L, "groceries" to 100_00L), (draft.copy(chosenBill = "wifi").toEntry(two, 1) as Repayment).towards)
    }

    @Test fun `a spoken answer changes only what was said`() {
        val two = flat.plus(BillDraft("wifi", amount = "600", title = "Wi-Fi", people = all).toEntry(flat, 101 * hour)!!)
        val draft = pay("1").suggest(two, "d1") as RepaymentDraft
        assertEquals(draft, draft.answered(two, null, null))
        assertEquals("wifi", draft.answered(two, null, "wi-fi").chosenBill)
        assertEquals("a" to null, draft.answered(two, "Aman", null).let { it.from to it.chosenBill })
        assertEquals("a" to "groceries", draft.answered(two, "Aman", "Groceries").let { it.from to it.chosenBill })
        assertEquals(draft, draft.answered(two, "me", "Rent"))
        assertNull(draft.copy(from = null).answered(two, null, "Groceries").from)
    }

    @Test fun `server rows become payments on the right day`() {
        val zone = ZoneId.of("Asia/Kolkata")
        val text = """{"payments":[{"direction":"IN","amountPaise":30000,"who":"Rahul","note":null,"date":"2026-12-26","time":"20:39","reference":null},
            {"direction":"OUT","amountPaise":100,"who":null,"note":null,"date":null,"time":null,"reference":null}],"skipped":0}"""
        var n = 0
        val (timed, untimed) = FoundPayments.parse(text).toPayments(now = 1_900_000_000_000, zone) { "id${n++}" }
        assertEquals("2026-12-26T15:09:00Z", java.time.Instant.ofEpochMilli(timed.at).toString())
        assertEquals(true, timed.timeKnown)
        assertEquals(1_900_000_000_000 to false, untimed.at to untimed.timeKnown)
    }

    @Test fun `alerts are read by fixed rules`() {
        fun app(title: String, text: String = "") = AlertReader.fromPaymentApp(title, text)
        assertEquals(Alert(Direction.IN, 300_00, "Rahul Sharma", null), app("Rahul Sharma sent you ₹300"))
        assertEquals(Alert(Direction.IN, 300_00, "Rahul", null), app("Payment received", "₹300 received from Rahul via UPI"))
        assertEquals(Alert(Direction.IN, 1_00, null, null), app("Received ₹1"))
        assertEquals(Alert(Direction.IN, 300_00, "Rahul Sharma", null), app("Money received", "Rahul Sharma has sent ₹300 to your bank account"))
        assertEquals(Alert(Direction.IN, 300_00, "Rahul", null), app("", "₹300 paid to you by Rahul"))
        assertEquals(Alert(Direction.OUT, 1200_50, "Big Store", null), app("Paid to Big Store", "₹1,200.50"))
        assertEquals(Alert(Direction.OUT, 300_00, "Aman", null), app("Payment successful", "Successfully paid ₹300 to Aman"))
        for (no in listOf("Rahul has requested ₹300", "₹300 to Rahul failed", "Your bill of ₹300 is due", "Get ₹300 cashback", "123456 is your OTP for ₹300", "Hello"))
            assertNull(app(no), no)
    }

    @Test fun `SBI alerts are read in several wordings`() {
        fun sbi(text: String, title: String = "YONO SBI") = AlertReader.fromPaymentApp(title, text)
        val fromRahul = Alert(Direction.IN, 10_00, "RAHUL SHARMA", "123456789012")
        assertEquals(fromRahul, sbi("Dear SBI User, your A/c X1234-credited by Rs.10 on 26Dec26 transfer from RAHUL SHARMA Ref No 123456789012 -SBI"))
        assertEquals(fromRahul, sbi("Dear UPI user A/C X1234 credited by 10.0 on date 26Dec26 trf from RAHUL SHARMA Refno 123456789012. If not u? call 1800000000. -SBI"))
        assertEquals(Alert(Direction.OUT, 20_00, "BIG STORE", "123456789012"), sbi("Dear UPI user A/C X1234 debited by 20.0 on date 26Dec26 trf to BIG STORE Refno 123456789012. -SBI"))
        assertEquals(Alert(Direction.IN, 10_00, null, null), sbi("Your account XX1234 is credited with INR 10.00. Avl Bal INR 5,000.00"))
        assertEquals(Alert(Direction.IN, 10_00, null, null), sbi("Avl Bal: Rs 5,000.00. Rs 10.00 credited to your account"))
        assertEquals(Alert(Direction.IN, 10_00, null, null), sbi("₹10 has been credited to your A/c. Never share your OTP or PIN with anyone."))
        for (no in listOf("Personal loan of Rs 5,00,000 credited in minutes", "You are eligible for Rs 50,000", "654321 is your OTP for Rs 10", "Your balance is Rs 5,000"))
            assertNull(sbi(no), no)
    }

    @Test fun `only bank payment messages are read`() {
        assertEquals(Alert(Direction.IN, 300_00, "rahul.k@ybl", "123456789012"),
            AlertReader.fromMessage("VM-HDFCBK-S", "Rs.300.00 credited to a/c XX1234 on 26-12-26 by VPA rahul.k@ybl (UPI Ref No 123456789012)"))
        assertEquals(Alert(Direction.OUT, 300_00, "RAHUL", "123456789012"),
            AlertReader.fromMessage("AX-ICICIT-S", "Acct XX123 debited for Rs 300.00 on 26-Dec; RAHUL credited. UPI:123456789012"))
        assertNull(AlertReader.fromMessage("Mummy", "I received Rs 500 in my account"))
        assertNull(AlertReader.fromMessage("+91 98765 43210", "Rs 500 credited to your a/c"))
        assertNull(AlertReader.fromMessage("VM-HDFCBK-S", "Loan of Rs 5,00,000 for you"))
    }
}
