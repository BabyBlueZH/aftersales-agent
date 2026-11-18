package dev.aftersales.assistant;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import java.time.Duration;
import java.util.Arrays;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import tools.jackson.databind.json.JsonMapper;

final class DemoModel implements ModelGateway {
    private static final Pattern ORDER = Pattern.compile("当前订单号：(\\d+)");
    private static final Pattern ITEM = Pattern.compile("(?:明细|商品)\\s*(\\d+)");
    private static final Pattern QUANTITY = Pattern.compile("(?:少了|少|缺了|缺)\\s*(\\d+)\\s*件");
    private final JsonMapper json;

    DemoModel(JsonMapper json) {
        this.json = json;
    }

    @Override
    public ChatResponse chat(ChatRequest request, Duration remaining) {
        var system = ((SystemMessage) request.messages().getFirst()).text();
        var turns = request.messages().stream().filter(UserMessage.class::isInstance)
                .map(message -> ((UserMessage) message).singleText()).toList();
        var latest = turns.getLast();
        var input = String.join("，", turns);
        var policyRef = policyRef(latest);
        if (policyRef != null) {
            return result(Map.of("kind", "ANSWER", "refs", new String[]{policyRef}));
        }
        if (!input.contains("申报") && !input.contains("少") && !input.contains("漏发") && !input.contains("缺")) {
            return result(Map.of("kind", "MANUAL"));
        }
        var itemId = extract(ITEM, input);
        if (itemId == null) {
            return result(Map.of("kind", "ASK", "field", "ITEM"));
        }
        var quantity = extract(QUANTITY, input);
        if (quantity == null) {
            return result(Map.of("kind", "ASK", "field", "QUANTITY"));
        }
        var description = Arrays.stream(input.split("[，。；\\n]"))
                .filter(part -> part.startsWith("情况：") || part.startsWith("描述："))
                .map(part -> part.substring(3).strip()).filter(part -> !part.isEmpty())
                .collect(Collectors.joining("；"));
        if (description.isEmpty()) {
            return result(Map.of("kind", "ASK", "field", "DESCRIPTION"));
        }
        if (!request.messages().stream().anyMatch(ToolExecutionResultMessage.class::isInstance)) {
            var orderId = extract(ORDER, system);
            return message(AiMessage.from(ToolExecutionRequest.builder().id("mock-lookup")
                    .name("lookup_current_order").arguments(json.writeValueAsString(Map.of("orderId", orderId))).build()));
        }
        return result(Map.of("kind", "DRAFT", "itemId", itemId, "quantity", quantity, "description", description,
                "refs", new String[]{"MS-01@1.0", "MS-02@1.0"}));
    }

    private String policyRef(String input) {
        if (input.contains("退款") || input.contains("进度") || input.contains("补寄")) {
            return "MS-03@1.0";
        }
        if (input.contains("材料") || input.contains("怎么填")) {
            return "MS-02@1.0";
        }
        if (input.contains("适用") || input.contains("资格")) {
            return "MS-01@1.0";
        }
        return null;
    }

    private Long extract(Pattern pattern, String input) {
        var match = pattern.matcher(input);
        Long result = null;
        try {
            while (match.find()) {
                result = Long.parseLong(match.group(1));
            }
        } catch (NumberFormatException failure) {
            return null;
        }
        return result;
    }

    private ChatResponse result(Map<String, ?> fields) {
        return message(AiMessage.from(json.writeValueAsString(fields)));
    }

    private ChatResponse message(AiMessage message) {
        return ChatResponse.builder().aiMessage(message).build();
    }
}
