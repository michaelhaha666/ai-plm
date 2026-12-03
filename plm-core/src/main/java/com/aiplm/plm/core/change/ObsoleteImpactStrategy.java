package com.aiplm.plm.core.change;

import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.ChangeAffectedItem;
import com.aiplm.plm.core.domain.ChangeItem;
import com.aiplm.plm.core.domain.DocRevision;
import com.aiplm.plm.core.domain.PartRevision;
import com.aiplm.plm.core.mapper.DocRevisionMapper;
import com.aiplm.plm.core.mapper.PartRevisionMapper;
import com.aiplm.plm.core.service.DocService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 失效（{@code OBSOLETE}）：直接判死，<b>不升版</b>。
 *
 * <p>★ UC-CHG-07 AC-2 的关键在"不升版"三个字：{@code new_revision_id} 必须保持为空。
 * 若顺手也开一版，用户就会在版本清单里看到一个没人用过的空版本，
 * 而"这个件是废了还是升级了"从此说不清。
 *
 * <p>为什么不动 {@code latest}：失效的是"这一版"，不是"它不是最新版了"。
 * 把 latest 也摘掉会让 BOM 展开突然找不到该件的当前版本，
 * 那是另一个事故（表现为 BOM 里凭空少一行）。
 */
@Component
public class ObsoleteImpactStrategy implements ImpactStrategy {

    private static final String OBSOLETE = "OBSOLETE";

    private final PartRevisionMapper revisionMapper;
    private final DocRevisionMapper docRevisionMapper;
    private final DocService docService;

    public ObsoleteImpactStrategy(PartRevisionMapper revisionMapper,
                                  DocRevisionMapper docRevisionMapper,
                                  DocService docService) {
        this.revisionMapper = revisionMapper;
        this.docRevisionMapper = docRevisionMapper;
        this.docService = docService;
    }

    @Override
    public List<String> codes() {
        return List.of(OBSOLETE);
    }

    @Override
    public List<String> supports() {
        return List.of("PART_REVISION", "DOC_REVISION");
    }

    @Override
    public ImpactOutcome execute(ChangeItem change, ChangeAffectedItem item) {
        if ("PART_REVISION".equals(item.getTargetType())) {
            return obsoletePart(change, item);
        }
        return obsoleteDoc(change, item);
    }

    private ImpactOutcome obsoletePart(ChangeItem change, ChangeAffectedItem item) {
        PartRevision rev = revisionMapper.selectById(item.getTargetId());
        if (rev == null) {
            throw new BizException(ErrorCode.CHANGE_TARGET_NOT_FOUND,
                    "影响项指向的版本不存在：PART_REVISION/" + item.getTargetId());
        }
        String old = rev.getRevision();
        revisionMapper.update(null, Wrappers.<PartRevision>lambdaUpdate()
                .eq(PartRevision::getId, rev.getId())
                .set(PartRevision::getStateCode, OBSOLETE)
                .set(PartRevision::getRevisionReason, "变更单 " + change.getChangeNo() + " 判废"));
        return new ImpactOutcome(null, null, null, "DONE", old + " 判废，不升版");
    }

    private ImpactOutcome obsoleteDoc(ChangeItem change, ChangeAffectedItem item) {
        DocRevision dr = docRevisionMapper.selectById(item.getTargetId());
        if (dr == null) {
            throw new BizException(ErrorCode.CHANGE_TARGET_NOT_FOUND,
                    "影响项指向的版本不存在：DOC_REVISION/" + item.getTargetId());
        }
        // 走 DocService.changeState 而不是直接 UPDATE：文档的状态迁移有模板校验，
        // 直接改列会绕过"RELEASED 能不能直接到 OBSOLETE"这条规则。
        docService.changeState(dr.getDocId(), OBSOLETE, "变更单 " + change.getChangeNo() + " 判废");
        return new ImpactOutcome(null, null, null, "DONE", dr.getRevision() + " 判废，不升版");
    }
}
