package com.quickbite.auth.api;

import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Small ADMIN-only endpoint that proves role-based authorization works (see SecurityConfig). */
@RestController
@RequestMapping("/api/auth/admin")
public class AdminController {

    @GetMapping("/ping")
    public Map<String, String> ping() {
        return Map.of("status", "ok", "scope", "admin");
    }
}
