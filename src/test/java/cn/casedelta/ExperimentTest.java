package cn.casedelta;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

import static cn.casedelta.Types.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 独立内存库验证差异、修订、实际 HTTP 执行、模型通信与审核隔离。
 * @author Codex
 * @since 2026-12-24
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:case_test;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "case.llm.url=", "case.llm.model=", "case.llm.key="
})
@AutoConfigureMockMvc
class ExperimentTest {
    @Autowired ExperimentService service;
    @Autowired ObjectMapper mapper;
    @Autowired MockMvc mvc;
    @Autowired CaseRules rules;

    private String newId() {
        return UUID.randomUUID().toString();
    }

    @ParameterizedTest
    @CsvSource({"dev,3,B4 L1 P2", "eval,4,N2 N3 S1 M2"})
    void verifyMatchedChangesAndRealResponses(String dataset, int revised, String labels) {
        var analysis = service.analyze(dataset);
        assertThat(analysis.changes()).extracting(Change::rule)
                .containsExactlyInAnyOrder("maximum", "required", "enum");
        assertThat(analysis.proposals()).filteredOn(row -> row.action().equals("revise"))
                .extracting(row -> row.request().caseId()).containsExactly(labels.split(" "));
        var baseline = service.run(newId(), dataset, Mode.A).run();
        var expanded = service.run(newId(), dataset, Mode.B).run();
        assertThat(baseline.metrics().truePositive()).isEqualTo(revised);
        assertThat(baseline.metrics().falseNegative()).isEmpty();
        assertThat(baseline.metrics().falsePositive()).isEmpty();
        assertThat(baseline.metrics().passed()).isEqualTo(12);
        assertThat(baseline.metrics().covered()).hasSize(5);
        assertThat(expanded.metrics().covered()).hasSize(8);
        assertThat(expanded.generation().additions()).hasSize(3);
        assertThat(expanded.generation().rejected()).hasSize(5);
        assertThat(expanded.metrics().passed()).isEqualTo(expanded.outcomes().size());
        assertThat(expanded.generation().rejected()).allMatch(rejection -> rejection.category().equals("duplicate"));
        assertThat(expanded.outcomes()).allMatch(row -> row.actualStatus() == row.request().expectedStatus());
    }

    @Test
    void verifyStatusIsHttpStatusAndNotJustAResponseField() throws Exception {
        mvc.perform(post("/seats/check").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(400));
        mvc.perform(get("/books").param("size","20")).andExpect(status().isOk());
        mvc.perform(get("/books").param("size","21")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/sources/eval")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.changes.length()").value(3));
        mvc.perform(get("/api/overview")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ready").value(false));
    }

