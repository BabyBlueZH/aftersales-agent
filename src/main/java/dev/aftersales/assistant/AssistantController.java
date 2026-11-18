package dev.aftersales.assistant;

import dev.aftersales.ticket.OrderQuery;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.security.Principal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.WebUtils;
import tools.jackson.databind.json.JsonMapper;

@RestController
class AssistantController {
    private static final String MEMORY_KEY = AssistantController.class.getName() + ".memory";
    private static final int HISTORY_LIMIT = 4;
    private final ModelGateway model;
    private final OrderQuery orders;
    private final PolicyCatalog policies;
    private final AgentLoop agent;

    AssistantController(ObjectProvider<ModelGateway> model, OrderQuery orders, PolicyCatalog policies,
                        JsonMapper json, @Qualifier("assistantExecutor") ExecutorService workers,
                        @Value("${aftersales.assistant.budget:12s}") Duration budget) {
        this.model = model.getIfAvailable();
        this.orders = orders;
        this.policies = policies;
        this.agent = new AgentLoop(json, workers, budget);
    }

    @PostMapping("/api/assistant/chat")
    AgentLoop.Reply chat(Principal principal, HttpSession session, @Valid @RequestBody Turn input) {
        var username = principal.getName();
        orders.getOwned(username, input.orderId());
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
        var reply = agent.run(model, input.orderId(), () -> orders.getOwned(username, input.orderId()), next.turns(), clauses);
        synchronized (WebUtils.getSessionMutex(session)) {
            if (session.getAttribute(MEMORY_KEY) != next) {
                return AgentLoop.manual("TURN_SUPERSEDED");
            }
        }
        return reply;
    }

    record Turn(@Positive long orderId, @NotBlank @Size(max = 500) String message, Boolean resetContext) {}
    private record History(String username, long orderId, List<String> turns) {}
}
