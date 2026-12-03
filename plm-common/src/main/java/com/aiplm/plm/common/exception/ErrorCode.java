package com.aiplm.plm.common.exception;

/**
 * 业务错误码。
 *
 * <p>编号分段规则（新增时按段追加，不要复用已废弃的号）：
 * <ul>
 *   <li>1xxxx 通用 / 参数校验</li>
 *   <li>2xxxx 主数据域（物料、编码规则、软类型）</li>
 *   <li>3xxxx 结构域（BOM）</li>
 *   <li>4xxxx 文档域</li>
 *   <li>5xxxx 变更域</li>
 *   <li>6xxxx 生命周期 / 生效性</li>
 *   <li>7xxxx 权限 / 租户</li>
 *   <li>8xxxx 扩展机制（能力开关、插件、跨域引用、导入、转换）</li>
 *   <li>9xxxx 集成 / AI</li>
 * </ul>
 */
public enum ErrorCode {

    // ---------- 1xxxx 通用 ----------
    SUCCESS(0, "ok"),
    PARAM_INVALID(10001, "参数不合法"),
    NOT_FOUND(10002, "对象不存在"),
    CONFLICT(10003, "数据冲突"),
    INTERNAL_ERROR(10004, "系统内部错误"),
    OPERATION_REJECTED(10005, "操作被拒绝"),

    // ---------- 2xxxx 主数据 ----------
    PART_NOT_FOUND(20001, "物料不存在"),
    PART_NUMBER_DUPLICATED(20002, "物料编码已存在"),
    PART_NUMBER_RULE_MISSING(20003, "未配置可用的编码规则"),
    PART_NUMBER_SEGMENT_EXHAUSTED(20004, "编码段已用尽"),
    PART_TYPE_NOT_FOUND(20005, "物料软类型不存在"),
    PART_ALREADY_CHECKED_OUT(20006, "该物料已被检出"),
    PART_NOT_CHECKED_OUT(20007, "该物料未被检出"),
    PART_RELEASED_IMMUTABLE(20008, "已发布版本不可直接修改，须走变更单"),
    PART_OCCUPIED_BY_BOM(20009, "物料被 BOM 引用，不可删除"),
    NUMBER_SEGMENT_UNSUPPORTED(20010, "编码段类型没有对应的渲染器"),
    IBA_NOT_FOUND(20011, "属性定义不存在"),
    IBA_NOT_SEARCHABLE(20012, "该属性未开启检索（md_iba.searchable=0）"),
    IBA_VALUE_INVALID(20013, "属性值不合法"),
    IBA_REQUIRED_MISSING(20014, "必填属性未填写"),
    IBA_TYPE_MISMATCH(20015, "属性不属于该物料类型"),
    PART_CLS_CODE_INVALID(20016, "物料分类码不合法"),
    PART_CATEGORY_INVALID(20017, "物料种类取值不合法"),
    // 20018~20021：docs/09 S5 状态×动作闸门表的拒收码。
    // 一格一码，是为了让"被拒"的原因能精确定位到表的哪一格 ——
    // 共用一个"操作不允许"，用户就得自己去猜这张表。
    PART_STATE_NOT_EDITABLE(20018, "当前状态不允许编辑该物料"),
    PART_STATE_NO_REVISION(20019, "当前状态不允许升版"),
    PART_STATE_NO_DELETE(20020, "当前状态不允许删除该物料"),
    /** 闸门表「可进 BOM」列：只有 RELEASED 能作为新子件挂进去 */
    BOM_CHILD_NOT_RELEASED(20021, "只有已发布的物料才能作为子件加入 BOM"),
    /**
     * 父件侧闸门：BOM 只能挂在已发布的版本上。
     *
     * <p>与 {@link #BOM_CHILD_NOT_RELEASED} 是一对 —— 前者管子件"能不能被用"，
     * 本码管父件"能不能被建"。只实现一侧的后果是一棵结构两侧都不确定：
     * 草稿件上能挂结构，而这道结构将来发布时没有一个明确的可依赖版本。
     */
    BOM_PARENT_NOT_RELEASED(20022, "只有已发布的物料版本才能创建 BOM 结构"),