    @Test
    void keepReviewedAndAutomaticResultsSeparateOnRetries() throws Exception {
        var run = service.run(newId(), "eval", Mode.B).run();
        var edits = run.outcomes().stream().filter(row -> !row.action().equals("reuse"))
                .map(row -> new Edit(row.request().caseId(), !row.action().equals("add"), null, null)).toList();
        Report reviewed = service.review(run.id(), edits);
        assertThat(reviewed.review().cases()).hasSize(12);
        assertThat(reviewed.run().outcomes()).hasSize(15);
        assertThat(service.review(run.id(), edits)).isEqualTo(reviewed);
        assertThat(service.run(run.id(), "eval", Mode.B)).isEqualTo(reviewed);
        mvc.perform(get("/api/runs/" + run.id() + "/cases.json"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"V2-" + run.id() + ".json\""))
                .andExpect(jsonPath("$.length()").value(12));
        mvc.perform(get("/api/runs/" + run.id() + "/report.json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.run.outcomes.length()").value(15))
                .andExpect(jsonPath("$.review.cases.length()").value(12));
        assertThatThrownBy(() -> service.run(run.id(), "dev", Mode.B)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.review(run.id(), List.of())).isInstanceOf(BusinessException.class);
        mvc.perform(get("/api/overview")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.history[?(@.reviewed == true)]").isNotEmpty());
    }

    @Test
    void rejectInconsistentHistoricalInputAndUnsupportedChanges() {
        Bundle original = service.getBundle("dev");
        ((ObjectNode) original.cases().get(0)).put("expectedStatus", 200);
        assertThatThrownBy(() -> service.importBundle(original)).hasMessageContaining("B1");
        Bundle other = service.getBundle("dev");
        ((ObjectNode) other.v2().at("/paths/~1books/get/parameters/0/schema")).put("maximum",100);
        assertThatThrownBy(() -> service.importBundle(other)).hasMessageContaining("上限");
    }

    @Test
    void treatReorderedEnumAsEquivalentAndSkipModel() throws Exception {
        Bundle dev = service.getBundle("dev");
        var identical = dev.v1().deepCopy();
        ((ObjectNode) identical.at("/paths/~1holds~1preview/post/requestBody/content/application~1json/schema/properties/site"))
                .set("enum",mapper.readTree("[\"WEST\",\"MAIN\"]"));
        var imported = service.importBundle(new Bundle(dev.v1(),identical,dev.cases()));
        assertThat(imported.changes()).isEmpty();
        Run run = service.run(newId(), imported.sourceId(), Mode.C).run();
        assertThat(run.metrics()).isNull();
        assertThat(run.generation().batch().detail()).contains("跳过");
        assertThat(run.outcomes()).allMatch(row -> row.actualStatus() == null);
    }

    @Test
    void isolateManualEditsAndRejectInconsistentOrRepeatedRequests() {
        Run run = service.run(newId(), "eval", Mode.B).run();
        var edits = new ArrayList<>(run.outcomes().stream().filter(row -> !row.action().equals("reuse"))
                .map(row -> new Edit(row.request().caseId(), true, null, null)).toList());
        int first = edits.indexOf(new Edit("B-1", true, null, null));
        edits.set(first, new Edit("B-1", true, mapper.createObjectNode().put("days", 7), 200));
        assertThatThrownBy(() -> service.review(run.id(), edits)).hasMessageContaining("重复");
        edits.set(first, new Edit("B-1", true, mapper.createObjectNode().put("days", 16), 200));
        assertThatThrownBy(() -> service.review(run.id(), edits)).hasMessageContaining("预期");
        assertThat(service.getReport(run.id()).review()).isNull();
        edits.set(first, new Edit("B-1", true, mapper.createObjectNode().put("days", 16), 400));
        Report result = service.review(run.id(), edits);
        assertThat(result.review().cases()).anyMatch(request -> request.caseId().equals("B-1")
                && request.body().get("days").intValue() == 16 && request.expectedStatus() == 400);
        assertThat(result.run().metrics().covered()).contains("T1");
        assertThat(result.run().outcomes()).anyMatch(row -> row.request().caseId().equals("B-1")
                && row.request().body().get("days").intValue() == 14);
    }

    @Test
    void declineUnconfiguredModelAndIncompleteFiles() throws Exception {
        assertThatThrownBy(() -> service.run(newId(), "dev", Mode.C)).hasMessageContaining("CASE_LLM_URL");
        mvc.perform(post("/api/sources").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(400));
        mvc.perform(post("/api/sources").contentType(MediaType.APPLICATION_JSON).content("{"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(400));
    }

    @Test
    void validateGeneratedCasesWithLocalChatProtocolStub() throws Exception {
        var reply = new AtomicReference<>("""
                [{"id":1,"value":21,"expectedStatus":400,"reason":"新上限加一"},
                 {"id":1,"value":10,"expectedStatus":200,"reason":"已覆盖"},
                 {"id":1,"value":21,"expectedStatus":200,"reason":"冲突"},
                 {"id":1,"value":20,"expectedStatus":400,"reason":"错误预期"},
                 {"id":4,"value":42,"expectedStatus":200,"reason":"未变接口"}]
                """);
        var sent = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/chat/completions", exchange -> {
            sent.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            var response = mapper.writeValueAsBytes(Map.of("choices",List.of(Map.of("message",Map.of("content",reply.get())))));
            exchange.sendResponseHeaders(200, response.length);
            try (var output = exchange.getResponseBody()) {
                output.write(response);
            }
        });
        server.start();
        try {
            var client = new ModelClient(mapper, "http://127.0.0.1:" + server.getAddress().getPort()
                    + "/chat/completions", "local-protocol-test", "", 5);
            var generator = new GenerationService(client,mapper,rules);
            Analysis dev = service.analyze("dev");
            Generation batch = generator.generate(dev, Mode.C);
            assertThat(sent.get()).contains("readerId", "上限从 50 改为 20").doesNotContain("/books", "/categories", "coveragePoints", "v2Decisions", "reference");
            assertThat(batch.additions()).hasSize(1);
            assertThat(batch.rejected()).extracting(Rejection::category)
                    .containsExactly("duplicate","conflict","invalid","invalid");
            reply.set("无法生成");
            var failure = generator.generate(dev, Mode.C);
            assertThat(failure.batch().state()).isEqualTo("failed");
            assertThat(failure.batch().raw()).isEqualTo("无法生成");
            assertThat(failure.additions()).isEmpty();
        } finally {
            server.stop(0);
        }
    }
}
