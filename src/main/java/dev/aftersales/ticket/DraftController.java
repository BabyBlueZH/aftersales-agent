package dev.aftersales.ticket;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.security.Principal;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/tickets/drafts")
class DraftController {
    private final DraftService drafts;

    DraftController(DraftService drafts) {
        this.drafts = drafts;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    DraftService.DraftView save(Principal user, @Valid @RequestBody TicketService.CreateRequest request) {
        return drafts.save(user.getName(), request);
    }

    @PutMapping("/{id}")
    DraftService.DraftView edit(Principal user, @PathVariable String id, @Valid @RequestBody EditRequest request) {
        return drafts.edit(user.getName(), id, request.version(), request.submission());
    }

    @PostMapping("/{id}/confirm")
    TicketService.Receipt confirm(Principal user, @PathVariable String id, @Valid @RequestBody ConfirmRequest request) {
        return drafts.confirm(user.getName(), id, request.version());
    }

    record EditRequest(@Positive int version, @NotNull @Valid TicketService.CreateRequest submission) {}
    record ConfirmRequest(@Positive int version) {}
}
