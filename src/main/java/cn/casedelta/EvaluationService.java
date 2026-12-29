package cn.casedelta;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.stream.Collectors;
import static cn.casedelta.Types.*;

/**
 * 在本机 V2 端点执行内置样本。先冻结候选和响应，再用独立参考文件计算指标。
 * @author Codex
 * @since 2026-12-24
 */
@Slf4j
@Service
@RequiredArgsConstructor
class EvaluationService {
    private final ServletWebServerApplicationContext server;
    private final ResourceFiles files;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    Run evaluate(String id, String time, Mode mode, Analysis analysis, Generation generation) {
        var all = new ArrayList<>(analysis.proposals());
        all.addAll(generation.additions());
        List<Outcome> outcomes = new ArrayList<>();
        if (!analysis.executable()) {
            for (Proposal proposal : all) {
                outcomes.add(new Outcome(proposal.request(), proposal.action(), proposal.oldStatus(), proposal.reason(), null, List.of()));
            }
            return new Run(id, time, mode, analysis, generation, outcomes, null);
        }
        List<Integer> statuses = all.stream().map(item -> executeLocal(item.request())).toList();
        JsonNode reference = files.readReference(analysis.sourceId());
        var points = reference.get("coveragePoints");
        for (int index = 0; index < all.size(); index++) {
            Proposal proposal = all.get(index);
            int status = statuses.get(index);
            var hits = new ArrayList<String>();
            if (status == proposal.request().expectedStatus()) {
                for (var point : points) {
                    if (matches(proposal.request(), point)) {
                        hits.add(point.get("pointId").asText());
                    }
                }
            }
            outcomes.add(new Outcome(proposal.request(), proposal.action(), proposal.oldStatus(), proposal.reason(), status, hits));
        }
        var metrics = score(outcomes, reference);
        log.info("执行完成，实验={}，通过={}/{}，命中={}", id, metrics.passed(), metrics.executed(), metrics.covered());
        return new Run(id, time, mode, analysis, generation, outcomes, metrics);
    }

    private int executeLocal(TestCase request) {
        int port = server.getWebServer().getPort();
        String path = "http://127.0.0.1:" + port + request.path();
        HttpRequest.Builder builder = HttpRequest.newBuilder().timeout(Duration.ofSeconds(3));
        if ("GET".equals(request.method())) {
            String args = request.query().properties().stream()
                    .map(entry -> entry.getKey() + "=" + URLEncoder.encode(entry.getValue().asText(), StandardCharsets.UTF_8))
                    .collect(Collectors.joining("&"));
            builder.uri(URI.create(args.isEmpty() ? path : path + "?" + args)).GET();
        } else {
            builder.uri(URI.create(path)).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(request.body().toString()));
        }
        try {
            return http.send(builder.build(), HttpResponse.BodyHandlers.discarding()).statusCode();
        } catch (IOException failure) {
            log.warn("本地执行失败，用例={}，接口={}", request.caseId(), request.path(), failure);
            return 0;
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            return 0;
        }
    }

    private boolean matches(TestCase request, JsonNode point) {
        if (!request.method().equals(point.get("method").asText()) || !request.path().equals(point.get("path").asText())
                || request.expectedStatus() != point.get("expectedStatus").asInt()) {
            return false;
        }
        JsonNode values = point.get("location").asText().equals("query") ? request.query() : request.body();
        if (values == null) {
            return false;
        }
        JsonNode value = values.path(point.get("field").asText());
        return switch (point.get("predicate").asText()) {
            case "absent" -> value.isMissingNode();
            case "non_empty_string" -> value.isTextual() && !value.textValue().isEmpty();
            case "equal" -> value.equals(point.get("value"));
            default -> throw new BusinessException("无法识别的评分条件：" + point.get("pointId"));
        };
    }

    private Metrics score(List<Outcome> rows, JsonNode reference) {
        var expected = new LinkedHashSet<String>();
        for (var decision : reference.get("v2Decisions")) {
            if (decision.get("decision").asText().equals("revise")) {
                expected.add(decision.get("caseId").asText());
            }
        }
        int passed = 0;
        int correct = 0;
        var extras = new ArrayList<String>();
        var hits = new TreeSet<String>();
        for (Outcome row : rows) {
            if (row.actualStatus() == row.request().expectedStatus()) {
                passed++;
            }
            hits.addAll(row.points());
            if (row.action().equals("revise")) {
                if (expected.remove(row.request().caseId())) {
                    correct++;
                } else {
                    extras.add(row.request().caseId());
                }
            }
        }
        var missed = new ArrayList<String>();
        for (var point : reference.get("coveragePoints")) {
            String pointId = point.get("pointId").asText();
            if (!hits.contains(pointId)) {
                missed.add(pointId);
            }
        }
        return new Metrics(rows.size(), passed, correct, extras, List.copyOf(expected), List.copyOf(hits), missed);
    }
}
