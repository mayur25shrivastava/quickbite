package com.quickbite.ai.api;

import com.quickbite.ai.api.dto.ChatRequest;
import com.quickbite.ai.api.dto.ChatResponse;
import com.quickbite.ai.rag.ChatService;
import com.quickbite.ai.usage.UsageLog;
import com.quickbite.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/ai")
public class AiController {

    private final ChatService chat;
    private final UsageLog usage;

    public AiController(ChatService chat, UsageLog usage) {
        this.chat = chat;
        this.usage = usage;
    }

    /** Ask a question about menus, policies or your own orders. The bearer token is forwarded to the order service for order questions. */
    @PostMapping("/chat")
    public ChatResponse chat(
            Authentication authentication,
            @RequestHeader("Authorization") String authorization,
            @Valid @RequestBody ChatRequest request) {
        return chat.chat(user(authentication).id(), authorization, request.message());
    }

    /** What the signed-in user's chat questions have used so far: calls, tokens, dollars, cache hits. */
    @GetMapping("/usage/me")
    public UsageLog.Totals myUsage(Authentication authentication) {
        return usage.totalsFor(user(authentication).id());
    }

    private static AuthenticatedUser user(Authentication authentication) {
        return (AuthenticatedUser) authentication.getPrincipal();
    }
}
