package com.quickbite.ai.eval;

import com.quickbite.ai.prompt.PromptTemplate;

/** A kind of evaluation: which prompt it measures and how one case is run and judged against one prompt VERSION. */
public interface EvalSuite {

    /** Suite name, as stored in eval_cases.suite and sent to the API ("rag", "triage", "rerank"). */
    String name();

    /** Name of the prompt this suite measures (its versions are compared). */
    String promptName();

    CaseResult run(PromptTemplate template, EvalCase testCase);
}
