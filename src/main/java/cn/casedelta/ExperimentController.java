package cn.casedelta;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import static cn.casedelta.Types.*;

/**
 * 工作台接口，导出与展示使用同一份实验快照。
 * @author Codex
 * @since 2026-12-24
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
class ExperimentController {
    private final ExperimentService service;
    private final ExperimentMapper store;
    private final ModelClient model;

    record Overview(List<Source> sources, String model, boolean ready, List<History> history) {}
    record RunCommand(String id, String sourceId, Mode mode) {}

    @GetMapping("/overview")
    Result<Overview> loadOverview() {
        return Result.success(new Overview(store.findSources(), model.getModel(), model.isReady(), store.findHistory()));
    }

    @GetMapping("/sources/{id}")
    Result<Analysis> analyze(@PathVariable String id) {
        return Result.success(service.analyze(id));
    }

    @GetMapping("/sources/{id}/files")
    Result<Bundle> download(@PathVariable String id) {
        return Result.success(service.getBundle(id));
    }

    @PostMapping("/sources")
    Result<Analysis> importBundle(@RequestBody Bundle input) {
        return Result.success(service.importBundle(input));
    }

    @PostMapping("/runs")
    Result<Report> startRun(@RequestBody RunCommand command) {
        return Result.success(service.run(command.id(), command.sourceId(), command.mode()));
    }

    @GetMapping("/runs/{id}")
    Result<Report> getReport(@PathVariable String id) {
        return Result.success(service.getReport(id));
    }

    @PostMapping("/runs/{id}/review")
    Result<Report> saveReview(@PathVariable String id, @RequestBody List<Edit> edits) {
        return Result.success(service.review(id, edits));
    }
}
