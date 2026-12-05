package dev.aftersales.assistant;

import dev.aftersales.ticket.OrderQuery;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import org.springframework.web.util.WebUtils;
import tools.jackson.databind.json.JsonMapper;

@RestController
class AssistantController {
    private static final Logger LOG = LoggerFactory.getLogger(AssistantController.class);
    private static final String MEMORY_KEY = AssistantController.class.getName() + ".memory";
    private static final int HISTORY_LIMIT = 4;
    private final ModelGateway model;
    private final OrderQuery orders;
    private final PolicyCatalog policies;
    private final AgentLoop agent;
    private final JsonMapper json;

    AssistantController(ObjectProvider<ModelGateway> model, OrderQuery orders, PolicyCatalog policies,
                        JsonMapper json, @Qualifier("assistantExecutor") ExecutorService workers,
                        @Value("${aftersales.assistant.budget:12s}") Duration budget) {
        this.model = model.getIfAvailable();
        this.orders = orders;
        this.policies = policies;
        this.json = json;
        this.agent = new AgentLoop(json, workers, budget);
    }

    @PostMapping("/api/assistant/chat")
    AgentLoop.Reply chat(Principal principal, HttpSession session, @Valid @RequestBody Turn input) {
        var username = principal.getName();
        orders.getOwned(username, input.orderId());
        return answer(username, session, input, () -> {});
    }

    @PostMapping(path = "/api/assistant/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    ResponseEntity<StreamingResponseBody> events(Principal principal, HttpSession session, HttpServletResponse response,
                                                @Valid @RequestBody Run input) {
        var username = principal.getName();
        orders.getOwned(username, input.turn().orderId());
        return ResponseEntity.ok().contentType(MediaType.TEXT_EVENT_STREAM).cacheControl(CacheControl.noStore())
                .body(output -> stream(output, response, username, session, input));
    }

    private void stream(OutputStream output, HttpServletResponse response, String username, HttpSession session, Run input)
            throws IOException {
        writeEvent(output, response, Map.of("type", "RUN_STARTED", "threadId", input.threadId(), "runId", input.runId()));
        AgentLoop.Reply reply;
        try {
            reply = answer(username, session, input.turn(), () -> {
                try {
                    writeEvent(output, response, Map.of("type", "CUSTOM", "name", "aftersales.order_checked",
                            "value", Map.of("status", "checked")));
                } catch (IOException failure) {
                    throw new UncheckedIOException(failure);
                }
            });
        } catch (UncheckedIOException failure) {
            throw failure.getCause();
        } catch (RuntimeException failure) {
            LOG.warn("Assistant stream failed: {}", failure.getClass().getSimpleName());
            writeEvent(output, response, Map.of("type", "RUN_ERROR", "code", "STREAM_ERROR",
                    "message", "助手请求未成功，可使用手动表单。"));
            return;
        }
        writeEvent(output, response, Map.of("type", "RUN_FINISHED", "threadId", input.threadId(), "runId", input.runId(),
                "result", reply));
    }

    private void writeEvent(OutputStream output, HttpServletResponse response, Map<String, ?> event) throws IOException {
        output.write(("data: " + json.writeValueAsString(event) + "\n\n").getBytes(StandardCharsets.UTF_8));
        response.flushBuffer();
    }

    private AgentLoop.Reply answer(String username, HttpSession session, Turn input, Runnable orderChecked) {
        if (model == null) {
            return AgentLoop.manual("MODEL_DISABLED");
        }
        History previous;
        History next;
        synchronized (WebUtils.getSessionMutex(session)) {
            previous = (History) session.getAttribute(MEMORY_KEY);
            var turns = !Boolean.TRUE.equals(input.resetContext()) && previous != null && previous.username().equals(username)
                    && previous.orderId() == input.orderId()
                    ? new ArrayList<>(previous.turns()) : new ArrayList<String>();
            turns.add(input.message().strip());
            if (turns.size() > HISTORY_LIMIT) {
                turns.removeFirst();
            }
            next = new History(username, input.orderId(), List.copyOf(turns));
            session.setAttribute(MEMORY_KEY, next);
        }
        var clauses = policies.select(String.join(" ", next.turns()), false);
        var reply = agent.run(model, input.orderId(), () -> orders.getOwned(username, input.orderId()), next.turns(),
                clauses, orderChecked);
        synchronized (WebUtils.getSessionMutex(session)) {
            if (session.getAttribute(MEMORY_KEY) != next) {
                return AgentLoop.manual("TURN_SUPERSEDED");
            }
        }
        return reply;
    }

    record Turn(@Positive long orderId, @NotBlank @Size(max = 500) String message, Boolean resetContext) {}
    record Run(@NotBlank @Size(max = 80) String threadId, @NotBlank @Size(max = 80) String runId,
               @NotNull @Valid Turn turn) {}
    private record History(String username, long orderId, List<String> turns) {}
}
