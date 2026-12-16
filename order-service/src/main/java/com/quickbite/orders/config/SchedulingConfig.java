package com.quickbite.orders.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Turns on {@code @Scheduled}: used by the outbox poller and the idempotency-key cleanup. */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
