package dev.aftersales;

import static org.assertj.core.api.Assertions.assertThat;

import dev.aftersales.assistant.AssistantIntegrationSetup;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"AFTERSALES_DEMO_PASSWORD=local-integration-test-only", "aftersales.assistant.budget=350ms",
                "aftersales.assistant.mode=off"})
@ActiveProfiles("demo")
@Import(AssistantIntegrationSetup.class)
@EnabledIfEnvironmentVariable(named = "AFTERSALES_DB_TEST", matches = "1")
class ManualOrderIntegrationTest {
    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void enforcesOwnershipAndCreatesOnlyTheValidReport() throws Exception {
        var customer = login("customer-a");
        var other = login("customer-b");
        var support = login("support");

        assertThat(send(customer, "/api/orders", null).body()).contains("1001", "1003").doesNotContain("1002");
        assertThat(send(customer, "/api/orders/1001", null).body()).contains("USB-C");
        assertThat(send(customer, "/api/orders/1002", null).statusCode()).isEqualTo(404);
        assertThat(send(other, "/api/orders/1001", null).statusCode()).isEqualTo(404);
        assertThat(send(support, "/api/orders/1001", null).statusCode()).isEqualTo(403);

        var before = jdbc.queryForObject("SELECT COUNT(*) FROM aftersales_ticket", Integer.class);
        assertThat(send(customer, "/api/tickets", request(1002, 201, "1")).statusCode()).isEqualTo(404);
        assertThat(send(customer, "/api/tickets", request(1001, 201, "1")).statusCode()).isEqualTo(400);
        assertThat(send(customer, "/api/tickets", request(1001, 101, "0")).statusCode()).isEqualTo(400);
        assertThat(send(customer, "/api/tickets", request(1001, 101, "4")).statusCode()).isEqualTo(400);
        assertThat(send(customer, "/api/tickets", request(1001, 101, "1.5")).statusCode()).isEqualTo(400);
        assertThat(send(customer, "/api/tickets", request(1003, 301, "1")).statusCode()).isEqualTo(409);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM aftersales_ticket", Integer.class)).isEqualTo(before);

        var created = send(customer, "/api/tickets", request(1001, 101, "1"));
        assertThat(created.statusCode()).isEqualTo(201);
        var ticketId = json.readTree(created.body()).path("ticketId").asString();
        assertThat(ticketId).isNotBlank();
        assertThat(jdbc.queryForObject("SELECT customer FROM aftersales_ticket WHERE id = ?", String.class, ticketId))
                .isEqualTo("customer-a");
        assertThat(jdbc.queryForObject("SELECT status FROM ticket_history WHERE ticket_id = ?", String.class, ticketId))
                .isEqualTo("SUBMITTED");
        var noCsrf = HttpRequest.newBuilder(uri("/api/tickets")).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(request(1001, 101, "1"))).build();
        assertThat(customer.client().send(noCsrf, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(403);
    }

    @Test
    void handlesTheManualTicketWithRoleAndStatusChecks() throws Exception {
        var customer = login("customer-a");
        var other = login("customer-b");
        var support = login("support");
        var created = send(customer, "/api/tickets", request(1001, 101, "2"));
        assertThat(created.statusCode()).isEqualTo(201);
        var ticketId = json.readTree(created.body()).path("ticketId").asString();
        var customerPath = "/api/tickets/" + ticketId;
        var supportPath = "/api/support/tickets/" + ticketId;

        assertThat(send(customer, "/api/tickets", null).body()).contains(ticketId);
        assertThat(send(other, "/api/tickets", null).body()).doesNotContain(ticketId);
        assertThat(send(other, customerPath, null).statusCode()).isEqualTo(404);
        assertThat(send(support, "/api/support/tickets", null).body()).contains(ticketId);
        assertThat(changeStatus(customer, supportPath, "IN_PROGRESS").statusCode()).isEqualTo(403);
        assertThat(changeStatus(support, supportPath, "RESOLVED").statusCode()).isEqualTo(409);
        assertThat(jdbc.queryForList("SELECT status FROM ticket_history WHERE ticket_id = ? ORDER BY id",
                String.class, ticketId)).containsExactly("SUBMITTED");
        assertThat(changeStatus(support, supportPath, "IN_PROGRESS").statusCode()).isEqualTo(200);
        assertThat(changeStatus(support, supportPath, "IN_PROGRESS").statusCode()).isEqualTo(409);
        assertThat(changeStatus(support, supportPath, "RESOLVED").statusCode()).isEqualTo(200);

        var detail = send(customer, customerPath, null);
        assertThat(detail.statusCode()).isEqualTo(200);
        var body = json.readTree(detail.body());
        assertThat(body.path("ticket").path("status").asString()).isEqualTo("RESOLVED");
        assertThat(body.path("history").size()).isEqualTo(3);
        assertThat(jdbc.queryForList("SELECT status FROM ticket_history WHERE ticket_id = ? ORDER BY id",
                String.class, ticketId)).containsExactly("SUBMITTED", "IN_PROGRESS", "RESOLVED");
        assertThat(send(support, "/api/support/tickets", null).body()).doesNotContain(ticketId);
    }

    @Test
    void rejectsStaleDraftAndConcurrentConfirmationReturnsOneReceipt() throws Exception {
        var customer = login("customer-a");
        var other = login("customer-b");
        var saved = send(customer, "/api/tickets/drafts", request(1001, 101, "1"));
        assertThat(saved.statusCode()).isEqualTo(201);
        var draftId = json.readTree(saved.body()).path("id").asString();
        var draftPath = "/api/tickets/drafts/" + draftId;
        var confirmPath = draftPath + "/confirm";
        var edited = send(customer, draftPath, "PUT", "{\"version\":1,\"submission\":" + request(1001, 101, "2") + "}");
        assertThat(edited.statusCode()).isEqualTo(200);
        assertThat(json.readTree(edited.body()).path("version").intValue()).isEqualTo(2);
        assertThat(send(customer, confirmPath, "{\"version\":1}").statusCode()).isEqualTo(409);
        assertThat(send(other, confirmPath, "{\"version\":2}").statusCode()).isEqualTo(404);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM aftersales_ticket WHERE draft_id = ?",
                Integer.class, draftId)).isZero();

