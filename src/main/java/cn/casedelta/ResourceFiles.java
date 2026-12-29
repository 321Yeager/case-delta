package cn.casedelta;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.List;
import static cn.casedelta.Types.*;

/**
 * 读取随应用打包的接口快照；评分标注只在执行评测时加载。
 * @author Codex
 * @since 2026-12-24
 */
@Slf4j
@Component
@RequiredArgsConstructor
class ResourceFiles {
    private final ObjectMapper mapper;
    static final List<Source> SAMPLES = List.of(
            new Source("dev", "开发验证批次（同一系统 V1→V2）"),
            new Source("eval", "独立评测批次（同一系统 V1→V2）"));

    boolean isSample(String sourceId) {
        return SAMPLES.stream().anyMatch(item -> item.id().equals(sourceId));
    }

    Bundle readSample(String sourceId) {
        BusinessException.require(isSample(sourceId), "找不到样例 " + sourceId);
        return new Bundle(readJson(sourceId + "/v1"), readJson(sourceId + "/v2"), readJson(sourceId + "/cases-v1"));
    }

    JsonNode readReference(String sourceId) {
        BusinessException.require(isSample(sourceId), "该项目没有预设测试点。");
        return readJson("reference/" + sourceId);
    }

    private JsonNode readJson(String name) {
        try (var input = new ClassPathResource("samples/" + name + ".json").getInputStream()) {
            return mapper.readTree(input);
        } catch (IOException failure) {
            log.error("内置样本读取失败，文件={}", name, failure);
            throw new BusinessException("无法读取内置样本 " + name, failure);
        }
    }
}