    /**
     * 停用（OBSOLETE）时仍被 BOM 引用。
     *
     * <p>与 {@link #PART_OCCUPIED_BY_BOM} 是同一个事实的两处出口：
     * 删除早就拦了引用，停用此前不拦 —— 于是停用成了绕开引用检查的捷径。
     * 错误码分成两个，是因为排查时"谁在挡"必须一眼可见：
     * 用户看到的是"我点的是停用"，报"不可删除"会让他以为是点错了按钮。
     */
    PART_OBSOLETE_BLOCKED_BY_BOM(20023, "该物料仍被 BOM 引用，停用前请先改 BOM 或走变更单"),

    // ---------- 3xxxx 结构域（BOM） ----------
    BOM_STRUCTURE_NOT_FOUND(30001, "BOM 结构不存在"),
    BOM_LINE_NOT_FOUND(30002, "BOM 行不存在"),
    BOM_VIEW_NOT_WRITABLE(30003, "该视图不允许独立维护 BOM"),
    BOM_CYCLE_DETECTED(30004, "BOM 出现环：子件是该父件自身的祖先"),
    BOM_VIEW_TRANSITION_DENIED(30005, "该视图转换不可用"),
    BOM_STRUCTURE_RELEASED(30006, "BOM 已发布，修改须走变更单"),
    BOM_LINE_CONFLICT(30007, "BOM 行冲突（行号重复或目标不可用）"),
    BOM_CHILD_SELF(30008, "父件不能把自己作为子件"),
    BOM_SNAPSHOT_MISSING(30009, "该 BOM 还没有快照（未发布过）"),
    BOM_DIFF_SAME_STRUCTURE(30010, "两侧是同一棵 BOM，无需对比"),
    EFFECTIVITY_NOT_FOUND(30011, "生效性配置不存在"),
    EFFECTIVITY_TYPE_MISMATCH(30012, "生效性类型与所填字段不匹配"),
    SUBSTITUTE_INVALID(30013, "替代件配置不合法"),
    IMPORT_TEMPLATE_NOT_FOUND(30014, "导入模板不存在"),
    IMPORT_JOB_NOT_FOUND(30015, "导入任务不存在"),
    IMPORT_FILE_INVALID(30016, "导入文件不可解析"),
    IMPORT_HAS_ERRORS(30017, "导入校验未通过"),
    IMPORT_JOB_STATE_INVALID(30018, "导入任务当前状态不允许该操作"),
    BOM_EXPORT_FAILED(30019, "BOM 导出失败"),
    MIGRATION_BATCH_NOT_FOUND(30020, "迁移批次不存在"),
    MIGRATION_STATE_INVALID(30021, "迁移批次当前状态不允许该操作"),
    MIGRATION_STAGE_FAILED(30022, "迁移阶段校验未通过，后续阶段已跳过"),

    // ---------- 6xxxx 工艺域（docs/31） ----------
    // ★ 编号从 30030 起：30019/30020 在文件里各被用过两次（历史遗留），
    //   往 30023 之前插会和已有码撞号 —— 撞号的后果是前端按 code 取到的文案张冠李戴。
    PROCESS_ROUTE_NOT_FOUND(30030, "工艺路线不存在"),
    PROCESS_ROUTE_DUPLICATED(30031, "该物料版本已有同类型同站点的工艺路线"),
    PROCESS_ROUTE_STATE_LOCKED(30032, "工艺路线当前状态不允许编辑（只有「编制中」可改）"),
    PROCESS_OP_NOT_FOUND(30033, "工序不存在"),
    PROCESS_OP_NO_DUPLICATED(30034, "同一路线下工序号重复"),
    PROCESS_OP_TIME_REQUIRED(30035, "外协工序必须填工时（外协是周期最长环节，不填会让排产凭空少几天）"),
    PROCESS_TIME_INVALID(30036, "工时必须是 0~100000 分钟内的数，精度不超过 0.01"),
    PROCESS_STEP_NOT_FOUND(30037, "工步不存在"),
    PROCESS_LINE_NOT_FOUND(30038, "PBOM 行不存在"),
    PROCESS_LINE_CHILD_NOT_RELEASED(30039, "子件未发布，不能挂入 PBOM（闸门表「可进 BOM」）"),
    PROCESS_SCRAP_RATE_INVALID(30040, "损耗率必须在 0~1 之间"),
    PROCESS_TRANSITION_INVALID(30041, "工艺路线不支持该状态流转"),
    PROCESS_PUBLISH_INCOMPLETE(30042, "工艺路线没有工序，不能发布"),

