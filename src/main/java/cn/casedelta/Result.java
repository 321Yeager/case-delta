package cn.casedelta;

/**
 * 所有控制器的统一 JSON 响应。
 * @param <T> 响应中的业务数据
 * @author Codex
 * @since 2026-12-24
 */
record Result<T>(int code, String message, T data) {
    static <T> Result<T> success(T payload) {
        return new Result<>(200, "成功", payload);
    }

    static Result<Void> error(int code, String message) {
        return new Result<>(code, message, null);
    }
}
