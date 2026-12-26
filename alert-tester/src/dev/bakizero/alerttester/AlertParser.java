package dev.bakizero.alerttester;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Plain-Java rules, so they can be checked off the phone. */
final class AlertParser {
    enum Source { PHONEPE, BANK_MESSAGE, TEST }
    enum Direction { CREDIT, DEBIT, UNKNOWN }

    static final class Result {
        String skipReason;
        Direction direction = Direction.UNKNOWN;
        Long amountPaise;
        String referenceEnd;
        String maskedText;

        boolean kept() { return skipReason == null; }
    }

    private static final int CI = Pattern.CASE_INSENSITIVE;
    private static final Pattern AMOUNT =
            Pattern.compile("(?:₹|\\bRs\\b\\.?|\\bINR\\b)\\s*([0-9][0-9,]*)(?:\\.([0-9]{1,2}))?", CI);
    private static final Pattern REFERENCE = Pattern.compile("(?<![0-9])([0-9]{12})(?![0-9])");
    private static final Pattern UPI_ID = Pattern.compile("[A-Za-z0-9._\\-]+@([A-Za-z]+)");
    private static final Pattern LONG_NUMBER = Pattern.compile("[0-9]{3,}");
    private static final Pattern CODE =
            Pattern.compile("\\botp\\b|one[- ]time|verification code|password", CI);
    private static final Pattern HIDDEN = Pattern.compile("sensitive notification content hidden", CI);
    private static final Pattern NOT_COMPLETED =
            Pattern.compile("\\brequest(?:ed|ing|s)?\\b|\\bfailed\\b|\\bdeclined\\b|\\bpending\\b", CI);
    private static final Pattern DEBIT =
            Pattern.compile("\\bdebited\\b|\\bspent\\b|\\bpaid to\\b|\\bsent to\\b|\\byou (?:paid|sent)\\b|\\bsent rs\\b", CI);
    private static final Pattern CREDIT =
            Pattern.compile("\\bcredited\\b|\\breceived\\b|\\bdeposited\\b|\\b(?:sent|paid) you\\b|\\bsent (?:₹|rs|inr).* to you\\b", CI);
    private static final Pattern ACCOUNT_WORD =
            Pattern.compile("\\ba/?c\\b|\\bacct\\b|\\baccount\\b|\\bupi\\b|\\bbank\\b|\\bimps\\b|\\bneft\\b", CI);
    private static final Pattern SENDER_CODE =
            Pattern.compile("[A-Za-z]{2}-[A-Za-z0-9]{3,11}(?:-[A-Za-z])?|[A-Z]{3,9}(?:-[A-Z])?");

    private AlertParser() {}

    static Result parse(Source source, String title, String text) {
        Result r = new Result();
        String safeTitle = title == null ? "" : title.trim();
        String body = text == null ? "" : text.trim();
        String all = safeTitle + "\n" + body;

        if (HIDDEN.matcher(all).find()) return skip(r, "hidden by Android");
        if (CODE.matcher(all).find()) return skip(r, "contains a code or password");

        boolean fromMessages = source == Source.BANK_MESSAGE;
        if (fromMessages && !looksLikeBankSender(safeTitle)) return skip(r, "not a bank sender");

        // A bank sender name is not part of the payment wording.
        String wording = fromMessages ? body : all;
        Matcher amount = AMOUNT.matcher(wording);
        if (amount.find()) r.amountPaise = toPaise(amount.group(1), amount.group(2));
        r.direction = direction(wording);

        if (fromMessages && (r.amountPaise == null || r.direction == Direction.UNKNOWN
                || !ACCOUNT_WORD.matcher(wording).find())) {
            return skip(r, "bank message, but not a payment");
        }
        Matcher reference = REFERENCE.matcher(wording);
        if (reference.find()) r.referenceEnd = reference.group(1).substring(8);
        r.maskedText = mask(wording);
        return r;
    }

    static boolean looksLikeBankSender(String sender) {
        return SENDER_CODE.matcher(sender).matches() || sender.toLowerCase().contains("bank");
    }

    private static Direction direction(String s) {
        if (NOT_COMPLETED.matcher(s).find()) return Direction.UNKNOWN;
        // "Your a/c debited ... ; RAHUL credited" is money going out, so debit is checked first.
        if (DEBIT.matcher(s).find()) return Direction.DEBIT;
        if (CREDIT.matcher(s).find()) return Direction.CREDIT;
        return Direction.UNKNOWN;
    }

    private static Long toPaise(String rupees, String paise) {
        String digits = rupees.replace(",", "");
        if (digits.length() > 12) return null;
        long p = paise == null ? 0 : Long.parseLong(paise.length() == 1 ? paise + "0" : paise);
        return Long.parseLong(digits) * 100 + p;
    }

    /** Keeps the first amount and the wording; hides balances, account numbers, phones and UPI IDs. */
    static String mask(String s) {
        Matcher first = AMOUNT.matcher(s);
        if (!first.find()) return maskPart(s);
        return maskPart(s.substring(0, first.start())) + first.group() + maskPart(s.substring(first.end()));
    }

    private static String maskPart(String s) {
        String out = AMOUNT.matcher(s).replaceAll("₹•••");
        out = UPI_ID.matcher(out).replaceAll("•••@$1");
        out = REFERENCE.matcher(out).replaceAll("[12-digit ref]");
        return LONG_NUMBER.matcher(out).replaceAll("•••");
    }

    private static Result skip(Result r, String reason) {
        r.skipReason = reason;
        r.amountPaise = null;
        r.direction = Direction.UNKNOWN;
        return r;
    }
}