    // ---------- 7xxxx MBOM 站点变体（多站点 / 多产线） ----------
    MBOM_VARIANT_DUPLICATED(30050, "该父件版本已有同视图 + 同站点 + 同产线的 MBOM 变体"),
    MBOM_VARIANT_SOURCE_REQUIRED(30051, "派生 MBOM 变体必须指定源结构"),
    MBOM_VARIANT_NOT_FOUND(30052, "MBOM 变体不存在"),

    // ---------- 30053~30059 站点 / 产线主数据 ----------
    MD_SITE_CODE_RESERVED(30053, "站点/产线编码不能使用保留值 '*'（'*' 是「通用」的身份，落库就等于可以给它改名）"),
    MD_SITE_DUPLICATED(30054, "该站点/产线编码已存在"),
    MD_SITE_NOT_FOUND(30055, "站点/产线不存在"),
    MD_SITE_PARENT_INVALID(30056, "产线必须挂在已存在的站点下；站点只能挂在顶层 '*' 下"),
    MD_SITE_HAS_CHILDREN(30057, "该站点下仍有产线，不能删除（先删或停用工位下的产线）"),
    MD_SITE_IN_USE(30058, "该站点/产线已被 MBOM 变体或工艺路线引用，不能删除（可停用）"),
    MD_SITE_KIND_INVALID(30059, "kind 只能是 SITE 或 LINE"),
    MD_SITE_NOT_MODIFIABLE(30060, "站点/产线编码不可修改——它已被 MBOM 变体与工艺路线以字符串形式引用"),

    // ---------- 30061~ 标准工序库 ----------
    MD_STD_OP_NOT_FOUND(30061, "标准工序不存在"),
    MD_STD_OP_DUPLICATED(30062, "该标准工序编码已存在"),
    MD_STD_OP_TYPE_INVALID(30063, "工序类型不在字典 PROCESS_OP_TYPE 里（加类型是改字典，不是改代码）"),


    // ---------- 4xxxx 文档域 ----------
    DOC_NOT_FOUND(40001, "文档不存在"),
    DOC_ALREADY_CHECKED_OUT(40002, "该文档已被检出"),
    DOC_NOT_CHECKED_OUT(40003, "该文档未被检出"),
    DOC_FROZEN(40004, "文档处于冻结状态（审核中 / 已发布 / 已归档），不可修改"),
    DOC_FILE_REQUIRED(40005, "文档必须有主文件"),
    FOLDER_NOT_FOUND(40006, "目录不存在"),
    DOC_TYPE_NOT_FOUND(40007, "文档类型不存在或未配置策略"),
    DOC_SECURITY_DENIED(40008, "密级不足：你的密级上限低于该文档的密级"),
    DOC_SECURITY_LEVEL_INVALID(40009, "密级编码不在 md_dict(SECURITY_LEVEL) 里"),
    DOC_DOWNGRADE_NEEDS_REASON(40010, "降密必须填写理由 —— 密级只能由文档在一次变更里降下来"),
    DOC_NO_FILE(40011, "该文档还没有主文件"),
    DOC_PREVIEW_NOT_READY(40012, "还没有可用于预览的文件（转换任务未完成，或该格式没有注册的转换器）"),
    /**
     * 降密必须走变更单，而不是"填个理由就能改"。
     *
     * <p>理由与变更单的差别：理由是一句自由文本，它回答不了"谁批的、
     * 什么时候生效、影响面评估过没有"。而密级下降是单向闸门 ——
     * 放出去的内容收不回来，所以签字位必须落在变更流程上。
     */
    DOC_DOWNGRADE_NEEDS_CHANGE(40026, "降低密级必须走变更单，不能直接修改密级字段"),

    // ---------- 受控发放 ----------
    DIST_NOT_FOUND(40013, "发放单不存在"),
    DIST_STATE_INVALID(40014, "发放单当前状态不允许该操作"),
    DIST_TARGET_NOT_FOUND(40015, "受控副本不存在"),
    DIST_RECALL_REASON_REQUIRED(40016, "回收受控副本必须填写理由 —— 没理由的回收在台账上无法解释"),
    DIST_ACK_BEFORE_ISSUE(40017, "发放单尚未发放，不能签收"),
    DIST_CHANNEL_UNAVAILABLE(40025, "该发放渠道没有可用的通知通道实现 —— 系统不会假装已经发出去"),

