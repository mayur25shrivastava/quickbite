package com.quickbite.ai.llm;

import com.quickbite.ai.rag.TextTokens;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A "language model" without a model: it answers by EXTRACTION. It reads the numbered facts in the {@code <context>}
 * block of the prompt, picks the sentence that shares the most words with the question, and returns it with its
 * citation, for example {@code "Margherita - Classic pizza, vegetarian [1]"}. If nothing matches it says it does not know.
 * Deterministic, free, offline: tests and local runs need no API key. It depends on the prompt layout of the
 * {@code rag-answer} template (numbered lines inside {@code <context>}, question inside {@code <user_question>}).
 */
public class MockLlmProvider implements LlmProvider {

    public static final String MODEL = "mock-llm";
    public static final String DONT_KNOW = "I don't know based on the information I have.";

    private static final Pattern CONTEXT = Pattern.compile("<context>(.*?)</context>", Pattern.DOTALL);
    private static final Pattern QUESTION = Pattern.compile("<user_question>(.*?)</user_question>", Pattern.DOTALL);
    private static final Pattern REVIEW = Pattern.compile("<review>\\s*Rating:\\s*(\\d)/5\\s*(.*?)</review>", Pattern.DOTALL);
    private static final Pattern TICKET = Pattern.compile("<ticket>(.*?)</ticket>", Pattern.DOTALL);
    private static final Pattern HISTORY = Pattern.compile("<history>(.*?)</history>", Pattern.DOTALL);
    private static final Pattern CANDIDATES = Pattern.compile("<candidates>(.*?)</candidates>", Pattern.DOTALL);
    private static final Pattern LIMIT = Pattern.compile("Limit:\\s*(\\d+)");
    private static final com.fasterxml.jackson.databind.ObjectMapper JSON = new com.fasterxml.jackson.databind.ObjectMapper();
    private static final Pattern FACT = Pattern.compile("^\\[(\\d+)]\\s*(.+)$");
    private static final Pattern SENTENCE_END = Pattern.compile("(?<=[.!?])\\s+");

    @Override
    public String name() {
        return "mock";
    }

    @Override
    public LlmResponse complete(LlmRequest request) {
        String answer = answer(request.system(), request.user());
        int in = MockEmbeddingProvider.estimateTokens(request.system() + request.user());
        int out = MockEmbeddingProvider.estimateTokens(answer);
        return new LlmResponse(answer, in, out, MODEL);
    }

    String answer(String prompt) {
        return answer("", prompt);
    }

    String answer(String system, String prompt) {
        Matcher review = REVIEW.matcher(prompt);
        if (review.find()) {
            return reviewAnalysisJson(review.group(1), review.group(2));
        }
        Matcher ticket = TICKET.matcher(prompt);
        if (ticket.find()) {
            return ticketTriageJson(ticket.group(1).strip());
        }
        Matcher candidates = CANDIDATES.matcher(prompt);
        if (candidates.find()) {
            Matcher history = HISTORY.matcher(prompt);
            Matcher limit = LIMIT.matcher(prompt);
            return com.quickbite.ai.recommend.MockReranker.answer(system, history.find() ? history.group(1) : "",
                    candidates.group(1), limit.find() ? Integer.parseInt(limit.group(1)) : 5);
        }
        Matcher q = QUESTION.matcher(prompt);
        Matcher c = CONTEXT.matcher(prompt);
        if (!q.find() || !c.find()) {
            return DONT_KNOW;
        }
        Set<String> wanted = TextTokens.tokenSet(q.group(1));
        String bestSentence = null;
        int bestIndex = 0;
        int bestScore = 0;
        for (Fact fact : facts(c.group(1))) {
            for (String sentence : SENTENCE_END.split(fact.text())) {
                int score = overlap(wanted, sentence);
                if (score > bestScore) {
                    bestScore = score;
                    bestSentence = sentence.trim();
                    bestIndex = fact.index();
                }
            }
        }
        if (bestSentence == null) {
            return DONT_KNOW;
        }
        String trimmed = bestSentence.endsWith(".") ? bestSentence.substring(0, bestSentence.length() - 1) : bestSentence;
        return trimmed + ". [" + bestIndex + "]";
    }

    /** The review-analysis task: the word-list analyser answers in the JSON shape the prompt asks for. */
    private static String reviewAnalysisJson(String rating, String text) {
        var analysis = com.quickbite.ai.review.ReviewLexicon.analyze(Integer.parseInt(rating), text);
        var root = JSON.createObjectNode();
        root.put("sentiment", analysis.sentiment());
        var aspects = root.putArray("aspects");
        for (var aspect : analysis.aspects()) {
            aspects.addObject().put("name", aspect.name()).put("sentiment", aspect.sentiment());
        }
        root.put("summary", analysis.summary());
        return root.toString();
    }

    /** The ticket-triage task: the word-list classifier answers in the JSON shape the prompt asks for. */
    private static String ticketTriageJson(String text) {
        var triage = com.quickbite.ai.support.TicketLexicon.classify(text);
        return JSON.createObjectNode().put("category", triage.category()).put("priority", triage.priority())
                .put("confidence", triage.confidence()).put("reply", triage.reply()).toString();
    }

    private static int overlap(Set<String> wanted, String sentence) {
        int score = 0;
        for (String token : TextTokens.tokenSet(sentence)) {
            if (wanted.contains(token)) {
                score++;
            }
        }
        return score;
    }

    private record Fact(int index, String text) {
    }

    private static List<Fact> facts(String contextBlock) {
        List<Fact> facts = new ArrayList<>();
        for (String line : contextBlock.split("\\R")) {
            Matcher m = FACT.matcher(line.strip());
            if (m.matches()) {
                facts.add(new Fact(Integer.parseInt(m.group(1)), m.group(2)));
            }
        }
        return facts;
    }
}
