package com.quickbite.ai.cost;

import com.quickbite.ai.config.AiProperties;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Dollars for a call = tokens x price per million tokens, per model, from {@code ai.pricing}. Unknown models cost 0. */
@Component
public class CostCalculator {

    private static final Logger log = LoggerFactory.getLogger(CostCalculator.class);
    private static final BigDecimal MILLION = BigDecimal.valueOf(1_000_000);

    private final Map<String, AiProperties.Price> prices = new HashMap<>();

    public CostCalculator(AiProperties properties) {
        for (AiProperties.Price price : properties.getPricing()) {
            prices.put(price.getModel(), price);
        }
    }

    public BigDecimal costUsd(String model, int inputTokens, int outputTokens) {
        AiProperties.Price price = prices.get(model);
        if (price == null) {
            log.debug("No price configured for model {}: cost recorded as 0", model);
            return BigDecimal.ZERO.setScale(6);
        }
        BigDecimal input = BigDecimal.valueOf(price.getInputPerMillion()).multiply(BigDecimal.valueOf(inputTokens));
        BigDecimal output = BigDecimal.valueOf(price.getOutputPerMillion()).multiply(BigDecimal.valueOf(outputTokens));
        return input.add(output).divide(MILLION, 6, RoundingMode.HALF_UP);
    }
}
