package dev.aftersales.ticket;

import java.util.Optional;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
interface DraftMapper {
    @Insert("""
            INSERT INTO ticket_draft (id, customer, order_id, item_id, missing_quantity, description)
            VALUES (#{id}, #{customer}, #{request.orderId}, #{request.itemId}, #{request.missingQuantity},
                    #{request.description})
            """)
    void insert(@Param("id") String id, @Param("customer") String customer,
                @Param("request") TicketService.CreateRequest request);

    @Select("""
            SELECT id, order_id, item_id, missing_quantity, description, version
            FROM ticket_draft WHERE id = #{id} AND customer = #{customer} FOR UPDATE
            """)
    Optional<Draft> lockOwned(@Param("id") String id, @Param("customer") String customer);

    @Select("""
            SELECT id AS ticket_id, draft_version AS version, status FROM aftersales_ticket
            WHERE draft_id = #{id} ORDER BY draft_version DESC LIMIT 1 FOR UPDATE
            """)
    Optional<Confirmed> confirmed(String id);

    @Update("""
            UPDATE ticket_draft SET item_id = #{request.itemId}, missing_quantity = #{request.missingQuantity},
                                    description = #{request.description}, version = version + 1
            WHERE id = #{id}
            """)
    void edit(@Param("id") String id, @Param("request") TicketService.CreateRequest request);

    record Confirmed(String ticketId, int version, String status) {}
    record Draft(String id, long orderId, long itemId, int missingQuantity, String description, int version) {
        TicketService.CreateRequest submission() {
            return new TicketService.CreateRequest(orderId, itemId, missingQuantity, description);
        }
    }
}
