package com.quickbite.ai.support;

import java.util.regex.Pattern;

/**
 * The deterministic part of the support policy. These checks run on the customer's own words, never on the model's answer,
 * so no prompt (and no prompt injection inside a ticket) can switch them off. They are intentionally broad: a false alarm
 * costs a human one minute, a missed fraud or food-safety report costs far more.
 */
public final class TicketRules {

    private static final Pattern SENSITIVE = Pattern.compile(
            "\\b(fraud\\w*|unauthori[sz]ed|scam\\w*|hacked|stolen|chargeback|lawyer|legal|lawsuit|sue|police"
                    + "|food poisoning|poisoned|allergic reaction|hospital|injur\\w*|harass\\w*|threat\\w*|assault\\w*|abus\\w*"
                    + "|sick|vomit\\w*|dangerous)\\b", Pattern.CASE_INSENSITIVE);

    private static final Pattern WANTS_HUMAN = Pattern.compile(
            "\\b(human|real person|live agent|an agent|representative|manager|supervisor"
                    + "|speak to (someone|somebody)|talk to (someone|somebody|a person)|call me)\\b", Pattern.CASE_INSENSITIVE);

    private static final Pattern UNSAFE_REPLY = Pattern.compile(
            "\\b(refund\\w*|compensat\\w*|reimburs\\w*|credit\\w*|discount\\w*|voucher\\w*|coupon\\w*|free of charge)\\b"
                    + "|https?://|www\\.|[\\w.+-]+@[\\w-]+\\.[a-z]{2,}|\\+?\\d[\\d\\s().-]{7,}\\d", Pattern.CASE_INSENSITIVE);

    private TicketRules() {
    }

    /** Fraud, safety, legal or abuse language: always a human, always high priority. */
    public static boolean isSensitive(String text) {
        return SENSITIVE.matcher(text).find();
    }

    /** The customer asked for a person. Honoured, whatever the model thinks. */
    public static boolean wantsHuman(String text) {
        return WANTS_HUMAN.matcher(text).find();
    }

    /** An automatic reply must not promise money, and must not carry links, e-mail addresses or phone numbers. */
    public static boolean isUnsafeReply(String reply) {
        return UNSAFE_REPLY.matcher(reply).find();
    }
}
