package com.aiplm.plm.web.advice;

import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.common.model.R;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;

import java.util.stream.Collectors;

/**
 * 全局异常处理。
 *
 * <p>核心约定：<b>HTTP 状态码恒为 200，业务失败走 {@code code}</b>。
 * 只有真正的基础设施故障（容器拒绝服务等）才会由容器返回非 200。
 *
 * <p>打日志的粒度是刻意区分的：
 * <ul>
 *   <li>业务异常 → {@code warn}，不带堆栈。它们是"预期内的拒绝"，带堆栈只会淹没真问题</li>
 *   <li>未知异常 → {@code error} + 完整堆栈，这才是需要报警的</li>
 * </ul>
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(BizException.class)
    public R<Void> handleBiz(BizException e) {
        log.warn("业务拒绝 code={} message={}", e.getCode(), e.getMessage());
        return R.fail(e.getCode(), e.getMessage());
    }

    /** @Valid 校验失败（RequestBody） */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public R<Void> handleMethodArgumentNotValid(MethodArgumentNotValidException e) {
        String message = e.getBindingResult().getFieldErrors().stream()
                .map(f -> f.getField() + " " + f.getDefaultMessage())
                .collect(Collectors.joining("；"));
        log.warn("参数校验失败: {}", message);
        return R.fail(ErrorCode.PARAM_INVALID.getCode(), message);
    }

    /** @Valid 校验失败（表单/查询参数绑定） */
    @ExceptionHandler(BindException.class)
    public R<Void> handleBind(BindException e) {
        String message = e.getBindingResult().getFieldErrors().stream()
                .map(f -> f.getField() + " " + f.getDefaultMessage())
                .collect(Collectors.joining("；"));
        return R.fail(ErrorCode.PARAM_INVALID.getCode(), message);
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public R<Void> handleMissingParam(MissingServletRequestParameterException e) {
        return R.fail(ErrorCode.PARAM_INVALID.getCode(), "缺少必要参数：" + e.getParameterName());
    }

    /** 路径 / 查询参数类型不对（如 /api/parts/abc）：是调用方传错，不是系统故障，不能报"系统内部错误"也不该打 ERROR */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public R<Void> handleTypeMismatch(MethodArgumentTypeMismatchException e) {
        return R.fail(ErrorCode.PARAM_INVALID.getCode(), "参数 " + e.getName() + " 的格式不正确");
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public R<Void> handleUnreadable(HttpMessageNotReadableException e) {
        return R.fail(ErrorCode.PARAM_INVALID.getCode(), "请求体格式不正确");
    }

    /**
     * 唯一索引冲突。
     *
     * <p>这里不是"兜底"，而是<b>并发正确性的最终防线</b>：像"同一物料只能被一个人检出"
     * 这种事，应用层的检查在并发下一定会漏，真正保证它的是数据库唯一索引。
     * 所以这个分支必须有，且提示语要让用户知道是"别人先动了"而不是"系统坏了"。
     */
    @ExceptionHandler(DuplicateKeyException.class)
    public R<Void> handleDuplicateKey(DuplicateKeyException e) {
        log.warn("唯一约束冲突: {}", e.getMostSpecificCause().getMessage());
        return R.fail(ErrorCode.CONFLICT.getCode(), "数据已被他人修改或已存在，请刷新后重试");
    }

    /**
     * 上传体积超限。
     *
     * <p>必须单独接住：它默认会落到 {@link #handleUnexpected}，用户只看到一句
     * "系统内部错误"，而真正的原因是"文件太大"—— 这是最容易让人白折腾半天的偏差。
     * 提示语里把<b>具体上限</b>写出来，用户才能自己判断是文件异常还是配置太小。
     *
     * <p>注意它还需要配合 {@code server.tomcat.max-swallow-size}：
     * 若该值小于被拒的请求体，Tomcat 会直接重置连接，本方法返回的 JSON
     * 根本到不了浏览器，前端只能看到"网络错误"。
     */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public R<Void> handleMaxUploadSize(MaxUploadSizeExceededException e) {
        log.warn("上传体积超限: {}", e.getMessage());
        return R.fail(ErrorCode.PARAM_INVALID.getCode(),
                "文件超过上传上限（单文件 512MB / 单次请求 600MB）。"
                        + "如需更大文件请调整 spring.servlet.multipart 配置。");
    }

    /** 其余 multipart 解析问题（请求不是 multipart、缺少 boundary 等）。子类已被上面接住 */
    @ExceptionHandler(MultipartException.class)
    public R<Void> handleMultipart(MultipartException e) {
        log.warn("multipart 解析失败: {}", e.getMessage());
        return R.fail(ErrorCode.PARAM_INVALID.getCode(), "上传请求格式不正确（缺少文件或请求体不完整）");
    }

    /** Unknown URL. A client mistake, so it must not be logged or reported as an internal error. */
    @ExceptionHandler({NoResourceFoundException.class, NoHandlerFoundException.class})
    public R<Void> handleUnknownPath(Exception e) {
        log.debug("unknown path: {}", e.getMessage());
        return R.fail(ErrorCode.NOT_FOUND.getCode(), "接口不存在");
    }

    /** Wrong HTTP method or content type for an existing URL. */
    @ExceptionHandler({HttpRequestMethodNotSupportedException.class, HttpMediaTypeNotSupportedException.class})
    public R<Void> handleWrongRequestShape(Exception e) {
        log.warn("unsupported request: {}", e.getMessage());
        return R.fail(ErrorCode.PARAM_INVALID.getCode(), "请求方法或内容类型不正确：" + e.getMessage());
    }

    @ExceptionHandler(Exception.class)
    public R<Void> handleUnexpected(Exception e) {
        log.error("未预期异常", e);
        return R.fail(ErrorCode.INTERNAL_ERROR.getCode(), ErrorCode.INTERNAL_ERROR.getDefaultMessage());
    }
}
