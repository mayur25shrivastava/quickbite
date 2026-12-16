package com.quickbite.ai.support;

import java.util.regex.Pattern;

/**
 * Word-list classifier: the fallback when the model is unavailable, and the "brain" of the mock LLM so tests and local runs
 * need no API key. Categories are checked in this order, first match wins. Replies are fixed templates that never promise anything.
 */
public final class TicketLexicon {

    private static final Pattern PAYMENT = Pattern.compile(
            "\\b(refund\\w*|charged|charge|payment|paid|money back|billing|invoice|double)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern FOOD = Pattern.compile(
            "\\b(cold|stale|burnt|raw|undercooked|taste\\w*|hair|spill\\w*|wrong item|quality|soggy|rotten)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern DELIVERY = Pattern.compile(
            "\\b(late|delay\\w*|never arrived|not arrived|missing|wrong address|courier|rider|driver)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern STATUS = Pattern.compile(
            "\\b(where is my order|status|track\\w*|eta|how long|when will|cancel\\w*)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern ACCOUNT = Pattern.compile(
            "\\b(password|login|log in|sign in|account|e-?mail|profile)\\b", Pattern.CASE_INSENSITIVE);

    private TicketLexicon() {
    }

    public static TicketTriage classify(String text) {
        String category;
        double confidence = 0.85;
        if (PAYMENT.matcher(text).find()) {
            category = "PAYMENT_REFUND";
        } else if (FOOD.matcher(text).find()) {
            category = "FOOD_QUALITY";
        } else if (DELIVERY.matcher(text).find()) {
            category = "DELIVERY_ISSUE";
        } else if (STATUS.matcher(text).find()) {
            category = "ORDER_STATUS";
        } else if (ACCOUNT.matcher(text).find()) {
            category = "ACCOUNT";
        } else {
            category = "OTHER";
            confidence = 0.5;   // nothing recognised: not sure about anything
        }
        String priority = TicketRules.isSensitive(text) ? "HIGH" : lowRisk(category) ? "LOW" : "MEDIUM";
        return new TicketTriage(category, priority, confidence, reply(category));
    }

    /** Categories where a short generic answer is helpful and cannot do harm. */
    static boolean lowRisk(String category) {
        return "ORDER_STATUS".equals(category) || "ACCOUNT".equals(category) || "OTHER".equals(category);
    }

    private static String reply(String category) {
        return switch (category) {
            case "ORDER_STATUS" -> "You can follow your order live on the order page of the app. "
                    + "If it still looks stuck after the estimated time, reply here and our team will look at it.";
            case "ACCOUNT" -> "You can change your profile and sign-in details on the account page of the app. "
                    + "If you cannot sign in, use the Forgot password option on the login screen.";
            case "DELIVERY_ISSUE" -> "Sorry about the trouble with your delivery. Our team will look into it.";
            case "FOOD_QUALITY" -> "Sorry the food was not what you expected. Our team will look into it.";
            case "PAYMENT_REFUND" -> "Thanks for reaching out about your payment. Our team will look into it.";
            default -> "Thanks for getting in touch. Could you tell us a little more about what you need, so we can point you in the right direction?";
        };
    }
}
