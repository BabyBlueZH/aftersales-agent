package dev.aftersales.ticket;

import jakarta.validation.Valid;
import java.security.Principal;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class CustomerController {
    private final OrderQuery orders;
    private final TicketService tickets;

    CustomerController(OrderQuery orders, TicketService tickets) {
        this.orders = orders;
        this.tickets = tickets;
    }

    @GetMapping("/api/orders")
    List<OrderQuery.OrderSummary> listOrders(Principal user) {
        return orders.listOwned(user.getName());
    }

    @GetMapping("/api/orders/{id}")
    OrderQuery.OrderDetail order(Principal user, @PathVariable long id) {
        return orders.getOwned(user.getName(), id);
    }

    @PostMapping("/api/tickets")
    @ResponseStatus(HttpStatus.CREATED)
    TicketService.Receipt createTicket(Principal user, @Valid @RequestBody TicketService.CreateRequest request) {
        return tickets.create(user.getName(), request);
    }

    @GetMapping("/api/tickets")
    List<TicketService.TicketView> listTickets(Principal user) {
        return tickets.listOwned(user.getName());
    }

    @GetMapping("/api/tickets/{id}")
    TicketService.TicketDetail ticket(Principal user, @PathVariable String id) {
        return tickets.detail(user.getName(), id);
    }
}
