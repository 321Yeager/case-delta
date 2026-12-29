package cn.casedelta;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import static cn.casedelta.Types.*;
import static cn.casedelta.BusinessException.require;

/**
 * 用同一份修订结果分别执行规则和模型补充，并按统一标准筛选，保留拦截原因。
 * @author Codex
 * @since 2026-12-24
 */
@Slf4j
@Service
@RequiredArgsConstructor
class GenerationService {
    private final ModelClient model;
    private final ObjectMapper mapper;
    private final CaseRules rules;

    Generation generate(Analysis analysis, Mode mode) {
        if (mode == Mode.A || analysis.changes().isEmpty()) {
            String message = mode == Mode.A ? "只复用或修订历史请求。" : "两版无约束差异，跳过补充。";
            return new Generation(new CandidateBatch("completed", null, message, null, null, mapper.createArrayNode(), null),
                    List.of(), List.of());
        }
        Map<String, Operation> operations = analysis.operations().stream()
                .collect(Collectors.toMap(Operation::key, Function.identity()));
        Set<String> changed = analysis.changes().stream().map(Change::key).collect(Collectors.toSet());
        operations.keySet().retainAll(changed);
        CandidateBatch batch = mode == Mode.B ? buildRules(analysis, operations) : model.generate(analysis);
        return filter(analysis, mode, operations, batch);
    }

    private CandidateBatch buildRules(Analysis analysis, Map<String, Operation> operations) {
        ArrayNode candidates = mapper.createArrayNode();
        for (Change change : analysis.changes()) {
            Operation op = operations.get(change.key());
            ObjectNode base = buildValidInput(op);
            if ("required".equals(change.rule())) {
                // 优先沿用已验证的正常值，防止仅换一个示例编号就得到“新增”用例。
                analysis.proposals().stream().map(Proposal::request)
                        .filter(request -> request.key().equals(op.key()) && request.expectedStatus() == 200)
                        .findFirst().ifPresent(request -> base.set(change.field(), request.input().get(change.field())));
            }
            for (Object value : suggestValues(change, base)) {
                ObjectNode input = base.deepCopy();
                if (value == null) {
                    input.remove(change.field());
                } else {
                    input.set(change.field(), mapper.valueToTree(value));
                }
                ObjectNode candidate = candidates.addObject();
                candidate.put("method", op.method()).put("path", op.path());
                candidate.set(op.location(), input);
                candidate.put("expectedStatus", rules.predict(op, input));
                candidate.put("reason", switch (change.rule()) {
                    case "maximum" -> "检查 " + change.field() + " 的新旧边界";
                    case "required" -> "检查 " + change.field() + (value == null ? " 缺失" : " 存在");
                    default -> "检查 " + change.field() + " 的枚举值 " + value;
                });
            }
        }
        return new CandidateBatch("completed", null, "固定规则提出 " + candidates.size() + " 条候选。",
                null, null, candidates, null);
    }

    private ObjectNode buildValidInput(Operation operation) {
        ObjectNode input = mapper.createObjectNode();
        for (Field field : operation.fields().values()) {
            if (!field.choices().isEmpty()) {
                input.put(field.name(), field.choices().getFirst());
            } else if (field.type().equals("integer")) {
                int number = field.minimum() == null ? 1 : field.minimum();
                input.put(field.name(), field.maximum() == null ? number : Math.min(number, field.maximum()));
            } else {
                String example = "SAMPLE";
                int length = field.minLength() == null ? 1 : field.minLength();
                input.put(field.name(), example + "X".repeat(Math.max(0, length - example.length())));
            }
        }
        return input;
    }

    private Collection<?> suggestValues(Change change, ObjectNode base) {
        return switch (change.rule()) {
            case "maximum" -> List.of(change.after(), (int) change.after() + 1, change.before());
            case "required" -> Arrays.asList(null, base.get(change.field()));
            case "enum" -> {
                Set<Object> values = new LinkedHashSet<>((List<?>) change.before());
                values.addAll((List<?>) change.after());
                yield values;
            }
            default -> throw new BusinessException("不支持的规则 " + change.rule());
        };
    }

    // 模型只选择字段值。接口、参数位置和未变字段由 Java 从本轮契约中恢复。
    private JsonNode expandSuggestion(Analysis analysis, Map<String, Operation> operations, JsonNode item) {
        JsonNode index = item.path("id");
        require(index.isIntegralNumber() && index.canConvertToInt() && index.intValue() > 0
                && index.intValue() <= analysis.changes().size(), "变更序号无效。");
        require(item.has("value") && item.has("expectedStatus") && item.path("reason").isTextual()
                && item.size() == 4, "模型须返回 id、value、expectedStatus、reason 四个字段。");
        Change change = analysis.changes().get(index.intValue() - 1);
        var operation = operations.get(change.key());
        ObjectNode input = buildValidInput(operation);
        if (item.get("value").isNull()) {
            input.remove(change.field());
        } else {
            input.set(change.field(), item.get("value"));
        }
        ObjectNode proposal = mapper.createObjectNode();
        proposal.put("method", change.method()).put("path", change.path());
        proposal.set(operation.location(), input);
        proposal.set("expectedStatus", item.get("expectedStatus"));
        proposal.set("reason", item.get("reason"));
        return proposal;
    }

    private Generation filter(Analysis analysis, Mode mode, Map<String, Operation> operations, CandidateBatch batch) {
        Set<String> ids = new HashSet<>();
        Map<String, Integer> seen = new HashMap<>();
        for (Proposal proposal : analysis.proposals()) {
            TestCase request = proposal.request();
            ids.add(request.caseId());
            seen.put(rules.signature(request), request.expectedStatus());
        }
        List<Proposal> additions = new ArrayList<>();
        List<Rejection> rejected = new ArrayList<>();
        int index = 0;
        int serial = 0;
        for (JsonNode item : batch.candidates()) {
            index++;
            try {
                while (ids.contains(mode + "-" + (serial + 1))) {
                    serial++;
                }
                JsonNode candidate = mode == Mode.C ? expandSuggestion(analysis, operations, item) : item;
                TestCase request = rules.readCase(candidate, operations, mode + "-" + (serial + 1));
                String reason = item.path("reason").asText("").strip();
                require(!reason.isBlank(), "缺少补充理由。");
                String signature = rules.signature(request);
                Integer existing = seen.get(signature);
                if (existing != null) {
                    boolean duplicate = existing == request.expectedStatus();
                    rejected.add(new Rejection(index, duplicate ? "duplicate" : "conflict",
                            duplicate ? "请求和预期已有覆盖" : "同一请求已有不同预期，需人工核对"));
                    continue;
                }
                Operation op = operations.get(request.key());
                require(request.expectedStatus() == rules.predict(op, request.input()), "预期与新版约束不一致。");
                additions.add(new Proposal(request, "add", null, reason));
                seen.put(signature, request.expectedStatus());
                serial++;
            } catch (BusinessException malformed) {
                rejected.add(new Rejection(index, "invalid", malformed.getMessage()));
            }
        }
        log.info("候选筛选完成，方案={}，新增={}，拦截={}", mode, additions.size(), rejected.size());
        return new Generation(batch, additions, rejected);
    }
}
