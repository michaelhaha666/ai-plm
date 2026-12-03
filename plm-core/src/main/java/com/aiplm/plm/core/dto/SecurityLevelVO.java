package com.aiplm.plm.core.dto;

/**
 * 密级项（{@code md_dict(SECURITY_LEVEL)} 的**对外形态**）。
 *
 * <p>★ 之所以要有这个 VO 而不是直接把 {@code MdDict} 序列化出去：密级的语义
 * 全在 {@code ext_json} 里（{@code rank} / {@code watermark} / {@code needClearance} /
 * {@code printApproval}）。让调用方自己去解析 JSON，等于把"什么叫密级更高"
 * 复制到了每一个调用点 —— 迟早有一处写成字符串比较
 * （"SECRET" > "INTERNAL" 在字典序上其实成立，但加了新密级就不一定了）。
 * <b>rank 必须由这一层统一给出。</b>
 *
 * <p><b>为什么 rank 是数字而不是字典顺序</b>：密级会加。今天 PUBLIC/INTERNAL/SECRET
 * 恰好按字母序排，明天客户要插一个"核心商密"在 SECRET 和 CONFIDENTIAL 之间，
 * 靠字典序的实现会在那一天静默失效 —— 而它的失效形态是"该拦的没拦住"。
 *
 * @param rank          密级高低，越大越高。比较密级只比这一个字段
 * @param watermark     该密级是否必须带水印预览/打印
 * @param needClearance 是否需要校验访问者密级（false = 人人可读）
 * @param printApproval 打印是否需要审批
 */
public record SecurityLevelVO(
        String levelCode,
        String name,
        int rank,
        boolean watermark,
        boolean needClearance,
        boolean printApproval,
        boolean enabled
) {
    /** 未登记 / 未知密级时用的兜底：最低。取不到rank比给默认值0更危险的方向要反过来——这里宁肯放开读取，也不让文档变成谁也打不开。 */
    public static final int UNKNOWN_RANK = 0;

    public static SecurityLevelVO unknown(String levelCode, String name) {
        return new SecurityLevelVO(levelCode, name == null ? levelCode : name,
                UNKNOWN_RANK, false, false, false, true);
    }
}
