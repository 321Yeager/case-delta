package cn.casedelta;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * 文件下载直接写入 JSON 数组或实验快照，确保导出的用例可再次用作历史输入。
 * @author Codex
 * @since 2026-12-24
 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
class ExportRoutes {
    private final ExperimentService service;

    @Bean
    RouterFunction<ServerResponse> createDownloadRoutes() {
        return RouterFunctions.route()
                .GET("/api/runs/{id}/cases.json", request -> download(request, true))
                .GET("/api/runs/{id}/report.json", request -> download(request, false))
                .build();
    }

    private ServerResponse download(ServerRequest request, boolean casesOnly) {
        String id = request.pathVariable("id");
        var report = service.getReport(id);
        BusinessException.require(!casesOnly || report.review() != null, "请先完成本轮审核。");
        String name = (casesOnly ? "V2-" : "report-") + id + ".json";
        return ServerResponse.ok()
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(casesOnly ? report.review().cases() : report);
    }
}
