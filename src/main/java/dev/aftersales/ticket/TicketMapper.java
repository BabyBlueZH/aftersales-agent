package dev.aftersales.ticket;

import java.util.List;
import java.util.Optional;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

@Mapper
interface TicketMapper {
    String TICKET_COLUMNS = "id, order_id, item_id, missing_quantity, description, status, created_at";

    @Insert("""
            INSERT INTO aftersales_ticket (id, customer, order_id, item_id, missing_quantity, description, status,
                                           draft_id, draft_version)
            VALUES (#{ticketId}, #{customer}, #{request.orderId}, #{request.itemId}, #{request.missingQuantity},
                    #{request.description}, 'SUBMITTED', #{draftId,jdbcType=VARCHAR}, #{version,jdbcType=INTEGER})
            """)
    int insert(@Param("ticketId") String ticketId, @Param("customer") String customer,
               @Param("request") TicketService.CreateRequest request, @Param("draftId") String draftId,
               @Param("version") Integer version);

    @Insert("""
            INSERT INTO ticket_history (ticket_id, status, actor)
            VALUES (#{ticketId}, #{status}, #{actor})
            """)
    int insertHistory(@Param("ticketId") String ticketId, @Param("status") String status,
                      @Param("actor") String actor);

    @Select("SELECT " + TICKET_COLUMNS + " FROM aftersales_ticket WHERE customer = #{customer}"
            + " ORDER BY created_at DESC, id DESC LIMIT 100")
    List<TicketService.TicketView> ownedTickets(String customer);

    @Select("SELECT " + TICKET_COLUMNS + " FROM aftersales_ticket WHERE id = #{id} AND customer = #{customer}")
    Optional<TicketService.TicketView> findOwned(@Param("id") String id, @Param("customer") String customer);

    @Select("SELECT " + TICKET_COLUMNS + " FROM aftersales_ticket WHERE status IN ('SUBMITTED', 'IN_PROGRESS')"
            + " ORDER BY created_at, id LIMIT 100")
    List<TicketService.TicketView> queue();

    @Select("SELECT " + TICKET_COLUMNS + " FROM aftersales_ticket WHERE id = #{id}")
    Optional<TicketService.TicketView> find(String id);

    @Select("SELECT status, created_at FROM ticket_history WHERE ticket_id = #{id} ORDER BY id")
    List<TicketService.HistoryEntry> history(String id);

    @Update("UPDATE aftersales_ticket SET status = #{next} WHERE id = #{id} AND status = #{expected}")
    int transition(@Param("id") String id, @Param("expected") String expected, @Param("next") String next);
}
