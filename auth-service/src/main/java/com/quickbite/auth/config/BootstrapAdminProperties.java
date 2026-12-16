package com.quickbite.auth.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Optional admin user created at startup ({@code app.bootstrap-admin.*}). Empty email means "do nothing". */
@ConfigurationProperties(prefix = "app.bootstrap-admin")
public record BootstrapAdminProperties(String email, String password) {
}
