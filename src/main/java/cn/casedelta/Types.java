package cn.casedelta;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;

/**
 * 贯穿解析、生成和评测的不可变值对象。请求体用 JSON 节点保留数字类型与缺失字段。
 * @author Codex
 * @since 2026-12-24
 */
final class Types {
    private Types() {}

    enum Mode { A, B, C }

    record Source(String id, String title) {}
    record Bundle(JsonNode v1, JsonNode v2, JsonNode cases) {}

    record Field(String name, String type, boolean required, Integer minimum, Integer maximum,
                 Integer minLength, List<String> choices) {}

    record Operation(String method, String path, String title, Map<String, Field> fields) {
        String key() {
            return method + " " + path;
        }

        String location() {
            return method.equals("GET") ? "query" : "body";
        }
    }

    record Change(String method, String path, String field, String rule,
                  Object before, Object after) {
        String key() {
            return method + " " + path;
        }
    }

    record TestCase(String caseId, String method, String path, JsonNode query, JsonNode body,
                    int expectedStatus) {
        String key() {
            return method + " " + path;
        }

        JsonNode input() {
            return method.equals("GET") ? query : body;
        }

        TestCase withStatus(int status) {
            return new TestCase(caseId, method, path, query, body, status);
        }
    }

    record Proposal(TestCase request, String action, Integer oldStatus, String reason) {}
    record Analysis(String sourceId, String title, String oldVersion, String newVersion,
                    List<Operation> operations, List<Change> changes, List<Proposal> proposals,
                    boolean executable) {}

    record Usage(int promptTokens, int completionTokens, long elapsedMillis) {}
    record CandidateBatch(String state, String model, String detail, String prompt,
                          String raw, JsonNode candidates, Usage usage) {}
    record Rejection(int position, String category, String reason) {}
    record Generation(CandidateBatch batch, List<Proposal> additions, List<Rejection> rejected) {}

    record Outcome(TestCase request, String action, Integer oldStatus, String reason,
                   Integer actualStatus, List<String> points) {}

    record Metrics(int executed, int passed, int truePositive, List<String> falsePositive,
                   List<String> falseNegative, List<String> covered, List<String> missed) {}

    record Run(String id, String createdAt, Mode mode, Analysis analysis, Generation generation,
               List<Outcome> outcomes, Metrics metrics) {}
    record Edit(String caseId, boolean accepted, JsonNode input, Integer expectedStatus) {}
    record Review(String savedAt, List<Edit> edits, List<TestCase> cases) {}
    record Report(Run run, Review review) {}
    record History(String id, String title, String sourceId, String mode, String state,
                   String createdAt, int added, Integer covered, Integer total, boolean reviewed) {}
}
