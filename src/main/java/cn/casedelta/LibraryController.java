package cn.casedelta;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
import java.util.Set;

/**
 * 独立手写的校园图书馆 V2 被测端。只依赖业务常量，不调用变更算法或评分答案。
 * @author Codex
 * @since 2026-12-24
 */
@RestController
class LibraryController {
    @GetMapping("/books")
    Result<Void> findBooks(@RequestParam Map<String, String> query, HttpServletResponse response) {
        return respond(inRange(query.get("size"), 20), response);
    }

    @GetMapping("/loans")
    Result<Void> findLoans(@RequestParam Map<String, String> query, HttpServletResponse response) {
        String reader = query.get("readerId");
        return respond(reader != null && !reader.isEmpty(), response);
    }

    @PostMapping("/holds/preview")
    Result<Void> checkHold(@RequestBody JsonNode body, HttpServletResponse response) {
        String site = body.path("site").asText("");
        return respond(body.size() == 1 && Set.of("MAIN", "EAST").contains(site), response);
    }

    @GetMapping("/categories")
    Result<Void> listCategories() {
        return Result.success(null);
    }

    @PostMapping("/renewals/preview")
    Result<Void> checkRenewal(@RequestBody JsonNode body, HttpServletResponse response) {
        JsonNode days = body.path("days");
        return respond(body.size() == 1 && days.isIntegralNumber() && days.canConvertToInt()
                && days.intValue() >= 1 && days.intValue() <= 14, response);
    }

    @PostMapping("/seats/check")
    Result<Void> checkSeat(@RequestBody JsonNode body, HttpServletResponse response) {
        JsonNode room = body.path("roomId");
        return respond(body.size() == 1 && room.isTextual() && !room.textValue().isEmpty(), response);
    }

    @GetMapping("/notices")
    Result<Void> listNotices(@RequestParam Map<String, String> query, HttpServletResponse response) {
        String category = query.getOrDefault("category", "");
        return respond(Set.of("NEWS", "SERVICE").contains(category), response);
    }

    @GetMapping("/branches")
    Result<Void> listBranches(@RequestParam Map<String, String> query, HttpServletResponse response) {
        return respond(inRange(query.get("page"), 10), response);
    }

    private boolean inRange(String rawValue, int max) {
        try {
            int value = Integer.parseInt(rawValue);
            return value >= 1 && value <= max;
        } catch (NumberFormatException invalid) {
            return false;
        }
    }

    private Result<Void> respond(boolean valid, HttpServletResponse response) {
        if (valid) {
            return Result.success(null);
        }
        response.setStatus(400);
        return Result.error(400, "请求未通过图书馆 V2 参数校验。");
    }
}