        var competitors = 8;
        var ready = new CountDownLatch(competitors);
        var start = new CountDownLatch(1);
        var receipts = new ArrayList<String>();
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var requests = new ArrayList<Future<HttpResponse<String>>>();
            for (int index = 0; index < competitors; index++) {
                requests.add(workers.submit(() -> {
                    ready.countDown();
                    if (!start.await(5, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("confirmation gate did not open");
                    }
                    return send(customer, confirmPath, "{\"version\":2}");
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (var request : requests) {
                var response = request.get(15, TimeUnit.SECONDS);
                assertThat(response.statusCode()).isEqualTo(200);
                receipts.add(json.readTree(response.body()).path("ticketId").asString());
            }
        }

        var ticketId = receipts.getFirst();
        assertThat(ticketId).isNotBlank();
        assertThat(receipts).containsOnly(ticketId);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM aftersales_ticket WHERE draft_id = ?",
                Integer.class, draftId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT missing_quantity FROM aftersales_ticket WHERE id = ?",
                Integer.class, ticketId)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ticket_history WHERE ticket_id = ?",
                Integer.class, ticketId)).isEqualTo(1);
        var retried = send(customer, confirmPath, "{\"version\":2}");
        assertThat(json.readTree(retried.body()).path("ticketId").asString()).isEqualTo(ticketId);
        assertThat(send(customer, draftPath, "PUT", "{\"version\":2,\"submission\":" + request(1001, 101, "3") + "}")
                .statusCode()).isEqualTo(409);
    }

