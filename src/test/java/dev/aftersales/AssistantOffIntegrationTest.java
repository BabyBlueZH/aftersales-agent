package dev.aftersales;

import static org.assertj.core.api.Assertions.assertThat;

import dev.aftersales.ticket.TicketService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest(properties = {"AFTERSALES_DEMO_PASSWORD=local-integration-test-only",
        "aftersales.assistant.mode=off"})
@ActiveProfiles("demo")
@EnabledIfEnvironmentVariable(named = "AFTERSALES_DB_TEST", matches = "1")
class AssistantOffIntegrationTest {
    @Autowired
    private TicketService tickets;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void createsAndProcessesTicketWithNoModelGateway() {
        var receipt = tickets.create("customer-a", new TicketService.CreateRequest(1001, 101, 1, "盒子里少一件"));
        tickets.transition("support", receipt.ticketId(), "IN_PROGRESS");
        var finished = tickets.transition("support", receipt.ticketId(), "RESOLVED");

        assertThat(finished.ticket().status()).isEqualTo("RESOLVED");
        assertThat(finished.history()).hasSize(3);
        assertThat(jdbc.queryForObject("SELECT customer FROM aftersales_ticket WHERE id = ?", String.class,
                receipt.ticketId())).isEqualTo("customer-a");
    }
}
