package com.quickbite.common.messaging;

/**
 * Constants shared by every {@code @RetryableTopic} so all consumers retry the same way.
 *
 * <p>Usage on a listener:
 * <pre>
 * &#64;RetryableTopic(
 *         attempts = RetrySettings.ATTEMPTS,
 *         backoff = &#64;Backoff(delay = RetrySettings.FIRST_DELAY_MS, multiplier = RetrySettings.MULTIPLIER),
 *         numPartitions = RetrySettings.PARTITIONS,
 *         replicationFactor = RetrySettings.REPLICATION,
 *         retryTopicSuffix = RetrySettings.RETRY_SUFFIX,
 *         dltTopicSuffix = RetrySettings.DLQ_SUFFIX,
 *         topicSuffixingStrategy = TopicSuffixingStrategy.SUFFIX_WITH_DELAY_VALUE,
 *         exclude = PoisonMessageException.class)
 * </pre>
 * Three attempts in total: the normal delivery, a retry after 5 s, a retry after 30 s (5 s x 6). Then the message is
 * published to {@code <topic>.dlq}. Topic names: {@code <topic>.retry-5000}, {@code <topic>.retry-30000},
 * {@code <topic>.dlq}.
 */
public final class RetrySettings {

    public static final String ATTEMPTS = "3";
    public static final long FIRST_DELAY_MS = 5000;
    public static final double MULTIPLIER = 6.0;
    public static final String PARTITIONS = "3";
    public static final String REPLICATION = "1";
    public static final String RETRY_SUFFIX = ".retry";
    public static final String DLQ_SUFFIX = ".dlq";

    private RetrySettings() {
    }
}
