package dev.aftersales.ticket;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class TicketService {
    private final OrderQuery orders;
    private final TicketMapper tickets;

    TicketService(OrderQuery orders, TicketMapper tickets) {
        this.orders = orders;
        this.tickets = tickets;
    }

    @Transactional
    public Receipt create(String customer, CreateRequest request) {
        return createFromDraft(customer, request, null, null);
    }

    Receipt createFromDraft(String customer, CreateRequest request, String draftId, Integer version) {
        validate(customer, request);
        var ticketId = UUID.randomUUID().toString();
        tickets.insert(ticketId, customer, request, draftId, version);
        tickets.insertHistory(ticketId, "SUBMITTED", customer);
        return new Receipt(ticketId, "SUBMITTED");
    }

    public void validate(String customer, CreateRequest request) {
        var order = orders.getOwned(customer, request.orderId());
        if (!order.status().equals("DELIVERED")) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "只有已签收订单可以申报少件");
        }
        var item = order.items().stream().filter(candidate -> candidate.id() == request.itemId()).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "商品不在该订单中"));
        if (request.missingQuantity() < 1 || request.missingQuantity() > item.purchasedQuantity()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "少件数量必须在 1 到购买数量之间");
        }
        if (request.description() == null || request.description().isBlank() || request.description().length() > 500) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "描述必须填写且不能超过 500 字符");
        }
    }

    List<TicketView> listOwned(String customer) {
        return tickets.ownedTickets(customer);
    }

    TicketDetail detail(String customer, String id) {
        return detail(tickets.findOwned(id, customer).orElseThrow(TicketService::missingTicket));
    }

    List<TicketView> queue() {
        return tickets.queue();
    }

    TicketDetail supportDetail(String id) {
        return detail(tickets.find(id).orElseThrow(TicketService::missingTicket));
    }

    @Transactional
    public TicketDetail transition(String supportAgent, String id, String next) {
        var ticket = tickets.find(id).orElseThrow(TicketService::missingTicket);
        var allowed = switch (ticket.status()) {
            case "SUBMITTED" -> "IN_PROGRESS";
            case "IN_PROGRESS" -> "RESOLVED";
            default -> null;
        };
        if (allowed == null || !allowed.equals(next) || tickets.transition(id, ticket.status(), next) != 1) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "工单状态已变更或不允许此操作");
        }
        tickets.insertHistory(id, next, supportAgent);
        return supportDetail(id);
    }

    private TicketDetail detail(TicketView ticket) {
        return new TicketDetail(ticket, tickets.history(ticket.id()));
    }

    private static ResponseStatusException missingTicket() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "工单不存在");
    }

    public record CreateRequest(@Positive long orderId, @Positive long itemId, @Positive int missingQuantity,
                                @NotBlank @Size(max = 500) String description) {}
    public record Receipt(String ticketId, String status) {}
    public record TicketView(String id, long orderId, long itemId, int missingQuantity, String description,
                             String status, Instant createdAt) {}
    public record HistoryEntry(String status, Instant createdAt) {}
    public record TicketDetail(TicketView ticket, List<HistoryEntry> history) {}
}
