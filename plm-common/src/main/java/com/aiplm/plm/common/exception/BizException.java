package com.aiplm.plm.common.exception;

/**
 * 业务异常。凡是"能预期、要提示用户"的失败都抛它，由 GlobalExceptionHandler 统一转成
 * {@code R.fail(code, message)}。系统级异常（NPE、SQL 报错）不在此列 —— 那些要打完整堆栈进日志。
 *
 * <p>刻意不继承 {@code RuntimeException} 之外的框架异常（如 ServiceException），
 * 这样 plm-core 不被绑定到任何具体 Web 框架。
 */
public class BizException extends RuntimeException {

    private final int code;

    public BizException(ErrorCode errorCode) {
        super(errorCode.getDefaultMessage());
        this.code = errorCode.getCode();
    }

    public BizException(ErrorCode errorCode, String message) {
        super(message);
        this.code = errorCode.getCode();
    }

    public BizException(ErrorCode errorCode, String message, Throwable cause) {
        super(message, cause);
        this.code = errorCode.getCode();
    }

    public BizException(int code, String message) {
        super(message);
        this.code = code;
    }

    public int getCode() {
        return code;
    }

    public static BizException of(ErrorCode errorCode) {
        return new BizException(errorCode);
    }

    public static BizException of(ErrorCode errorCode, String message) {
        return new BizException(errorCode, message);
    }
}
