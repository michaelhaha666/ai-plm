package com.aiplm.plm.core.service;

import com.aiplm.plm.core.dto.StageVO;
import com.aiplm.plm.core.dto.UnitVO;

import java.util.List;

/**
 * 基础引用数据（单位 / 阶段）。
 *
 * <p>这两个列表看起来"随便写死在界面里也行"（一共才 6 个单位、5 个阶段），
 * 但那样做会埋一个很贵的坑：{@code md_unit} 里的 {@code factor} 是量纲换算的依据，
 * 前端硬编码一份就意味着**换算口径有两份**，并且界面写入的 unit_code
 * 可能与库里的编码对不上（比如界面写 "M"，库里是 "M" 还是 "m"）。
 * 校验失败在创建物料时才暴露，而那时用户已经填完一整张表单了。
 */
public interface MdRefService {

    /** 全部启用中的计量单位，按 sort_order */
    List<UnitVO> listUnits();

    /** 全部全局研发阶段，按 sort_order */
    List<StageVO> listStages();
}
