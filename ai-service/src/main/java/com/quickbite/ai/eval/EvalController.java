package com.quickbite.ai.eval;

import com.quickbite.ai.eval.dto.EvalRunRequest;
import com.quickbite.ai.eval.dto.EvalRunResponse;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** ADMIN only (SecurityConfig: /api/ai/admin/**). */
@RestController
@RequestMapping("/api/ai/admin/evals")
public class EvalController {

    private final EvalService evals;

    public EvalController(EvalService evals) {
        this.evals = evals;
    }

    /** Runs a suite against one prompt version (default: the active one) and stores the score. Slow: one model call per case. */
    @PostMapping("/run")
    public EvalRunResponse run(@Valid @RequestBody EvalRunRequest request) {
        return evals.run(request.suite(), request.promptVersion());
    }

    /** Past runs, newest first, optionally of one suite: compare prompt versions here. */
    @GetMapping
    public List<EvalRunResponse> runs(@RequestParam(required = false) String suite) {
        return evals.runs(suite);
    }
}
