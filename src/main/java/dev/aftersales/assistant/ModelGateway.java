package dev.aftersales.assistant;

import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import java.time.Duration;

@FunctionalInterface
interface ModelGateway {
    ChatResponse chat(ChatRequest request, Duration remaining);
}
