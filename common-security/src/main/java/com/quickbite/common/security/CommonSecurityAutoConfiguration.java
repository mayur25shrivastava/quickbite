package com.quickbite.common.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Registers the verification beans in any servlet service that has this module on its classpath.
 * Picked up through META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports.
 * The service still writes its own SecurityFilterChain (which endpoints are public is a per-service decision).
 */
@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@EnableConfigurationProperties(JwtSecurityProperties.class)
public class CommonSecurityAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public JwtTokenVerifier jwtTokenVerifier(JwtSecurityProperties properties) {
        return new JwtTokenVerifier(properties, Clock.systemUTC());
    }

    @Bean
    @ConditionalOnMissingBean
    public RestAuthHandlers restAuthHandlers(ObjectMapper objectMapper) {
        return new RestAuthHandlers(objectMapper);
    }
}
