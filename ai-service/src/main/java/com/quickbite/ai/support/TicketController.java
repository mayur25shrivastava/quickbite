package com.quickbite.ai.support;

import com.quickbite.ai.support.dto.CloseTicketRequest;
import com.quickbite.ai.support.dto.TicketRequest;
import com.quickbite.ai.support.dto.TicketResponse;
import com.quickbite.common.security.AuthenticatedUser;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/ai")
public class TicketController {

    private final TicketService tickets;

    public TicketController(TicketService tickets) {
        this.tickets = tickets;
    }

    /** Open a ticket. 202: stored now, triaged asynchronously (poll GET /tickets/{id}). */
    @PostMapping("/tickets")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public TicketResponse create(Authentication authentication, @RequestHeader("Authorization") String authorization,
                                 @Valid @RequestBody TicketRequest request) {
        AuthenticatedUser user = (AuthenticatedUser) authentication.getPrincipal();
        return tickets.create(user.id(), authorization, request.text(), request.orderId());
    }

    @GetMapping("/tickets/mine")
    public List<TicketResponse> mine(Authentication authentication) {
        return tickets.mine(((AuthenticatedUser) authentication.getPrincipal()).id());
    }

    @GetMapping("/tickets/{id}")
    public TicketResponse get(Authentication authentication, @PathVariable UUID id) {
        return tickets.get(((AuthenticatedUser) authentication.getPrincipal()).id(), id);
    }

    /** ADMIN: tickets by status (default HANDED_OFF: the ones waiting for a human). */
    @GetMapping("/admin/tickets")
    public List<TicketResponse> byStatus(@RequestParam(required = false) String status) {
        return tickets.byStatus(status);
    }

    /** ADMIN: the human's answer; closes the ticket. */
    @PostMapping("/admin/tickets/{id}/close")
    public TicketResponse close(@PathVariable UUID id, @Valid @RequestBody CloseTicketRequest request) {
        return tickets.close(id, request.resolution());
    }
}
