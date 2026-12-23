package com.aiplm.plm.core.security;

/**
 * ACL 的 {@code target_type} 取值表。
 *
 * <p><b>为什么要集中在这里</b>：{@code target_type} 是字符串，散落定义时一个拼写差异
 * （{@code "BOM"} vs {@code "Bom"}）不会编译报错、不会启动报错，只会让某条 ACL 记录
 * <b>永远匹配不上</b> —— 表现是"给某人授了权但他还是没权限"。
 * 这类问题在权限系统里最难查，因为表象与原因之间隔了一整个判定流程。
 *
 * <p><b>粒度怎么定的</b>：一个 target_type 对应一个"可授权的业务域"，而不是一张表。
 * 现在每个域只有 {@code CONTAINER} 级基线权限（租户内所有人按角色取位），
 * 对象级条目<b>留空</b>—— 需要时再给具体对象插一条即可，<b>代码不用改</b>。
 * 这正是当初把 {@code target_id} 设计成"可以指向任意对象"的用意。
 *
 * <p><b>命名约定</b>：
 * <ul>
 *   <li>{@link #CONTAINER} —— 伪对象，{@code target_id} 恒为 0，承载租户级基线权限；</li>
 *   <li>其余域用<b>单数名词</b>，与业务概念一致（BOM / DOC / FOLDER / FILE / MD / SYS）。</li>
 * </ul>
 */
public final class AclTargets {

    /** 租户级基线权限的载体。{@code target_id} 固定 0 */
    public static final String CONTAINER = "CONTAINER";

    /** 物料（含大版本、迭代）。历史数据中已在使用，改名会让既有授权全部失效 */
    public static final String PART = "PART";

    /** BOM 结构（结构头 + 行 + 替代件 + 视图转换产物都归这个域） */
    public static final String BOM = "BOM";

    /** 文档（文档版本、迭代、签署、分发） */
    public static final String DOC = "DOC";

    /**
     * 变更（问题 / ECR / ECO / 影响项 / 通知单）。
     *
     * <p>与 {@link #PART}、{@link #DOC} 分开的理由：能被改的东西和"批准改"是两件事。
     * 一个设计工程师可以改他自己的物料，但批准一次影响 30 个父件的变更是另一级责任。
     * 合成一个域就没法表达"能改物料但不能批变更"。
     *
     * <p>注意本域当前<b>只有容器基线</b>（{@code CONTAINER/0} 三条种子），没有 {@code CHANGE/0} 条目：
     * "谁能进变更模块"沿用租户级默认权限；"谁能批"由审批链字典里的
     * {@code requiredRole} 判定（角色语义，不是对象权限语义）。
     * 将来要做"某个 ECO 的评估只允许特定人看"，插一条对象级 {@code CHANGE} 条目即可，
     * 调用点一行都不用改 —— 这正是当初把 target_id 设计成"可指向任意对象"的用意。
     */
    public static final String CHANGE = "CHANGE";

    /**
     * 生效性（日期/序列号/批次口径，可挂 BOM 行、物料版本、文档版本、替代件）。
     *
     * <p><b>为什么要独立成域</b>：它决定"BOM 展开时这一行在不在"，是制造口径而不是对象内容。
     * 挂在 BOM 行上却不属于 BOM 域 —— 否则计划员拿到写生效性的权限，
     * 就同时拿到了改 BOM 结构的权力（{@code addLine} 查的是 BOM/UPDATE），
     * 而 S4 给计划员的定义是「只读制造视图 + 可写生效性」。
     */
    public static final String EFFECTIVITY = "EFFECTIVITY";

    /** 文档目录树 */
    public static final String FOLDER = "FOLDER";

    /**
     * 工艺域（工艺路线 / 工序 / 工步 / PBOM 行 / 转换规则）。
     *
     * <p><b>为什么不复用 {@link #BOM}</b>：给某人"能改 EBOM 结构"的权力，
     * 和给他"能决定车间怎么造"的权力，是两件责任完全不同的事 ——
     * 设计工程师改一行 BOM 只影响图纸；工艺工程师改一道工序会影响排产、
     * 工时定额、外协成本与 MES 作业指导。合成一个域之后，
     * S4 里「PROCESS 只写工艺、不改 EBOM」这条就无法表达了。
     */
    public static final String PROCESS = "PROCESS";

    /** 文件仓库（附件本体）。与 DOC 分开：文件可能不属于任何文档（临时上传、导入源） */
    public static final String FILE = "FILE";

    /** Projects, their tasks and time sheets. Members and the manager see their projects without it. */
    public static final String PROJECT = "PROJECT";

    /** Quality issues and inspection results */
    public static final String QUALITY = "QUALITY";

    /** 主数据（类型定义、IBA 定义、字典、单位、分类） */
    public static final String MD = "MD";

    /**
     * 系统设置（能力开关、插件、角色权限、访问策略、引用位域）。
     *
     * <p>与 {@link #MD} 分开的理由：主数据的维护者可能是设计人员，
     * 而系统设置只应由管理员碰。合成一个域就没法表达这条区别。
     */
    public static final String SYS = "SYS";

    private AclTargets() {
    }
}
