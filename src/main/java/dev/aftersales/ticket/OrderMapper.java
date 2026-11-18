package dev.aftersales.ticket;

import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
interface OrderMapper {
    @Select("""
            SELECT id, status FROM sales_order
            WHERE customer = #{customer}
            ORDER BY id
            """)
    List<OrderHeader> listOwned(String customer);

    @Select("""
            SELECT id, status FROM sales_order
            WHERE id = #{orderId} AND customer = #{customer}
            """)
    Optional<OrderHeader> findOwned(@Param("orderId") long orderId, @Param("customer") String customer);

    @Select("""
            SELECT id, product_name, purchased_quantity FROM order_item
            WHERE order_id = #{orderId} ORDER BY id
            """)
    List<OrderItem> items(long orderId);

    record OrderHeader(long id, String status) {}
    record OrderItem(long id, String productName, int purchasedQuantity) {}
}
