package cn.casedelta;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * 将校验失败与系统故障转为可读提示。
 * @author Codex
 * @since 2026-12-24
 */
@Slf4j
@RestControllerAdvice
class ApiErrors {
    @ExceptionHandler(BusinessException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    Result<Void> handleInput(BusinessException error) {
        return Result.error(400, error.getMessage());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    Result<Void> handleJson() {
        return Result.error(400, "请求格式无效，请检查 JSON 的字段、类型和重复键。");
    }

    @ExceptionHandler(NoResourceFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    Result<Void> handleMissing() {
        return Result.error(404, "未找到该资源。");
    }

    @ExceptionHandler(Exception.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    Result<Void> handleFailure(Exception error) {
        log.error("处理工作台请求失败，异常类型={}", error.getClass().getSimpleName(), error);
        return Result.error(500, "处理失败，请检查本地服务日志后重试。");
    }
}
