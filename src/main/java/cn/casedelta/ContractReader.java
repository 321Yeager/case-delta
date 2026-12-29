package cn.casedelta;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;
import java.util.*;
import static cn.casedelta.BusinessException.require;
import static cn.casedelta.Types.*;

/**
 * 解析课堂实验使用的 OpenAPI 3.0 子集，显式指出超出范围的结构。
 * @author Codex
 * @since 2026-12-24
 */
@Component
class ContractReader {
    private static final Set<String> FIELD_KEYS = Set.of("type", "minimum", "maximum",
            "minLength", "enum", "description", "title", "example", "default");
    private static final Set<String> OPERATION_KEYS = Set.of("tags", "summary", "description",
            "operationId", "responses", "parameters", "requestBody", "deprecated", "externalDocs");

    Map<String, Operation> read(JsonNode spec, String label) {
        require(spec != null && spec.path("openapi").asText().matches("3\\.0\\.\\d+"),
                label + " 需要 OpenAPI 3.0.x 的 JSON 文档。");
        require(spec.at("/info/version").isTextual() && !spec.at("/info/version").asText().isBlank(),
                label + " 缺少 info.version。");
        JsonNode paths = spec.path("paths");
        require(paths.isObject() && !paths.isEmpty() && paths.size() <= 50,
                label + " 的 paths 需要包含 1～50 条路径。");
        Map<String, Operation> operations = new LinkedHashMap<>();
        for (var pathEntry : paths.properties()) {
            String path = pathEntry.getKey();
            require(path.matches("/[A-Za-z0-9_./~-]*") && !path.contains("..") && !path.contains("//"),
                    label + " 仅支持固定路径，请检查 " + path);
            JsonNode methods = pathEntry.getValue();
            require(methods.isObject() && !methods.isEmpty(), path + " 缺少操作定义。");
            for (var entry : methods.properties()) {
                String verb = entry.getKey();
                require(verb.equals("get") || verb.equals("post"), path + " 暂不支持 " + verb);
                String method = verb.toUpperCase(Locale.ROOT);
                String context = label + " " + method + " " + path;
                JsonNode definition = entry.getValue();
                checkKeys(definition, OPERATION_KEYS, context);
                require(definition.at("/responses/200").isObject() && definition.at("/responses/400").isObject(),
                        context + " 需要声明实验约定的 200 和 400 两种响应。");
                var fields = method.equals("GET") ? readQuery(definition, context) : readBody(definition, context);
                require(fields.size() <= 20, context + " 超过 20 个字段。");
                String title = definition.path("summary").asText(path);
                var operation = new Operation(method, path, title, fields);
                operations.put(operation.key(), operation);
            }
        }
        return operations;
    }

    private Map<String, Field> readQuery(JsonNode definition, String context) {
        require(!definition.has("requestBody"), context + " 的 GET 只支持查询参数。");
        var fields = new LinkedHashMap<String, Field>();
        JsonNode parameters = definition.path("parameters");
        require(parameters.isMissingNode() || parameters.isArray(), context + " 的 parameters 应为数组。");
        for (JsonNode param : parameters) {
            checkKeys(param, Set.of("in","name","required","schema","description","example","deprecated"), context);
            require("query".equals(param.path("in").asText()), context + " 只支持 query 参数。");
            String name = param.path("name").asText("");
            require(!fields.containsKey(name), context + " 的参数重名：" + name);
            require(!param.has("required") || param.get("required").isBoolean(), name + " 的 required 应为布尔值。");
            fields.put(name, readField(name, param.path("schema"), param.path("required").asBoolean(), context));
        }
        return fields;
    }

    private Map<String, Field> readBody(JsonNode definition, String context) {
        require(!definition.has("parameters"), context + " 的 POST 只支持 JSON 请求体。");
        JsonNode body = definition.path("requestBody");
        require(body.path("required").isBoolean() && body.path("required").asBoolean(),
                context + " 须提交 JSON 对象，字段是否必填由 schema.required 决定。");
        JsonNode schema = body.at("/content/application~1json/schema");
        checkKeys(schema, Set.of("type", "properties", "required", "additionalProperties", "description", "example"), context);
        JsonNode properties = schema.path("properties");
        require("object".equals(schema.path("type").asText()) && properties.isObject(),
                context + " 需要单层 JSON 对象及其 properties。");
        JsonNode required = schema.path("required");
        require(required.isMissingNode() || required.isArray(), context + " 的 required 应为字段名数组。");
        Set<String> names = new HashSet<>();
        for (JsonNode field : required) {
            require(field.isTextual() && properties.has(field.asText()) && names.add(field.asText()),
                    context + " 中的必填字段无定义或重复：" + field);
        }
        var fields = new LinkedHashMap<String, Field>();
        for (var entry : properties.properties()) {
            String name = entry.getKey();
            fields.put(name, readField(name, entry.getValue(), names.contains(name), context));
        }
        return fields;
    }

    private Field readField(String name, JsonNode schema, boolean required, String context) {
        String where = context + " 的字段 " + name;
        require(name.matches("[a-zA-Z_][a-zA-Z0-9_-]{0,63}"), where + " 名称格式无效。");
        checkKeys(schema, FIELD_KEYS, where);
        String type = schema.path("type").asText("");
        require(type.equals("string") || type.equals("integer"), where + " 仅支持 string 或 integer。");
        Integer min = readInt(schema, "minimum", where);
        Integer max = readInt(schema, "maximum", where);
        Integer length = readInt(schema, "minLength", where);
        List<String> choices = new ArrayList<>();
        if (type.equals("integer")) {
            require(length == null && !schema.has("enum"), where + " 的整数只支持上下界。");
            require(min == null || max == null || min <= max, where + " 上限必须大于等于下限。");
        } else {
            require(min == null && max == null && (length == null || length >= 0 && length <= 256),
                    where + " 的字符串约束不在范围内。");
            if (schema.has("enum")) {
                JsonNode values = schema.get("enum");
                require(values.isArray() && !values.isEmpty() && values.size() <= 50, where + " 的 enum 需要 1～50 个值。");
                for (JsonNode value : values) {
                    require(value.isTextual() && !choices.contains(value.asText())
                            && (length == null || value.asText().codePointCount(0, value.asText().length()) >= length),
                            where + " 含重复或不合法的枚举值。");
                    choices.add(value.asText());
                }
                Collections.sort(choices);
            }
        }
        return new Field(name, type, required, min, max, length, choices);
    }

    private Integer readInt(JsonNode schema, String name, String where) {
        if (!schema.has(name)) {
            return null;
        }
        JsonNode number = schema.get(name);
        require(number.isIntegralNumber() && number.canConvertToInt(), where + " 的 " + name + " 应为 32 位整数。");
        return number.intValue();
    }

    private void checkKeys(JsonNode node, Set<String> supported, String context) {
        require(node.isObject(), context + " 需要直接声明的对象。");
        for (var entry : node.properties()) {
            require(supported.contains(entry.getKey()), context + " 暂不支持属性 " + entry.getKey());
        }
    }
}
