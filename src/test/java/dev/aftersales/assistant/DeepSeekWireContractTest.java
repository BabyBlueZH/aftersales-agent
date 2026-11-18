package dev.aftersales.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import dev.aftersales.ticket.OrderQuery;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class DeepSeekWireContractTest {
    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void sendsTheToolResultBackThroughTheProviderAdapter() throws IOException {
        var requests = new CopyOnWriteArrayList<JsonNode>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat/completions", exchange -> {
            try (exchange) {
                var request = json.readTree(exchange.getRequestBody());
                requests.add(request);
                var output = response(requests.size());
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, output.length);
                exchange.getResponseBody().write(output);
            }
        });
        server.start();

        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var gateway = new ModelConfiguration().deepSeek("local-contract-only",
                    "http://127.0.0.1:" + server.getAddress().getPort());
            var agent = new AgentLoop(json, workers, Duration.ofSeconds(5));
            var orderLookups = new AtomicInteger();
            var reply = agent.run(gateway, 1001, () -> {
                orderLookups.incrementAndGet();
                return new OrderQuery.OrderDetail(1001, "DELIVERED",
                        List.of(new OrderQuery.Item(101, "模拟商品", 3)));
            }, List.of("明细101少了1件，情况：包装内只有两件。"),
                    List.of(new PolicyCatalog.Citation("MS-01", "1.0", "适用场景", "已签收订单可以申报少件")));

            assertThat(reply.kind()).isEqualTo("DRAFT");
            assertThat(reply.suggestion().missingQuantity()).isEqualTo(1);
            assertThat(orderLookups.get()).isEqualTo(1);
            assertThat(requests).hasSize(2);
            var first = requests.getFirst();
            assertThat(first.path("model").asString()).isEqualTo("deepseek-flash");
            assertThat(first.path("thinking").path("type").asString()).isEqualTo("disabled");
            var tool = first.path("tools").get(0).path("function");
            assertThat(tool.path("name").asString()).isEqualTo("lookup_current_order");
            assertThat(tool.path("parameters").path("properties").path("orderId").path("type").asString())
                    .isEqualTo("integer");

            var messages = requests.getLast().path("messages");
            assertThat(messages.get(2).path("tool_calls").get(0).path("id").asString()).isEqualTo("call-synthetic");
            var result = messages.get(3);
            assertThat(result.path("role").asString()).isEqualTo("tool");
            assertThat(result.path("tool_call_id").asString()).isEqualTo("call-synthetic");
            var order = json.readTree(result.path("content").asString());
            assertThat(order.path("id").longValue()).isEqualTo(1001);
            assertThat(order.path("items").get(0).path("productName").asString()).isEqualTo("模拟商品");
            assertThat(order.has("customer")).isFalse();
        } finally {
            server.stop(0);
        }
    }

    private byte[] response(int callNumber) {
        var message = callNumber == 1
                ? Map.of("role", "assistant", "tool_calls", List.of(Map.of("id", "call-synthetic", "type", "function",
                        "function", Map.of("name", "lookup_current_order", "arguments", "{\"orderId\":1001}"))))
                : Map.of("role", "assistant", "content", json.writeValueAsString(Map.of(
                        "kind", "DRAFT", "itemId", 101, "quantity", 1, "description", "包装内只有两件",
                        "refs", List.of("MS-01@1.0"))));
        return json.writeValueAsString(Map.of("id", "completion-" + callNumber, "object", "chat.completion",
                "model", "deepseek-flash", "choices", List.of(Map.of("index", 0,
                        "finish_reason", callNumber == 1 ? "tool_calls" : "stop", "message", message))))
                .getBytes(StandardCharsets.UTF_8);
    }
}
