package com.quickbite.orders.saga.orchestration;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Periodically asks the orchestrator to deal with sagas whose step has waited past its deadline. */
@Component
@ConditionalOnProperty(name = "app.saga.mode", havingValue = "orchestration")
public class SagaTimeoutScheduler {

    private final SagaOrchestrator orchestrator;

    public SagaTimeoutScheduler(SagaOrchestrator orchestrator) {
        this.orchestrator = orchestrator;
    }

    @Scheduled(fixedDelayString = "${app.saga.timeout-poll-ms:5000}")
    public void checkTimeouts() {
        orchestrator.processTimeouts();
    }
}
