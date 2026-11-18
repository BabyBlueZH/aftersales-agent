package dev.aftersales.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import dev.aftersales.ticket.OrderQuery;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(named = "AFTERSALES_LIVE_TEST", matches = "1")
@SpringBootTest(properties = {"AFTERSALES_DEMO_PASSWORD=local-integration-test-only", "aftersales.assistant.mode=off"})
@ActiveProfiles("demo")
class DeepSeekToolSmokeTest {
    @Autowired
    private OrderQuery orders;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void returnsToolRequestAndUsesSyntheticToolResult() {
        var model = new ModelConfiguration().deepSeek(new StandardEnvironment());
        var tool = ToolSpecification.builder().name("lookup_current_order")
                .description("查询订单，返回订单的模拟校验码")
                .parameters(JsonObjectSchema.builder().addIntegerProperty("orderId").required("orderId").build())
                .build();
        var question = UserMessage.from("必须调用 lookup_current_order 查询订单 1001，并原样回复工具给出的校验码。");
        var first = model.chat(ChatRequest.builder().messages(question).toolSpecifications(tool).build(),
                Duration.ofSeconds(8));
        assertThat(first.aiMessage().toolExecutionRequests()).hasSize(1);
        var call = first.aiMessage().toolExecutionRequests().getFirst();
        assertThat(call.name()).isEqualTo("lookup_current_order");
        var json = JsonMapper.builder().build();
        assertThat(json.readTree(call.arguments()).path("orderId").longValue()).isEqualTo(1001);
        var code = "TEST-" + UUID.randomUUID().toString().substring(0, 8);
        var simulatedResult = ToolExecutionResultMessage.from(call, "{\"verificationCode\":\"" + code + "\"}");
        var second = model.chat(ChatRequest.builder().messages(question, first.aiMessage(), simulatedResult)
                .toolSpecifications(tool).build(), Duration.ofSeconds(8));
        assertThat(second.aiMessage().text()).contains(code);
        assertThat(first.modelName()).isNotBlank();
        System.out.printf("DeepSeek official API tool round trip verified. Model reported by provider: %s%n", first.modelName());
    }

    @Test
    void completesTheProjectLoopWithAReadOnlySampleOrder() throws Exception {
        var model = new ModelConfiguration().deepSeek(new StandardEnvironment());
        var json = JsonMapper.builder().build();
        var policies = new PolicyCatalog(json);
        var question = "我想申报订单1001少件。明细101的数据线少了1件，情况是盒子里只收到两根。";
        var ticketsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM aftersales_ticket", Long.class);
        var lookups = new AtomicInteger();
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var loop = new AgentLoop(json, workers, Duration.ofSeconds(12));
            var result = loop.run(model, 1001, () -> {
                lookups.incrementAndGet();
                return orders.getOwned("customer-a", 1001);
            }, List.of(question), policies.select(question, false));

            assertThat(lookups.get()).isEqualTo(1);
            assertThat(result.kind()).isEqualTo("DRAFT");
            assertThat(result.suggestion().orderId()).isEqualTo(1001);
            assertThat(result.suggestion().itemId()).isEqualTo(101);
            assertThat(result.suggestion().missingQuantity()).isEqualTo(1);
            assertThat(result.citations()).extracting(PolicyCatalog.Citation::ref).contains("MS-01@1.0");
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM aftersales_ticket", Long.class)).isEqualTo(ticketsBefore);
            System.out.println("DeepSeek project loop verified: one real MySQL order lookup, valid draft, no ticket written.");
        }
    }
}
