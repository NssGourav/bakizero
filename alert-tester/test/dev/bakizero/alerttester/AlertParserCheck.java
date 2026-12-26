package dev.bakizero.alerttester;

import dev.bakizero.alerttester.AlertParser.Direction;
import dev.bakizero.alerttester.AlertParser.Result;
import dev.bakizero.alerttester.AlertParser.Source;

/** All samples are invented; real wording is what the phone test will tell us. */
public final class AlertParserCheck {
    private static int failures;
    private static int checks;

    public static void main(String[] args) {
        kept(Source.PHONEPE, "Payment received", "Rahul sent you ₹300", 30000L, Direction.CREDIT);
        kept(Source.PHONEPE, "Received ₹1", "From Rahul", 100L, Direction.CREDIT);
        kept(Source.PHONEPE, "Rahul has requested ₹300", "Tap to pay", 30000L, Direction.UNKNOWN);
        kept(Source.PHONEPE, "Payment failed", "₹300 to Rahul failed", 30000L, Direction.UNKNOWN);
        kept(Source.BANK_MESSAGE, "VM-HDFCBK-S", "Rs.300.00 credited to a/c XX1234 by UPI", 30000L, Direction.CREDIT);
        kept(Source.BANK_MESSAGE, "HDFC Bank", "INR 1,200.50 debited from A/c XX1234", 120050L, Direction.DEBIT);
        kept(Source.BANK_MESSAGE, "AX-ICICIT-S", "Acct XX123 debited for Rs 300.00; RAHUL credited. UPI:123456789012", 30000L, Direction.DEBIT);

        skipped(Source.BANK_MESSAGE, "Mummy", "I received Rs 500 in my account");
        skipped(Source.BANK_MESSAGE, "+91 98765 43210", "Rs 500 credited to your a/c");
        skipped(Source.BANK_MESSAGE, "VM-HDFCBK-S", "123456 is your OTP for Rs 300 at bank");
        skipped(Source.BANK_MESSAGE, "VM-HDFCBK-S", "Get a loan of Rs 5,00,000 on your account today");
        skipped(Source.BANK_MESSAGE, "VM-HDFCBK-S", "Sensitive notification content hidden");

        Result r = AlertParser.parse(Source.BANK_MESSAGE, "VM-HDFCBK-S",
                "Rs 300 credited to a/c XX1234 from rahul.k@ybl Ref 123456789012. Avl bal Rs 45,678.90. Call 18001234567");
        check("9012".equals(r.referenceEnd), "reference end");
        for (String secret : new String[] {"1234", "rahul.k", "45,678", "18001234567"})
            check(!r.maskedText.contains(secret), "should hide " + secret + " in: " + r.maskedText);
        check(r.maskedText.contains("Rs 300"), "keeps the amount");

        System.out.println(checks - failures + " of " + checks + " checks passed");
        if (failures > 0) System.exit(1);
    }

    private static void kept(Source s, String title, String text, Long paise, Direction d) {
        Result r = AlertParser.parse(s, title, text);
        check(r.kept() && paise.equals(r.amountPaise) && r.direction == d,
                title + " | " + text + " -> " + r.skipReason + " " + r.amountPaise + " " + r.direction);
    }

    private static void skipped(Source s, String title, String text) {
        Result r = AlertParser.parse(s, title, text);
        check(!r.kept() && r.maskedText == null, "should skip: " + title + " | " + text);
    }

    private static void check(boolean ok, String message) {
        checks++;
        if (!ok) { failures++; System.out.println("FAIL " + message); }
    }
}
