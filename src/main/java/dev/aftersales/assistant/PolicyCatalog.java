package dev.aftersales.assistant;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Component
class PolicyCatalog {
    private final List<Clause> clauses;

    PolicyCatalog(JsonMapper json) throws IOException {
        try (var input = new ClassPathResource("policies/aftersales-1.json").getInputStream()) {
            clauses = List.copyOf(json.readValue(input, new TypeReference<List<Clause>>() {}));
        }
    }

    List<Citation> select(String question, boolean full) {
        var text = question.toLowerCase(Locale.ROOT);
        return clauses.stream()
                .filter(clause -> full || clause.keywords().stream().anyMatch(text::contains))
                .map(clause -> new Citation(clause.id(), clause.version(), clause.title(), clause.text()))
                .toList();
    }

    record Clause(String id, String version, String title, String text, List<String> keywords) {}
    record Citation(String id, String version, String title, String text) {
        String ref() {
            return id + "@" + version;
        }
    }
}
