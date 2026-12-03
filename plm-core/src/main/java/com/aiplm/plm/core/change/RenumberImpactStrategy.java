package com.aiplm.plm.core.change;

import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.core.domain.ChangeAffectedItem;
import com.aiplm.plm.core.domain.ChangeItem;
import com.aiplm.plm.core.domain.Part;
import com.aiplm.plm.core.domain.PartRevision;
import com.aiplm.plm.core.dto.CreatePartCmd;
import com.aiplm.plm.core.dto.PartDetailVO;
import com.aiplm.plm.core.mapper.PartMapper;
import com.aiplm.plm.core.mapper.PartRevisionMapper;
import com.aiplm.plm.core.service.PartService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 变号（{@code RENUMBER}）：改的是"哪个零件"，不是"第几版"。
 *
 * <p>★ 与升版的根本区别：升版后编码不变、版本从 A 到 B；变号后是<b>另一个物料</b>，
 * 有新的编码、从 A 版重新开始。所以在数据上表现为 {@code new_target_id} 有值
 * 而 {@code new_revision_id} 为空 —— 这两个列互斥不是巧合，
 * 它们的互斥关系就是"改的是身份还是版本"这个问题的答案。
 *
 * <p>旧版本同时被判废：变号的语义是"这个号不用了"，不是"又多了一个号"。
 * 若旧版本还能正常用，BOM 里就会同时存在新旧两个编码指向同一个实物，
 * 而没人知道该下哪一个。
 *
 * <p>属性<b>刻意不复制</b>：新编码是新的身份，继承旧件的属性会让
 * "这两个件到底是不是同一个东西"永远说不清。需要继承时应当显式做，
 * 而不是由变号策略悄悄替用户决定。
 */
@Component
public class RenumberImpactStrategy implements ImpactStrategy {

    private static final String OBSOLETE = "OBSOLETE";

    private final PartService partService;
    private final PartMapper partMapper;
    private final PartRevisionMapper revisionMapper;

    public RenumberImpactStrategy(PartService partService, PartMapper partMapper,
                                  PartRevisionMapper revisionMapper) {
        this.partService = partService;
        this.partMapper = partMapper;
        this.revisionMapper = revisionMapper;
    }

    @Override
    public List<String> codes() {
        return List.of("RENUMBER");
    }

    @Override
    public List<String> supports() {
        return List.of("PART_REVISION");
    }

    @Override
    public ImpactOutcome execute(ChangeItem change, ChangeAffectedItem item) {
        PartRevision rev = revisionMapper.selectById(item.getTargetId());
        if (rev == null) {
            throw new BizException(ErrorCode.CHANGE_TARGET_NOT_FOUND,
                    "影响项指向的版本不存在：PART_REVISION/" + item.getTargetId());
        }
        Part old = partMapper.selectById(rev.getPartId());
        if (old == null) {
            throw new BizException(ErrorCode.CHANGE_TARGET_NOT_FOUND,
                    "影响项指向的物料不存在：" + rev.getPartId());
        }
        String oldNumber = old.getPartNumber();

        // 编码由编码规则发号，**不接受调用方传入**——与 PartService.create 同一条纪律。
        // 变号时若允许沿用旧编码，等于绕过了编码规则，下游按编码语义判定的逻辑全部失效。
        PartDetailVO created = partService.createWithNumber(
                new CreatePartCmd(old.getName(), old.getTypeId(), old.getClassificationId(),
                        old.getUnit(), old.getSourceType(), old.getStageCode(), null, null,
                        "由变更单 " + change.getChangeNo() + " 变号产生，替代 " + oldNumber, null),
                null);

        String newNumber = created.header().partNumber();
        Long newPartId = created.header().id();

        // ★ 替代标记必须落在**物料**上，不能只写在版本备注里。
        //   备注是给人看的一段话（没人会去解析它）；这里记的是一条**可查询的关系**：
        //   "顺着旧号找到新号"是现场换料时的硬需求，系统必须直接答得出来。
        old.setSupersededBy(newPartId);
        partMapper.update(null, Wrappers.<Part>lambdaUpdate()
                .eq(Part::getId, old.getId())
                .set(Part::getSupersededBy, newPartId));
        PartRevision created_ = created.currentRevision();
        Long newRevisionId = created_ == null ? null : created_.getId();

        revisionMapper.update(null, Wrappers.<PartRevision>lambdaUpdate()
                .eq(PartRevision::getId, rev.getId())
                .set(PartRevision::getStateCode, OBSOLETE)
                .set(PartRevision::getRevisionReason,
                        "变更单 " + change.getChangeNo() + " 变号，替代为 " + newNumber));

        // ★ new_revision_id 留空、new_target_id 指向新件的 A 版 ——
        //   这两列的互斥就是"改的是身份还是版本"的答案，别顺手把 new_revision_id 也填上。
        return new ImpactOutcome("A", null, newRevisionId, "DONE",
                oldNumber + " → " + newNumber + "（新编码，旧件判废，已在旧件上标记替代）");
    }
}
