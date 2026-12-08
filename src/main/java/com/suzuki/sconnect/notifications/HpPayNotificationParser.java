package com.suzuki.sconnect.notifications;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses HP Pay / HPCL app push notifications and payment SMS messages into refuel events.
 */
public final class HpPayNotificationParser {

    public enum Type {
        LITRES,
        PAYMENT_ONLY
    }

    public static final class ParseResult {
        public final Type type;
        public final float litres;
        public final float amountRs;
        public final String dedupKey;

        public ParseResult(Type type, float litres, float amountRs, String dedupKey) {
            this.type = type;
            this.litres = litres;
            this.amountRs = amountRs;
            this.dedupKey = dedupKey;
        }
    }

    private static final float MIN_LITRES = 0.1f;
    private static final float MAX_LITRES = 50.0f;
    private static final long DEDUP_BUCKET_MS = 10 * 60_000L;

    private static final Pattern LITRE_PATTERN = Pattern.compile(
            "(?i)(?<!rs\\.?\\s)(?<!inr\\s)(?:qty[:\\s]*)?(\\d+(?:\\.\\d{1,3})?)\\s*(?:ltrs?|litres?|liters?|l)\\b(?!\\s*(?:akh|k)\\b)");

    private static final Pattern AMOUNT_PATTERN = Pattern.compile(
            "(?i)(?:rs\\.?|inr|₹)\\s*(\\d+(?:,\\d{3})*(?:\\.\\d{1,2})?)");

    private static final Pattern TXN_ID_PATTERN = Pattern.compile(
            "(?i)(?:txn\\s*(?:id|no)|ref\\s*(?:id|no)|rrn|order\\s*(?:id|no))[:\\s#-]*([A-Z0-9]{6,})");

    private static final Pattern PAYMENT_VERB_PATTERN = Pattern.compile(
            "(?i)\\b(?:paid|debited|txn|transaction|payment|fueling|fuelling|fuelled|fueled|petrol|diesel|refuel|pump)\\b");

    private HpPayNotificationParser() {
    }

    public static boolean isHpPayPackage(String packageName) {
        if (packageName == null) {
            return false;
        }
        String lower = packageName.toLowerCase(Locale.US);
        return lower.contains("hppay") || lower.contains("hpcl");
    }

    public static ParseResult parse(String packageName, String title, String body, long timestampMs) {
        String safeTitle = title != null ? title.trim() : "";
        String safeBody = body != null ? body.trim() : "";
        String combined = (safeTitle + " " + safeBody).trim();
        if (combined.isEmpty()) {
            return null;
        }

        String lower = combined.toLowerCase(Locale.US);
        boolean hasHpContext = isHpPayPackage(packageName)
                || lower.contains("hp pay")
                || lower.contains("hppay")
                || lower.contains("hpcl")
                || lower.contains("hindustan petroleum")
                || lower.contains("hp petrol");
        if (!hasHpContext) {
            return null;
        }

        if (isIgnoredMessage(lower)) {
            return null;
        }

        String txnId = extractTxnId(combined);
        float amountRs = extractAmount(combined);

        Matcher litreMatcher = LITRE_PATTERN.matcher(combined);
        while (litreMatcher.find()) {
            try {
                float litres = Float.parseFloat(litreMatcher.group(1));
                if (litres >= MIN_LITRES && litres <= MAX_LITRES) {
                    String dedupKey = txnId != null
                            ? "TXN:" + txnId
                            : String.format(Locale.US, "L:%.3f:%d", litres, timestampMs / DEDUP_BUCKET_MS);
                    return new ParseResult(Type.LITRES, litres, amountRs, dedupKey);
                }
            } catch (NumberFormatException ignored) {
            }
        }

        if (amountRs > 0f && PAYMENT_VERB_PATTERN.matcher(combined).find()) {
            String dedupKey = txnId != null
                    ? "TXN:" + txnId
                    : String.format(Locale.US, "RS:%.2f:%d", amountRs, timestampMs / DEDUP_BUCKET_MS);
            return new ParseResult(Type.PAYMENT_ONLY, 0f, amountRs, dedupKey);
        }

        return null;
    }

    private static boolean isIgnoredMessage(String lower) {
        return lower.contains("otp")
                || lower.contains("one time password")
                || lower.contains("verification code")
                || lower.contains("added to your")
                || lower.contains("added to wallet")
                || lower.contains("wallet recharge")
                || lower.contains("cashback offer")
                || lower.contains("download app")
                || lower.contains("win ");
    }

    private static float extractAmount(String text) {
        Matcher m = AMOUNT_PATTERN.matcher(text);
        if (m.find()) {
            try {
                return Float.parseFloat(m.group(1).replace(",", ""));
            } catch (NumberFormatException ignored) {
            }
        }
        return 0f;
    }

    private static String extractTxnId(String text) {
        Matcher m = TXN_ID_PATTERN.matcher(text);
        return m.find() ? m.group(1).toUpperCase(Locale.US) : null;
    }
}
