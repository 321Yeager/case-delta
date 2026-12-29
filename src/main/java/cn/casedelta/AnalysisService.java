package cn.casedelta;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import java.util.*;
import static cn.casedelta.Types.*;
import static cn.casedelta.BusinessException.require;

/**
 * 先按操作对齐，再按字段比较，最后逐请求复算预期。生成阶段看不到评分答案。
 * @author Codex
 * @since 2026-12-24
 */
@Slf4j
@Service
@RequiredArgsConstructor
class AnalysisService {
    private final ContractReader reader;
    private final CaseRules rules;

    Analysis analyze(String sourceId, Bundle bundle, boolean executable) {
        require(bundle != null, "请先提供两版文档和旧用例。");
        var before = reader.read(bundle.v1(), "V1");
        var after = reader.read(bundle.v2(), "V2");
        require(before.keySet().equals(after.keySet()), "请求方法或路径有增删，请人工核对。本实验比较已有接口的字段约束。");
        List<Change> changes = new ArrayList<>();
        for (Operation next : after.values()) {
            compare(before.get(next.key()), next, changes);
        }
        var cases = bundle.cases();
        require(cases != null && cases.isArray() && !cases.isEmpty() && cases.size() <= 500,
                "旧用例应为含 1～500 条记录的 JSON 数组。");
        Set<String> ids = new HashSet<>();
        Set<String> inputs = new HashSet<>();
        List<Proposal> proposals = new ArrayList<>();
        for (var item : cases) {
            TestCase old = rules.readCase(item, before, null);
            require(ids.add(old.caseId()), "旧用例编号重复：" + old.caseId());
            require(inputs.add(rules.signature(old)), old.caseId() + " 与其他旧请求重复，请先合并。");
            var prior = before.get(old.key());
            require(old.expectedStatus() == rules.predict(prior, old.input()),
                    old.caseId() + " 的旧预期与 V1 约束不符，请先检查原始标注。");
            var operation = after.get(old.key());
            List<String> problems = rules.findViolations(operation, old.input());
            int status = problems.isEmpty() ? 200 : 400;
            boolean revised = old.expectedStatus() != status;
            String reason = problems.isEmpty() ? "符合新版约束" : String.join("，", problems);
            proposals.add(new Proposal(old.withStatus(status), revised ? "revise" : "reuse", old.expectedStatus(), reason));
        }
        String title = bundle.v2().at("/info/title").asText("自定义接口").strip();
        require(!title.isEmpty() && title.length() <= 100, "V2 标题须为 1～100 个字符。");
        log.info("版本分析完成，来源={}，差异={}，旧用例={}", sourceId, changes.size(), proposals.size());
        return new Analysis(sourceId, title, bundle.v1().at("/info/version").asText(),
                bundle.v2().at("/info/version").asText(), List.copyOf(after.values()), changes, proposals, executable);
    }

    private void compare(Operation old, Operation next, List<Change> changes) {
        require(old.fields().keySet().equals(next.fields().keySet()), next.key() + " 存在新增或删除字段，请人工核对。");
        for (Field current : next.fields().values()) {
            Field prior = old.fields().get(current.name());
            String where = next.key() + " 的 " + current.name();
            require(current.type().equals(prior.type()) && Objects.equals(prior.minimum(), current.minimum())
                    && Objects.equals(prior.minLength(), current.minLength()), where + " 的类型或下限变化超出实验范围。");
            if (prior.required() != current.required()) {
                require(current.required(), where + " 只支持由选填变为必填。");
                changes.add(new Change(next.method(), next.path(), current.name(), "required", false, true));
            }
            if (!Objects.equals(prior.maximum(), current.maximum())) {
                require(prior.maximum() != null && current.maximum() != null && prior.maximum() > current.maximum(),
                        where + " 只支持已有整数上限降低。");
                changes.add(new Change(next.method(), next.path(), current.name(), "maximum", prior.maximum(), current.maximum()));
            }
            if (!prior.choices().equals(current.choices())) {
                require(!prior.choices().isEmpty() && !current.choices().isEmpty(), where + " 需要两版都列出枚举集合。");
                changes.add(new Change(next.method(), next.path(), current.name(), "enum", prior.choices(), current.choices()));
            }
        }
    }
}
