/**
 * ============================================================================
 *  AI_PLM 全功能模块注册表 —— **整个产品框架的唯一真相**
 * ============================================================================
 *
 * 这个文件回答一个问题：「AI_PLM 一共有哪些功能、每个现在到了什么程度」。
 *
 * 【为什么要集中成一份】
 * 一个 PLM 有 14+ 个一级模块、几百条功能。把它们散在路由表、侧栏菜单、
 * 需求文档、能力开关表里各写一遍，结果一定是**四份清单互相不一致** ——
 * 而四份清单不一致时，没有任何一处会报错：菜单少一项、路由多一条、
 * 文档里写了的页面点进去不存在，都只会安静地待在那里。
 * 所以：模块在这里定义**一次**，路由由它生成，菜单由它渲染，
 * 框架页由它驱动，`sys_capability` 的 cap_code 由它挂接。
 *
 * 【status 的四个取值（不要合并，每个都有明确含义）】
 *   READY    功能可用，日常能用
 *   PARTIAL  部分可用：主路径通了，周边（如全局维护、批量操作）待补
 *   PLANNED  已规划未开发。数据模型**通常已就位**（见 tables），只缺业务代码
 *   RESERVED 有意预留：能力开关默认关闭，等业务确认后才做。
 *            与 PLANNED 的区别是 —— PLANNED 是"排期里"，RESERVED 是"想清楚了先不做"。
 *            这条区分很重要：把 RESERVED 说成"待开发"会造成进度假象。
 *
 * 【tables 字段的意义】
 * 列的是**这个模块的数据模型已经建好的表**。这是"框架已具备"的硬证据：
 * 它证明该模块不是空白页，而是"表建好了、Service 和界面还没写"。
 * 页面上的行数取自 /api/admin/tables 的真实统计，不是写死的。
 *
 * 【capCode 的意义】
 * 挂到 sys_capability.cap_code。挂上之后，能力开关页一拨，
 * 这个模块的可用性判定就跟着变 —— 这就是"不写死"：客户要不要这个能力是数据，不是代码。
 *
 * 【ai 字段的意义】（docs/21 §3.4 全模块 AI 化地图的落地）
 * 列的是**这个模块页面上就地出现的 AI 能力**：key 是 /api/ai/status 的键（能力关了入口就消失，AI-D6），
 * level 是自治级别（L0 只读讲解 / L1 建议 / L2 起草-确认）。e2e_framework 断言「注册表里的 key 集合 =
 * 后端 status 的能力键集合」—— 后端加了能力、这里没登记，或登记了一个后端没有的键，都会 FAIL。
 *
 * 【不在本表里的东西】
 * 详情页/编辑器这类"必须带 id 才能进"的页面不进菜单，但仍在路由表里
 * （用 registry 的 detailOf 声明），否则深链和刷新会 404。
 */

// ---------------------------------------------------------------------------
// 一、模块分组
// ---------------------------------------------------------------------------

const DEMO_ROUTE_GROUPS = new Set(['product', 'parts', 'bom', 'process', 'doc', 'change', 'dashboard', 'report'])

