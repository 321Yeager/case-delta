package cn.casedelta;

/**
 * 可向本地工作台显示的输入与业务异常。
 * @author Codex
 * @since 2026-12-24
 */
class BusinessException extends RuntimeException {
    BusinessException(String message) {
        super(message);
    }

    BusinessException(String message, Throwable cause) {
        super(message, cause);
    }

    static void require(boolean condition, String message) {
        if (!condition) {
            throw new BusinessException(message);
        }
    }
}
