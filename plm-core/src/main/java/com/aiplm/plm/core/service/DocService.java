package com.aiplm.plm.core.service;

import com.aiplm.plm.common.model.PageResult;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 文档域 P0：图文档库（UC-DOC-01 上传绑定 / 02 检出检入 / 03 状态流转）。
 *
 * <p><b>文件与文档分两步</b>：先 {@code POST /api/files/upload} 拿 fileId（流式、按内容去重、
 * 前端可显示进度），再用 fileId 建文档 / 检入。这样 500MB 的上传不占着一个"建文档"事务。
 *
 * <p><b>版本模型与物料一致</b>：检出 = 降旧 + 建工作副本（A.1 → A.2 工作副本），
 * 检入只是摘锁，工作副本自己成为 A.2；旧小版本的文件指向一个字节都不动（AC-2）。
 *
 * <p><b>冻结判定读数据</b>：当前大版本所处状态 {@code md_lifecycle_state.is_frozen=1}
 * 即不可检出 / 检入 / 改信息。文档模板里审核中、已发布、已归档都是冻结态。
 *
 * <p><b>AI 的位置</b>（docs/21 §3 文档行）：{@link #recognize} 从文件名识别物料编码 / 图号、
 * 名称、类别与建议目录，页面拿来<b>预填</b>新建表单，人确认后才落库。
 * 发布是签字位（docs/21 §3.6，最高 L2）—— 状态流转只有人工路径，AI 没有对应工具。
 */
public interface DocService {

    PageResult<DocVO> page(DocQuery q);

    DocDetailVO detail(Long docId);

    DocDetailVO create(CreateDocCmd cmd);

    /** 只改名称 / 说明；冻结态拒绝 */
    DocDetailVO updateInfo(Long docId, String name, String description);

    void checkOut(Long docId, String comment);

    /** 检入。{@code fileId} 非空 = 换文件（工作副本改指向新文件）；为空 = 文件不变只记备注 */
    void checkIn(Long docId, Long fileId, String remark);

    void cancelCheckOut(Long docId);

    /** 按 md_lifecycle_transition 流转当前大版本；检出中拒绝；记审计（前后状态） */
    DocDetailVO changeState(Long docId, String toState, String comment);

    /** 只允许删除从未离开过工作中、且未检出的文档 */
    void softDelete(Long docId);

    /** 绑定到物料的<b>当前大版本</b>（物料以后升版，绑定不跟随，UC-DOC-01 AC-2） */
    LinkVO linkPart(Long docId, Long partId, String linkType);

    void unlink(Long linkId);

    /** 物料详情页用：挂在该物料任一大版本上的文档 */
    List<LinkVO> linksOfPart(Long partId);

    /**
     * 一份文档批量关联多个物料。
     *
     * @return 实际新建的条数 / 因已存在而跳过的条数 / 新建出来的关联。
     *         <b>跳过数必须回给前端</b> —— 只回"成功"的话，用户不知道有 3 条其实没生效。
     */
    BatchLinkResult linkParts(Long docId, List<Long> partIds, String linkType);

    /** 批量解除关联，返回实际解除条数。单条失败（已被别人解除）不回滚整批 */
    int unlinkMany(List<Long> linkIds);

    /** 文档间的引用关系（双向）：我引用了谁 / 谁引用了我 */
    DocRefsVO refsOfDoc(Long docId);

    RefLinkVO addRef(Long docId, AddRefCmd cmd);

    void removeRef(Long refId);

    record BatchLinkResult(int linked, int skipped, List<LinkVO> links) {
    }

    /** @param pinned true = 钉死在 referencesRevisionId 那一版；false = 跟随最新版 */
    record RefLinkVO(Long id, Long referencedByRevisionId, Long referencesDocId, String referencesDocNumber,
                     String referencesDocName, String referencesRevisionLabel, String referenceType,
                     boolean pinned, String asStoredName) {
    }

    record AddRefCmd(Long referencesDocId, Long referencesRevisionId, String referenceType, String asStoredName) {
    }

    /** @param outgoing 本图引用了谁  @param incoming 谁引用了本图 */
    record DocRefsVO(String docNumber, List<RefLinkVO> outgoing, List<RefLinkVO> incoming) {
    }

    List<FolderVO> folders();

    FolderVO createFolder(String name, Long parentId);

    /** 改名 */
    FolderVO renameFolder(Long folderId, String name);

    /**
     * 移动目录（整棵子树跟着走）。
     *
     * <p>★ 移动必须<b>实时防环</b>（不是读侧检测）：把 A 移到它自己的子孙下面，
     * 就会造出一个 parent_id 指回自己的环 —— 而所有按 parent_id 递归展开的地方
     * （目录树、文档归属统计）会立刻无限递归。这种故障不是"数据显示不对"，
     * 是**请求打到栈溢出为止**，而且复现它的人只会看到 500。
     *
     * <p>★ 系统目录（{@code folderType=SYSTEM}）不可移动、不可删除：
     * 它们是规则识别（{@code recognize}）的落点，移动了之后"文件应该归到哪"
     * 这条规则就指向一个不存在的目录。
     */
    FolderVO moveFolder(Long folderId, Long parentId);

    /**
     * 删除目录。目录里有文档或有子目录时拒绝 ——
     * 不做"级联删除文档"：文档是主数据，删掉一个目录顺手带走几十份图纸
     * 这种事不该由一个树控件上的删除键触发。
     */
    void deleteFolder(Long folderId);

    /** 规则识别：文件名 → 编码 / 名称 / 类别 / 建议目录 / 候选物料。只读，不落库 */
    RecognizeVO recognize(Long fileId);

    /**
     * 文档的<b>大版本清单</b>（受控发放与打印管控要选"发/打哪一版"）。
     *
     * <p>这两个动作都锁在<b>版本</b>上而不是文档上：发给车间的是 A 版，
     * 设计随后升到 B 版，A 版副本的编号、签收、回收都得独立可查 ——
     * 挂到文档上就只能得到"他好像签收过这个文档"这种说不清的记录。
     */
    List<RevisionBriefVO> revisions(Long docId);

    /**
     * 变更单执行时的文档升版（UC-CHG-04 文档侧，UC-MD-05 同一语义）：A → B，A 一个字节都不动。
     *
     * <p>新大版本带着旧版最后一个小版本的文件与标题栏信息出生（升版不改内容，改内容是检出检入的事）。
     * 物料关联不复制：文档层关联本来就跟着文档走，锁定到某版本的关联是有意锁定（同 UC-DOC-01 AC-2）。
     * 只能由变更执行器调用：已发布的文档只能经变更单升版。
     *
     * @param docRevisionId 影响项指向的文档大版本（必须是当前最新版）
     */
    com.aiplm.plm.core.domain.DocRevision reviseForChange(Long docRevisionId, Long changeId, String changeNo);

    // ---------------- DTO ----------------

    record DocQuery(long current, long size, String keyword, Long folderId, Long typeId, String stateCode) {
    }

    /**
     * @param securityLevelCode 可选：手工指定密级（UC-DOC-04 AC-1 说的"未手工选择"就是它为空）。
     *                          不给则由策略定级并落库 —— 定级结果记在文档上，
     *                          以后改策略不会追溯地把历史文档的密级改掉。
     */
    record CreateDocCmd(Long typeId, String name, Long folderId, Long fileId, String description,
                        Long partId, String linkType, String securityLevelCode) {
    }

    record DocVO(Long id, String docNumber, String name, Long typeId, String typeName, String docCategory,
                 Long folderId, String folderName, String revision, String version, String stateCode,
                 String stateName, boolean frozen, boolean checkedOut, Long checkedOutBy, String checkedOutByName,
                 Long fileId, String fileName, Long fileSize, String securityLevelCode,
                 LocalDateTime createdAt, String createdByName, LocalDateTime updatedAt) {
    }

    record IterationVO(Long id, String revision, String version, boolean checkedOut, String checkedOutByName,
                       Long fileId, String fileName, Long fileSize, String contentHash, String remark,
                       String createdByName, LocalDateTime createdAt) {
    }

    record TransitionVO(String toState, String toStateName, String transitionType) {
    }

    record LinkVO(Long id, String linkType, Long docId, String docNumber, String docName, String docVersion,
                  String docState, Long partId, String partNumber, String partName, String linkedPartRevision,
                  String partLatestRevision, boolean partRevised) {
    }

    record DocDetailVO(DocVO header, String description, List<IterationVO> iterations, List<LinkVO> links,
                       List<TransitionVO> transitions) {
    }

    record FolderVO(Long id, String name, Long parentId, String folderType, Integer sortOrder, long docCount) {
    }

    record PartCandidate(Long partId, String partNumber, String name, String matchedBy) {
    }

    record RecognizeVO(String fileName, String suggestedName, Long suggestedTypeId, String suggestedTypeName,
                       Long suggestedFolderId, String suggestedFolderName, List<PartCandidate> parts,
                       List<String> notes) {
    }

    /**
     * 版本清单里的条目。
     *
     * <p>{@code securityLevelCode} 是<b>版本级覆盖</b>，通常为空 ——
     * 空不代表"没有密级"，而是"这一版不覆盖，走文档主数据 / 策略推导"
     * （解析顺序见 {@code DocSecurityService#get} 的 source：REVISION → DOC → POLICY → DEFAULT）。
     * 列表里把它原样带出来，是为了让界面能显示"这一版有单独的定级"，
     * 而不是让用户以为系统漏了一项。
     *
     * <p>★ 受控发放的密级<b>快照</b>另说：它建单时按目标的解析结果取最高档，
     * 之后文档降密不影响已发副本的定级（见 {@code DocDistributionServiceImpl#snapshotLevel}）。
     */
    record RevisionBriefVO(Long id, String revision, String stateCode, String securityLevelCode,
                           Boolean latest, LocalDateTime releasedAt) {
    }
}