export function isPublicDemoRoute(path) {
  return DEMO_ROUTE_GROUPS.has(path.replace(/^\//, '').split('/')[0])
}

export const MODULE_GROUPS = [
  /* ======================= 1. 概览 ======================= */
  {
    key: 'overview',
    name: '概览',
    icon: 'DataLine',
    modules: [
      {
        key: 'overview',
        ai: [{ key: 'briefing', name: '每日简报', level: 'L0' }],
        path: 'overview',
        title: '概览',
        icon: 'DataLine',
        status: 'READY',
        phase: 'P0',
        // ★ 这一行漏了的话，概览会静静地渲染成框架页（ModuleFrame 是兜底组件），
        //   页面不报错、标题也在、只是内容完全不是概览 —— 只有断言"页面上该有
        //   产品地图"时才会暴露。registry 的 component 字段是"这个模块有没有
        //   真页面"的唯一开关，写模块定义时务必确认。
        component: () => import('@/views/OverviewView.vue'),
        summary: '一屏看清整个产品的模块地图、能力开关状态、数据规模与各域就绪度。',
        tables: [],
        features: ['模块地图与成熟度', '能力开关总览', '数据规模统计', '各域就绪度'],
        depends: []
      }
    ]
  },

  /* ======================= 2. AI 工作台（docs/21 PA） ======================= */
  // ★ AI 不是一个"旁挂模块"而是横切能力（docs/21 AI-D1）。这里只放"人与 AI 协作"的工作面：
  //   审阅队列是人的主要工作界面（AI-D10），检索是 L0 样板。各业务页上的 AI 按钮（属性填充、差异摘要、
  //   反查解释）就地出现在业务页里，不在这里重复登记。
  //   aiEntry：对应 /api/ai/status 的键 —— 该 AI 能力不生效时，菜单项直接不显示（AI-D6：关了入口就消失）。
  {
    key: 'ai',
    name: 'AI 工作台',
    icon: 'MagicStick',
    modules: [
      {
        key: 'ai-review',
        path: 'ai/review',
        title: '审阅队列',
        icon: 'Checked',
        status: 'READY',
        phase: 'PA',
        summary:
          'AI 起草、等人确认的写操作（L2）。确认前业务数据零变化；确认 = 以确认人名义执行并留痕；拒绝必须写理由。**不随 AI 开关隐藏**：能力关了，已有草稿也要能处理完。',
        tables: ['ai_draft', 'ai_autonomy_policy'],
        features: ['只显示有资格处理的草稿', '旧值 → 新值 + 原文出处标注', '卡片上改值再确认（记为人工修改）', '陈旧草稿自动作废'],
        depends: ['AI 属性填充'],
        component: () => import('@/views/ai/AiReviewView.vue')
      },
      {
        key: 'ai-search',
        ai: [{ key: 'search', name: '一句话检索', level: 'L0' }],
        path: 'ai/search',
        title: '一句话检索',
        icon: 'Search',
        status: 'READY',
        phase: 'PA',
        capCode: 'AI_SEARCH',
        aiEntry: 'search',
        summary:
          '自然语言问物料 / BOM / 引用关系。AI 只能调只读工具；回答里的编码必须出自本轮工具结果，否则拦截。结构化筛选仍是兜底。',
        tables: ['sys_audit_log'],
        features: ['只读工具调用', '编码出处校验（幻觉拦截）', '"AI 做了什么"逐步可查', '模型不可用时降级提示'],
        depends: ['物料主数据', 'BOM 结构'],
        component: () => import('@/views/ai/AiSearchView.vue')
      },
      {
        key: 'ai-metrics',
        path: 'ai/metrics',
        title: 'AI提升效果',
        icon: 'DataAnalysis',
        status: 'READY',
        phase: 'PA',
        summary:
          '"人工操作很少"的度量（docs/21 §3.6）：人工操作占比（按模块、按周）、AI 写操作的采纳率 / 人工修改率 / 撤销率 / 抽检不合格率 / 人决定用时，以及每类操作"能不能按证据升级"（没数据 / 样本不足 / 阈值未登记 / 可评估）。可把当前指标记录为本底（只追加、必须写数据来源）。**不随 AI 开关隐藏**：AI 关了，人工占比回到 100% 本身就是要看的数。',
        tables: ['sys_audit_log', 'ai_draft', 'ai_autonomy_policy', 'ai_metric_baseline'],
        features: ['人工操作占比（按模块 / 按周）', '升级证据与证据状态', '本底快照（只追加）'],
        depends: ['审计区分 AI 与人', '起草-确认框架'],
        component: () => import('@/views/ai/AiMetricsView.vue')
      }
    ]
  },

  /* ======================= 3. 产品管理 ======================= */
  {
    key: 'product',
    name: '产品管理',
    icon: 'Files',
    modules: [
      {
        key: 'parts',
        ai: [{ key: 'attrFill', name: '属性填充（含读图）', level: 'L2' }, { key: 'classifySuggest', name: '分类建议', level: 'L1' }],
        path: 'parts',
        title: '物料主数据',
        icon: 'Files',
        status: 'READY',
        phase: 'P1',
        component: () => import('@/views/part/PartListView.vue'),
        summary:
          '物料/产品的台账主体。三层版本模型（物料 → 大版本 → 小版本）在这里落地：改属性发小版本、改结构发大版本。',
        tables: ['part', 'part_revision', 'part_iteration', 'part_alternate'],
        features: [
          '物料列表与多维检索',
          '三层版本：大版本 / 小版本',
          '检出 / 检入独占锁',
          '属性（IBA）动态表单',
          '自动发号与编码回填'
        ],
        depends: ['基础字典', '编码规则', '软类型配置']
      },
      {
        key: 'part-usage',
        path: 'product/usage',
        title: '物料使用统计',
        icon: 'Histogram',
        status: 'READY',
        phase: 'P2+',
        capCode: 'MD_USAGE_STAT',
        component: () => import('@/views/part/UsageStatView.vue'),
        summary:
          '引用次数与通用件识别。是"这颗件能不能停用/能不能清理"的数据依据 —— 单看反查只能回答"被谁用"，统计才能回答"用了多少次、该不该归一化"。\n\n'
          + '**已交付**：统计排行、单件查询、全量重建（幂等）。\n\n'
          + '★★ **通用件按 modelCount（跨多少个顶层机型被用）判，不按 usageCount（被引用多少次）**：'
          + '一颗螺钉在一台设备里用了 300 次，usageCount 高达 300，但它不是通用件 —— '
          + '拿 usageCount 当判据会把"某台设备用了很多次"误判成"全公司都在用"，'
          + '后果是标准化工作先动了一批根本不该动的件。\n\n'
          + '★★ **stale 必须展示**：统计天然滞后于 BOM，只给数字不给"还算不算数"，'
          + '用户会把过期统计当成事实去决定"这个件能不能停用"。\n\n'
          + '★ 阈值三层来源（请求 → 能力开关 → 兜底），重建结果里回 thresholdSource —— 用户问"为什么是 3"时有出处。',
        tables: ['part_usage_stat'],
        features: ['引用次数统计（已可用）', '跨机型数（已可用）', '通用件识别（已可用）', '过期标记与重建（已可用）', '停用前置校验', '统计刷新任务（定时）'],
        depends: ['BOM 反查被引用']
      },
      {
        key: 'product-classification',
        ai: [{ key: 'classifySuggest', name: '分类树起草', level: 'L2' }],
        path: 'product/classification',
        title: '产品与物料分类',
        icon: 'Grid',
        status: 'READY',
        phase: 'P2+',
        component: () => import('@/views/config/ClassificationView.vue'),
        summary:
          '按产品族/物料族组织台账，是"按分类决定属性、编码、查重口径"的挂载点。\n\n'
          + '**已交付**：分类树增删改、移动（改 parentId）、按分类看物料、批量调整归属。\n\n'
          + '★ 分类用 **cls_path 路径枚举**（形如 /1/12/35/），查子树是 `LIKE \'/35/%\'` 一次命中、不用递归；'
          + '代价是**移动必须重写整棵子树路径 + 实时防环** —— 这两件都在后端，'
          + '前端只传 parentId（它在浏览器里既拿不到全表，也不该改别人的数据）。\n\n'
          + '★★ **防环是写侧硬校验，不是读侧兜底**：把 A 移到它自己的子孙下面会形成环，'
          + '之后所有递归展开会栈溢出，而它的表现形态是"数据还在、界面空白"—— 不是报错。\n\n'
          + '★ 删除分两种拒绝（有子分类 / 有物料在用），界面上必须说清是哪一种：都是"删不掉"，但处置完全不同。',
        tables: ['md_classification'],
        features: ['分类树维护（已可用）', '移动即重写子树路径（已可用）', '移动实时防环（已可用）', '物料归属批量调整（已可用）', '分类绑定属性集', '分类绑定编码规则', '按分类检索'],
        depends: ['物料主数据']
      },
      {
        key: 'number-rule',
        path: 'product/number-rule',
        title: '编码规则',
        icon: 'Postcard',
        status: 'READY',
        phase: 'P1',
        component: () => import('@/views/config/NumberRuleConfigView.vue'),
        summary:
          '编码由"规则 + 段"拼出，段可配常量/日期/流水/分类码。\n\n**已交付**：规则与段的配置端点 + 配置页，页面顶部显示**编码样例 preview**（段顺序拼错、分隔符多一个，光看段列表看不出来）。★ **只管配置，发号不在这里** —— 推进流水段游标必须在事务里加锁，否则两个请求会拿到同一个号；游标因此在界面上只读。',
        tables: ['md_number_rule', 'md_number_segment'],
        features: ['规则与段配置', '编码样例预览', '分类/类型绑定规则', '并发取号防护', '取号日志与回收'],
        depends: ['产品与物料分类']
      },
      {
        key: 'md-dict',
        path: 'product/dict',
        title: '基础字典',
        icon: 'Collection',
        status: 'READY',
        phase: 'P1',
        component: () => import('@/views/config/DictConfigView.vue'),
        summary:
          '计量单位、材料牌号、热处理、表面处理。材料/表处字典**内置国标体系**（GB/T 700/3077/12603/9799），并带 ext_json 供数值推理用。\n\n**已交付**：字典项增删改、启用/停用、整类排序。★ **系统内置项（is_system）删不掉也停不掉** —— CHANGE_TRANSITION / CHANGE_IMPACT_STRATEGY 是流程的载体，删一条等于把审批链拆掉一节；dictCode 创建后不可编辑（它会被写进业务行的列值，改了就是孤儿值）。',
        tables: ['md_dict', 'md_unit'],
        features: ['字典项维护', '国标牌号与代号', '单位换算', 'ext_json 数值推理', '系统内置项保护'],
        depends: []
      },
      {
        key: 'md-prod-site',
        path: 'product/prod-sites',
        title: '站点与产线',
        icon: 'OfficeBuilding',
        status: 'READY',
        phase: 'P5',
        capCode: 'MD_VIEW',
        component: () => import('@/views/config/ProdSiteView.vue'),
        summary:
          '多站点 MBOM 变体的两个维度（docs/27 §7 第 8 项，客户于 2026-10-24 拍板「需要」）。\n\n'
          + '★ **不建变体表**：站点与产线是 bom_structure 上的两个新列，'
          + '唯一键为 (父件版本, 视图, 站点, 产线)，从而复用编辑器 / 生效性 / 快照 / 闭包 / diff / 下发六套既有能力。\n\n'
          + '★ **编码不可改**：引用方存的是编码字符串且无外键保护。'
          + '要换编码走「停用旧的 + 新建一条」，界面上编辑态直接禁用编码输入框。\n\n'
          + '★ **被引用就删不掉，只能停用**：防止 MBOM 变体指向不存在的维度——'
          + '那种情况不会报错，只会"少了点什么"。',
        tables: ['md_prod_site'],
        features: ['站点维护', '产线维护（挂站点）', '启用/停用', '被引用计数', '删除前引用拦截'],
        depends: ['基础字典']
      },
      {
        key: 'lifecycle',
        path: 'product/lifecycle',
        title: '生命周期模板',
        icon: 'Timer',
        status: 'READY',
        phase: 'P1',
        component: () => import('@/views/config/LifecycleConfigView.vue'),
        summary:
          '状态机模板表驱动：状态、迁移、闸门（谁能迁、迁移前必须满足什么）全是数据。不给可视化编辑器 —— 那等于重做一个低代码平台。\n\n**已交付**：模板 / 状态 / 流转边三套维护端点与配置页。各域的升状态动作**本来就在读** md_lifecycle_transition，这里改完下一个流转请求就按新的走。初始状态必须与模板同生（initial_state_code 是 NOT NULL）。',
        tables: ['md_lifecycle_template', 'md_lifecycle_state', 'md_lifecycle_transition'],
        features: ['模板与状态维护', '迁移规则与闸门', '模板绑定软类型', '状态变更审计'],
        depends: ['软类型配置']
      },
      {
        key: 'version-rule',
        path: 'product/version-rule',
        title: '版本规则',
        icon: 'Sort',
        status: 'READY',
        phase: 'P1',
        component: () => import('@/views/config/VersionRuleConfigView.vue'),
        summary:
          '定义大版本的取值序列（A,B,C… 或 01,02,03…）。序列是**数据不是枚举** —— 数组、带宽度与跳过字符的对象都由 sequenceJson 表达，前端刻意不给下拉框（客户配了一种新形态的那天，下拉框就静默地变成错的）。被软类型引用的规则拒绝删除。',
        tables: ['md_version_rule'],
        features: ['版本序列配置', '升降版触发条件', '旧版冻结策略', '按类型差异化'],
        depends: ['生命周期模板']
      },
      {
        key: 'part-application',
        path: 'product/application',
        title: '物料申请单',
        icon: 'DocumentAdd',
        status: 'READY',
        phase: 'P4',
        component: () => import('@/views/part/PartApplicationView.vue'),
        capCode: 'MD_PART_APPLICATION',
        summary:
          '没有建物料权限的人在这里申请新物料；有权限的人审批，通过后在同一事务里自动建好物料。申请人不能批自己的单。**提前申请**必须写需要日期。逐行显示查重结果。',
        tables: ['part_application', 'part_application_item'],
        features: ['基础物料申请', '提前物料申请', '审批与退回修改', '通过后自动建物料'],
        depends: ['工作流引擎']
      },
      {
        key: 'part-dup-check',
        path: 'product/dup-check',
        title: '物料查重规则',
        icon: 'Aim',
        status: 'READY',
        phase: 'P4',
        component: () => import('@/views/part/DupCheckView.vue'),
        capCode: 'MD_DUP_CHECK',
        summary:
          '按分类配置用哪些字段判断重复（名称、规格属性、单位等），比对时忽略大小写、空格和全半角。命中后可以只提醒，也可以拦截；新建、申请和 BOM 导入都按它检查。全库扫描给出重复组和建议保留的物料，但**不会自动合并**。',
        tables: ['md_dup_rule'],
        features: ['按分类配置查重键', '新建时提醒或拦截', '导入查重', '全库扫描与合并建议'],
        depends: ['产品与物料分类']
      }
    ]
  },

  /* ======================= 4. 产品结构（BOM） ======================= */
  {
    key: 'bom',
    name: '产品结构',
    icon: 'Share',
    modules: [
      {
        key: 'bom-list',
        path: 'bom',
        title: 'BOM 结构',
        icon: 'Share',
        status: 'READY',
        phase: 'P2',
        component: () => import('@/views/bom/BomListView.vue'),
        summary:
          '厂里有哪些 BOM、各处在什么状态、能打开哪一棵。结构头挂在**物料大版本 × 视图**上，所以同一颗父件可以同时有设计/制造/采购等多棵树。',
        tables: ['bom_structure', 'bom_line', 'bom_closure'],
        features: [
          '结构列表与检索',
          '多视图并存（设计/制造/采购…）',
          '发布 / 撤销发布',
          '子结构级发布（提前采购）',
          '闭包表反查加速'
        ],
        depends: ['物料主数据', '视图与转换']
      },
      {
        key: 'bom-editor',
        ai: [{ key: 'bomAnomaly', name: '语义异常提示', level: 'L0' }],
        path: 'bom/editor/:id',
        title: 'BOM 编辑器',
        icon: 'Share',
        status: 'READY',
        phase: 'P2',
        hidden: true,
        activeMenu: 'bom-list',
        component: () => import('@/views/bom/BomEditorView.vue'),
        summary: '在一棵树里干活：树形编辑、视图切换、生效性解析、发布与快照、导出。**AI 异常检查（V1_38）**：小数用量 / 单位不一致 / 重复子件由规则判，用量反常 / 疑似漏件由其它已发布 BOM 统计判，材质与件是否相符由 AI 判；只提示、不改 BOM。',
        tables: ['bom_line', 'bom_snapshot', 'effectivity'],
        features: ['树形增删改与排序', '行号自动维护', '生效性解析', '快照发布', 'Excel 导出', 'AI 异常检查（规则 / 统计 / 材质语义）'],
        depends: ['BOM 结构']
      },
      {
        key: 'bom-import',
        ai: [{ key: 'importMap', name: '客户表头列映射起草', level: 'L2' }],
        path: 'bom/import',
        title: 'BOM 导入',
        icon: 'UploadFilled',
        status: 'READY',
        phase: 'P2',
        component: () => import('@/views/bom/BomImportView.vue'),
        summary:
          '两阶段导入：先把整份文件校验一遍、把所有错误行一次列全，全绿才允许提交。**校验不过库里零残留**，这是结构性保证，不是靠事后清理。',
        tables: ['sys_import_template', 'sys_import_job', 'sys_import_error'],
        features: [
          '两阶段导入（校验 → 提交）',
          '错误按行号分组列出',
          '规则来自 sys_import_template（改规则=改数据）',
          '多层级 BOM 解析',
          '无编码自动发号并回填',
          'AI 起草客户表头列映射（确认后只生成校验任务）'
        ],
        depends: ['BOM 结构', '编码规则', '导入模板与规则']
      },
      {
        key: 'bom-views',
        path: 'bom/views',
        title: '视图与转换',
        icon: 'Operation',
        status: 'READY',
        phase: 'P2',
        component: () => import('@/views/bom/BomViewConfigView.vue'),
        summary:
          '视图本身是数据（md_view），加一个视图**不用改代码、不用重启**。视图之间的转换规则同样是数据，且支持先预览不落库。',
        tables: ['md_view', 'md_view_transition'],
        features: ['视图清单与开关', '转换规则（删除/复制/改写）', '转换预演（dryRun）', '执行转换独立成树'],
        depends: []
      },
      {
        key: 'bom-mbom-variant',
        path: 'bom/variants',
        title: 'MBOM 站点变体',
        icon: 'Files',
        status: 'READY',
        phase: 'P5',
        capCode: 'MD_VIEW',
        component: () => import('@/views/bom/MbomVariantView.vue'),
        summary:
          '同一个 EBOM，按<b>站点 / 产线</b>派生出各自的制造 BOM。'
          + '\n\n★★ <b>变体身份 = 父件版本 × 视图 × 站点 × 产线</b>，落在结构头的<b>唯一键</b>上 —— '
          + '「一个版本一条通用主线」由数据库保证，不靠界面自觉。'
          + '\n\n★★ <b>派生是复制，不是建活引用</b>：源 EBOM 后来改了，已下发的站点 MBOM 不能跟着变。'
          + '要同步就再派生一次并评审 —— 制造 BOM 下发车间之后再被上游无声改动，是事故不是便利。'
          + '\n\n★ <b>解析三级回退</b>：产线级 &gt; 站点级 &gt; 通用。没有精确命中时逐级回退，'
          + '而不是返回空 —— 「这个站点没有专属 MBOM」的正确答案是「用通用那棵」，不是「没有 BOM」。'
          + '\n\n★ 变体仍然是<b>完整独立的 BOM 树</b>：进编辑器编辑、发布快照、下发 ERP 与既有 BOM 完全一致，'
          + '没有第二套实现。',
        tables: ['bom_structure', 'bom_line', 'md_prod_site'],
        features: [
          '变体清单（按父件版本 / 视图）（已可用）',
          '从源 EBOM 派生（已可用）',
          '上下文解析与回退（已可用）',
          '变体间差异对比（已可用）',
          '站点 / 产线主数据（已可用）'
        ],
        depends: ['BOM 结构', '视图与转换']
      },
      {
        key: 'bom-substitute',
        path: 'bom/substitute',
        title: '替代料管理',
        icon: 'Refresh',
        status: 'READY',
        phase: 'P2+',
        capCode: 'BOM_SUBSTITUTE',
        component: () => import('@/views/bom/AlternateView.vue'),
        summary:
          '行级替代已可在 BOM 编辑器里用；本页是**全局替代与成组替代**的维护入口。成组替代（几颗件必须一起换）是竞品里少见的语义，也是照 ck-plm 的 atomic_replace 设计的。\n\n'
          + '**已交付**：按物料维护替代关系（带方向与当量）、启用/停用、删除。\n\n'
          + '★★ **list 与 candidates 是两个东西，不能合并**：list = 全部关系（含停用），'
          + 'candidates = 现在**能用**的。停用是常态（"这批旧货用完前先别用新料"），'
          + '但停用的关系要留在台账上（当量以后还要用），只是不该出现在"能不能领"里。\n\n'
          + '★★ **方向由服务端判**（新增 source_part_id 列）。存储上把关系存成有序对 (low, high) 是为了去重，'
          + '代价是丢掉了"谁是旧料"这个方向 —— 于是单向替代反着查也会"能替代"，'
          + '后果是把已停产的旧料领回产线，而台账上只显示"用了替代料"。'
          + '前端**绝不**靠两个 id 的大小猜方向：那个猜测是随机的。',
        tables: ['bom_substitute', 'bom_substitute_group', 'bom_substitute_group_member'],
        features: ['行级替代（已可用）', '全局替代（已可用）', '方向与当量（已可用）', '成组替代（原子替换）', '替代件可用性校验'],
        depends: ['BOM 结构', '物料主数据']
      },
      {
        key: 'bom-baseline',
        path: 'bom/baseline',
        title: '基线管理',
        icon: 'Flag',
        status: 'READY',
        phase: 'P3',
        capCode: 'BOM_BASELINE',
        component: () => import('@/views/bom/BaselineView.vue'),
        summary:
          '把某时点的正式配置固化成基线，供变更与追溯引用。\n\n**已交付**：草稿必须锁**顶层物料的具体版本**；冻结要求结构已发布，并把快照的 id、内容指纹、节点数与整棵树**抄进基线自己**（V1_29）—— 快照会被重发布覆盖、被撤销删除，只记 snapshot_id 兑现不了"冻结后不再变"。DRAFT → FROZEN → RELEASED → OBSOLETE，作废不删除、必填原因；冻结过的不能删。基线间对比只读冻结副本（父件编码链 + 行号 + 子件编码匹配，跨版本也能对齐），详情里说明当前 BOM 是否已偏离基线。变更单可以引用基线（变更前 / 变更后 / 相关），对比结果可导出 Excel。',
        tables: ['bom_baseline', 'bom_snapshot'],
        features: ['基线命名与冻结', '基线间对比', '基线引用到变更单', '基线差异导出'],
        depends: ['BOM 结构', '差异对比']
      },
      {
        key: 'bom-diff',
        ai: [{ key: 'diffSummary', name: '差异摘要', level: 'L0' }],
        path: 'bom/diff',
        title: '差异对比',
        icon: 'Switch',
        status: 'READY',
        phase: 'P2',
        component: () => import('@/views/bom/BomDiffView.vue'),
        summary:
          '两种口径：两棵结构比一比 / 同一物料 A 版 vs B 版。差异分新增、删除、变更三类，并标出这一行是按**行号**还是按**物料**匹配上的。',
        tables: ['bom_snapshot', 'bom_line', 'bom_diff'],
        features: ['双口径对比', '新增/删除/变更分类', '双 matchKey（行号 + 物料）', '关键字过滤'],
        depends: ['BOM 结构', '基线管理']
      },
      {
        key: 'bom-where-used',
        ai: [{ key: 'whereUsedExplain', name: '反查影响解释', level: 'L0' }],
        path: 'bom/where-used',
        title: '反查被引用',
        icon: 'Search',
        status: 'READY',
        phase: 'P2',
        component: () => import('@/views/bom/WhereUsedView.vue'),
        summary:
          '「这颗件被哪些父件用到」—— 走闭包表，3000 节点毫秒级。页面刻意区分**三种"没有"**：真没人用 / 有人用但那棵树没发布 / 闭包为 0。只给一个空列表会让人误以为可以删这颗件。',
        tables: ['bom_closure'],
        features: ['多级反查与路径展示', '走闭包表（不递归）', '区分"未发布"与"无人用"', '截断提示'],
        depends: ['BOM 结构']
      },
      {
        key: 'bom-configurator',
        path: 'bom/configurator',
        title: '超级 BOM / 变量配置',
        icon: 'SetUp',
        status: 'READY',
        phase: 'P4',
        component: () => import('@/views/bom/ConfiguratorView.vue'),
        capCode: 'BOM_CONFIGURATOR',
        summary:
          '一份 BOM 放齐全部可选件，用变量和条件规则得出具体产品的 BOM。规则有三种：何时使用某一行、数量公式、选择之间的约束。生成的实例保存后固定不变，可导出 Excel。规则绑定在父件、子件和行号上，BOM 升版后仍然有效；找不到对应行时会标出来。',
        tables: ['config_item', 'config_variable', 'config_rule', 'config_instance'],
        features: ['变量与取值域', '条件、数量与约束规则', '规则检查', '选配生成实例 BOM', '用量汇总与导出'],
        depends: ['生效性', 'BOM 结构']
      }
    ]
  },

  /* ======================= 5. 工艺管理 ======================= */
  {
    key: 'process',
    name: '工艺管理',
    icon: 'Tools',
    modules: [
      {
        key: 'process-route',
        path: 'process/route',
        title: '工艺路线',
        icon: 'Guide',
        status: 'READY',
        phase: 'P1',
        capCode: 'PROCESS_REF',
        component: () => import('@/views/process/ProcessRouteListView.vue'),
        summary:
          '工艺路线维护：路线 → 工序 → 工步 三层，以及挂在<b>工序</b>上的 PBOM 行。'
          + '\n\n★★ <b>路线挂物料大版本，不挂物料</b>：A 版还在产线上跑，B 版改个孔不能动 A 的工艺。'
          + '\n\n★★ <b>只有「编制中」可改</b>：发布之后的工艺是车间正在执行的制造依据，'
          + '后台改一刀，签过字的工艺文件与实际执行就对不上，审计上无法交代。'
          + '\n\n★ <b>单件工时 Tc = Tp + Te/n 只算不存</b>：存成列的话，"改了批量忘了改 Tc"会长期躺在库里，'
          + '表现是每个月排产都少算一点。'
          + '\n\n★ 路线类型（主线/返修/试制/替代）与站点进唯一键 —— 一个版本一条主线是<b>真生效的约束</b>。'
          + '\n\n★ 工艺状态机走模板 3003：形状与物料同构（INWORK/UNDER_REVIEW/RELEASED/OBSOLETE/ARCHIVED），'
          + '但<b>实例独立</b> —— 改工艺状态不会推动物料状态，反之亦然。',
        tables: ['process_route', 'process_operation', 'process_step', 'process_bom_line'],
        features: [
          '路线三层维护（已可用）',
          '工序工时（Te/Tp/批量 → Tc）（已可用）',
          '关键工序 / 检验工序标记（已可用）',
          'PBOM 行挂工序（已可用）',
          '工艺生命周期闸门（模板 3003）（已可用）',
          '发布即下发 ERP（已可用）'
        ],
        depends: ['物料主数据', '生命周期模板']
      },
      {
        key: 'process-op',
        path: 'process/operation',
        title: '工序与工作中心',
        icon: 'SetUp',
        status: 'READY',
        phase: 'P1',
        capCode: 'PROCESS_REF',
        component: () => import('@/views/process/StdOperationView.vue'),
        summary:
          '**工序维护**：随路线维护（工序号 / 类型 / 工作中心引用 / 工时 / 关键与检验标记 / 投料与产出），'
          + '入口在工艺路线详情页。工序类型（机加工/装配/检验/外协/转运/入库）是字典，加取值不改代码。\n\n'
          + '**标准工序库（V1_66）**：跨产品复用的工序模板（`md_std_operation`，独立的维护页）。'
          + '工艺路线详情页「从标准工序库插入」为**值拷贝** —— 拷完即断开，模板后续修改不影响已建路线'
          + '（工艺文件不随模板漂移）；追溯看工序备注的「来自标准工序 GX-XXX」前缀。'
          + '工序号不填自动分配（当前最大号 + 10）。\n\n'
          + '**有意不做**：独立的工作中心主数据 —— 客户口径是**工作中心与工装库归 ERP/MES**，'
          + 'PLM 只存 `work_center_code` / `tool_code` 引用，不校验存在性（校验要跨系统，且那边改了这边不知道）。',
        tables: ['process_operation', 'md_std_operation', 'md_dict'],
        features: ['工序维护（已可用）', '工时定额（已可用）', '工序类型字典（已可用）', '标准工序库与一键插入（已可用）', '工作中心主数据（归 ERP/MES）'],
        depends: ['工艺路线', '基础字典']
      },
      {
        key: 'process-bom',
        path: 'process/bom',
        title: 'EBOM → PBOM 转换',
        icon: 'Share',
        status: 'READY',
        phase: 'P1',
        capCode: 'PROCESS_REF',
        component: () => import('@/views/process/ProcessTransformView.vue'),
        summary:
          '按<b>数据里的规则</b>从设计 BOM 推导工艺 BOM：预览 → 人确认 → 落库。'
          + '\n\n★★ <b>预览不写任何业务表</b>：七类动作里，虚拟件消解一旦判断错，车间就少一件实物，'
          + '而系统不会有任何报错 —— 少的那件会一路漏到装配现场才被发现。把"算出来的结果"和"落库的事实"'
          + '分成两步，是这类不可逆操作唯一靠谱的做法。'
          + '\n\n★★ <b>候选与待办是两种东西</b>：候选 = 系统算好了你确认；待办 = 系统算不了你来补'
          + '（工艺件新增、父子重构、辅料补充）。把待办做成一条候选，等于假装能自动。'
          + '\n\n★ 落库时<b>整行回传</b>而不是只回编号：只回编号意味着服务端要用当时的规则重算一遍，'
          + '而从预览到确认之间工艺主管完全可能改了一条损耗率 —— 于是"你确认的 3%"和"实际写进去的 5%"'
          + '不是同一个东西，且没人查得出来。'
          + '\n\n★ 反转 diff 按<b>物料</b>聚合而不是严格按行号逐行比：PBOM 行挂工序，'
          + '一行 EBOM 很可能被拆到两道工序各投一次，严格按行号比会把"一拆二"报成"删一行+加两行"。',
        tables: ['process_bom_line', 'process_transform_rule', 'bom_structure'],
        features: [
          '规则清单与启停（已可用）',
          '预览候选（不落库）（已可用）',
          'CONFIRM 档默认不勾（已可用）',
          '整行回传落库（已可用）',
          '反向 diff（缺失/多出/量变）（已可用）'
        ],
        depends: ['BOM 结构', '工艺路线']
      },
      {
        key: 'process-card',
        path: 'process/card',
        title: '工艺卡片与文档',
        icon: 'Tickets',
        status: 'READY',
        phase: 'P4',
        component: () => import('@/views/process/ProcessCardView.vue'),
        capCode: 'PROCESS_REF',
        summary:
          '从工艺路线生成过程卡和工序卡，内容在生成时固定，路线以后改了会提示卡片已过时。卡片要经他人审核才能发布，发布后才能下发到工位并由接收人签收。模板可配置标题、列和签字栏。',
        tables: ['process_card', 'process_card_template', 'process_card_issue'],
        features: ['卡片模板', '按路线生成过程卡 / 工序卡', '审核与发布', '下发、签收与收回', '打印'],
        depends: ['图文档库', '工艺路线']
      },
      {
        key: 'process-resource',
        path: 'process/resource',
        title: '工艺资源与工装',
        icon: 'Suitcase',
        status: 'READY',
        phase: 'P4',
        component: () => import('@/views/process/ProcessResourceView.vue'),
        capCode: 'PROCESS_REF',
        summary:
          '设备、夹具、刀具、量具、模具台账，绑定到工序；数量不够、检定过期、维修或停用时给出提示。材料定额按可配置公式计算毛重、净重和利用率。库存与领用仍归 MES / 工装系统。',
        tables: ['process_resource', 'process_op_resource', 'process_quota_formula'],
        features: ['资源台账', '资源与工序绑定', '可用性检查', '材料定额公式'],
        depends: ['工序与工作中心']
      }
    ]
  },

  /* ======================= 6. 文档管理 ======================= */
  {
    key: 'doc',
    name: '文档管理',
    icon: 'Document',
    modules: [
      {
        key: 'doc-library',
        path: 'doc',
        title: '图文档库',
        icon: 'Document',
        status: 'READY',
        phase: 'P1.5+',
        component: () => import('@/views/doc/DocLibraryView.vue'),
        summary:
          '图文档的版本管理主体：上传（带进度、内容去重）→ 自动识别编码 / 类型 / 关联物料并预填 → 人确认；检出 = 建工作副本，旧版文件不动；工作中 → 审核中（冻结）→ 已发布 → 已归档。',
        tables: ['doc', 'doc_revision', 'doc_iteration', 'vault_file'],
        features: [
          '文档大版本 / 小版本',
          'SHA256 内容寻址去重',
          '检入 / 检出 / 撤销检出',
          '按属性检索（不只是文件名）',
          '与物料的关联'
        ],
        depends: ['物料主数据', 'CAD 集成']
      },
      {
        key: 'doc-folder',
        path: 'doc/folders',
        title: '文件夹与归档',
        icon: 'FolderOpened',
        status: 'READY',
        phase: 'P1.5+',
        component: () => import('@/views/doc/FolderView.vue'),
        summary:
          '目录树的维护入口。\n\n'
          + '**已交付**：目录树、新建 / 改名 / 移动 / 删除、按目录统计文档数。\n\n'
          + '★★ **移动在写侧实时防环**：目录用 `parent_id` 邻接表存，"移到自己的子孙下面"在树形界面上看起来完全正常，'
          + '只有递归展开时才无限递归到栈溢出 —— 而复现的人只会看到一个 500。'
          + '前端把候选里的自己与子孙排除掉只是省一次报错往返，**防护在服务端**。\n\n'
          + '★ **系统目录（folderType=SYSTEM）不可改名/移动/删除**：它是「规则识别」的落点，'
          + '动它不会报错，只会让识别建议指向一个不存在的目录，然后没人知道识别为什么不好用了。\n\n'
          + '★ **删除不级联删文档**：有子目录或有文档时直接拒。一个目录下 40 份图纸，"删目录"若连带删图纸是没人能撤销的事故。\n\n'
          + '**回收站**可恢复删除的文档和目录。**目录权限**对所有下级目录和其中的文档有效，只在角色权限之上增加。',
        tables: ['folder'],
        features: ['目录树维护（已可用）', '新建 / 改名 / 移动 / 删除（已可用）', '移动实时防环（已可用）', '按目录统计文档数（已可用）', '目录级权限继承（已可用）', '回收站（已可用）'],
        depends: ['图文档库']
      },
      {
        key: 'doc-link',
        path: 'doc/links',
        title: '文档-物料关联',
        icon: 'Link',
        status: 'READY',
        phase: 'P1.5+',
        component: () => import('@/views/doc/DocLinkView.vue'),
        summary:
          '双向可查已可用：文档详情里关联 / 解除物料，物料详情里看「相关文档」。绑定挂在物料大版本上，物料升版不自动跟随并会标出。\n\n'
          + '**独立页已交付（2026-10-25）**：一份文档批量关联多个物料，以及 doc_ref_link 文档间引用（双向）。\n\n'
          + '★★ **批量关联必须把「跳过数」显示出来**：一次勾 40 个物料、其中 3 个已经关联过，'
          + '只回一句"已保存"会让人以为 40 条全生效了 —— 而"看起来成功、其实没做"是这类操作最坏的失败方式。\n\n'
          + '★ **文档间引用与文档-物料关联是两种东西**：那条是"文档描述哪个物料"，这条是"这份图纸用到了哪份图纸"。'
          + '两个方向都要能给 —— 只看"我引用了谁"回答不了"改这份图会影响谁"。',
        tables: ['doc_part_link', 'doc_ref_link'],
        features: ['物料关联文档', '文档关联物料', '双向追溯', '关联类型区分（图纸/说明书/规范）'],
        depends: ['图文档库', '物料主数据']
      },
      {
        key: 'doc-preview',
        path: 'doc/preview',
        title: '在线预览',
        icon: 'View',
        status: 'READY',
        phase: 'P1.5',
        capCode: 'DOC_PREVIEW',
        component: () => import('@/views/doc/PreviewView.vue'),
        summary:
          '不装 CAD 也能看图 —— 工艺、采购、售后、销售都要看图纸，而他们没装 CAD，这件事比 ECO 流程更容易被低估。\n\n'
          + '★ **先问 /preview-info 再取内容**：把"没有文件 / 转换没跑完 / 没注册转换器 / 密级不够"四种情况分开。'
          + '它们在界面上都长得一样（一块空白），但处置方式完全不同。\n\n'
          + '★ 预览走 **fetch + Blob URL**，不能把接口地址直接塞进 iframe 的 src —— 浏览器不会为 iframe 带 Authorization 头。\n\n'
          + '★★ 水印由后端叠在字节上，前端不做任何叠加：前端那层在另存、截屏、转发时全都绕得过去。',
        tables: ['vault_file', 'sys_conversion_job'],
        features: [
          '上传即返回 + 异步转换（已验）',
          'PDF 栅格化预览（已验）',
          '水印叠加（已验）',
          '二维/三维多页浏览',
          'STEP 无转换器返回 UNSUPPORTED 而非报错（已验）'
        ],
        depends: ['图文档库', '转换器与任务']
      },
      {
        key: 'doc-security',
        ai: [{ key: 'docSecuritySuggest', name: '密级建议', level: 'L1' }],
        path: 'doc/security',
        title: '密级与水印',
        icon: 'Lock',
        status: 'READY',
        phase: 'P1.5',
        capCode: 'DOC_SECURITY',
        component: () => import('@/views/config/SecurityView.vue'),
        summary:
          '密级字典（rank 定高低）+ 人员密级上限 + 按密级比对可见性；浏览水印内容模板化（浏览人 + 日期 + 密级）。\n\n'
          + '★ 判定结果里带 **source**（版本覆盖 / 文档主数据 / 策略推导 / 兜底）—— 用户看到"我没设过这个密级"时，'
          + '没有 source 他只能怀疑系统有 bug。\n\n'
          + '★★ **降密必须填理由**：不强制就等于给了一条"悄悄把机密文档降成公开"的无痕通道。\n\n'
          + '★★ 能力开关 DOC_WATERMARK 是**总闸**：关掉后什么都不加（含"密级自带水印"那条兜底分支）——'
          + '验收里有一条反例专门盯这个（关掉后预览必须回到原字节）。',
        tables: ['md_access_policy', 'sys_capability', 'md_dict'],
        features: ['密级字典与人员密级', '按密级过滤可见性', '降密必须填理由', '浏览水印（模板化）', '来源可追溯', '能力总闸'],
        depends: ['访问策略', '插件管理']
      },
      {
        key: 'doc-sign',
        path: 'doc/signature',
        title: '电子签章',
        icon: 'Stamp',
        status: 'READY',
        phase: 'P3',
        capCode: 'DOC_SIGN',
        // 没有独立页面的可用模块：entries 告诉人去哪里用
        lead: '签署在图纸详情页右栏完成；谁能签哪一位，在角色与权限里绑定。',
        entries: [{ label: '去图文档库签署', path: '/doc' }, { label: '配置签署位与角色', path: '/system/roles' }],
        summary:
          '**已交付（入口在图纸详情页右栏「电子签章」）**：按签署位签（设计/校对/审核/批准/标准化，字典 SIGN_SLOT），'
          + '签章值 = 文件 SHA-256 摘要 + 签名 + 位置，**不落私钥**；换文件即 INVALID；必签位没签齐不许发布（UC-DOC-07）。'
          + '\n\n提供者走插件：图片签章（内置，密钥取环境变量 PLM_SIGN_SECRET）/ 国密 SM2（CA 服务）/ 可信时间戳，'
          + '启用插件即切换，业务代码不动。能力默认**关闭** —— 开了之后图纸发布要先签齐，这是客户的决定。'
          +           '\n\n**签署位与角色绑定（V1_65）**：每一位只能由绑定的角色签（设计/校对→工程师，审核/批准/标准化→文档管理员），'
          + '没有绑定的位**谁也签不了**；管理员不自动拥有签署权（要签就把角色挂到人身上，留痕）。'
          + '面板直接显示"这一位由谁签、我能不能签"。绑定在「角色与权限 → 签署位与角色」里维护。'
          + '\n\n**签章叠加到 PDF 预览**：签署时选页码与位置（百分比坐标，随窗口宽度等比缩放），'
          + '预览页用 pdf.js 渲染并按位置叠矢量章（位名 + 签名人 + 日期）；INVALID/REVOKED 的章灰显划线。'
          + 'pdf.js 解析不了的文件自动回退原生阅读器 —— 叠加是增强，不阻断预览。',
        tables: ['doc_signature', 'doc_sign_slot_role'],
        features: ['签章值与位置', '多签与顺序', '签章验真', '撤销与重签', '签署位角色绑定', '签章叠加 PDF 预览'],
        depends: ['插件管理', '图文档库']
      },
      {
        key: 'doc-distribution',
        ai: [{ key: 'docSecuritySuggest', name: '发放对象建议', level: 'L1' }],
        path: 'doc/distribution',
        title: '受控发放',
        icon: 'Promotion',
        status: 'READY',
        phase: 'P2+',
        capCode: 'DOC_DISTRIBUTION',
        component: () => import('@/views/doc/DistributionView.vue'),
        summary:
          '发布触发或人工发起的受控副本分发：锁版本、可回收、要签收。\n\n'
          + '**已交付**：发放单 CRUD、发放/结案/作废、副本签收与回收、我的待签收、策略驱动自动发放。\n\n'
          + '★ **受控副本 ≠ 权限**：它锁的那一版、有编号、可回收、要签收、带密级快照。'
          + '有读权限 ≠ 手上这份是受控的；收回副本 ≠ 撤权限。混在一起就会做成第二个权限系统。\n\n'
          + '★★ **签收是本人的动作，不要"改文档"权限**：车间工人拿到图纸要能签收，但他不该能改文档。'
          + '是不是他的副本由服务端判定（USER 直比 / ROLE、ORG 展开），前端只是显示按钮。\n\n'
          + '★ **回收必须填理由**：没理由的回收在台账上无法解释。reason 参数后端故意设成非必填，'
          + '好让它落到领域校验（40016）而不是 Spring 的 10001「参数不合法」—— 后者不说缺什么、为什么重要。\n\n'
          + '★★ **已签收的副本照样能回收**（这是受控发放的核心），所以签收记录与回收记录两列都要留。\n\n'
          + '★ 渠道依赖挂在**渠道**上而不是能力上：站内签收与纸质线下不需要 NOTIFY_CHANNEL，只有邮件/OA 需要。',
        tables: ['doc_distribution', 'doc_distribution_target', 'sys_notify_group'],
        features: ['发放单与目标（已可用）', '锁定发放版本（已可用）', '签收确认（已可用）', '回收与失效（已可用）', '我的待签收（已可用）', '通知组'],
        depends: ['图文档库']
      },
      {
        key: 'doc-print',
        path: 'doc/print',
        title: '打印管控',
        icon: 'Printer',
        status: 'READY',
        phase: 'P2+',
        capCode: 'DOC_PRINT_CONTROL',
        component: () => import('@/views/doc/PrintControlView.vue'),
        summary:
          '打印需申请、次数受策略约束、强制加水印。约束来自策略表（md_access_policy），不是写死在代码里。\n\n'
          + '**已交付**：申请、审批/驳回、登记实际份数、取消、策略快照（上限/是否需要审批）。\n\n'
          + '★★ **管的是"打了多少份"，不是"能不能打印"**：屏幕上能看见的东西，截屏、另存、手机拍照都拦不住，'
          + '而且留不下任何痕迹。禁止打印只会把人赶到截屏那条路上，结果是**零记录**。'
          + '所以让打印本身留下一条记录：谁申请、几份、批没批、实际打了几份。\n\n'
          + '★ **申请打印不需要"改文档"权限**：车间打印图纸是他的正常工作。'
          + '把它并进写权限，结果只有两条 —— 放开写权限（管控形同虚设）或车间打不了图纸（工作做不下去）。\n\n'
          + '★ 超上限**明确拒绝**（40019），绝不静默截断成上限：静默截断之后'
          + '"批了 50 份、只打了 20 份"这个差额没有任何地方记录，出事时要追的是"那 30 份去哪了"。\n\n'
          + '★ 水印由后端叠在字节上；前端那层在另存、截屏、转发时全都绕得过去。',
        tables: ['doc_print_request'],
        features: ['打印申请与审批（已可用）', '次数策略约束（已可用）', '登记实际份数（已可用）', '强制水印', '打印记录审计'],
        depends: ['密级与水印', '访问策略']
      },
      {
        key: 'doc-fulltext',
        path: 'doc/fulltext',
        title: '全文检索',
        icon: 'Search',
        status: 'READY',
        phase: 'P4',
        component: () => import('@/views/doc/FullTextView.vue'),
        capCode: 'DOC_FULLTEXT',
        summary:
          '按文件内容检索：PDF 文字层、Word、Excel、PowerPoint 和文本文件。新文件由后台任务每分钟建立索引。结果按目录权限和文档密级过滤。扫描件没有文字层，搜不到内容；旧版 .doc 等不支持的格式会计入索引状态。',
        tables: ['doc_text_index'],
        features: ['文件内容索引', '属性 + 内容混合检索', '命中片段高亮', '索引状态与重建'],
        depends: ['图文档库', 'AI 助手']
      }
    ]
  },

  /* ======================= 7. CAD 集成 ======================= */
  {
    key: 'cad',
    name: 'CAD 集成',
    icon: 'Cpu',
    modules: [
      {
        key: 'cad-converter',
        path: 'cad/converter',
        title: '转换器与任务',
        icon: 'Refresh',
        status: 'READY',
        phase: 'P1.5',
        component: () => import('@/views/config/ConversionView.vue'),
        summary:
          '异步转换队列。**P1.5 已验**：上传立即返回、任务异步执行、PDF 栅格化与文字水印真实生效；STEP 因未装转换器返回 UNSUPPORTED（不是报错、不是 FAILED —— 这是有意设计）。\n\n'
          + '★★ **队列必须配一个快照视图**：它坏掉的形态是"什么都不报错"—— 消费者停了，上传照常成功、页面照常打开、'
          + '接口照常 200，唯一症状是"预览一直不出现"，而用户会先怀疑文件坏了。这一页把「积压条数」和「最早一条等了多久」放在最上面。',
        tables: ['sys_conversion_job', 'sys_plugin'],
        features: [
          '异步任务队列（已验）',
          'PDF 栅格化（已验）',
          'STEP/IGES → GLTF 转换器（待装）',
          '任务失败重试与日志',
          '转换器健康检查'
        ],
        depends: ['插件管理']
      },
      {
        key: 'cad-overview',
        path: 'cad',
        title: 'CAD 集成总览',
        icon: 'Cpu',
        status: 'READY',
        phase: 'P1.5+',
        component: () => import('@/views/cad/CadOverviewView.vue'),
        summary:
          '各 CAD 适配器的注册与状态。**设计取向**：不做 CAD 内嵌插件（要维护 N 个 CAD 版本的 COM/Addin，投入产出比极低），只做"导出文件导入 PLM"这一条路。',
        tables: ['sys_plugin', 'sys_external_system'],
        features: ['适配器注册与启停', '支持的格式矩阵', '导入方式说明（不内嵌）'],
        depends: ['插件管理']
      },
      {
        key: 'cad-solidworks',
        path: 'cad/solidworks',
        title: 'SolidWorks 集成',
        icon: 'Box',
        status: 'READY',
        phase: 'P1.5+',
        component: () => import('@/views/cad/CadImportView.vue'),
        summary:
          'SolidWorks 装配体与零件导入：读 BOM 结构、读自定义属性、挂工程图。竞品支持 SW 2012/2019 内嵌菜单，我们**有意不跟**内嵌，改走文件导入 + 属性映射。'
          + '\n\n**已交付**：装配体 BOM / 属性表（xlsx / csv）两阶段导入、属性映射（源列 → PLM 字段，改完可重新解析）、'
          + '工程图入库并挂到物料、按物料批量挂文档。'
          + '\n\n★ **边界（不是待办）**：`.sldasm` / `.sldprt` 二进制要 COM 接口才能读，**有意不做内嵌插件** —— '
          + '要跟 N 个 CAD 版本，一个大版本升级就让整条链路失效，而客户现场往往同时存在 2019 与 2024。'
          + 'STEP 轻量化导出归「转换器与任务」（需装转换器插件），不在本模块。',
        tables: ['sys_plugin', 'sys_import_template'],
        features: [
          '装配体 BOM / 属性表导入（已可用）',
          '属性映射：源列 → PLM 字段，可改（已可用）',
          '两阶段导入：预览不落库、确认才写（已可用）',
          '工程图入库并挂到物料（已可用）',
          '按物料批量挂文档（已可用）'
        ],
        depends: ['CAD 集成总览', '导入模板与规则']
      },
      {
        key: 'cad-autocad',
        path: 'cad/autocad',
        title: 'AutoCAD 集成',
        icon: 'EditPen',
        status: 'READY',
        phase: 'P1.5+',
        component: () => import('@/views/cad/CadImportView.vue'),
        summary:
          '二维图纸导入（DWG / DXF）：图纸本身入库、块属性表按模板导入、批量挂到物料。'
          + '\n\n**已交付**：图纸入库（自动识别文件名里的图号与类型并预填，人确认）+ 属性映射导入向导（与 SolidWorks 共用同一条链路）+ 按物料批量挂文档。'
          + '\n\n★ **边界（不是待办）**：块与属性提取、图框 / 标题栏识别需要解析 DWG 二进制或 AutoCAD 内嵌，**有意不做** —— '
          + '与 SolidWorks 同理，内嵌插件要跟版本，投入产出比极低。'
          + '实务路径是"在 CAD 里把块属性导成 xlsx，再用属性映射导入"，客户侧零学习成本。',
        tables: ['sys_plugin', 'sys_import_template'],
        features: [
          'DWG / DXF 图纸入库（识别图号与类型）（已可用）',
          '块属性表导入（导入模板 + 属性映射）（已可用）',
          '图纸挂到物料（描述 / 参考）（已可用）',
          '按物料批量挂文档（已可用）'
        ],
        depends: ['CAD 集成总览', '图文档库']
      },
      {
        key: 'cad-3d',
        path: 'cad/3d',
        title: '三维轻量预览',
        icon: 'Box',
        status: 'READY',
        phase: 'P4',
        component: () => import('@/views/cad/Model3DView.vue'),
        summary:
          'WebGL 无插件看三维模型。**一条被低估的结论**：开源参照物 odooplm 的 plm_web_3d 是全仓第 3 大模块（55 个文件），说明"不装 CAD 也能看"是极高刚需。'
          + '\n\n**已交付**：glb / gltf / obj / stl 直读；step / iges / brep 在浏览器里用开源几何内核（OpenCascade）解析，不需要转换器；轨道旋转缩放平移、自动取景、包围盒尺寸与三角面统计、'
          + '页面上的格式矩阵（哪种格式能看、看不了的到底是什么原因）。'
          + '\n\n★ **SolidWorks 等厂商私有格式读不了**：需要另购商业组件。从 CAD 导出 STEP 即可预览。'
          + '\n\n★ 三维预览**不烘焙水印**：画布那层只是提示，截图与录屏都绕得过去；受控靠"谁能打开这份文档"（密级闸门）。',
        tables: ['sys_conversion_job'],
        features: [
          'GLTF / GLB / OBJ / STL 直读（已可用）',
          'STEP / IGES / BREP 解析（已可用）',
          '旋转 / 缩放 / 平移 + 自动取景（已可用）',
          '包围盒尺寸与三角面统计（已可用）',
          '格式支持矩阵与不支持原因（已可用）'
        ],
        depends: ['转换器与任务']
      }
    ]
  },

  /* ======================= 8. 变更管理 ======================= */
  {
    key: 'change',
    name: '变更管理',
    icon: 'Promotion',
    modules: [
      {
        key: 'change-issue',
        path: 'change/issues',
        title: '问题登记',
        icon: 'WarningFilled',
        status: 'READY',
        phase: 'P3',
        capCode: 'CHANGE_CORE',
        component: () => import('@/views/change/ChangeIssueView.vue'),
        summary:
          '变更的源头：客户问题单、内部质量问题、设计缺陷。一个申请可以关联多个问题。\n\n**已交付（UC-CHG-01）**：登记 + 可见性（CCB / 管理员看全部，其他人只看自己提交的，过滤在后端做）。',
        tables: ['change_issue', 'change_request_issue'],
        features: ['问题单登记', '问题分类与来源', '申请关联多个问题', '问题-变更双向追溯'],
        depends: ['变更单（ECR / ECO）']
      },
      {
        key: 'change-order',
        ai: [{ key: 'ecrDraft', name: '起草 ECR', level: 'L2' }, { key: 'changeSummary', name: '审批摘要', level: 'L0' }, { key: 'impactExplain', name: '影响逐项解释', level: 'L0' }, { key: 'search', name: '问这张单（执行日志问答）', level: 'L0' }],
        path: 'change',
        title: '变更单（ECR / ECO）',
        icon: 'Promotion',
        status: 'READY',
        phase: 'P3',
        capCode: 'CHANGE_CORE',
        component: () => import('@/views/change/ChangeRequestView.vue'),
        summary:
          '**本项目最大的差异化，也是最大的风险**。三段式 Issue → Request → Order 全有专表；三个开源参照物里 ck-plm 完全没有变更专表、docdoku 无影响项回填、odooplm 只有 ECR —— 也就是说这块**没有任何参照物可以照抄**，必须自研。\n\n**已交付**：ECR 创建 → 关联问题 → 影响项（人工 + BOM 闭包/文档引用反查候选，机器算、人勾选）→ 可配置审批链状态机 → 批准后生成 ECO → **批量执行**（按处置策略逐项升版 / 失效 / 变号，整批一个事务）→ 验证通过或退回（REWORK）。\n\n★★ **业务锁不是权限**：锁定后任何人（含 ADMIN）都不可检出 —— 用 ACL 实现则管理员天然能绕过，等于没锁；锁是 `change_affected_item.locked` 一行业务状态，由检出口读它。\n\n**已交付（UC-CHG-05 AC-5）**：紧急快车道 —— 评估中的 ECR 跳过评审直接生成 ECO，ECO 上记补签欠账；补签由**另一位** CCB 完成前不能关闭（`/transition CLOSE` 与 `/verify` 两条关单路径都守）；「待补签的紧急变更」清单可单独筛出。能力 `CHANGE_EMERGENCY` **默认关闭**。',
        tables: [
          'change_item',
          'change_order_request',
          'change_request_issue',
          'change_affected_item'
        ],
        features: [
          '三段式：问题 → 申请 → 执行单',
          '受影响对象自动列出 + 人工确认',
          '受影响对象业务锁（非权限锁）',
          '紧急变更快车道（先执行后补签）',
          '变更-文档-物料三向追溯'
        ],
        depends: ['BOM 反查被引用', '文档-物料关联']
      },
      {
        key: 'change-impact',
        path: 'change/impact',
        title: '影响分析',
        icon: 'Aim',
        status: 'READY',
        phase: 'P3',
        capCode: 'CHG_IMPACT_AUTO',
        component: () => import('@/views/change/ImpactView.vue'),
        summary:
          '从 BOM 闭包表 + 文档引用反查，自动列出"改这一颗会影响谁"，每项标出反查路径。这是闭环的心脏：竞品的差距主要就在这里 —— 有影响分析但人工点执行，等于没闭环。\n\n**已交付**：`POST /changes/{id}/affected/suggest` 反查候选（BOM 闭包 + 文档引用），**候选不落库** —— 机器算得宽（一颗标准件能被几百个父件引用），全量入库等于把一张没人看的清单当成"评估过了"；入库要人勾。候选入口在变更单页，本模块没有独立页面。\n\n**AI 逐项解释（V1_37）**：变更单详情与候选对话框里，已评估项与候选逐项给出「为什么受影响、要注意什么」—— 风险标记（未评估 / 未发布 / 上级已发布须升版 / 隔代 / 已锁）由代码判，AI 只写说明、不替人决定纳入或排除；AI 没写到的项给系统说明。\n\n**影响分析页（2026-10-21）**：`GET /changes/{id}/impact` 代码算（不依赖 AI 开关），已评估 / 未评估候选两张表、按风险筛选、每项带反查原因（父件 / 层级 / 行号路径）；候选评审只有两个动作 —— 纳入（升版）或明确排除（确认不影响，必须写依据），两者都落成影响项留痕；导出 xlsx 两个 sheet（不合并成一张，防筛选后混淆）。同一对象已在影响项里的不再算候选（执行后反查会走到本单自己升出的新版）。\n\n**未做**：反查路径的图形化（逐层父件链）—— 现在给的是文字原因。',
        tables: ['change_affected_item', 'bom_closure', 'doc_ref_link'],
        features: ['按闭包自动展开影响面', '候选不落库、人工勾选', '每项标注反查路径与风险（AI 逐项解释）', '影响路径图', '人工标"确认不影响"', '影响面导出与评审'],
        depends: ['BOM 反查被引用', '文档-物料关联']
      },
      {
        key: 'change-strategy',
        path: 'change/strategy',
        title: '变更策略',
        icon: 'Operation',
        status: 'READY',
        phase: 'P3',
        capCode: 'CHG_STRATEGY_EXPIRE',
        component: () => import('@/views/change/ChangeStrategyView.vue'),
        summary:
          '影响项处置策略：**升版** / **失效**（不升版直接失效）/ **变号**（属新物料而非新版，落 change_affected_item.new_target_id）/ **红线与不处理**。策略是数据，不是代码里的 if-else。\n\n**已交付（UC-CHG-07 AC-6）**：执行器按 `Map<策略码, ImpactStrategy>` **注册表分派**，绝不写 switch —— 新增一种策略＝加一条 `md_dict(CHANGE_IMPACT_STRATEGY)` + 注册一个执行器，不改表、不改流程代码。四个执行器覆盖五个字典码。\n\n★ 刻意**不新增 strategy_code 列**：已有 `impact_type` 在说同一件事，再加一列它们一定会不一致。\n\n★ 文档侧 REVISE 已支持（2026-10-21，`DocService.reviseForChange`）：A → B，新版带着旧版文件出生；ECO 关闭时旧版受控副本标「待回收」。\n\n★ 能力开关 `CHG_STRATEGY_EXPIRE` 是「变更策略·失效」这一种处置（V1_2_1 种子），已由 `ObsoleteImpactStrategy` 实现 —— 早先把 EXPIRE 误记成「策略有效期」，并不存在这个需求（2026-10-22 核对种子更正）。\n\n**独立策略配置页已交付（2026-10-25）**：`GET /changes/strategies` 把"字典里写了哪些"与"代码里谁实现了它"并排给出。\n\n'
          + '★★ **这两份清单本来就会不一致，而且不一致时系统不报错** —— 要等执行到那一项才抛"未注册的策略"，'
          + '在那之前下拉框照常显示、评估照常提交。所以缺口必须在配置页上直接列出来，而不是等执行时才发现。\n\n'
          + '★ **只加字典不加执行器 = 埋雷**：页面新增策略时默认停用并给出警告。',
        tables: ['change_affected_item', 'sys_capability', 'md_dict'],
        features: ['策略清单与开关', '注册表分派（加策略不改代码）', '按类型/分类决定默认策略', '策略组合与优先级', '失效策略（CHG_STRATEGY_EXPIRE）'],
        depends: ['变更单（ECR / ECO）', '基础字典']
      },
      {
        key: 'change-task',
        path: 'change/tasks',
        title: '变更任务与执行',
        icon: 'Finished',
        status: 'READY',
        phase: 'P3',
        component: () => import('@/views/change/ChangeTaskView.vue'),
        summary:
          '审批通过后**批量执行**：逐项升版、失效、变号。这一条是 P3 的成败线 —— 执行靠人工点就等于没做。\n\n**已交付（UC-CHG-04）**：`POST /changes/{id}/execute` **整批一个事务** —— 第 N 项失败时前面已升版的版本全部退回（只测"成功执行"等于没测这条）。处置结果回填 `old_label / new_label`（"A → B"）：执行完后旧版本行 latest 已置 0，join 反查出来的"当前版本"不是当时那一版，标签必须是**当时的快照**。执行入口在**变更单页的执行区**，本模块没有独立页面。\n\n**ECO 关闭后自动刷新 BOM 快照（2026-10-21）**：本单升版过的物料，凡是跟随最新用到它的已发布结构（含祖先）执行时指纹被清空、读取退回实时展开；验证通过关闭后（提交之后、每棵独立事务）把快照按现在的内容重算回来。★ 不是重新发布：状态 / 发布时间 / 发布人不动、闭包不重建；结果写进执行日志（自动刷新 BOM 快照）。\n\n**独立执行任务页已交付（2026-10-25）**：跨单的待执行清单 + 执行记录回溯（按动作 / 单号 / 时间检索）。'
          + '没有它，"今天有哪些单该执行了"只能靠人一个个点进变更单去看。\n\n'
          + '★ **多层父件升版：客户 2026-10-25 拍板为「只连带升直接父件一层」，不再向上递归** —— '
          + '递归会把一次改动放大成几十个新版本，而中间层未必真受影响，是最容易把版本树搞乱的做法。',
        tables: ['change_affected_item', 'change_action_log', 'part_revision'],
        features: ['按策略批量执行（升版/失效/变号）', '整批事务回滚', '执行结果回填（A → B）', '父件连带升版（一层；多层待客户规则）', '关闭后自动刷新 BOM 快照'],
        depends: ['变更单（ECR / ECO）', '生命周期模板']
      },
      {
        key: 'change-notice',
        ai: [{ key: 'noticeCompose', name: '通知单正文起草', level: 'L0' }],
        path: 'change/notices',
        title: '变更通知单',
        icon: 'Bell',
        status: 'READY',
        phase: 'P3',
        capCode: 'CHG_NOTICE',
        component: () => import('@/views/change/ChangeNoticeView.vue'),
        summary:
          '客户需求点名的两大交付物之一（变更申请单 / 变更通知单）。收件人由**通知组**驱动而不是手填 —— 让"该通知谁"变成数据。\n\n**已交付（UC-CHG-06）**：通知单挂在 ECO 上（ECR 阶段拒绝）、生效性必填；通知组 DYNAMIC 规则在签发时实时解析，回执行记 `group_id` 回答"为什么通知了他"；回执 SENT → READ → ACKED，逐个收件人各自成败（失败记 FAILED + 原因，不影响其他人）；未签收清单导出。\n\n★ **站内签收不需要插件**：邮件 / OA 没有可用的 NOTIFY_CHANNEL 实现时自动退回站内并提示（V1_28 摘掉了能力上的插件依赖，docs/20 坑 69 同源）。\n\n**打印**：模板可配置标题、打印内容、签字栏和纸张。通知组在「通知组」页维护。',
        tables: ['change_notice', 'change_notice_recipient', 'sys_notify_group', 'sys_notify_group_member'],
        features: ['通知单生成与打印', '通知组驱动收件人', '送达与签收记录', '按变更范围自动选组'],
        depends: ['变更单（ECR / ECO）', '通知组']
      },
      {
        key: 'change-log',
        path: 'change/logs',
        title: '变更执行日志',
        icon: 'Notebook',
        status: 'READY',
        phase: 'P3',
        component: () => import('@/views/change/ChangeLogView.vue'),
        summary:
          '审计级日志：每一步的操作人、时间、前后状态都能查到。这是"变更可追溯"的最后一环。\n\n'
          + '**已交付**：按单看的完整时间线（含每步停留时长、前后状态、明细展开）+ 跨单检索（单号 / 动作 / 操作人 / 日期范围）。\n\n'
          + '★ **不能只看全局审计**：全局审计回答"谁动了系统"，变更要回答「这张单走到哪一步了」。'
          + '后者是一条业务链，必须能按单顺序读出来；混在全局审计里只剩 target_type/target_id 可反查，'
          + '而 from → to 恰恰是审计最想看的那两个字段。\n\n'
          + '★ **两种看法不是重复**：「按单看」是复盘（这张单为什么被驳回过两次），'
          + '「跨单检索」是审计（本周所有 REJECT 是谁批的）。后者只按单查就永远答不上来，所以它必须有不经过变更单的入口。\n\n'
          + '★ **动作的中文名来自 md_dict(CHANGE_TRANSITION)**，不写死在页面里：加一级会签 = 插一行字典，页面一个字不改。\n\n'
          + '★ 明细（detail_json）**不在后端拆成固定列**：结构随动作变化，拆列等于把"动作是数据"又写死回代码；由前端按需读键。',
        tables: ['change_action_log', 'sys_audit_log'],
        features: ['按变更单看完整时间线（已可用）', '跨单检索（已可用）', '前后状态对比（已可用）', '明细逐键展开（已可用）', '每步停留时长（已可用）', '导出审计包'],
        depends: ['变更任务与执行']
      }
    ]
  },

  /* ======================= 9. 项目管理 ======================= */
  {
    key: 'project',
    name: '项目管理',
    icon: 'Calendar',
    modules: [
      {
        key: 'task-temp',
        path: 'project/tasks',
        title: '临时任务',
        icon: 'Tickets',
        status: 'READY',
        phase: 'P4',
        component: () => import('@/views/project/TaskView.vue'),
        summary: '不属于任何项目的临时工作（评审、调研、支援）：派给谁、什么时候要、做完的结论都留痕。'
          + '\n\n**已交付**：类别 / 优先级 / 截止日（含当天）/ 可选关联物料、文档或变更单；派给我的 / 我创建的 / 任务池（无执行人，谁都能认领）三个视图；'
          + '认领、开始、转派（写原因）、完成（写结果）、取消与重开（写原因），每一步进流转记录与审计；并发下条件更新防重复认领。'
          + '\n\n**AI 侧**：派给你的任务进工作台每日简报（代码算超期 / 3 天内到期，AI 只排序讲清楚，任务号可点）。人工路径即全部路径 —— 任务是人与人的协调，AI 不替人认领或完成。',
        tables: ['work_task', 'work_task_log'],
        features: ['临时任务分类与属性', '任务分派与流转', '任务中心聚合', '进工作台简报'],
        depends: ['用户与组织']
      },
      {
        key: 'project-list',
        path: 'project',
        title: '项目管理',
        icon: 'Calendar',
        status: 'READY',
        phase: 'P4',
        component: () => import('@/views/project/ProjectListView.vue'),
        capCode: 'PROJECT_REF',
        summary:
          '项目清单：立项、项目经理、进度、工时和红黄绿灯。灯由任务数据算出，不能手工改。',
        tables: ['project', 'project_member'],
        features: ['项目立项与分类', '顶层物料', '项目三色灯', '结项检查'],
        depends: ['引用位与外部状态', '物料主数据']
      },
      {
        key: 'project-plan',
        path: 'project/plan',
        title: '项目计划与工时',
        icon: 'Clock',
        status: 'READY',
        phase: 'P4',
        component: () => import('@/views/project/ProjectPlanView.vue'),
        capCode: 'PROJECT_REF',
        summary:
          '一个项目的计划：阶段 / 任务 / 里程碑、前后置与关键路径、甘特图、按前后置顺延；输出物提交与评审（引用图文档或物料）；工时按周填报并由项目经理审批。必交输出物没有通过时，任务和项目都不能完成。',
        tables: ['project_task', 'project_task_dep', 'project_deliverable', 'project_timesheet'],
        features: ['任务分解与甘特', '前后置、关键任务与顺延', '输出物与评审', '工时填报与审批'],
        depends: ['项目管理']
      },
      {
        key: 'issue-qms',
        path: 'project/issues',
        title: '质量问题',
        icon: 'WarningFilled',
        status: 'READY',
        phase: 'P4',
        component: () => import('@/views/project/QualityView.vue'),
        capCode: 'QMS_REF',
        summary:
          '质量问题从登记、分析、整改到验证关闭；整改的人不能自己验证。可以一键转成变更问题。检验结果在这里登记并链接到外部质量系统的报告。追溯页列出用到该物料的上级、相关问题和检验结果。',
        tables: ['quality_issue', 'quality_inspection'],
        features: ['质量问题单', '检验结果登记', '转变更问题', '问题-物料追溯'],
        depends: ['引用位与外部状态']
      }
    ]
  },

  /* ======================= 10. 集成管理 ======================= */
  {
    key: 'integration',
    name: '集成管理',
    icon: 'Connection',
    modules: [
      {
        key: 'int-settings',
        path: 'integration/settings',
        title: '外部对接参数',
        icon: 'Setting',
        status: 'READY',
        phase: 'P4',
        component: () => import('@/views/config/IntegrationSettingsView.vue'),
        summary:
          '**系统配置项**：ERP 连接（交换方式 / 接口地址 / 账号 / 交换目录）、电子签章 CA（国密 SM2）、可信时间戳。'
          + '外部系统就绪前可以先空着：ERP 走文件级交换、签章用内置图片签章、不打时间戳。\n\n'
          + '★ 不收明文密钥：ERP 凭证只进不出，CA 口令放在 CA 侧或服务器环境变量里。',
        tables: ['sys_external_system', 'sys_plugin'],
        features: ['ERP 连接参数', 'CA 签名服务地址', '时间戳服务地址'],
        depends: ['ERP 集成', '电子签章']
      },
      {
        key: 'int-erp',
        path: 'integration/erp',
        title: 'ERP 集成',
        icon: 'Connection',
        status: 'READY',
        phase: 'P4',
        component: () => import('@/views/integration/ErpIntegrationView.vue'),
        summary:
          '**已交付**：物料发布 / BOM 发布 / ECO 关闭时**只把发布态对象**下发 ERP（UC-INT-01、UC-BOM-04 AC-4、UC-CHG-05 AC-3）；'
          + '成本与库存回读为**只读投影**（UC-INT-02）。\n\n'
          + '★ 事务内入队、事务后派发（outbox）：ERP 不可用只让日志变 FAILED 进重试队列，**发布照常成功**。'
          + '幂等键 (系统, 物料编码:大版本 / BOM 结构:内容指纹)，重复发布不产生第二条。'
          + '\n\n★ ERP 接口未开放（开工签字 S1 未定）⇒ 预置为**文件级交换**：下发写 exchange/ERP/out，回读读 exchange/ERP/in；'
          + '接口开放后把交换方式改成「接口直连」即可，业务代码不动。'
          + '\n\n★ 回读的成本不会再下发回来源系统（source_system=目标即跳过）；采购停用进外部状态，与 PLM「设计停用」分字段并存。',
        tables: ['sys_external_system', 'sys_integration_log', 'part_erp_projection', 'sys_object_ext_state'],
        features: ['物料下发', '制造 BOM 下发', 'ECO 关闭下发', '文件级交换降级', '成本库存只读回读', '失败重推'],
        depends: ['外部系统注册', '集成日志与重放']
      },
      {
        key: 'int-mes',
        path: 'integration/mes',
        title: 'MES 集成',
        icon: 'Cpu',
        status: 'RESERVED',
        phase: '不做',
        summary: '**有意不做**：走 ERP 中转，PLM 不直连 MES。竞品有 MES 看图权限、变更影响分析推 MES 的功能，判断为范围外。',
        tables: ['sys_external_system'],
        features: ['（有意不做，仅登记口径）'],
        depends: ['ERP 集成']
      },
      {
        key: 'int-external',
        path: 'integration/systems',
        title: '外部系统与引用位',
        icon: 'Link',
        status: 'READY',
        phase: 'P1.5',
        component: () => import('@/views/config/ExternalSystemView.vue'),
        summary:
          '**外部状态不给业务表加列** —— 单独建 sys_object_ext_state。这是刻意的：ERP 说"采购停用"、PLM 说"设计中"，两个状态**并存**而不是互相覆盖（P1.5 已验）。'
          + '\n\n**已交付**：外部系统注册（增删改 + 启停）。★★ **密钥只进不出** —— 接口从不下发 auth_secret，'
          + ' 只回"配没配"与末 4 位；编辑时留空 = 不改密钥。这是本项目唯一一处库里存凭证的地方，'
          + ' 一旦回给浏览器就收不回来。',
        tables: ['sys_external_system', 'sys_ref_domain', 'sys_object_ref', 'sys_object_ext_state'],
        features: ['外部系统注册', '引用域定义（工艺/项目/质量预留）', '挂引用与反查', '重复挂载拦截', '外部状态并存'],
        depends: []
      },
      {
        key: 'int-ai',
        ai: [{ key: 'mcp', name: '对外工具端点', level: 'L0~L2' }],
        path: 'integration/ai',
        title: 'AI 助手（PLM-MCP）',
        icon: 'MagicStick',
        status: 'READY',
        phase: 'PA',
        capCode: 'AI_MCP',
        lead: '让外部 AI 客户端通过 MCP 端点 POST /mcp 读写 PLM。先签发一个 API 密钥，权限与绑定用户一致。',
        entries: [{ label: '签发 API 密钥', path: '/system/api-keys' }],
        summary:
          '**唯一可能反超商业产品的一格**。三家商业 PLM 到 2026 年仍以"分析看板 + 少量 copilot"为主，没有一家公开生产级 MCP 接口设计；开源参照物 odooplm 的 16 个 MCP 工具是目前唯一完整可读的 PLM-AI 接口，我们在此基础上前进。工具列表**按用户权限裁剪**。',
        tables: ['sys_api_key', 'sys_acl_entry'],
        features: [
          '只读工具 14 个（物料 / BOM / 反查 / 差异 / 概览 / 字典 / 文档 / 变更 / 审计）——已交付',
          '受控写操作：起草类工具只产出待确认草稿（L2）——已交付 2 个（属性填充 / ECR 起草）',
          '工具级权限裁剪（按 api_key 的用户 + scopes 白名单）——已交付',
          'MCP 端点 POST /mcp（JSON-RPC 2.0 无会话）——已交付'
        ],
        depends: ['API 密钥', '角色与权限']
      },
      {
        key: 'int-import-template',
        ai: [{ key: 'importTemplate', name: '从样例起草模板', level: 'L2' }],
        path: 'integration/templates',
        title: '导入模板与规则',
        icon: 'Tickets',
        status: 'READY',
        phase: 'P2',
        component: () => import('@/views/config/ImportTemplateView.vue'),
        summary:
          '导入规则**住在数据里**（sys_import_template.rules_json），客户改规则=改一行数据。\n\n**已交付**：模板增删改与复制、列映射 / 规则 / 判重键 / 字典绑定 / 落库默认值五块配置、★ **试解析（保存前先看引擎实际认出了几条规则）**。\n\n★★ 验收判据不是"JSON 合法"而是"引擎能把它解析成可用模板"：规则的 when.field 若不在列映射里，那条规则**永远不会命中**（静默失效）；判重键映射不到列 ⇒ 每行都当新行 ⇒ 同一份表导两遍造出两套重复件。两种情况都在入库前拦掉。\n\n**刻意不做**：规则的可视化编辑器 —— 那会固化一份"界面认识的谓词集合"，客户要加一种条件就得等发版，正好违背"规则是数据"。',
        tables: ['sys_import_template', 'sys_import_job', 'sys_import_error'],
        features: ['模板清单与版本', '试解析（引擎视角摘要）', '列映射与 IBA 映射', '跨块引用一致性校验', '导入历史与错误回溯'],
        depends: ['BOM 导入']
      },
      {
        key: 'int-log',
        ai: [{ key: 'integrationDiagnose', name: '失败诊断与重放建议', level: 'L0' }],
        path: 'integration/logs',
        title: '集成日志与重放',
        icon: 'Notebook',
        status: 'READY',
        phase: 'P4',
        component: () => import('@/views/integration/IntegrationLogView.vue'),
        summary: '每次集成的报文、结果、耗时全部留痕，且**可重放** —— 对接外部系统时，"能不能把失败的再来一遍"决定了运维成本。'
          + '\n\n**已交付**：下发即队列项（FAILED + 下次派发时间 = 在重试队列，指数退避，默认最多 5 次）；'
          + '重放让同一行回队列、不新增日志；派发前复核发布态，入队后被判废的落 SKIPPED。',
        tables: ['sys_integration_log'],
        features: ['集成报文留痕', '幂等键防重', '失败重放', '按系统/时间检索'],
        depends: ['外部系统与引用位']
      }
    ]
  },

  /* ======================= 11. 报表与看板 ======================= */
  {
    key: 'report',
    name: '报表与看板',
    icon: 'Histogram',
    modules: [
      {
        key: 'dashboard-enterprise',
        path: 'dashboard',
        title: '企业看板',
        icon: 'Odometer',
        status: 'READY',
        phase: 'P4',
        component: () => import('@/views/report/DashboardView.vue'),
        summary: '面向管理者的一屏总览：变更积压、BOM / 文档发布率、文档发放。'
          + '\n\n**已交付**：7 张指标卡（每张写明口径，点击进对应报表）、四条趋势小多图（按日 / 按月自动分桶）、'
          + '状态与类别分布、按组织下钻（含下级），大屏展示模式。项目健康度待项目域启用。',
        tables: [],
        features: ['关键指标卡片', '趋势与分布图', '按组织/时间下钻', '大屏展示模式'],
        depends: ['企业报表']
      },
      {
        key: 'report-enterprise',
        path: 'report',
        title: '企业报表',
        icon: 'Histogram',
        status: 'READY',
        phase: 'P4',
        component: () => import('@/views/report/ReportView.vue'),
        summary: '跨域取数的固定报表。**读侧**能力，不新增实体表，全部从既有域现算。'
          + '\n\n**已交付**：物料 / 文档 / BOM / 变更 / 项目五张报表，按期间（含两端）与组织（含下级）筛选，每张表写明口径，导出 Excel（首行带口径）。',
        tables: [],
        features: ['物料报表', '文档报表', 'BOM 报表', '变更报表', '项目报表', '导出 Excel'],
        depends: ['物料主数据', '图文档库', 'BOM 结构', '变更管理']
      }
    ]
  },

  /* ======================= 12. 系统管理 ======================= */
  {
    key: 'system',
    name: '系统管理',
    icon: 'Setting',
    modules: [
      {
        key: 'sys-user',
        ai: [{ key: 'roleSuggest', name: '角色授权建议', level: 'L2 签字位' }],
        path: 'system/users',
        perm: 'MANAGE_PERM',
        title: '用户与组织',
        icon: 'User',
        status: 'READY',
        phase: 'P1',
        component: () => import('@/views/system/UserView.vue'),
        summary: '组织树 + 账号维护：新建 / 编辑 / 停用 / 锁定 / 分配角色 / 重置口令。防自锁：不能停用自己、不能停掉最后一个管理员。',
        tables: ['sys_user', 'sys_org', 'sys_user_role'],
        features: ['组织树维护', '账号新建/禁用/锁定', '入职转岗', '口令重置', '任务执行中禁止删除'],
        depends: ['角色与权限']
      },
      {
        key: 'sys-role',
        path: 'system/roles',
        perm: 'MANAGE_PERM',
        title: '角色与权限',
        icon: 'Key',
        status: 'READY',
        phase: 'P1',
        component: () => import('@/views/system/RoleView.vue'),
        summary: '角色 + 租户级基线权限位；对象级 ACL 仍在对象上授予。平台角色只读；仍有持有人的角色不可删。每次改动记审计。',
        tables: ['sys_role', 'sys_user_role', 'sys_acl_entry'],
        features: ['角色定义与权限位', '对象级 ACL 授予', '按角色裁剪界面', '权限变更审计'],
        depends: ['用户与组织']
      },
      {
        key: 'sys-policy',
        path: 'system/policies',
        perm: 'MANAGE_PERM',
        title: '访问策略',
        icon: 'Filter',
        status: 'READY',
        phase: 'P1.5',
        component: () => import('@/views/config/PolicyConfigView.vue'),
        summary:
          'condition → action 同形状的策略表。水印、打印管控、密级过滤都由它驱动 —— 也就是"什么时候做什么"是数据不是代码。V1_12 把它挂到了 capability_code 上，关能力即停策略。\n\n**已交付**：策略增删改与启停，以及 ★ **命中测试**（给一个上下文，回"命中了哪几条、合成出什么动作、能力是否开着"，不产生副作用）。\n\n★★ 命中测试不是调试功能而是**排障手段**：实测新策略 priority=100 时被种子里的无条件兜底策略**完全盖住**（一条都轮不到），而那种故障的表现是"我明明配了水印，怎么没打"，排查会一路错到插件上去。',
        tables: ['md_access_policy', 'sys_capability'],
        features: ['策略条件编辑（同形状）', '动作绑定', '挂能力开关', '命中测试（不落库）', '优先级与命中即停'],
        depends: ['能力开关']
      },
      {
        key: 'sys-iba',
        path: 'config/ibas',
        title: '属性定义',
        icon: 'Collection',
        status: 'READY',
        phase: 'P1',
        component: () => import('@/views/config/IbaConfigView.vue'),
        summary:
          '动态表单来源：`/api/md/types/{id}/fields` 驱动前端渲染，**前端零硬编码字段**。值存双投影列 + JSON（同事务写），三态覆写已自检验证。',
        tables: ['md_iba', 'md_iba_value'],
        features: ['属性定义与数据类型', '属性分组与排序', '双投影列 + JSON 同事务', '三态覆写', '必填与校验规则'],
        depends: []
      },
      {
        key: 'sys-type',
        path: 'config/types',
        title: '软类型配置',
        icon: 'Grid',
        status: 'READY',
        phase: 'P1',
        component: () => import('@/views/config/TypeConfigView.vue'),
        summary: '物料的"软类型"：加一个类型、给它挂属性集，不用改表不用发版。',
        tables: ['md_type_definition', 'md_type_iba', 'md_type_policy'],
        features: ['类型定义', '类型绑定属性集', '类型绑定策略', '按类型决定编码规则'],
        depends: ['属性定义']
      },
      {
        key: 'sys-ref',
        path: 'system/ref-domains',
        title: '引用位与外部状态',
        icon: 'Link',
        status: 'READY',
        phase: 'P1.5',
        component: () => import('@/views/config/RefDomainView.vue'),
        summary:
          'sys_object_ref / sys_object_ext_state 的管理面：定义引用域、挂载引用、查看外部状态。\n\n'
          + '★★ **接一个新外部系统 = 登记一个域，不改代码**：工艺、项目、质量都**不落业务表的列** ——'
          + '加第一列时最省事，加第二列开始别扭，加第三列就该重构了，而那时数据已经进来了。\n\n'
          + '★ 两条硬规则：域编码重复拒绝（它会被写进每一行引用）；域下还有引用不许删（删了全是孤儿值）。',
        tables: ['sys_ref_domain', 'sys_object_ref', 'sys_object_ext_state'],
        features: ['引用域定义', '挂载与反查', '外部状态并存查看', '预留域拦截'],
        depends: []
      },
      {
        key: 'sys-notify',
        path: 'system/notify-groups',
        title: '通知组',
        icon: 'Bell',
        status: 'READY',
        phase: 'P3',
        component: () => import('@/views/system/NotifyGroupView.vue'),
        summary:
          '把"该通知谁"变成数据。变更通知单、受控发放都取这里，避免在每个单据上手填收件人。\n\n'
          + '**已交付**：组的增删改、启停、STATIC 名单（用户 / 角色 / 组织）与 DYNAMIC 规则两种形态、'
          + '按样本单试解析（会通知谁、为什么是他）。\n\n'
          + '★★ **STATIC 与 DYNAMIC 是两种东西，不能用一个表单硬凑**：STATIC 是"一份名单"（人去改），'
          + 'DYNAMIC 是"一条规则"（签发那一刻实时算）。把规则存成名单，半年后就没人知道该改谁 —— '
          + '而"半年后 CCB 换了人、没人记得改名单"正是 DYNAMIC 要解决的问题。\n\n'
          + '★ **三条校验都在服务端**，因为它们的失败形态都不报错：规则为空、规则里没有任何生效条件、'
          + '规则里写了不存在的角色码 —— 三种都表现为"这个组永远解析成 0 个人"，而签发人以为通知了 CCB。\n\n'
          + '★ **编码（groupCode）创建后不可改**：规则里的角色、默认组匹配（NG_CHANGE_DEFAULT）、运维脚本都按编码引用，'
          + '改编码不会报错，只会让引用处静默不命中。要换就新建再停用旧的。\n\n'
          + '★ **停用是一个有后果的开关**：停用的组不能用于签发（服务端会拒，不是只在下拉里藏起来）。'
          + '\n\n**适用范围（V1_43，feat/ui-revamp）**：DYNAMIC 组的规则可带 scope（任何变更 / 变更类别 / 受影响物料分类或编码前缀），签发通知单时据此预选并写明原因，人可以改。',
        tables: ['sys_notify_group', 'sys_notify_group_member'],
        features: ['通知组维护（已可用）', '成员与角色混合（已可用）', 'DYNAMIC 规则解析（已可用）', '按样本单试解析（已可用）', '启停与删除（已可用）', '通知渠道绑定'],
        depends: ['用户与组织']
      },
      {
        key: 'sys-capability',
        path: 'system/capabilities',
        title: '能力开关',
        icon: 'SwitchButton',
        status: 'READY',
        phase: 'P1.5',
        component: () => import('@/views/system/CapabilityView.vue'),
        summary:
          '**"不写死"的核心机制**。每个可选能力一行数据，带成熟度（GA / BETA / RESERVED）与开关。'
          + ' 关键区分：**"不做" ≠ "预留"** —— GA 是已做完、BETA 是能用但待打磨、RESERVED 是想清楚了先不做。'
          + ' 把 RESERVED 说成"待开发"会制造进度假象，所以开关页把两者分开显示。',
        tables: ['sys_capability', 'sys_plugin'],
        features: ['能力清单与成熟度', '开关（带依赖校验）', '依赖与阻塞原因展示', '插件类型要求'],
        depends: []
      },
      {
        key: 'sys-plugin',
        path: 'system/plugins',
        title: '插件管理',
        icon: 'Box',
        status: 'READY',
        phase: 'P1.5',
        component: () => import('@/views/system/PluginView.vue'),
        summary:
          '一张表覆盖 6 类 SPI：水印 / 签名 / 转换器 / 通知通道 / 导入校验 / 主数据提供者。新增一种实现=插一行数据，不改调用方。\n\n'
          + '★ **内置插件（builtin）不给停用**：它是能力的默认实现，停掉的表现是"能力开着但打不出东西"——'
          + '要关功能请关能力开关。★ 插件配置页面只读：改参数走策略，不是改插件。',
        tables: ['sys_plugin'],
        features: ['6 类 SPI 插件注册', '启停（内置插件拒绝停用）', '能力开关联动', '可解析健康检查'],
        depends: ['能力开关']
      },
      {
        key: 'sys-llm',
        path: 'system/llm',
        title: '模型配置',
        icon: 'Cpu',
        status: 'READY',
        phase: 'PA',
        component: () => import('@/views/system/LlmSettingsView.vue'),
        summary:
          '改模型地址 / 模型名 / 密钥 / 单价，**改完即时生效，不用重启**（插件注册表刻意不缓存）。\n\n'
          + '★★ **密钥只进不出**：页面能写密钥，但读回来只有"已设置 + 末四位"。'
          + '一旦接口能把密钥原样吐回前端，它就会出现在 DOM、内存、抓包和截图里 —— 而"能改"并不需要"能看"。\n\n'
          + '★★ **两种密钥来源并存**，因为它们对应两种真实的合规要求：'
          + '`env:变量名` 完全不落库（密钥只在进程环境里，改了要重启）；'
          + '`db:密钥名` 存 AES-256-GCM 密文，主密钥在环境变量 `PLM_SECRET_KEY` 里 —— '
          + '拿到数据库备份也解不开，但换来"界面上能改、改完就生效"。\n\n'
          + '★ **连通性测试按登记编码精确取实现，不走路由**：走路由会挑"优先级最高"的那条，'
          + '于是可能"测了别人"—— 测别人通过比测不通更危险，因为它给的是绿灯。\n\n'
          + '★ **没配单价 + 设了预算 = 直接拒发**：算不出花了多少，就无法证明没超预算，'
          + '所以预算闸门宁可拦住也不猜。',
        tables: ['sys_plugin', 'sys_secret', 'ai_llm_usage'],
        features: ['地址 / 名称 / 单价配置', '密钥写入（只进不出）', '密钥来源切换（环境变量 / 加密存库）', '连通性测试（按登记精确取实现）', '用量与月度预算'],
        depends: ['插件管理', '能力开关']
      },
      {
        key: 'sys-apikey',
        ai: [{ key: 'mcp', name: 'API Key 管理', level: '—' }],
        path: 'system/api-keys',
        perm: 'MANAGE_PERM',
        title: 'API 密钥',
        icon: 'Key',
        status: 'READY',
        phase: 'PA',
        capCode: 'AI_MCP',
        summary: 'AI 助手的接入凭证，**权限绑在密钥对应的用户上** —— 这也是 AI 工具级权限裁剪的实现方式（照 odooplm 的 Key 绑用户模型）。',
        tables: ['sys_api_key', 'sys_acl_entry'],
        features: ['密钥签发与吊销（明文只显示一次）', '绑定用户与权限', '调用审计（审计带 api_key_id）', '每分钟上限与每日额度'],
        depends: ['用户与组织'],
        component: () => import('@/views/ai/ApiKeyView.vue')
      },
      {
        key: 'sys-audit',
        ai: [{ key: 'search', name: '问操作记录', level: 'L0' }],
        path: 'system/audit',
        perm: 'MANAGE_PERM',
        title: '审计日志',
        icon: 'Notebook',
        status: 'READY',
        phase: 'P4',
        component: () => import('@/views/system/AuditView.vue'),
        summary: '全量操作审计查询：按执行者（人 / AI / 系统）、操作人、对象、动作、时间检索，详情看变更前后 JSON。',
        tables: ['sys_audit_log'],
        features: ['全量操作留痕', '按人/对象/时间检索', '导出审计包'],
        depends: []
      },
      {
        key: 'sys-workbench',
        path: 'system/workbench',
        title: '我的工作台',
        icon: 'Monitor',
        status: 'READY',
        phase: 'P4',
        component: () => import('@/views/system/WorkbenchView.vue'),
        capCode: 'WORKBENCH',
        summary:
          '集中显示需要我处理的事：审批、任务、签收和确认，以及我提交的单、检出的物料、最近的文档和通知。每一条都直接链接到处理页面。',
        tables: [],
        features: ['我的待办', '我提交的', '我的文档与检出', '通知'],
        depends: ['变更管理']
      }
    ]
  }
]

// ---------------------------------------------------------------------------
// 二、详情页路由（不进菜单，但**必须在路由表里**）
// ---------------------------------------------------------------------------
/**
 * 这些页面必须带 id 才能进（从列表点进去、或深链/刷新直接打开），
 * 所以它们不进左侧菜单；但如果不建路由，`router.push({name:'part-detail'})`
 * 会直接失败 —— 列表点不动、刷新 404。
 *
 * 为什么单独一个数组而不并进 MODULE_GROUPS：
 * 它们不是"产品功能模块"，是某个模块的**下钻视图**。混进模块表会污染
 * 概览页的模块计数（用户会问"物料详情也算一个功能模块？"）。
 *
 * activeMenu 用模块 key，router 会翻成完整路径。
 */
export const DETAIL_ROUTES = [
  {
    path: 'parts/:id',
    name: 'part-detail',
    title: '物料详情',
    activeMenu: 'parts',
    component: () => import('@/views/part/PartDetailView.vue')
  },
  {
    path: 'doc/:id',
    name: 'doc-detail',
    title: '文档详情',
    activeMenu: 'doc-library',
    component: () => import('@/views/doc/DocDetailView.vue')
  },
  {
    // 工艺路线编辑器：路径参数是**路线编码**不是 id（排障时能直接从对话里抄）
    path: 'process/route/:routeCode',
    name: 'process-route-detail',
    title: '工艺路线详情',
    activeMenu: 'process-route',
    component: () => import('@/views/process/ProcessRouteDetailView.vue')
  }
]

// ---------------------------------------------------------------------------
// 三、派生数据（不要在别处重复维护）
// ---------------------------------------------------------------------------

/** 所有模块的平铺数组 */
export const ALL_MODULES = MODULE_GROUPS.flatMap((g) =>
  g.modules.map((m) => ({
    ...m,
    groupKey: g.key,
    groupName: g.name,
    /** 完整路径。子路由以 / 开头即可，父级是布局 '/' */
    fullPath: '/' + m.path.replace(/^\//, '')
  }))
)

/** 进左侧菜单的模块（hidden 的详情页不进） */
export const MENU_MODULES = ALL_MODULES.filter((m) => !m.hidden)

/** 按 status 统计，用于概览页与框架「完整度」展示 */
export function statusCounts(mods = ALL_MODULES) {
  const acc = { READY: 0, PARTIAL: 0, PLANNED: 0, RESERVED: 0 }
  mods.forEach((m) => {
    acc[m.status] = (acc[m.status] || 0) + 1
  })
  return acc
}

/**
 * 模块状态元数据。**两套显示要分开**（这是本项目反复强调的诚实性要求）：
 *   maturity 用 4 档且 RESERVED 单列，不并入"待开发"；
 *   tag 颜色只是视觉，判断逻辑一律用 status 的 code，不要用中文标签。
 */
export const MODULE_STATUS = {
  READY: { label: '可用', tag: 'success', hint: '功能已可用，日常能正常使用' },
  PARTIAL: { label: '部分可用', tag: 'warning', hint: '主路径已通，周边功能待补' },
  PLANNED: { label: '已规划', tag: 'info', hint: '已进入排期，数据模型通常已就位，缺业务代码' },
  RESERVED: {
    label: '有意预留',
    tag: 'info',
    hint: '想清楚了先不做 —— 与「已规划」不同，不要当成待开发进度'
  }
}

/** 阶段排序，用于概览页分组展示 */
export const PHASE_ORDER = ['P0', 'P1', 'P1.5', 'P2', 'P2+', 'P3', 'P4', 'P5', '待确认', '不做']
