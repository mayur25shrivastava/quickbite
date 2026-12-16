package com.quickbite.ai.eval;

import com.quickbite.ai.eval.dto.EvalRunResponse;
import com.quickbite.ai.llm.LlmProvider;
import com.quickbite.ai.prompt.PromptRegistry;
import com.quickbite.ai.prompt.PromptTemplate;
import com.quickbite.common.web.ApiException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Runs every case of a suite against ONE prompt version and stores the score, so versions can be compared with numbers instead
 * of impressions: "v2 scores 0.88, v1 scores 1.00". Every run costs real model calls (purpose 'eval' in the ledger), so it is an
 * ADMIN action, run on demand. A case that throws counts as failed; one broken case never stops the run.
 */
@Service
public class EvalService {

    private static final Logger log = LoggerFactory.getLogger(EvalService.class);
    private static final int LIST_LIMIT = 50;

    private final Map<String, EvalSuite> suites;
    private final EvalStore store;
    private final PromptRegistry prompts;
    private final LlmProvider llm;

    public EvalService(List<EvalSuite> suites, EvalStore store, PromptRegistry prompts, LlmProvider llm) {
        this.suites = suites.stream().collect(Collectors.toMap(EvalSuite::name, Function.identity()));
        this.store = store;
        this.prompts = prompts;
        this.llm = llm;
    }

    public EvalRunResponse run(String suiteName, Integer promptVersion) {
        EvalSuite suite = suites.get(suiteName == null ? "" : suiteName.toLowerCase());
        if (suite == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "suite must be one of " + suites.keySet().stream().sorted().toList());
        }
        PromptTemplate template = promptVersion == null
                ? prompts.active(suite.promptName())
                : prompts.version(suite.promptName(), promptVersion).orElseThrow(
                        () -> new ApiException(HttpStatus.NOT_FOUND, "Prompt " + suite.promptName() + " has no version " + promptVersion));
        List<EvalCase> cases = store.cases(suite.name());
        if (cases.isEmpty()) {
            throw new ApiException(HttpStatus.CONFLICT, "The suite has no test cases");
        }

        List<EvalRunResponse.Failure> failures = new ArrayList<>();
        int passed = 0;
        for (EvalCase c : cases) {
            CaseResult result;
            try {
                result = suite.run(template, c);
            } catch (RuntimeException e) {
                result = CaseResult.fail(c.name(), "error: " + e.getMessage());
            }
            if (result.passed()) {
                passed++;
            } else {
                failures.add(new EvalRunResponse.Failure(result.name(), result.detail()));
            }
        }
        BigDecimal score = BigDecimal.valueOf(passed).divide(BigDecimal.valueOf(cases.size()), 4, RoundingMode.HALF_UP);
        log.info("Eval run suite={} prompt={} v{} score={} ({}/{})", suite.name(), template.name(), template.version(), score, passed,
                cases.size());
        return store.insertRun(suite.name(), template.name(), template.version(), llm.name(), cases.size(), passed, score, failures);
    }

    public List<EvalRunResponse> runs(String suite) {
        return store.runs(suite == null || suite.isBlank() ? null : suite.toLowerCase(), LIST_LIMIT);
    }
}