    // ---------- 打印管控 ----------
    PRINT_NOT_FOUND(40018, "打印申请单不存在"),
    PRINT_STATE_INVALID(40019, "打印申请单当前状态不允许该操作"),
    PRINT_EXCEED_MAX(40020, "申请份数超过策略允许的上限"),
    PRINT_NEEDS_APPROVAL(40021, "该文档按策略必须经审批后才能打印"),
    /**
     * 跨申请单的累计配额。
     *
     * <p>与 {@link #PRINT_EXCEED_MAX} 的区别：那个是单笔份数超上限，
     * 本码是"已打 2 份、又开一张 1 份的新单"—— 每笔都合规，累计超了。
     * 分开报是为了让人看懂为什么被拒：前者该拆单，后者什么都别做。
     */
    PRINT_QUOTA_EXCEEDED(40027, "该版本的打印配额已被用完（累计份数已达策略上限）"),

    // ---------- 替代料 ----------
    ALT_NOT_FOUND(40022, "替代关系不存在"),
    ALT_SELF(40023, "不能为物料建立指向自己的替代关系"),
    ALT_DUPLICATED(40024, "这两个物料的替代关系已存在（方向相反也算同一条）"),

    // ---------- 5xxxx 变更域 ----------
    CHANGE_NOT_FOUND(50001, "变更单不存在"),
    CHANGE_ISSUE_NOT_FOUND(50002, "变更问题不存在"),
    CHANGE_AFFECTED_NOT_FOUND(50003, "变更影响项不存在"),
    CHANGE_TRANSITION_DENIED(50004, "当前状态不允许该动作"),
    CHANGE_ROLE_REQUIRED(50005, "没有执行该动作的资格（该动作需由指定角色执行）"),
    CHANGE_COMMENT_REQUIRED(50006, "该动作必须填写意见（驳回 / 取消不能空理由）"),
    CHANGE_NO_AFFECTED_ITEM(50007, "没有任何影响项：无影响项的变更单无法执行"),
    CHANGE_ISSUE_ALREADY_LINKED(50008, "该问题已被纳入这个变更申请"),
    CHANGE_STATE_TERMINAL(50009, "变更单已处于终态，不可再流转"),
    CHANGE_TARGET_DUPLICATED(50010, "该对象已在影响项列表中"),
    CHANGE_TARGET_NOT_FOUND(50011, "影响项指向的对象不存在"),
    CHANGE_TRANSITION_NOT_CONFIGURED(50012, "该动作未在审批链中登记（md_dict CHANGE_TRANSITION）"),
    CHANGE_LOCKED(50013, "对象被变更单锁定（业务锁，对管理员同样生效）"),
    CHANGE_HAS_PENDING_ITEMS(50014, "还有影响项未处置，不能执行变更"),
    CHANGE_STRATEGY_NOT_REGISTERED(50015, "处置策略未注册（字典有这条策略但没有执行器）"),
    CHANGE_STRATEGY_UNSUPPORTED(50016, "该处置策略不支持这种对象类型"),
    CHANGE_NOT_IMPLEMENTABLE(50017, "当前状态不允许执行变更"),

    // ---------- 5xxxx 变更域 · P3 第二批（通知单 / 基线 / 快车道 / 批量升版） ----------
    CHANGE_NOTICE_NOT_FOUND(50018, "变更通知单不存在"),
    CHANGE_NOTICE_NOT_DRAFT(50019, "通知单已发布，不能再改（要改就作废重发，台账上要留得下两次）"),
    CHANGE_NOTICE_NO_RECIPIENT(50020, "通知单至少要有一个收件人（没有收件人的通知等于没发）"),
    CHANGE_NOTICE_EFFECTIVITY_REQUIRED(50021, "★ 生效性摘要必填：通知单回答的就是「从什么时候起生效」"),
    CHANGE_NOTICE_CHANNEL_UNAVAILABLE(50022, "该通知渠道不可用（邮件 / OA 需要 NOTIFY_CHANNEL 插件）"),
    CHANGE_NOTICE_NOT_ISSUED(50023, "通知单尚未发布，不能签收"),
    BASELINE_NOT_FOUND(50024, "基线不存在"),
    BASELINE_CODE_DUPLICATED(50025, "基线编码已存在"),
    BASELINE_FROZEN(50026, "基线已冻结，不能再改（冻结的意义就是不再变）"),
    BASELINE_SNAPSHOT_REQUIRED(50027, "冻结前必须先定格快照：拿不出内容的「冻结基线」是一个空承诺"),
    BASELINE_REVISION_REQUIRED(50028, "基线必须锁定顶层物料的版本（只定物料不定版本，指的会是一个会变的东西）"),
    BASELINE_NOT_FROZEN(50029, "基线尚未冻结，不能发布"),
    EMERGENCY_DISABLED(50030, "★ 紧急快车道未启用（sys_capability CHANGE_EMERGENCY）：默认关闭是设计，不是漏配"),
    EMERGENCY_REASON_REQUIRED(50031, "走紧急快车道必须填理由 —— 「紧急」不能是一个无需解释的状态"),
    COUNTERSIGN_NOT_PENDING(50032, "这张变更单没有待补签的记录（普通变更不该有补签，否则台账上到处是欠账）"),
    COUNTERSIGN_ACTION_NOT_CONFIGURED(50033, "补签动作未登记（md_dict CHANGE_SPECIAL_ACTION）"),
    COUNTERSIGN_ROLE_REQUIRED(50034, "没有补签资格（该动作需由指定角色执行）"),
    PARENT_REVISE_NO_SELECTION(50035, "至少要勾选一个父件（预览给的是机器算的清单，提交只接受人确认过的）"),
    EMERGENCY_COUNTERSIGN_PENDING(50036, "紧急变更补签尚未完成，不能关闭"),

