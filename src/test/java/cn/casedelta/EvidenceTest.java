package cn.casedelta;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

/**
 * 用独立样本清单复核归档数据，防止把同一路径外的同名取值或重复命中算成新增覆盖。
 * @author Codex
 * @since 2026-12-24
 */
class EvidenceTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void recountOutcomesAndCheckForCrossFieldMixups() throws IOException {
        var reference = mapper.readTree(Files.readString(Path.of("src/main/resources/samples/reference/eval.json")));
        Set<String> uniqueIds = new HashSet<>();
        Set<String> prompts = new HashSet<>();
        for (String name : List.of("A-1", "B-1", "C-1", "C-2", "C-3")) {
            var run = mapper.readTree(Files.readString(Path.of("evidence/eval/" + name + ".json"))).get("run");
            assertThat(uniqueIds.add(run.get("id").textValue())).isTrue();
            var covered = new TreeSet<String>();
            int passed = 0;
            for (JsonNode row : run.get("outcomes")) {
                var request = row.get("request");
                if (!row.get("actualStatus").equals(request.get("expectedStatus"))) {
                    continue;
                }
                passed++;
                for (var point : reference.get("coveragePoints")) {
                    if (hits(request, point)) {
                        covered.add(point.get("pointId").textValue());
                    }
                }
            }
            JsonNode metrics = run.get("metrics");
            assertThat(metrics.get("passed").intValue()).isEqualTo(passed);
            assertThat(metrics.get("executed").intValue()).isEqualTo(run.get("outcomes").size());
            assertThat(metrics.get("covered")).isEqualTo(mapper.<JsonNode>valueToTree(covered));
            if (name.startsWith("C")) {
                String prompt = run.at("/generation/batch/prompt").textValue();
                assertThat(prompt).doesNotContain("v2Decisions", "coveragePoints", "T8", "reference/");
                prompts.add(prompt);
                assertThat(covered).contains("T5").doesNotContain("T8");
                assertThat(run.at("/generation/batch/model").asText()).isEqualTo("Qwen3-0.6B-Q8_0");
            }
        }
        assertThat(prompts).hasSize(1);
    }

    private boolean hits(JsonNode request, JsonNode point) {
        if (!request.get("path").equals(point.get("path")) || !request.get("method").equals(point.get("method"))
                || !request.get("expectedStatus").equals(point.get("expectedStatus"))) {
            return false;
        }
        var input = request.get(point.get("location").textValue());
        var value = input.get(point.get("field").textValue());
        return switch (point.get("predicate").asText()) {
            case "equal" -> point.get("value").equals(value);
            case "absent" -> value == null;
            case "non_empty_string" -> value != null && value.isTextual() && !value.asText().isEmpty();
            default -> false;
        };
    }
}
