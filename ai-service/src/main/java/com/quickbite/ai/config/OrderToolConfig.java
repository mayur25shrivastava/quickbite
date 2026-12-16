package com.quickbite.ai.config;

import com.quickbite.ai.llm.ProviderFactory;
import com.quickbite.ai.rag.OrderClient;
import com.quickbite.ai.rag.OrderStatusTool;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

@Configuration
public class OrderToolConfig {

    @Bean
    public OrderClient orderClient(AiProperties props, RestClient.Builder builder) {
        AiProperties.OrderService settings = props.getOrderService();
        RestClient client = builder.clone()
                .baseUrl(settings.getBaseUrl())
                .requestFactory(ProviderFactory.requestFactory(settings.getConnectTimeout(), settings.getReadTimeout()))
                .build();
        return new OrderClient(client);
    }

    @Bean
    public OrderStatusTool orderStatusTool(OrderClient client) {
        return new OrderStatusTool(client);
    }
}
