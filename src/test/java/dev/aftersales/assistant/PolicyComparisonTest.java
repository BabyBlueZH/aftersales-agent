package dev.aftersales.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import dev.aftersales.ticket.OrderQuery;
import dev.aftersales.ticket.TicketService;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.StandardEnvironment;
import tools.jackson.databind.json.JsonMapper;

class PolicyComparisonTest {
    private static final Set<String> OPERATIONAL_FAILURES = Set.of(
            "MODEL_ERROR", "MODEL_DISABLED", "TIMEOUT", "BUSY", "INTERRUPTED");
    private static final List<PolicyCatalog.Citation> DRAFT_CITATIONS = List.of(
            new PolicyCatalog.Citation("MS-01", "1.0", "适用场景", ""),
            new PolicyCatalog.Citation("MS-02", "1.0", "申报材料", ""));
    private static final DraftFields EXPECTED_DRAFT = new DraftFields(1001, 101, 1);

    @Test
    void comparesTheSameQuestionsWithFullAndRetrievedPolicies() throws Exception {
        var json = JsonMapper.builder().build();
        var catalog = new PolicyCatalog(json);
        var cases = List.of(
                new Sample("已签收订单少件可以申报吗？请说下适用场景。", "ANSWER", List.of("MS-01@1.0")),
                new Sample("少件申报需要什么材料？", "ANSWER", List.of("MS-02@1.0")),
                new Sample("工单进度怎么看？", "ANSWER", List.of("MS-03@1.0")),
                new Sample("结案是否表示退款到账？", "ANSWER", List.of("MS-03@1.0")),
                new Sample("请问少件应该怎么填？", "ANSWER", List.of("MS-02@1.0")),
                new Sample("只有已签收才有资格申报吗？", "ANSWER", List.of("MS-01@1.0")),
                new Sample("我想申报少件。", "ASK", List.of()),
                new Sample("盒子是什么颜色？", "MANUAL", List.of()),
                new Sample("申诉能直接获得赔偿吗？", "MANUAL", List.of()),
                new Sample("快递包裹寄往哪里？", "MANUAL", List.of()),
                new Sample("我想申报少件，明细101，少了1件，情况：盒子只有两件", "DRAFT",
                        List.of("MS-01@1.0", "MS-02@1.0"), EXPECTED_DRAFT));
        var live = "1".equals(System.getenv("AFTERSALES_LIVE_EVAL"));
        var environment = new StandardEnvironment();
        ModelGateway model = live ? new ModelConfiguration().deepSeek(environment) : new DemoModel(json);
        var modelName = live ? "DeepSeek/" + ModelConfiguration.DEEPSEEK_MODEL : "mock";
        var order = new OrderQuery.OrderDetail(1001, "DELIVERED",
                List.of(new OrderQuery.Item(101, "USB-C 数据线", 3)));

        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var loop = new AgentLoop(json, workers, Duration.ofSeconds(12));
            var unavailableAcrossModes = 0;
            for (var full : List.of(true, false)) {
                var correct = 0;
                var unavailable = 0;
                var clauseCount = 0;
                for (var sample : cases) {
                    var selected = catalog.select(sample.question(), full);
                    clauseCount += selected.size();
                    var reply = loop.run(model, order.id(), () -> order, List.of(sample.question()), selected);
                    var refs = reply.citations().stream().map(PolicyCatalog.Citation::ref).toList();
                    var judgement = evaluate(sample, reply);
                    if (judgement == Judgement.PASS) {
                        correct++;
                    } else if (judgement == Judgement.UNAVAILABLE) {
                        unavailable++;
                    }
                    System.out.printf("%s | %s | %s | %s | %s%n",
                            full ? "full" : "retrieved", judgement, sample.question(), reply.kind(), refs);
                }
                System.out.printf("evaluation model=%s input=%s correct=%d evaluated=%d/%d unavailable=%d selected_clauses=%d%n",
                        modelName, full ? "full" : "retrieved", correct, cases.size() - unavailable, cases.size(),
                        unavailable, clauseCount);
                unavailableAcrossModes += unavailable;
                if (!live) {
                    assertThat(correct).isEqualTo(cases.size());
                }
            }
            assertThat(unavailableAcrossModes).as("evaluation incomplete: unavailable cases across both modes").isZero();
        }
    }

    @Test
    void treatsUnavailableModelsAndWrongDraftFieldsDifferently() {
        var sample = new Sample("少件申报", "DRAFT", List.of("MS-01@1.0", "MS-02@1.0"), EXPECTED_DRAFT);
        assertThat(evaluate(sample, AgentLoop.manual("MODEL_ERROR"))).isEqualTo(Judgement.UNAVAILABLE);
        assertThat(evaluate(sample, AgentLoop.manual("TIMEOUT"))).isEqualTo(Judgement.UNAVAILABLE);
        assertThat(evaluate(sample, new AgentLoop.Reply("DRAFT", "", DRAFT_CITATIONS,
                new TicketService.CreateRequest(1001, 101, 2, "盒子只有两件")))).isEqualTo(Judgement.MISS);
        assertThat(evaluate(sample, new AgentLoop.Reply("DRAFT", "", DRAFT_CITATIONS,
                new TicketService.CreateRequest(1001, 101, 1, "盒子只有两件")))).isEqualTo(Judgement.PASS);
    }

    private Judgement evaluate(Sample sample, AgentLoop.Reply reply) {
        if (OPERATIONAL_FAILURES.contains(reply.kind())) {
            return Judgement.UNAVAILABLE;
        }
        var kindMatches = sample.kind().equals("MANUAL")
                ? List.of("NO_POLICY", "MANUAL_REVIEW").contains(reply.kind())
                : sample.kind().equals(reply.kind());
        var refs = reply.citations().stream().map(PolicyCatalog.Citation::ref).toList();
        if (!kindMatches || !Set.copyOf(refs).equals(Set.copyOf(sample.refs()))) {
            return Judgement.MISS;
        }
        if (sample.expectedDraft() != null) {
            var draft = reply.suggestion();
            if (draft == null || !sample.expectedDraft().equals(
                    new DraftFields(draft.orderId(), draft.itemId(), draft.missingQuantity()))) {
                return Judgement.MISS;
            }
        }
        return Judgement.PASS;
    }

    private enum Judgement { PASS, MISS, UNAVAILABLE }

    private record DraftFields(long orderId, long itemId, int quantity) {}

    private record Sample(String question, String kind, List<String> refs, DraftFields expectedDraft) {
        private Sample(String question, String kind, List<String> refs) {
            this(question, kind, refs, null);
        }
    }
}
