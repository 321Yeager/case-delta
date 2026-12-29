package cn.casedelta;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Service;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import static cn.casedelta.Types.*;
import static cn.casedelta.BusinessException.require;

/**
 * 串联导入、实验和审核。用同一轮次号防止重试产生第二次模型请求。
 * @author Codex
 * @since 2026-12-24
 */
@Slf4j
@Service
@RequiredArgsConstructor
class ExperimentService implements InitializingBean {
    private final ExperimentMapper store;
    private final ObjectMapper mapper;
    private final ResourceFiles files;
    private final AnalysisService analyzer;
    private final GenerationService generator;
    private final EvaluationService evaluator;
    private final CaseRules rules;

    /** 首次启动时保存两个内置样本，旧实验始终保持原始记录。 */
    @Override
    public void afterPropertiesSet() {
        for (Source sample : ResourceFiles.SAMPLES) {
            if (store.findBundle(sample.id()) == null) {
                store.insertBundle(sample.id(), sample.title(), encode(files.readSample(sample.id())));
            }
            store.updateBundleTitle(sample.id(), sample.title());
        }
    }

    Analysis analyze(String sourceId) {
        Bundle input = getBundle(sourceId);
        return analyzer.analyze(sourceId, input, files.isSample(sourceId));
    }

    Bundle getBundle(String sourceId) {
        require(sourceId != null && !sourceId.isBlank(), "请先选择接口样本。");
        var raw = store.findBundle(sourceId);
        require(raw != null, "找不到接口样本 " + sourceId);
        return decode(raw, Bundle.class);
    }

    Analysis importBundle(Bundle bundle) {
        var raw = encode(bundle);
        require(raw.length() <= 1500000, "单次导入请控制在 150 万字符以内。");
        for (Source sample : ResourceFiles.SAMPLES) {
            if (getBundle(sample.id()).equals(bundle)) {
                return analyze(sample.id());
            }
        }
        String sourceId = UUID.randomUUID().toString();
        Analysis result = analyzer.analyze(sourceId, bundle, false);
        store.insertBundle(sourceId, result.title(), raw);
        return result;
    }

    synchronized Report run(String id, String sourceId, Mode mode) {
        require(id != null && id.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"),
                "实验编号应为小写 UUID。");
        require(mode != null && sourceId != null, "请选择实验方案和数据组。");
        String existing = store.findRun(id);
        if (existing != null) {
            Report prior = getReport(id);
            require(prior.run().analysis().sourceId().equals(sourceId) && prior.run().mode() == mode,
                    "该实验编号已用于另一组输入。");
            return prior;
        }
        Analysis analysis = analyze(sourceId);
        String time = Instant.now().toString();
        Generation generation = generator.generate(analysis, mode);
        Run run = evaluator.evaluate(id, time, mode, analysis, generation);
        Metrics stats = run.metrics();
        Integer covered = stats == null ? null : stats.covered().size();
        Integer total = stats == null ? null : stats.covered().size() + stats.missed().size();
        History history = new History(id, analysis.title(), sourceId, mode.name(),
                generation.batch().state(), time, generation.additions().size(), covered, total, false);
        store.insertRun(history, encode(run));
        return new Report(run, null);
    }

    Report getReport(String id) {
        String raw = store.findRun(id);
        require(raw != null, "找不到实验 " + id);
        String review = store.findReview(id);
        return new Report(decode(raw, Run.class), review == null ? null : decode(review, Review.class));
    }

    synchronized Report review(String id, List<Edit> edits) {
        require(edits != null && edits.stream().noneMatch(Objects::isNull), "请提交完整的审核选择。");
        Report report = getReport(id);
        if (report.review() != null) {
            require(report.review().edits().equals(edits), "这个实验已完成审核，请新建实验保留另一套选择。");
            return report;
        }
        var operations = report.run().analysis().operations().stream()
                .collect(Collectors.toMap(Operation::key, Function.identity()));
        Map<String, Edit> byId = new HashMap<>();
        for (Edit edit : edits) {
            require(byId.put(edit.caseId(), edit) == null, "审核编号重复：" + edit.caseId());
        }
        List<TestCase> accepted = new ArrayList<>();
        Set<String> signatures = new HashSet<>();
        for (Outcome row : report.run().outcomes()) {
            TestCase request = row.request();
            if (!row.action().equals("reuse")) {
                Edit edit = byId.remove(request.caseId());
                require(edit != null, "缺少审核决定：" + request.caseId());
                if (!edit.accepted()) {
                    continue;
                }
                var op = operations.get(request.key());
                var input = edit.input() == null ? request.input() : edit.input();
                int status = edit.expectedStatus() == null ? request.expectedStatus() : edit.expectedStatus();
                request = rules.createCase(request.caseId(), op, input, status);
                require(status == rules.predict(op, input), request.caseId() + " 的预期状态码与 V2 约束不符。");
            }
            require(signatures.add(rules.signature(request)), request.caseId() + " 与其他用例重复，请检查输入。");
            accepted.add(request);
        }
        require(byId.isEmpty(), "审核包含未知编号或原样复用项。");
        var review = new Review(Instant.now().toString(), edits, accepted);
        store.insertReview(id, encode(review));
        return new Report(report.run(), review);
    }

    private String encode(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException failure) {
            log.error("保存 JSON 失败，类型={}", value.getClass().getSimpleName(), failure);
            throw new BusinessException("实验数据无法保存。", failure);
        }
    }

    private <T> T decode(String source, Class<T> type) {
        try {
            return mapper.readValue(source, type);
        } catch (JsonProcessingException failure) {
            log.error("读取 JSON 失败，类型={}", type.getSimpleName(), failure);
            throw new BusinessException("实验记录无法读取。", failure);
        }
    }
}
