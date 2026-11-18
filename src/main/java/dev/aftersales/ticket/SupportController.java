package dev.aftersales.ticket;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.security.Principal;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/support/tickets")
class SupportController {
    private final TicketService tickets;

    SupportController(TicketService tickets) {
        this.tickets = tickets;
    }

    @GetMapping
    List<TicketService.TicketView> queue() {
        return tickets.queue();
    }

    @GetMapping("/{id}")
    TicketService.TicketDetail detail(@PathVariable String id) {
        return tickets.supportDetail(id);
    }

    @PatchMapping("/{id}/status")
    TicketService.TicketDetail transition(Principal user, @PathVariable String id,
                                          @Valid @RequestBody ChangeStatus request) {
        return tickets.transition(user.getName(), id, request.status());
    }

    record ChangeStatus(@NotBlank String status) {}
}
