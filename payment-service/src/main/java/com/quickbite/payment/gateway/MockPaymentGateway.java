package com.quickbite.payment.gateway;

import com.quickbite.payment.config.MockGatewayProperties;
import java.math.BigDecimal;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * A pretend payment provider whose behaviour is chosen by the payment token, like the test cards of real providers.
 *
 * <table>
 *   <tr><td>{@code tok_success} (and no token)</td><td>approved</td></tr>
 *   <tr><td>{@code tok_declined}</td><td>declined: CARD_DECLINED</td></tr>
 *   <tr><td>{@code tok_insufficient}</td><td>declined: INSUFFICIENT_FUNDS</td></tr>
 *   <tr><td>{@code tok_slow}</td><td>approved after a delay (app.payment.mock.slow-latency)</td></tr>
 *   <tr><td>{@code tok_flaky}</td><td>fails with a temporary error the first time, then approved (shows retry topics)</td></tr>
 *   <tr><td>{@code tok_timeout}</td><td>always a temporary error (shows retries ending in the dead-letter topic)</td></tr>
 *   <tr><td>anything else</td><td>declined: UNKNOWN_PAYMENT_METHOD</td></tr>
 * </table>
 *
 * Like real providers it remembers the answer per idempotency key, so asking again returns the same answer.
 */
@Component
public class MockPaymentGateway implements PaymentGateway {

    private static final Logger log = LoggerFactory.getLogger(MockPaymentGateway.class);

    private final MockGatewayProperties properties;
    private final Map<String, ChargeResult> answers = new ConcurrentHashMap<>();
    private final Set<String> flakyKeysSeen = ConcurrentHashMap.newKeySet();

    public MockPaymentGateway(MockGatewayProperties properties) {
        this.properties = properties;
    }

    @Override
    public ChargeResult charge(String idempotencyKey, BigDecimal amount, String currency, String method) {
        ChargeResult remembered = answers.get(idempotencyKey);
        if (remembered != null) {
            return remembered;
        }
        String token = (method == null || method.isBlank()) ? "tok_success" : method;
        ChargeResult result = switch (token) {
            case "tok_success" -> ChargeResult.ok();
            case "tok_declined" -> ChargeResult.declined("CARD_DECLINED");
            case "tok_insufficient" -> ChargeResult.declined("INSUFFICIENT_FUNDS");
            case "tok_slow" -> {
                pause();
                yield ChargeResult.ok();
            }
            case "tok_flaky" -> {
                if (flakyKeysSeen.add(idempotencyKey)) {
                    throw new GatewayException("Simulated temporary gateway error");
                }
                yield ChargeResult.ok();
            }
            case "tok_timeout" -> throw new GatewayException("Simulated gateway timeout");
            default -> ChargeResult.declined("UNKNOWN_PAYMENT_METHOD");
        };
        answers.put(idempotencyKey, result);
        log.info("Mock gateway: key={} token={} -> {}", idempotencyKey, token, result.approved() ? "approved" : result.reason());
        return result;
    }

    @Override
    public void refund(String idempotencyKey, BigDecimal amount, String currency) {
        log.info("Mock gateway: refunded {} {} for key={}", amount, currency, idempotencyKey);
    }

    private void pause() {
        try {
            Thread.sleep(properties.slowLatency().toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new GatewayException("Interrupted while waiting for the gateway");
        }
    }
}
