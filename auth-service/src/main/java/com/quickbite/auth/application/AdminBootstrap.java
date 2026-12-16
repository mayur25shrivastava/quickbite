package com.quickbite.auth.application;

import com.quickbite.auth.config.BootstrapAdminProperties;
import com.quickbite.auth.domain.Role;
import com.quickbite.auth.domain.User;
import com.quickbite.auth.domain.UserRepository;
import java.time.Clock;
import java.util.Locale;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Creates the first ADMIN user at startup when ADMIN_EMAIL and ADMIN_PASSWORD are set.
 * ADMIN cannot be requested through the public registration endpoint, so this is how the first admin exists.
 */
@Component
public class AdminBootstrap implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminBootstrap.class);

    private final BootstrapAdminProperties properties;
    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final Clock clock;

    public AdminBootstrap(
            BootstrapAdminProperties properties, UserRepository users, PasswordEncoder passwordEncoder, Clock clock) {
        this.properties = properties;
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.clock = clock;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!StringUtils.hasText(properties.email()) || !StringUtils.hasText(properties.password())) {
            return;
        }
        String email = properties.email().trim().toLowerCase(Locale.ROOT);
        if (users.existsByEmail(email)) {
            return;
        }
        users.save(new User(email, passwordEncoder.encode(properties.password()), Set.of(Role.ADMIN), clock.instant()));
        log.info("Bootstrap admin user created");
    }
}
