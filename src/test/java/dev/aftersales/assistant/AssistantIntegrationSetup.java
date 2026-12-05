package dev.aftersales.assistant;

import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.model.chat.response.ChatResponse;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.json.JsonMapper;

@TestConfiguration
public class AssistantIntegrationSetup {
    @Bean
    ModelGateway testAssistant(JsonMapper json, CountDownLatch streamFinalReply) {
        var demo = new DemoModel(json);
        return (request, remaining) -> {
            if (request.messages().getLast() instanceof ToolExecutionResultMessage
                    && request.messages().stream().anyMatch(message -> message.toString().contains("流式验收样例"))) {
                try {
                    streamFinalReply.await();
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                }
            }
            if (request.messages().getLast().toString().contains("超时样例")) {
                try {
                    Thread.sleep(Duration.ofSeconds(5));
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                }
                return ChatResponse.builder().build();
            }
            return demo.chat(request, remaining);
        };
    }

    @Bean
    CountDownLatch streamFinalReply() {
        return new CountDownLatch(1);
    }
}
