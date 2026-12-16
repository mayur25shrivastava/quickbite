package com.quickbite.ai.recommend;

import com.quickbite.ai.recommend.dto.RecommendationResponse;
import com.quickbite.common.security.AuthenticatedUser;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/ai")
public class RecommendationController {

    private final RecommendationService recommendations;

    public RecommendationController(RecommendationService recommendations) {
        this.recommendations = recommendations;
    }

    /** Dishes the caller has not tried, ranked for them. {@code limit} defaults to 5, at most 10. */
    @GetMapping("/recommendations")
    public RecommendationResponse recommend(Authentication authentication, @RequestParam(required = false) Integer limit) {
        return recommendations.recommend(((AuthenticatedUser) authentication.getPrincipal()).id(), limit);
    }
}
