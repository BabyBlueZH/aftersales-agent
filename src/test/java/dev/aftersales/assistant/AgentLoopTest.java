package dev.aftersales.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import dev.aftersales.ticket.OrderQuery;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.model.chat.response.ChatResponse;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class AgentLoopTest {
    private static final List<String> TURNS = List.of("申报少件，明细101，少了1件，情况：盒子只有两件");
    private static final List<PolicyCatalog.Citation> POLICIES = List.of(
            new PolicyCatalog.Citation("MS-01", "1.0", "适用场景", "已签收可以申报少件"),
            new PolicyCatalog.Citation("MS-02", "1.0", "申报资料", "填写商品、数量与说明"));
    private static final OrderQuery.OrderDetail ORDER =
            new OrderQuery.OrderDetail(1001, "DELIVERED", List.of(new OrderQuery.Item(101, "USB-C 数据线", 3)));
    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void roundTripReturnsOnlyDraftAndVerifiedCitations() {
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var loop = new AgentLoop(json, workers, Duration.ofSeconds(2));
            var count = new AtomicInteger();
            var mock = new DemoModel(json);
            var reply = loop.run((request, remaining) -> {
                if (count.incrementAndGet() == 2) {
                    assertThat(request.messages()).last().isInstanceOf(ToolExecutionResultMessage.class);
                }
                return mock.chat(request, remaining);
            }, 1001, () -> ORDER, TURNS, POLICIES);
            assertThat(count.get()).isEqualTo(2);
            assertThat(reply.kind()).isEqualTo("DRAFT");
            assertThat(reply.suggestion().itemId()).isEqualTo(101L);
            assertThat(reply.suggestion().missingQuantity()).isEqualTo(1);
            assertThat(reply.citations()).extracting(PolicyCatalog.Citation::ref)
                    .containsExactly("MS-01@1.0", "MS-02@1.0");
        }
    }

    @Test
    void emptyPoliciesHallucinatedReferencesAndMissingDetailsDoNotCreateDrafts() {
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var loop = new AgentLoop(json, workers, Duration.ofSeconds(2));
            var mock = new DemoModel(json);
            assertThat(loop.run(mock, 1001, () -> ORDER, TURNS, List.of()).kind()).isEqualTo("NO_POLICY");
            assertThat(loop.run((request, remaining) -> response(AiMessage.from("""
                    {"kind":"ANSWER","refs":["MS-01@99"]}""")), 1001, () -> ORDER, TURNS, POLICIES).kind())
                    .isEqualTo("NO_POLICY");
            var ask = loop.run(mock, 1001, () -> ORDER, List.of("我想申报少件"), POLICIES);
            assertThat(ask.kind()).isEqualTo("ASK");
            assertThat(ask.suggestion()).isNull();
        }
    }

    @Test
    void unknownToolsAndMismatchedOrderNeverReachLookup() {
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var loop = new AgentLoop(json, workers, Duration.ofSeconds(2));
            var queried = new AtomicInteger();
            var cases = List.of(tool("call", "create_ticket", "{\"orderId\":1001}"),
                    tool("call", "lookup_current_order", "{\"orderId\":1002}"),
                    tool("call", "lookup_current_order", "{\"orderId\":1001,\"userId\":\"customer-b\"}"),
                    tool("call", "lookup_current_order", "{\"orderId\":1001.1}"));
            for (var invalid : cases) {
                var reply = loop.run((request, remaining) -> response(AiMessage.from(invalid)), 1001, () -> {
                    queried.incrementAndGet();
                    return ORDER;
                }, TURNS, POLICIES);
                assertThat(reply.kind()).isEqualTo("INVALID_TOOL");
            }
            assertThat(queried.get()).isZero();
        }
    }

    @Test
    void repeatedCallsStopAtTheBudget() {
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var loop = new AgentLoop(json, workers, Duration.ofSeconds(2));
            var calls = new AtomicInteger();
            var queries = new AtomicInteger();
            var reply = loop.run((request, remaining) -> response(AiMessage.from(
                    tool("call-" + calls.incrementAndGet(), "lookup_current_order", "{\"orderId\":1001}"))),
                    1001, () -> {
                        queries.incrementAndGet();
                        return ORDER;
                    }, TURNS, POLICIES);
            assertThat(reply.kind()).isEqualTo("TOOL_LIMIT");
            assertThat(calls.get()).isEqualTo(3);
            assertThat(queries.get()).isEqualTo(1);
        }
    }

    @Test
    void blockedModelIsCancelledWithinDeadline() throws Exception {
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var loop = new AgentLoop(json, workers, Duration.ofMillis(250));
            var interrupted = new CountDownLatch(1);
            var start = System.nanoTime();
            var reply = loop.run((request, remaining) -> {
                try {
                    Thread.sleep(Duration.ofSeconds(5));
                    throw new IllegalStateException("model was not cancelled");
                } catch (InterruptedException failure) {
                    interrupted.countDown();
                    throw new IllegalStateException(failure);
                }
            }, 1001, () -> ORDER, TURNS, POLICIES);
            assertThat(reply.kind()).isEqualTo("TIMEOUT");
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
            assertThat(interrupted.await(2, TimeUnit.SECONDS)).isTrue();
        }
    }

    private static ToolExecutionRequest tool(String id, String name, String arguments) {
        return ToolExecutionRequest.builder().id(id).name(name).arguments(arguments).build();
    }

    private static ChatResponse response(AiMessage output) {
        return ChatResponse.builder().aiMessage(output).build();
    }
}