    // ---------- 6xxxx 生命周期 ----------
    LIFECYCLE_TRANSITION_DENIED(60001, "当前状态不允许该流转"),

    // ---------- 7xxxx 权限 / 租户 ----------
    UNAUTHENTICATED(70001, "未登录或登录已失效"),
    FORBIDDEN(70002, "无权限"),
    LOGIN_FAILED(70003, "用户名或密码不正确"),
    ACCOUNT_LOCKED(70004, "账号已被锁定，请联系管理员"),
    ACCOUNT_DISABLED(70005, "账号已停用"),
    TOKEN_INVALID(70006, "登录凭证无效"),
    TOKEN_EXPIRED(70007, "登录已过期，请重新登录"),
    USER_NOT_FOUND(70008, "用户不存在"),
    USERNAME_DUPLICATED(70009, "用户名已存在"),
    ROLE_NOT_FOUND(70010, "角色不存在"),
    ROLE_BUILTIN_IMMUTABLE(70011, "系统内置角色不可修改"),
    ACL_DENIED(70012, "没有操作该对象的权限"),

    // ---------- 8xxxx 扩展机制 ----------
    CAPABILITY_DISABLED(80001, "该能力当前未启用"),
    CAPABILITY_BLOCKED(80002, "该能力被依赖项阻塞"),
    REF_DOMAIN_NOT_REGISTERED(80003, "外部域未登记"),
    PLUGIN_NOT_FOUND(80004, "未找到可用的扩展插件"),
    IMPORT_RULE_VIOLATED(80005, "导入校验未通过"),
    IMPORT_TEMPLATE_DUPLICATED(30019, "导入模板编码已存在"),
    IMPORT_TEMPLATE_INVALID(30020, "导入模板配置无法被引擎解析"),
    CONVERSION_UNSUPPORTED(80006, "没有能处理该格式的转换器"),
    POLICY_NOT_FOUND(80007, "受控策略不存在"),
    POLICY_CONDITION_INVALID(80008, "策略条件不是合法 JSON"),
    REF_DUPLICATED(80009, "该引用已存在"),
    EXT_STATE_NOT_FOUND(80010, "外部状态投影不存在"),
    PLUGIN_RESOLVE_FAILED(80011, "插件实现无法解析（impl_ref 指向的 Bean/类不存在）"),
    CAPABILITY_RESERVED(80012, "该能力是预留能力（结构在位、代码未启用）"),

