package dev.aftersales.ticket;

import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class DraftService {
    private final DraftMapper drafts;
    private final TicketService tickets;

    DraftService(DraftMapper drafts, TicketService tickets) {
        this.drafts = drafts;
        this.tickets = tickets;
    }

    @Transactional
    public DraftView save(String customer, TicketService.CreateRequest request) {
        tickets.validate(customer, request);
        var id = UUID.randomUUID().toString();
        drafts.insert(id, customer, request);
        return new DraftView(id, 1, request);
    }

    @Transactional
    public DraftView edit(String customer, String id, int version, TicketService.CreateRequest request) {
        var draft = lock(customer, id);
        if (draft.version() != version || drafts.confirmed(id).isPresent() || draft.orderId() != request.orderId()) {
            throw conflict();
        }
        tickets.validate(customer, request);
        drafts.edit(id, request);
        return new DraftView(id, version + 1, request);
    }

    @Transactional
    public TicketService.Receipt confirm(String customer, String id, int version) {
        var draft = lock(customer, id);
        var confirmed = drafts.confirmed(id);
        if (confirmed.isPresent()) {
            var existing = confirmed.orElseThrow();
            if (existing.version() != version) {
                throw conflict();
            }
            return new TicketService.Receipt(existing.ticketId(), existing.status());
        }
        if (draft.version() != version) {
            throw conflict();
        }
        return tickets.createFromDraft(customer, draft.submission(), id, version);
    }

    private DraftMapper.Draft lock(String customer, String id) {
        return drafts.lockOwned(id, customer)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "草稿不存在"));
    }

    private ResponseStatusException conflict() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "草稿已更新或确认，请重新核对");
    }

    public record DraftView(String id, int version, TicketService.CreateRequest submission) {}
}
