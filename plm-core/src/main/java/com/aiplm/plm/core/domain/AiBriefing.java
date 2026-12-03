package com.aiplm.plm.core.domain;

import com.aiplm.plm.common.model.BaseTimeEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import java.time.LocalDate;

/**
 * 工作台每日简报缓存（{@code ai_briefing}，V1_37）。
 *
 * <p>同一个人、同一天、事实哈希相同 → 复用，打开工作台不重复花模型额度。
 * 只存 AI 写的简报：模板简报现算不花钱，存了反而要处理"模型恢复后还在用旧模板"。
 */
@Getter
@Setter
@ToString(callSuper = true)
@TableName("ai_briefing")
public class AiBriefing extends BaseTimeEntity {

    private Long userId;

    private LocalDate briefDate;

    /** 事实 JSON 的 SHA-256 */
    private String factsHash;

    /** 写这份简报时依据的事实 */
    private String factsJson;

    private String briefText;

    private String modelRef;

    private String promptVersion;
}
