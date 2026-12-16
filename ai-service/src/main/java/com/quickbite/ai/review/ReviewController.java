package com.quickbite.ai.review;

import com.quickbite.ai.review.dto.ReviewRequest;
import com.quickbite.ai.review.dto.ReviewResponse;
import com.quickbite.ai.review.dto.ReviewSummaryResponse;
import com.quickbite.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/ai")
public class ReviewController {

    private final ReviewService reviews;

    public ReviewController(ReviewService reviews) {
        this.reviews = reviews;
    }

    /** Review a delivered order of yours. 202: stored now, analysed asynchronously (it shows up in the restaurant summary). */
    @PostMapping("/reviews")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ReviewResponse submit(
            Authentication authentication,
            @RequestHeader("Authorization") String authorization,
            @Valid @RequestBody ReviewRequest request) {
        AuthenticatedUser user = (AuthenticatedUser) authentication.getPrincipal();
        return reviews.submit(user.id(), authorization, request.orderId(), request.rating(), request.text());
    }

    /** The rolling summary of a restaurant's reviews. Public. */
    @GetMapping("/restaurants/{restaurantId}/review-summary")
    public ReviewSummaryResponse summary(@PathVariable UUID restaurantId) {
        return reviews.summary(restaurantId);
    }
}