    private HttpResponse<String> changeStatus(Session session, String path, String status) throws Exception {
        var request = HttpRequest.newBuilder(uri(path + "/status"))
                .header("Content-Type", "application/json").header(session.csrfHeader(), session.csrfToken())
                .method("PATCH", HttpRequest.BodyPublishers.ofString("{\"status\":\"" + status + "\"}"))
                .build();
        return session.client().send(request, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void isolatesTheOrderConversationAndKeepsManualSubmissionAfterTimeout() throws Exception {
        var customer = login("customer-a");
        assertThat(chat(customer, 1002, "我想申报少件").statusCode()).isEqualTo(404);
        var before = jdbc.queryForObject("SELECT COUNT(*) FROM aftersales_ticket", Integer.class);
        var suggestion = json.readTree(chat(customer, 1001, "我想申报少件，明细101，少了1件，情况：盒子只有两件").body());
        assertThat(suggestion.path("kind").asString()).isEqualTo("DRAFT");
        assertThat(suggestion.path("suggestion").path("orderId").longValue()).isEqualTo(1001);
        assertThat(suggestion.path("citations").size()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM aftersales_ticket", Integer.class)).isEqualTo(before);
        var reset = send(customer, "/api/assistant/chat",
                "{\"orderId\":1001,\"message\":\"我想申报少件\",\"resetContext\":true}");
        assertThat(json.readTree(reset.body()).path("kind").asString()).isEqualTo("ASK");
        assertThat(json.readTree(chat(customer, 1003, "盒子是什么颜色？").body()).path("kind").asString())
                .isEqualTo("NO_POLICY");
        assertThat(json.readTree(chat(customer, 1001, "我想申报少件").body()).path("kind").asString())
                .isEqualTo("ASK");
        assertThat(json.readTree(chat(customer, 1001, "少件超时样例").body()).path("kind").asString())
                .isEqualTo("TIMEOUT");
        assertThat(send(customer, "/api/tickets", request(1001, 101, "1")).statusCode()).isEqualTo(201);
        var home = send(customer, "/", null);
        assertThat(home.statusCode()).isEqualTo(200);
        assertThat(home.body()).contains("直接填写申报", "确认并建单");
        assertThat(send(customer, "/app.js", null).statusCode()).isEqualTo(200);
    }

    private HttpResponse<String> chat(Session session, long orderId, String message) throws Exception {
        return send(session, "/api/assistant/chat", "{\"orderId\":" + orderId
                + ",\"message\":" + json.writeValueAsString(message) + "}");
    }

    private Session login(String username) throws Exception {
        var client = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
        var page = client.send(HttpRequest.newBuilder(uri("/login")).GET().build(), HttpResponse.BodyHandlers.ofString());
        var csrf = java.util.regex.Pattern.compile("name=\"_csrf\"[^>]*value=\"([^\"]+)\"").matcher(page.body());
        assertThat(csrf.find()).isTrue();
        var login = HttpRequest.newBuilder(uri("/login"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("username=" + username
                        + "&password=local-integration-test-only&_csrf=" + csrf.group(1)))
                .build();
        assertThat(client.send(login, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(302);
        var result = client.send(HttpRequest.newBuilder(uri("/api/session")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(result.statusCode()).isEqualTo(200);
        JsonNode session = json.readTree(result.body());
        assertThat(session.path("username").asString()).isEqualTo(username);
        return new Session(client, session.path("csrfHeader").asString(), session.path("csrfToken").asString());
    }

    private HttpResponse<String> send(Session session, String path, String body) throws Exception {
        return send(session, path, "POST", body);
    }

    private HttpResponse<String> send(Session session, String path, String method, String body) throws Exception {
        var request = HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(15));
        if (body != null) {
            request.header("Content-Type", "application/json").header(session.csrfHeader(), session.csrfToken())
                    .method(method, HttpRequest.BodyPublishers.ofString(body));
        }
        return session.client().send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }

    private String request(long orderId, long itemId, String quantity) {
        return """
                {"orderId":%d,"itemId":%d,"missingQuantity":%s,"description":"少了一件"}
                """.formatted(orderId, itemId, quantity);
    }

    private record Session(HttpClient client, String csrfHeader, String csrfToken) {}
}
