package com.quickbite.ai.cost;

import static org.assertj.core.api.Assertions.assertThat;

import com.quickbite.ai.config.AiProperties;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class CostCalculatorTest {

    private static CostCalculator calculator() {
        AiProperties props = new AiProperties();
        AiProperties.Price price = new AiProperties.Price();
        price.setModel("gpt-test");
        price.setInputPerMillion(0.15);
        price.setOutputPerMillion(0.60);
        props.getPricing().add(price);
        return new CostCalculator(props);
    }

    @Test
    void tokensTimesPricePerMillion() {
        // 2,000 input tokens * 0.15 / 1M + 500 output tokens * 0.60 / 1M = 0.0003 + 0.0003
        assertThat(calculator().costUsd("gpt-test", 2000, 500)).isEqualByComparingTo(new BigDecimal("0.000600"));
    }

    @Test
    void zeroTokensCostNothing() {
        assertThat(calculator().costUsd("gpt-test", 0, 0)).isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    void unknownModelCostsZeroInsteadOfFailing() {
        assertThat(calculator().costUsd("some-new-model", 1_000_000, 1_000_000)).isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    void resultHasSixDecimals() {
        assertThat(calculator().costUsd("gpt-test", 1, 0).scale()).isEqualTo(6);
    }

    @Test
    void defaultConfigurationPricesTheMockModel() {
        // the shipped application.yml gives mock-llm fake prices so that cost tracking is visible without a real provider
        AiProperties props = new AiProperties();
        AiProperties.Price mock = new AiProperties.Price();
        mock.setModel("mock-llm");
        mock.setInputPerMillion(1.0);
        mock.setOutputPerMillion(2.0);
        props.getPricing().add(mock);

        assertThat(new CostCalculator(props).costUsd("mock-llm", 1_000_000, 500_000)).isEqualByComparingTo(new BigDecimal("2.000000"));
    }
}
