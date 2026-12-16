package com.quickbite.catalog.config;

import com.quickbite.catalog.infrastructure.security.InternalApiKeyFilter;
import com.quickbite.common.security.JwtAuthenticationFilter;
import com.quickbite.common.security.JwtTokenVerifier;
import com.quickbite.common.security.RestAuthHandlers;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            JwtTokenVerifier verifier,
            RestAuthHandlers authHandlers,
            InternalApiProperties internal) throws Exception {
        http
                // Stateless JSON API authenticated by bearer tokens: no cookies, so no CSRF risk and no sessions.
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/info", "/actuator/prometheus").permitAll()
                        // Internal endpoints are guarded by InternalApiKeyFilter below, not by user tokens.
                        .requestMatchers("/internal/**").permitAll()
                        // Public reads: only these exact shapes, so a future GET endpoint is protected by default.
                        .requestMatchers(HttpMethod.GET,
                                "/api/catalog/restaurants",
                                "/api/catalog/restaurants/*",
                                "/api/catalog/restaurants/*/menu").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/catalog/restaurants")
                                .hasAnyRole("RESTAURANT_OWNER", "ADMIN")
                        // Everything else needs a valid token; "does this restaurant belong to you" is checked in the services.
                        .anyRequest().authenticated())
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(authHandlers)
                        .accessDeniedHandler(authHandlers))
                .addFilterBefore(new InternalApiKeyFilter(internal.apiKey()), UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(new JwtAuthenticationFilter(verifier), UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }
}