    // ---------- 80013~80029 主数据配置（生命周期 / 版本规则 / 编码规则 / 字典） ----------
    LIFECYCLE_TEMPLATE_NOT_FOUND(80013, "生命周期模板不存在"),
    LIFECYCLE_TEMPLATE_DUPLICATED(80014, "生命周期模板编码已存在"),
    LIFECYCLE_TEMPLATE_IN_USE(80015, "该生命周期模板已被对象引用，不能删除"),
    LIFECYCLE_STATE_NOT_FOUND(80016, "生命周期状态不存在"),
    LIFECYCLE_STATE_DUPLICATED(80017, "该模板下已存在同名状态"),
    LIFECYCLE_STATE_IN_USE(80018, "该状态正在被对象使用，不能删除"),
    LIFECYCLE_TRANSITION_NOT_FOUND(80019, "生命周期转换不存在"),
    LIFECYCLE_TRANSITION_DUPLICATED(80020, "该模板下已存在这条转换"),
    LIFECYCLE_TRANSITION_INVALID(80021, "转换的源状态或目标状态不属于该模板"),
    LIFECYCLE_INITIAL_STATE_INVALID(80022, "初始状态必须是该模板自己的状态"),
    VERSION_RULE_NOT_FOUND(80023, "版本规则不存在"),
    VERSION_RULE_DUPLICATED(80024, "版本规则编码已存在"),
    VERSION_RULE_SEQUENCE_INVALID(80025, "版本序列不是合法的 JSON 数组或对象"),
    NUMBER_RULE_NOT_FOUND(80026, "编码规则不存在"),
    NUMBER_RULE_DUPLICATED(80027, "编码规则编码已存在"),
    DICT_NOT_FOUND(80028, "字典项不存在"),
    DICT_CODE_DUPLICATED(80029, "该字典类型下已存在同名编码"),
    DICT_SYSTEM_IMMUTABLE(80030, "系统内置字典项不可删除/停用，只能改显示名与排序"),
    DICT_CODE_IMMUTABLE(80031, "字典编码一旦创建不可修改（会被写进业务行的列值，改了就是孤儿值）"),
    PLUGIN_BUILTIN_IMMUTABLE(80032, "内置插件不可停用 —— 它是该产品能力的默认实现，停掉等于静默关功能"),
    PLUGIN_CONFIG_INVALID(80033, "插件配置不是合法 JSON"),

    // ---------- 分类树 ----------
    CLS_NOT_FOUND(80034, "分类不存在"),
    CLS_CODE_DUPLICATED(80035, "分类编码已存在"),
    CLS_MOVE_CYCLE(80036, "不能把分类移动到它自己的子孙下 —— 那会让整棵子树的路径永远走不到根"),
    CLS_HAS_CHILDREN(80037, "该分类下还有子分类，不能删除"),
    CLS_IN_USE(80038, "该分类下还有物料，请先调整归属再删除"),
    USAGE_STAT_RULE_MISSING(80039, "取号规则 DIST_NUMBER / PRINT_NUMBER 未配置"),

    // 通知组（P3 通知组维护页）
    NOTIFY_GROUP_NOT_FOUND(80040, "通知组不存在"),
    NOTIFY_GROUP_CODE_DUPLICATED(80041, "通知组编码已存在"),
    NOTIFY_GROUP_CODE_IMMUTABLE(80042, "通知组编码创建后不可修改（它被规则、默认组匹配和运维脚本按编码引用）"),
    NOTIFY_GROUP_RULE_INVALID(80043, "DYNAMIC 通知组的规则没有命中任何一条解析条件 —— 这个组永远解析成空"),
    NOTIFY_GROUP_EMPTY_STATIC(80044, "STATIC 通知组至少要有 1 个成员 —— 空名单组等于没建，签发时一个人也通知不到"),
    NOTIFY_GROUP_MEMBER_INVALID(80045, "通知组成员指向的对象不存在"),

    // ---------- 电子签章：签署位的角色绑定 ----------
    // 与 FORBIDDEN(70002) 分开：70002 是"这个对象你碰不着"，这条是"这个签字位不归你的角色"。
    // 分开的价值在于前端能给出不同的引导 —— 前者别试了，后者去找对应角色的人来签。
    DOC_SIGN_SLOT_FORBIDDEN(80046, "该签署位不属于你的角色，不能签"),

    // ---------- 9xxxx 集成 / AI ----------
    AI_UNAVAILABLE(90001, "AI 暂不可用"),
    AI_TOOL_NOT_FOUND(90002, "AI 工具不存在"),
    AI_TOOL_ARGS_INVALID(90003, "AI 工具参数不合法"),
    AI_AUTONOMY_VIOLATION(90004, "自治级别配置违反硬规则"),
    AI_AUTONOMY_NOT_FOUND(90005, "未登记的 AI 操作类型"),
    AI_DRAFT_NOT_FOUND(90006, "AI 草稿不存在"),
    AI_DRAFT_STATE_INVALID(90007, "AI 草稿当前状态不允许该操作");

    private final int code;
    private final String defaultMessage;

    ErrorCode(int code, String defaultMessage) {
        this.code = code;
        this.defaultMessage = defaultMessage;
    }

    public int getCode() {
        return code;
    }

    public String getDefaultMessage() {
        return defaultMessage;
    }
}
