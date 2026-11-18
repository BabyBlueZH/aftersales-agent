package dev.aftersales.ticket;

import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class OrderQuery {
    private final OrderMapper mapper;

    OrderQuery(OrderMapper mapper) {
        this.mapper = mapper;
    }

    List<OrderSummary> listOwned(String customer) {
        return mapper.listOwned(customer).stream().map(order -> new OrderSummary(order.id(), order.status())).toList();
    }

    public OrderDetail getOwned(String customer, long orderId) {
        var header = mapper.findOwned(orderId, customer)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "订单不存在"));
        var items = mapper.items(orderId).stream()
                .map(item -> new Item(item.id(), item.productName(), item.purchasedQuantity()))
                .toList();
        return new OrderDetail(header.id(), header.status(), items);
    }

    public record OrderSummary(long id, String status) {}
    public record OrderDetail(long id, String status, List<Item> items) {}
    public record Item(long id, String productName, int purchasedQuantity) {}
}
