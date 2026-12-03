package com.aiplm.plm.core.change;

import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.ChangeAffectedItem;
import com.aiplm.plm.core.domain.ChangeItem;
import com.aiplm.plm.core.domain.PartRevision;
import com.aiplm.plm.core.mapper.PartRevisionMapper;
import com.aiplm.plm.core.service.PartService;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 升版（{@code REVISE}）：A → B，A 一个字节都不动。
 *
 * <p><b>为什么必须走 {@code PartService.reviseForChange} 而不是自己 INSERT</b>：
 * 升版不是"插一行 revision"这么一件事，它同时要做降旧 latest、建首个迭代、
 * 复制属性、通知 BOM 指纹失效。自己写 INSERT 必然漏掉其中一项，
 * 而漏掉的表现是"版本升了但 BOM 快照还指着旧版"—— 这种幽灵状态极难排查。
 *
 * <p><b>文档侧</b>（UC-CHG-04）：走 {@code DocService.reviseForChange} —— 同一套"降旧 → 插新 → 建首个小版本 →
 * 带文件与关联"的骨架，同样在执行事务里，任一项失败整批回滚。
 */
@Component
public class ReviseImpactStrategy implements ImpactStrategy {

    private final PartService partService;
    private final PartRevisionMapper revisionMapper;
    private final com.aiplm.plm.core.service.DocService docService;
    private final com.aiplm.plm.core.mapper.DocRevisionMapper docRevisionMapper;

    public ReviseImpactStrategy(PartService partService, PartRevisionMapper revisionMapper,
                                @org.springframework.context.annotation.Lazy com.aiplm.plm.core.service.DocService docService,
                                com.aiplm.plm.core.mapper.DocRevisionMapper docRevisionMapper) {
        this.partService = partService;
        this.revisionMapper = revisionMapper;
        this.docService = docService;
        this.docRevisionMapper = docRevisionMapper;
    }

    @Override
    public List<String> codes() {
        return List.of("REVISE");
    }

    @Override
    public List<String> supports() {
        return List.of("PART_REVISION", "DOC_REVISION");
    }

    @Override
    public ImpactOutcome execute(ChangeItem change, ChangeAffectedItem item) {
        if ("DOC_REVISION".equals(item.getTargetType())) {
            com.aiplm.plm.core.domain.DocRevision cur = docRevisionMapper.selectById(item.getTargetId());
            String oldRev = cur == null ? "?" : cur.getRevision();
            com.aiplm.plm.core.domain.DocRevision nextDoc =
                    docService.reviseForChange(item.getTargetId(), change.getId(), change.getChangeNo());
            return new ImpactOutcome(nextDoc.getRevision(), nextDoc.getId(), null, "DONE",
                    oldRev + " → " + nextDoc.getRevision());
        }
        PartRevision current = revisionMapper.selectById(item.getTargetId());
        // ★ 这个 null 判断不是防御性编程，而是 UC-CHG-04 AC-3 的<b>真实失败点</b>：
        //   业务对象被删了而影响项没清理，执行到这一项时才炸，
        //   此时前面几项已经升了版 —— 只有事务回滚才能保证不会出现"零件升了 BOM 还是 A"。
        //   前置校验挡不住这种情况（校验时它也查不到），所以必须靠抛异常 + 回滚。
        if (current == null) {
            throw new BizException(ErrorCode.CHANGE_TARGET_NOT_FOUND,
                    "影响项指向的版本不存在：PART_REVISION/" + item.getTargetId()
                            + "（可能是业务对象已被删除但影响项未清理）");
        }
        String old = current.getRevision();
        PartRevision next = partService.reviseForChange(current.getPartId(), change.getId(),
                change.getChangeNo());
        return new ImpactOutcome(next.getRevision(), next.getId(), null, "DONE",
                old + " → " + next.getRevision());
    }
}
