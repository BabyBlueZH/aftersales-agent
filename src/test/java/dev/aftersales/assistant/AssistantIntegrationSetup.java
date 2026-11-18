package dev.aftersales.assistant;

import dev.langchain4j.model.chat.response.ChatResponse;
import java.time.Duration;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.json.JsonMapper;

@TestConfiguration
public class AssistantIntegrationSetup {
    @Bean
    ModelGateway testAssistant(JsonMapper json) {
        var demo = new DemoModel(json);
        return (request, remaining) -> {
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
}
