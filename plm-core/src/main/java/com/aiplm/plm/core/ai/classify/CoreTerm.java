package com.aiplm.plm.core.ai.classify;

import java.text.Normalizer;
import java.util.regex.Pattern;

/**
 * 物料名的「核心词」：去掉规格、标准号、括号注释后剩下的那个中文名词。
 * 「深沟球轴承 6206」→「深沟球轴承」，「六角螺栓M12x40」→「六角螺栓」，「端盖（铸件）」→「端盖」。
 *
 * <p>确定性代码，不调模型：分类树起草要先把几万个物料名压成几十个核心词（带件数），
 * 模型只在这几十个词上做"归到哪一类"的判断 —— 既省额度，又让"哪些件会被归进去"可以精确预览。
 */
public final class CoreTerm {

    private static final Pattern BRACKETS = Pattern.compile("[（(\\[【][^）)\\]】]*[）)\\]】]");
    /** 规格 / 标准号 / 型号：含数字或拉丁字母的连续片段（M12x40、6206、GB/T5782、φ20、Q235A） */
    private static final Pattern SPEC = Pattern.compile("[A-Za-zφΦ]*[0-9][0-9A-Za-z.×xX*/\\-+φΦ]*|[A-Za-z][A-Za-z/\\-]*");
    private static final Pattern NON_CJK = Pattern.compile("[^\\p{IsHan}]");

    private CoreTerm() {
    }

    /** @return 核心词；剩不下两个汉字（如纯编号、纯英文）时为 null —— 这种件不参与起草，由人处理 */
    public static String of(String name) {
        if (name == null) {
            return null;
        }
        String t = Normalizer.normalize(name, Normalizer.Form.NFKC);
        t = BRACKETS.matcher(t).replaceAll(" ");
        t = SPEC.matcher(t).replaceAll(" ");
        t = NON_CJK.matcher(t).replaceAll("");
        return t.length() >= 2 ? t : null;
    }
}
