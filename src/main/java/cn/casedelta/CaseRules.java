package cn.casedelta;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;
import java.util.*;
import static cn.casedelta.BusinessException.require;
import static cn.casedelta.Types.*;

/**
 * 根据样本的 200/400 约定判断请求，包括故意越界和省略字段的合法负向测试。
 * @author Codex
 * @since 2026-12-24
 */
@Component
class CaseRules {
    private static final Set<String> KEYS = Set.of("caseId", "method", "path", "query", "body",
            "expectedStatus", "reason");

    TestCase readCase(JsonNode item, Map<String, Operation> operations, String generatedId) {
        require(item != null && item.isObject(), "每条用例应为 JSON 对象。");
        for (var property : item.properties()) {
            require(KEYS.contains(property.getKey()), "未知用例字段：" + property.getKey());
        }
        String id = generatedId;
        if (id == null) {
            require(item.path("caseId").isTextual(), "请填写字符串类型的 caseId。");
            id = item.get("caseId").textValue();
        }
        require(id.matches("[A-Za-z0-9_-]{1,64}"), "用例编号格式无效：" + id);
        String key = item.path("method").asText() + " " + item.path("path").asText();
        Operation op = operations.get(key);
        require(op != null, id + " 未匹配到接口 " + key);
        require(!item.has(op.method().equals("GET") ? "body" : "query"), id + " 的参数位置应为 " + op.location());
        JsonNode status = item.path("expectedStatus");
        require(status.isIntegralNumber() && status.canConvertToInt()
                && (status.intValue() == 200 || status.intValue() == 400), id + " 预期状态码应为 200 或 400。");
        return createCase(id, op, item.path(op.location()), status.intValue());
    }

    TestCase createCase(String id, Operation op, JsonNode input, int status) {
        require(input != null && input.isObject(), id + " 请提供 " + op.location() + " 对象。");
        for (var entry : input.properties()) {
            Field field = op.fields().get(entry.getKey());
            require(field != null, id + " 含未声明字段 " + entry.getKey());
            JsonNode value = entry.getValue();
            boolean correctType = field.type().equals("integer")
                    ? value.isIntegralNumber() && value.canConvertToInt()
                    : value.isTextual() && value.textValue().length() <= 1024;
            require(correctType, id + " 的 " + entry.getKey() + " 应为 " + field.type() + " 类型的标量。");
        }
        boolean query = op.method().equals("GET");
        return new TestCase(id, op.method(), op.path(), query ? input : null, query ? null : input, status);
    }

    List<String> findViolations(Operation op, JsonNode input) {
        List<String> issues = new ArrayList<>();
        for (Field field : op.fields().values()) {
            JsonNode value = input.get(field.name());
            if (value == null) {
                if (field.required()) {
                    issues.add("缺少必填字段 " + field.name());
                }
            } else if (field.type().equals("integer")) {
                if (field.minimum() != null && value.intValue() < field.minimum()) {
                    issues.add(field.name() + " 低于下限 " + field.minimum());
                }
                if (field.maximum() != null && value.intValue() > field.maximum()) {
                    issues.add(field.name() + " 超过上限 " + field.maximum());
                }
            } else {
                String text = value.textValue();
                if (field.minLength() != null && text.codePointCount(0, text.length()) < field.minLength()) {
                    issues.add(field.name() + " 长度不足");
                }
                if (!field.choices().isEmpty() && !field.choices().contains(text)) {
                    issues.add(field.name() + " 不接受 " + text);
                }
            }
        }
        return issues;
    }

    int predict(Operation op, JsonNode input) {
        return findViolations(op, input).isEmpty() ? 200 : 400;
    }

    String signature(TestCase request) {
        ObjectNode ordered = ((ObjectNode) request.input()).objectNode();
        TreeMap<String, JsonNode> fields = new TreeMap<>();
        request.input().properties().forEach(entry -> fields.put(entry.getKey(), entry.getValue()));
        ordered.setAll(fields);
        return request.key() + " " + ordered;
    }
}
