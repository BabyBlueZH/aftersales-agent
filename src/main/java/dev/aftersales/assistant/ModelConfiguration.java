package dev.aftersales.assistant;

import dev.langchain4j.model.openai.OpenAiChatModel;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.web.servlet.ServletListenerRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.web.util.HttpSessionMutexListener;
import tools.jackson.databind.json.JsonMapper;

@Configuration
class ModelConfiguration {
    static final Duration REQUEST_LIMIT = Duration.ofSeconds(8);
    static final String DEEPSEEK_MODEL = "deepseek-flash";

    @Bean
    ServletListenerRegistrationBean<HttpSessionMutexListener> sessionMutex() {
        return new ServletListenerRegistrationBean<>(new HttpSessionMutexListener());
    }

    @Bean(destroyMethod = "shutdownNow")
    ExecutorService assistantExecutor() {
        return new ThreadPoolExecutor(4, 4, 0, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(8), Thread.ofVirtual().name("assistant-", 0).factory());
    }

    @Bean
    @ConditionalOnProperty(name = "aftersales.assistant.mode", havingValue = "mock")
    ModelGateway mock(JsonMapper json) {
        return new DemoModel(json);
    }

    @Bean
    @ConditionalOnProperty(name = "aftersales.assistant.mode", havingValue = "deepseek")
    ModelGateway deepSeek(Environment environment) {
        return deepSeek(environment.getRequiredProperty("DEEPSEEK_API_KEY"), "https://api.deepseek.com");
    }

    ModelGateway deepSeek(String apiKey, String baseUrl) {
        if (apiKey.isBlank()) {
            throw new IllegalArgumentException("DEEPSEEK_API_KEY must not be blank");
        }
        return (request, remaining) -> {
            try {
                return OpenAiChatModel.builder()
                        .apiKey(apiKey)
                        .baseUrl(baseUrl)
                        .modelName(DEEPSEEK_MODEL)
                        .timeout(remaining.compareTo(REQUEST_LIMIT) < 0 ? remaining : REQUEST_LIMIT)
                        .maxRetries(0)
                        .temperature(0.0)
                        .maxTokens(500)
                        .logRequests(false)
                        .logResponses(false)
                        .customParameters(Map.of("thinking", Map.of("type", "disabled")))
                        .build()
                        .chat(request);
            } catch (RuntimeException failure) {
                throw new IllegalStateException("DeepSeek API request failed: " + failure.getClass().getSimpleName());
            }
        };
    }

    @Bean
    @ConditionalOnProperty(name = "aftersales.assistant.mode", havingValue = "qwen")
    ModelGateway qwen(Environment environment) {
        var apiKey = environment.getRequiredProperty("DASHSCOPE_API_KEY");
        var baseUrl = environment.getProperty("aftersales.assistant.base-url",
                "https://dashscope.aliyuncs.com/compatible-mode/v1");
        var modelName = environment.getProperty("aftersales.assistant.model", "qwen-plus");
        if (apiKey.isBlank()) {
            throw new IllegalArgumentException("DASHSCOPE_API_KEY must not be blank");
        }
        return (request, remaining) -> OpenAiChatModel.builder()
                .apiKey(apiKey)
                .baseUrl(baseUrl)
                .modelName(modelName)
                .timeout(remaining.compareTo(REQUEST_LIMIT) < 0 ? remaining : REQUEST_LIMIT)
                .maxRetries(0)
                .temperature(0.0)
                .maxTokens(500)
                .customParameters(Map.of("enable_thinking", false))
                .build()
                .chat(request);
    }
}
