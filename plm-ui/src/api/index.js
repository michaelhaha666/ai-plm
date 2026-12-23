import request from './request'

/* ---------------------------------------------------------------------------
   认证
   --------------------------------------------------------------------------- */
export const authApi = {
  login: (payload) => request.post('/auth/login', payload),
  me: () => request.get('/auth/me'),

  /**
   * 改口令。
   *
   * Sent in the request body, never as query parameters: URLs are written to
   * proxy and access logs, and a password must not end up there.
   */
  changePassword: (oldPassword, newPassword) =>
    request.post('/auth/password', { oldPassword, newPassword })
}

/* ---------------------------------------------------------------------------
   物料主数据
   --------------------------------------------------------------------------- */
export const partApi = {
  /**
   * 分页查询。
   * @param {{current:number,size:number,keyword?:string,typeId?:number,
   *          ibaCode?:string,ibaValue?:string}} params
   */
  page: (params) => request.get('/parts', { params }),

  /** 相似件 / 疑似一物多码（只提示不拦截）。params: { name, typeId?, excludeId?, limit? } */
  similar: (params) => request.get('/parts/similar', { params }),

  detail: (id) => request.get(`/parts/${id}`),

  create: (payload) => request.post('/parts', payload),

  /** 改属性。必须已被本人检出，否则后端会明确拒绝（200 + code!=0） */
  saveAttributes: (id, values) => request.put(`/parts/${id}/attributes`, { values }),

  /** 对比两个小版本，如 compare(id, 'A.1', 'A.2') */
  compare: (id, left, right) =>
    request.get(`/parts/${id}/compare`, { params: { left, right } }),

  checkOut: (id, comment) =>
    request.post(`/parts/${id}/checkout`, null, { params: { comment } }),

  checkIn: (id, remark) =>
    request.post(`/parts/${id}/checkin`, null, { params: { remark } }),

  /**
   * 撤销检出：丢弃工作副本，上一版恢复为当前版本。
   *
   * 与 checkIn 的区别是语义 —— 误点检出后用这个收场。
   * 若用"检入一个没改过的版本"代替，版本历史里会多出一个语义为空的 A.2，
   * 半年后没人说得清那次到底改了什么。
   */
  cancelCheckOut: (id) => request.post(`/parts/${id}/checkout/cancel`),

  remove: (id) => request.delete(`/parts/${id}`),

  /** 状态流转（送审 / 发布 / 退回）。进入发布态时后端同事务把 ERP 下发入队，ERP 不可用不影响发布 */
  changeState: (id, toState, comment) => request.post(`/parts/${id}/state`, { toState, comment }),

  transitions: (id) => request.get(`/parts/${id}/transitions`)
}

/* ---------------------------------------------------------------------------
   元数据：类型 / 属性 / 字典
   --------------------------------------------------------------------------- */
export const metaApi = {
  /** 软类型列表 */
  listTypes: () => request.get('/md/types'),

  createType: (payload) => request.post('/md/types', payload),

  /** 该类型应显示的全部字段 —— 动态表单的数据源 */
  fieldsOf: (typeId) => request.get(`/md/types/${typeId}/fields`),

  bindIba: (typeId, payload) => request.post(`/md/types/${typeId}/ibas`, payload),

  unbindIba: (typeId, ibaId) => request.delete(`/md/types/${typeId}/ibas/${ibaId}`),

  /** 属性定义列表。searchableOnly=true 用于"按属性检索"下拉 */
  listIbas: (params) => request.get('/md/ibas', { params }),

  getIba: (id) => request.get(`/md/ibas/${id}`),

  createIba: (payload) => request.post('/md/ibas', payload),

  updateIba: (id, payload) => request.put(`/md/ibas/${id}`, payload),

  setIbaEnabled: (id, value) =>
    request.post(`/md/ibas/${id}/enabled`, null, { params: { value } }),

  /** 删除属性定义（同时解除它在所有类型上的挂载；历史值保留） */
  removeIba: (id) => request.delete(`/md/ibas/${id}`),

  reindexIba: (ibaCode) => request.post(`/md/ibas/${ibaCode}/reindex`),

  /** 一类字典，如 'MATERIAL' */
  dicts: (dictType) => request.get(`/md/dicts/${dictType}`),

  /**
   * 基础引用数据：单位 / 研发阶段。
   *
   * 刻意不写死在界面里 —— `md_unit.factor` 是量纲换算依据，
   * 前端再硬编码一份就等于换算口径有两份，且界面写入的 unit_code
   * 可能和库里的编码对不上（大小写/别名），要到创建物料时才暴露。
   */
  units: () => request.get('/md/refs/units'),
  stages: () => request.get('/md/refs/stages'),

  /**
   * 纯进程存活探针。
   *
   * 与 /actuator/health 的区别：actuator 那个会连数据库，数据库没起来时它也是 DOWN，
   * 于是"应用没起"和"库没起"看起来一样。排查时需要这个不依赖数据库的探针。
   */
  ping: () => request.get('/meta/ping'),

  /**
   * 当前租户下生效中的能力编码集合（菜单过滤用，见 modules/capStatus.js）。
   * 只读、不需要管理员权限：菜单对每个登录用户都要能问一次"这个入口该不该出现"。
   */
  capabilities: () => request.get('/meta/capabilities')
}

/* ---------------------------------------------------------------------------
   主数据配置（P1）：生命周期 / 版本规则 / 编码规则 / 字典
   ---------------------------------------------------------------------------
   这四个模块此前是"表在、数据有、但只能在库里改"。配置页的意义不是让界面好看，
   而是**让配置这件事有责任人、有审计、有反例**。

   ★ id 一律按**字符串**处理，不要 Number() —— 后端主键是雪花 ID（约 2^63），
     JSON 里也是字符串下发的（后端 JacksonConfig 把 Long 全部转字符串）。
     Number() 会静默改掉末三位，症状是"点了没反应 / 对象不存在"（docs/20 坑 11）。
   --------------------------------------------------------------------------- */

/** 生命周期模板（md_lifecycle_*） */
export const lifecycleApi = {
  list: () => request.get('/md/lifecycles'),

  /**
   * 建模板。**初始状态必须和模板一起给** —— md_lifecycle_template.initial_state_code
   * 是 NOT NULL 且无默认值，后端因此把「建模板 + 建初始状态」做成同一件事。
   */
  create: (payload) => request.post('/md/lifecycles', payload),

  detail: (id) => request.get(`/md/lifecycles/${id}`),

  update: (id, payload) => request.put(`/md/lifecycles/${id}`, payload),

  remove: (id) => request.delete(`/md/lifecycles/${id}`),

  // ---- 状态 ----
  states: (templateId) => request.get(`/md/lifecycles/${templateId}/states`),
  addState: (templateId, payload) => request.post(`/md/lifecycles/${templateId}/states`, payload),
  updateState: (templateId, stateId, payload) =>
    request.put(`/md/lifecycles/${templateId}/states/${stateId}`, payload),
  removeState: (templateId, stateId) =>
    request.delete(`/md/lifecycles/${templateId}/states/${stateId}`),

  // ---- 流转边 ----
  transitions: (templateId) => request.get(`/md/lifecycles/${templateId}/transitions`),
  addTransition: (templateId, payload) =>
    request.post(`/md/lifecycles/${templateId}/transitions`, payload),
  updateTransition: (templateId, transitionId, payload) =>
    request.put(`/md/lifecycles/${templateId}/transitions/${transitionId}`, payload),
  removeTransition: (templateId, transitionId) =>
    request.delete(`/md/lifecycles/${templateId}/transitions/${transitionId}`)
}

/** 版本规则（md_version_rule） */
export const versionRuleApi = {
  list: () => request.get('/md/version-rules'),
  detail: (id) => request.get(`/md/version-rules/${id}`),
  create: (payload) => request.post('/md/version-rules', payload),
  update: (id, payload) => request.put(`/md/version-rules/${id}`, payload),
  remove: (id) => request.delete(`/md/version-rules/${id}`)
}

/** 编码规则（md_number_rule + md_number_segment）。只管配置，发号不在这里 */
export const numberRuleApi = {
  list: () => request.get('/md/number-rules'),

  /** 详情含段、编码样例 preview、以及"有谁在用" —— 配置页务必把 preview 显示出来 */
  detail: (id) => request.get(`/md/number-rules/${id}`),

  create: (payload) => request.post('/md/number-rules', payload),
  update: (id, payload) => request.put(`/md/number-rules/${id}`, payload),
  remove: (id) => request.delete(`/md/number-rules/${id}`),

  segments: (ruleId) => request.get(`/md/number-rules/${ruleId}/segments`),
  addSegment: (ruleId, payload) => request.post(`/md/number-rules/${ruleId}/segments`, payload),
  updateSegment: (ruleId, segmentId, payload) =>
    request.put(`/md/number-rules/${ruleId}/segments/${segmentId}`, payload),
  removeSegment: (ruleId, segmentId) =>
    request.delete(`/md/number-rules/${ruleId}/segments/${segmentId}`)
}

/**
 * 字典维护（md_dict）。
 *
 * ★ 与 `metaApi.dicts`（只读、给下拉框用）**刻意分成两个**：
 *   只读那个任何登录用户都要用、不做权限校验；这里的每个方法都要 MD 域权限。
 *   混在一起会让"读要不要权限"这件事在代码上看不出来。
 */
export const dictAdminApi = {
  /** 类型清单（含每类项数、系统内置项数）。类型没有登记表，是从 md_dict 上长出来的 */
  listTypes: () => request.get('/md/dict-admin/types'),

  /** 某类下的全部项（含已停用的 —— 维护端看不见就永远启用不回来） */
  listAll: (dictType) => request.get(`/md/dict-admin/types/${dictType}`),

  create: (payload) => request.post('/md/dict-admin', payload),

  /** 改一项。dictType / dictCode / isSystem 后端不接受修改 */
  update: (id, payload) => request.put(`/md/dict-admin/${id}`, payload),

  remove: (id) => request.delete(`/md/dict-admin/${id}`),

  /** 整类重排：一次提交顺序，避免逐行保存留出中间态 */
  reorder: (dictType, idsInOrder) =>
    request.put(`/md/dict-admin/types/${dictType}/order`, idsInOrder)
}

/**
 * 导入模板与规则（P2）。
 *
 * ★ 这个模块里最重要的一个方法是 {@link validate} —— 它不是"保存前的可选一步"，
 *   而是这个模块的**主要使用方式**。原因写在页面注释里：一份模板是五块 JSON 的组合，
 *   块与块之间有引用关系，分着看都对、拼起来才错，只有解析才暴露。
 */
export const importTemplateApi = {
  list: () => request.get('/import-templates'),

  detail: (id) => request.get(`/import-templates/${id}`),

  create: (payload) => request.post('/import-templates', payload),

  /** 局部更新。每次改都会整份重新解析，改坏任一块都会被拒 */
  update: (id, payload) => request.put(`/import-templates/${id}`, payload),

  /** 软删：历史导入任务还记着模板编码 */
  remove: (id) => request.delete(`/import-templates/${id}`),

  /**
   * 试解析（不落库），返回引擎实际看到的样子：列数 / 规则数 / 判重键 / 目标类型。
   * **保存前先调它** —— 后端保存时也会拦，但那时人已经填完了整张表。
   */
  validate: (payload) => request.post('/import-templates/validate', payload),

  /** 复制一份。副本默认停用：没验过的模板不该出现在导入下拉里 */
  duplicate: (id, tplCode, name) =>
    request.post(`/import-templates/${id}/duplicate`, null, { params: { tplCode, name } })
}

/**
 * 访问策略（P1.5）：密级 / 发放 / 打印 / 水印 / 下载，五类共用一张表。
 *
 * ★ 这个 API 里最重要的一个方法是 {@link evaluate} —— 它是"命中测试"。
 *   策略配了多条之后"哪条生效"就成了猜谜：优先级小的先、命中即停，
 *   运维改了一条却看不到生效，因为被另一条盖住了（本轮验收里实测过：
 *   新策略 priority=100 时被种子兜底策略完全盖住）。
 *   而那种故障的表现是"我明明配了水印，怎么没打"，排查会一路指向水印插件。
 */
export const policyApi = {
  /** type 为空返回全部；取值 SECURITY / DISTRIBUTION / PRINT / WATERMARK / DOWNLOAD */
  list: (type) => request.get('/policies', { params: type ? { type } : {} }),

  detail: (id) => request.get(`/policies/${id}`),

  create: (payload) => request.post('/policies', payload),

  update: (id, payload) => request.put(`/policies/${id}`, payload),

  remove: (id) => request.delete(`/policies/${id}`),

  /** 启停。停用 ≠ 删除：配置还在，只是这会儿不生效 */
  setEnabled: (id, value) => request.post(`/policies/${id}/enabled`, null, { params: { value } }),

  /**
   * 命中测试：给一个上下文，回"命中了哪些策略、合成出的动作是什么、能力是否开着"。
   * **页面上的「命中测试」按钮就调它** —— 它不产生副作用（不会真去打水印）。
   */
  evaluate: (payload) => request.post('/policies/evaluate', payload)
}

/**
 * 外部系统注册（P1.5）：ERP / APS / MES / CAD。
 *
 * ★★ 前端必须照做的一点：**密钥输入框在编辑时永远是空的，不要回填**。
 *   读出来的只有 secretConfigured（配没配）和 secretHint（末 4 位），
 *   因为接口根本不下发密钥本体 —— 一旦回给浏览器，它就出现在前端状态、
 *   抓包记录、用户截屏和开发者工具里，而这些地方的泄露**没有任何一条能靠改数据库收回**。
 *   如果界面把 `****3f7a` 回填进去再原样提交，等于把提示串当成新密钥写进库。
 */
export const externalSystemApi = {
  list: () => request.get('/external-systems'),

  detail: (id) => request.get(`/external-systems/${id}`),

  create: (payload) => request.post('/external-systems', payload),

  /** authSecret 不传 = 不改；传空串 = 清空。别把 secretHint 当值传回来 */
  update: (id, payload) => request.put(`/external-systems/${id}`, payload),

  remove: (id) => request.delete(`/external-systems/${id}`),

  setEnabled: (id, value) => request.post(`/external-systems/${id}/enabled`, null, { params: { value } })
}

/* ---------------------------------------------------------------------------
   BOM 结构 / 树 / 行（P2 核心）
   ---------------------------------------------------------------------------
   路由口径（后端 BomController 的类注释里写了理由，这里照抄一遍免得前端同学猜）：
     · 结构头是一等资源          /bom/structures/{id}
     · 行挂在结构头下            /bom/structures/{id}/lines
     · 反查按**物料**查          /bom/parts/{partId}/where-used
       —— 问句是"这个件被谁用了"，不是"这棵树里谁被用了"
   --------------------------------------------------------------------------- */
/**
 * BOM 基线（P3）：命名 + 冻结的正式配置。
 * ★ 冻结时后端把快照内容抄进基线自己；对比只读两边的冻结副本，不看当前 BOM。
 */
/**
 * ERP 集成（UC-INT-01 下发 / UC-INT-02 回读）。投影只读：没有写接口。
 */
export const integrationApi = {
  logs: (params) => request.get('/integration/logs', { params }),
  log: (id) => request.get(`/integration/logs/${id}`),
  replay: (id) => request.post(`/integration/logs/${id}/replay`),
  dispatch: () => request.post('/integration/dispatch'),
  scan: () => request.post('/integration/scan'),
  pull: () => request.post('/integration/pull'),
  projections: (params) => request.get('/integration/projections', { params }),
  projectionsOfPart: (partId) => request.get(`/integration/projections/part/${partId}`)
}

/**
 * 外部对接参数（电子签章 CA / 可信时间戳）。只开放白名单键，不收密钥；ERP 参数走 externalSystemApi
 */
export const integrationSettingsApi = {
  plugins: () => request.get('/admin/integration-settings/plugins'),
  savePlugin: (pluginCode, values) => request.put(`/admin/integration-settings/plugins/${pluginCode}`, values)
}

export const baselineApi = {
  list: (params) => request.get('/bom/baselines', { params }),
  get: (id) => request.get(`/bom/baselines/${id}`),
  create: (payload) => request.post('/bom/baselines', payload),
  update: (id, payload) => request.put(`/bom/baselines/${id}`, payload),
  freeze: (id) => request.post(`/bom/baselines/${id}/freeze`, {}),
  release: (id) => request.post(`/bom/baselines/${id}/release`, {}),
  obsolete: (id, reason) => request.post(`/bom/baselines/${id}/obsolete`, { reason }),
  remove: (id) => request.delete(`/bom/baselines/${id}`),
  compare: (fromId, toId) => request.get('/bom/baselines/compare', { params: { fromId, toId } })
}

export const bomApi = {
  // ---- 结构头 ----

  /**
   * 结构分页列表。
   * @param {{current:number,size:number,keyword?:string,viewCode?:string,stateCode?:string}} params
   *        keyword 匹配的是**父件**编码/名称（结构表里没有编码）
   */
  pageStructures: (params) => request.get('/bom/structures', { params }),

  /**
   * 打开（必要时创建）某父件大版本在某视图下的结构头。**幂等**：
   * 已存在就返回已存在的那个。所以"切到制造视图"可以无条件调它。
   * @param {{parentPartRevisionId:number, viewCode:string, source?:string, sourceRef?:string}} payload
   */
  openStructure: (payload) => request.post('/bom/structures', payload),

  getStructure: (id) => request.get(`/bom/structures/${id}`),

  /** 某父件大版本下已有哪些视图的 BOM —— 视图切换器的数据源 */
  structuresOfRevision: (revisionId) => request.get(`/bom/revisions/${revisionId}/structures`),

  // ---- 树与行 ----

  /**
   * 读树。已发布且快照新鲜 → 走快照；否则实时递归展开（后端自己判断）。
   * 传 asOf / serial / lot / configItemId 中任意一个即触发生效性过滤。
   */
  tree: (structureId, params) => request.get(`/bom/structures/${structureId}/tree`, { params }),

  /** **只返回直接子行**，不是整棵树（多级要展开得看 tree 的 children） */
  lines: (structureId) => request.get(`/bom/structures/${structureId}/lines`),

  getLine: (lineId) => request.get(`/bom/lines/${lineId}`),

  addLine: (structureId, payload) =>
    request.post(`/bom/structures/${structureId}/lines`, { ...payload, structureId }),

  /**
   * 改一行。null = 不改这一项（不是置空）；要清空传空字符串。
   * 后端刻意不允许就地换子件 —— 换件等于"删一行 + 加一行"。
   */
  updateLine: (lineId, payload) => request.put(`/bom/lines/${lineId}`, payload),

  deleteLine: (lineId) => request.delete(`/bom/lines/${lineId}`),

  /** 整序提交（幂等）。只重排给出的行，没给的行不动 */
  reorder: (structureId, lineIds) =>
    request.post(`/bom/structures/${structureId}/reorder`, { lineIds }),

  refreshCounters: (structureId) =>
    request.post(`/bom/structures/${structureId}/refresh-counters`),

  // ---- 发布 / 快照 / 闭包 ----

  publish: (structureId) => request.post(`/bom/structures/${structureId}/publish`),

  /** 撤销发布：退回 INWORK 并丢掉快照，读取回到实时递归 */
  revoke: (structureId) => request.post(`/bom/structures/${structureId}/revoke`),

  snapshotInfo: (structureId) => request.get(`/bom/structures/${structureId}/snapshot`),

  rebuildClosure: (structureId) =>
    request.post(`/bom/structures/${structureId}/rebuild-closure`),

  // ---- 反查（验收 3）----

  whereUsed: (partId, limit = 200) =>
    request.get(`/bom/parts/${partId}/where-used`, { params: { limit } }),

  // ---- 导出 ----

  /**
   * 导出 xlsx。必须声明 responseType:'blob' —— 否则 axios 按文本解析二进制，
   * 拿到的字符串会被 UTF-8 解码替换成 U+FFFD，存盘后 Excel 打不开，
   * 而报错信息里只会说"文件已损坏"。
   */
  exportStructure: (structureId, tplCode) =>
    request.get(`/bom/structures/${structureId}/export`, {
      params: tplCode ? { tplCode } : {},
      responseType: 'blob'
    }),

  // ---- 差异（验收 6）----

  diffStructures: (fromStructureId, toStructureId, refreshCache = false) =>
    request.get('/bom/diff', { params: { fromStructureId, toStructureId, refreshCache } }),

  diffRevisions: (partId, fromRevision, toRevision, viewCode = 'DESIGN') =>
    request.get(`/bom/parts/${partId}/diff`, { params: { fromRevision, toRevision, viewCode } }),

  // ---- 视图与转换（验收 2）----

  /** 全部视图（含停用的，管理视角）*/
  listViews: () => request.get('/bom/views'),

  /** 当前用户可用视图（能力开关裁剪后）—— BOM 编辑器的视图下拉用这个 */
  availableViews: () => request.get('/bom/views/available'),

  setViewEnabled: (viewId, enabled) =>
    request.post(`/bom/views/${viewId}/enabled`, null, { params: { enabled } }),

  viewTransitions: (fromViewCode) =>
    request.get('/bom/views/transitions', { params: fromViewCode ? { fromViewCode } : {} }),

  /** 视图转换。dryRun=true 只预览将被复制/剔除的行数，不落库 */
  transform: (payload) => request.post('/bom/views/transform', payload),

  // ---- 生效性（验收 4）----

  saveEffectivity: (payload) => request.post('/bom/effectivity', payload),

  updateEffectivity: (id, payload) => request.put(`/bom/effectivity/${id}`, payload),

  effectivityOf: (targetType, targetId) =>
    request.get('/bom/effectivity', { params: { targetType, targetId } }),

  unbindEffectivity: (id, targetType, targetId) =>
    request.delete(`/bom/effectivity/${id}/targets/${targetType}/${targetId}`),

  deleteEffectivity: (id) => request.delete(`/bom/effectivity/${id}`),

  // ---- 替代料 ----

  saveSubstitute: (payload) => request.post('/bom/substitutes', payload),

  lineSubstitutes: (lineId) => request.get(`/bom/lines/${lineId}/substitutes`),

  substituteCandidates: (lineId) => request.get(`/bom/lines/${lineId}/substitute-candidates`),

  globalSubstitutes: (partId) => request.get(`/bom/parts/${partId}/substitutes`),

  deleteSubstitute: (kind, id) => request.delete(`/bom/substitutes/${kind}/${id}`)
}

/* ---------------------------------------------------------------------------
   BOM 两阶段导入（验收 1 / P1.5 验收 6）
   ---------------------------------------------------------------------------
   两阶段导入：**先 preview 拿全量错误报告，全绿才 commit**。
   所以前端必须把 commit 按钮绑在 state==='READY' 上 —— 允许提交一份有错的
   文件再让服务端拒绝，会让用户误以为"点两次就能过"。
   --------------------------------------------------------------------------- */
export const importApi = {
  /**
   * 第一阶段：校验。上传即校验，不落库。
   *
   * ★ mapping 传的是**整份**列映射（{列字母: 字段名}），后端拿到非空值就整体替换模板默认值、
   *   不合并 —— 只传改动的那一列，其余列会全部丢映射（表现为"必填列全空"）。
   */
  preview: (file, { tplCode = 'DESIGN_BOM_STD', autoNumber = false, mapping = null } = {}) => {
    const fd = new FormData()
    fd.append('file', file)
    const params = { tplCode, autoNumber }
    if (mapping && Object.keys(mapping).length) params.mapping = JSON.stringify(mapping)
    // 不要手写 Content-Type：浏览器要自己补 boundary，
    // 写死了会得到"当前请求不是 multipart/form-data"这类看不懂的 400
    return request.post('/imports/preview', fd, {
      params,
      // 3000 行文件的校验要几十秒，默认 20s 会中途断开
      timeout: 300000
    })
  },

  /** 第二阶段：提交。只接受 READY 状态的任务；提交前会重新校验 */
  commit: (jobNo) => request.post(`/imports/${jobNo}/commit`, null, { timeout: 900000 }),

  /** 事后查一个任务的错误清单（刷新页面后还能把报告拉回来） */
  job: (jobNo) => request.get(`/imports/${jobNo}`)
}

/* ---------------------------------------------------------------------------
   文件与转换任务（P1.5 验收 7）
   --------------------------------------------------------------------------- */
export const fileApi = {
  upload: (file, ownerType, ownerId) => {
    const fd = new FormData()
    fd.append('file', file)
    return request.post('/files/upload', fd, {
      params: { ownerType, ownerId },
      timeout: 300000
    })
  },

  download: (fileId) => request.get(`/files/${fileId}`, { responseType: 'blob' }),

  submitConversion: (payload) => request.post('/files/conversions', payload),

  conversion: (jobId) => request.get(`/files/conversions/${jobId}`),

  conversionsByOwner: (ownerType, ownerId) =>
    request.get('/files/conversions', { params: { ownerType, ownerId } }),

  retryConversion: (jobId) => request.post(`/files/conversions/${jobId}/retry`, null, { timeout: 300000 }),

  processPending: (batchSize = 50) =>
    request.post('/files/conversions/process-pending', null, { params: { batchSize } }),

  /** 队列快照：pending/running/done/failed/unsupported/total + oldestPendingAt */
  conversionStats: () => request.get('/files/conversions/stats'),

  /** 装好转换器之后批量救回历史任务（states 为空 = 默认档，targetFormat 为空 = 全部目标） */
  rescanConversions: (payload) => request.post('/files/conversions/rescan', payload, { timeout: 300000 })
}

/* ---------------------------------------------------------------------------
   平台自描述（能力开关 / 插件 / 数据模型）
   ---------------------------------------------------------------------------
   这三个接口是"框架页"的数据来源：模块注册表（modules/registry.js）写的是
   **应该有什么**，这里拿到的是**实际是什么**。两者并排显示，
   "框架已具备、代码未编写"这句话才有据可查，而不是自我声明。
   --------------------------------------------------------------------------- */
export const adminApi = {
  /** 全部能力：capCode/name/category/maturity/enabled/effectiveEnabled/blockedReason… */
  capabilities: () => request.get('/admin/capabilities'),

  /** 总览：登记数 / GA / BETA / RESERVED / 生效数 / 按类别分布 / 预留清单 */
  capabilitiesOverview: () => request.get('/admin/capabilities/overview'),

  /**
   * 启停一个能力。
   * 后端对 RESERVED 语义上拒绝开启（开了也不生效，那开关表什么态？），
   * 所以前端**不要**自己判断能不能开 —— 交给后端答，失败时把 blockedReason 显示出来。
   */
  toggleCapability: (capCode, enabled) =>
    request.post(`/admin/capabilities/${capCode}/toggle`, { enabled }),

  /** 插件登记 + 每条的 resolvable（当前能不能解析出实现） */
  plugins: () => request.get('/admin/plugins'),
  /**
   * 启停插件。★ 内置插件（builtin）在后端会被拒 ——
   * 它是能力的**默认实现**，停掉的表现是"能力开着但功能打不出来"，
   * 排查会一路跑到渲染库里去。要关功能请关能力开关。
   */
  togglePlugin: (id, enabled) => request.post(`/admin/plugins/${id}/toggle`, { enabled }),

  /**
   * 业务表清单与规模（行数为 information_schema 估算，界面必须带 ≈）。
   * 用途：模块框架页证明"数据模型已就位"。
   */
  tables: () => request.get('/admin/platform/tables')
}

/* ---------------------------------------------------------------------------
   AI 基座（docs/21 §3.5）
   ★ 所有 id 一律原样当字符串用，不要 Number()（雪花 ID 会丢精度，docs/20 坑 11）
   --------------------------------------------------------------------------- */
export const aiApi = {
  /** 入口显隐的唯一依据：{core, search, attrFill, mcp, diffSummary, whereUsedExplain, route} */
  status: () => request.get('/ai/status'),

  /** 一句话检索。模型可能要跑几轮工具，超时放宽 */
  search: (question) => request.post('/ai/search', { question }, { timeout: 120000 }),

  /** AI 属性填充：只产出草稿，不落库 */
  fillAttributes: (partNumber, text) =>
    request.post('/ai/parts/fill-attributes', { partNumber, text }, { timeout: 120000 }),
  /** 从文件抽属性：后端读 PDF 文字层 / 纯文本，收窄到标题栏附近后起草（扫描件会被拒并说明原因） */
  fillAttributesFromFile: (partNumber, fileId) =>
    request.post('/ai/parts/fill-attributes-from-file', { partNumber, fileId }, { timeout: 120000 }),

  /** 客户 Excel 表头 → BOM 模板字段（L2 草稿；确认后才生成导入校验任务） */
  importMap: (tplCode, file) => {
    const fd = new FormData()
    fd.append('file', file)
    return request.post('/ai/imports/map', fd, { params: { tplCode }, timeout: 180000 })
  },

  /** BOM 差异摘要：computed 是代码算的差异（权威），explanation 是 AI 的摘要 */
  diffSummary: (payload) => request.post('/ai/bom/diff-summary', payload, { timeout: 120000 }),

  /** 反查影响解释 */
  /** payload：{ partId } 或 { partNumber } */
  whereUsedExplain: (payload) => request.post('/ai/bom/where-used-explain', payload, { timeout: 120000 }),

  /** 审阅队列（只返回当前用户有资格处理的草稿）；status 缺省 = 待确认 */
  drafts: (status) => request.get('/ai/drafts', { params: { status } }),
  draft: (id) => request.get(`/ai/drafts/${id}`),
  /** 确认并执行。payload 为空 = 按 AI 起草的原样执行 */
  confirmDraft: (id, payload) => request.post(`/ai/drafts/${id}/confirm`, payload ? { payload } : {}),
  rejectDraft: (id, reason) => request.post(`/ai/drafts/${id}/reject`, { reason }),
  /** L3：撤销一次 AI 直接执行（必填理由；执行后又被人改过会被拒） */
  undoDraft: (id, reason) => request.post(`/ai/drafts/${id}/undo`, { reason }),
  /** L3 抽检复核：pass=false 即自动撤销 */
  reviewDraft: (id, pass, comment) => request.post(`/ai/drafts/${id}/review`, { pass, comment }),
  // ---- 变更域 AI（P3 样板）----
  /** 自然语言 → ECR 草稿（L2，确认后才建单） */
  draftEcr: (text, issueIds) => request.post('/ai/changes/ecr-draft', { text, issueIds }, { timeout: 120000 }),
  /** 审批摘要：computed 是代码算的事实（权威），text 是 AI 摘要 */
  changeSummary: (id) => request.post(`/ai/changes/${id}/summary`, {}, { timeout: 120000 }),
  /** 通知单正文：只返回文字（AI 或模板），填进表单由人改完再发布 */
  noticeDraft: (id) => request.post(`/ai/changes/${id}/notice-draft`, {}, { timeout: 120000 }),
  /** 影响分析逐项解释（L0）：seedPartIds 为空 = 取本单已有物料类影响项；每项 path / risks 由代码算 */
  impactExplain: (id, seedPartIds) => request.post(`/ai/changes/${id}/impact-explain`, { seedPartIds: seedPartIds || [] }, { timeout: 180000 }),
  /** 工作台每日简报（L0）：facts 由代码算；同日事实不变复用缓存，refresh=true 强制重写 */
  briefing: (refresh = false) => request.get('/ai/briefing', { params: { refresh }, timeout: 120000 }),

  autonomy: () => request.get('/ai/autonomy'),
  setAutonomy: (opCode, level, reason) => request.put(`/ai/autonomy/${opCode}`, { level, reason }),
  operationShare: (days) => request.get('/ai/stats/operation-share', { params: { days } }),
  /** AI提升效果（docs/21 §3.6，原称"减人指标"）：人工占比按模块 / 按周 + 每类 AI 写操作的升级证据 */
  metrics: (days) => request.get('/ai/metrics', { params: { days } }),
  metricBaselines: () => request.get('/ai/metrics/baselines'),
  /** 记录本底：note 必填（数据来源与用途）；只追加不可改 */
  snapshotBaseline: (days, note) => request.post('/ai/metrics/baselines', { days, note }),
  /** BOM 语义异常提示（L0）：规则 / 统计由代码判，材质与件是否相符由 AI 判；只提示不改 BOM */
  bomAnomalies: (structureId) => request.post(`/ai/bom/structures/${structureId}/anomalies`, {}, { timeout: 120000 }),
  // ---- L1 建议 / L2 起草（V1_39）----
  /** 物料分类建议（L1）：已归类相似件投票 + AI 在现有小类里挑 */
  classifySuggest: (partId) => request.post(`/ai/parts/${partId}/classify-suggest`, {}, { timeout: 120000 }),
  /** 分类树起草（L2）：草稿进审阅队列，确认才建节点、归类物料 */
  classificationTreeDraft: () => request.post('/ai/classifications/tree-draft', {}, { timeout: 180000 }),
  /** 密级建议 / 发放对象建议（L1） */
  securitySuggest: (docId) => request.post(`/ai/docs/${docId}/security-suggest`, {}, { timeout: 120000 }),
  granteeSuggest: (docId) => request.post(`/ai/docs/${docId}/grantee-suggest`, {}),
  /** 导入模板起草（L2）：样例 Excel + 基础模板 */
  importTemplateDraft: (baseTplCode, file, headerRow, name) => {
    const fd = new FormData()
    fd.append('file', file)
    return request.post('/ai/import-templates/draft', fd, { params: { baseTplCode, headerRow, name }, timeout: 180000 })
  },
  /** 角色授权建议（L2 签字位） */
  roleSuggest: (userId, jobText) => request.post(`/ai/users/${userId}/role-suggest`, { jobText }, { timeout: 120000 }),
  /** L1 建议的决定：indices 为选中的候选序号（0 起） */
  adoptSuggestion: (id, indices) => request.post(`/ai/suggestions/${id}/adopt`, { indices }),
  dismissSuggestion: (id, reason) => request.post(`/ai/suggestions/${id}/dismiss`, { reason }),
  /** 集成失败诊断（L0）：归类与重放建议由代码判，AI 写结论 / 原因 / 建议 */
  integrationDiagnose: (logId) => request.post(`/ai/integration/logs/${logId}/diagnose`, null, { timeout: 120000 }),
  /** 近 N 天失败按「系统 × 归类」分组（只统计、不调模型） */
  integrationFailureOverview: (days = 7) => request.get('/ai/integration/failures/overview', { params: { days } }),

  /** API Key：明文 token 只在 issueKey 的响应里出现一次 */
  keys: () => request.get('/ai/keys'),
  keyUserOptions: () => request.get('/ai/keys/users'),
  issueKey: (payload) => request.post('/ai/keys', payload),
  keyLimits: (id, payload) => request.put(`/ai/keys/${id}/limits`, payload),
  revokeKey: (id, reason) => request.post(`/ai/keys/${id}/revoke`, { reason })
}

/* ---------------------------------------------------------------------------
   系统管理：用户 / 组织 / 角色与授权 / 审计（全部要 SYS 域"管理权限"）
   ★ id 一律字符串原样传（雪花 ID，docs/20 坑 11）
   --------------------------------------------------------------------------- */
export const sysApi = {
  users: (params) => request.get('/admin/users', { params }),
  createUser: (payload) => request.post('/admin/users', payload),
  updateUser: (id, payload) => request.put(`/admin/users/${id}`, payload),
  setUserRoles: (id, roleIds) => request.put(`/admin/users/${id}/roles`, { roleIds }),
  resetPassword: (id, newPassword) => request.post(`/admin/users/${id}/reset-password`, { newPassword }),

  orgs: () => request.get('/admin/orgs'),
  createOrg: (payload) => request.post('/admin/orgs', payload),
  updateOrg: (id, payload) => request.put(`/admin/orgs/${id}`, payload),

  roles: () => request.get('/admin/roles'),
  createRole: (payload) => request.post('/admin/roles', payload),
  updateRole: (id, payload) => request.put(`/admin/roles/${id}`, payload),
  setRolePerms: (id, permBits) => request.put(`/admin/roles/${id}/perms`, { permBits }),
  deleteRole: (id) => request.delete(`/admin/roles/${id}`),

  /** 电子签章的「签署位 → 角色」绑定（没有绑定的位谁也签不了） */
  docSignSlotRoles: () => request.get('/admin/doc-sign/slot-roles'),
  saveDocSignSlotRole: (slotCode, roleIds) => request.put(`/admin/doc-sign/slot-roles/${slotCode}`, { roleIds }),

  audit: (params) => request.get('/admin/audit', { params })
}

/* ---------------------------------------------------------------------------
   图文档库（UC-DOC-01/02/03）。文件先上传拿 fileId，再建文档 / 检入
   --------------------------------------------------------------------------- */
export const docApi = {
  page: (params) => request.get('/docs', { params }),
  detail: (id) => request.get(`/docs/${id}`),
  /** 大版本清单（受控发放 / 打印管控选版用）：发放与打印都锁在**版本**上 */
  revisions: (id) => request.get(`/docs/${id}/revisions`),
  create: (payload) => request.post('/docs', payload),
  update: (id, payload) => request.put(`/docs/${id}`, payload),
  remove: (id) => request.delete(`/docs/${id}`),
  checkOut: (id, comment) => request.post(`/docs/${id}/checkout`, { comment }),
  checkIn: (id, fileId, remark) => request.post(`/docs/${id}/checkin`, { fileId, remark }),
  undoCheckOut: (id) => request.post(`/docs/${id}/undo-checkout`),
  changeState: (id, toState, comment) => request.post(`/docs/${id}/state`, { toState, comment }),

  /** 电子签章（UC-DOC-07）：面板 / 签署 / 校验 / 撤销 */
  signatures: (id) => request.get(`/docs/${id}/signatures`),
  sign: (id, slotCode, positionJson) => request.post(`/docs/${id}/signatures`, { slotCode, positionJson }),
  verifySignatures: (id) => request.post(`/docs/${id}/signatures/verify`),
  revokeSignature: (sigId) => request.post(`/docs/signatures/${sigId}/revoke`),
  link: (id, partId, linkType) => request.post(`/docs/${id}/links`, { partId, linkType }),
  /**
   * 一份文档批量关联多个物料。
   *
   * ★ 结果里的 skipped 必须显示给用户：一次勾 40 个、其中 3 个已经关联过，
   *   只回一句"已保存"会让人以为 40 条全生效了。
   */
  linkBatch: (id, partIds, linkType) => request.post(`/docs/${id}/links/batch`, { partIds, linkType }),
  unlink: (linkId) => request.delete(`/docs/links/${linkId}`),
  /** 批量解除，返回实际解除条数（单条失败不回滚整批） */
  unlinkBatch: (linkIds) => request.post('/docs/links/unlink-batch', { linkIds }),
  byPart: (partId) => request.get(`/docs/by-part/${partId}`),

  /** 文档间引用（双向）：outgoing=本图引用了谁，incoming=谁引用了本图 */
  refs: (id) => request.get(`/docs/${id}/refs`),
  addRef: (id, payload) => request.post(`/docs/${id}/refs`, payload),
  removeRef: (refId) => request.delete(`/docs/refs/${refId}`),
  // ---- P1.5 在线预览：先问"能不能预览"，再取内容 ----
  previewInfo: (docId) => request.get(`/docs/${docId}/preview-info`),
  folders: () => request.get('/docs/folders'),
  createFolder: (name, parentId) => request.post('/docs/folders', { name, parentId }),
  renameFolder: (id, name) => request.put(`/docs/folders/${id}`, { name }),

  /**
   * 移动目录（整棵子树跟着走）。
   *
   * ★ 前端<b>不要</b>以为"界面上不让他选自己的子孙"就万事大吉：那只是防手滑。
   *   防环的真正位置在服务端（写侧实时递归），这里只是把大多数误操作提前挡掉。
   */
  moveFolder: (id, parentId) => request.post(`/docs/folders/${id}/move`, { parentId }),

  /** 删除目录：有子目录或有文档时服务端会拒 —— 刻意不做级联删文档 */
  deleteFolder: (id) => request.delete(`/docs/folders/${id}`),
  recognize: (fileId) => request.post('/docs/recognize', { fileId }),
  /** 带进度的上传：onProgress(0~100)。大图纸要让人看到在动，否则会被当成卡死重复点 */
  upload: (file, onProgress) => {
    const fd = new FormData()
    fd.append('file', file)
    return request.post('/files/upload', fd, {
      timeout: 600000,
      onUploadProgress: (e) => onProgress && e.total && onProgress(Math.round((e.loaded * 100) / e.total))
    })
  }
}

/**
 * 变更域（UC-CHG-01 问题 / UC-CHG-02 评估 / UC-CHG-03 锁 / UC-CHG-04 执行 / UC-CHG-05 验证）。
 *
 * ★ 审批动作只有一个 transition(action) —— 动作名不是前端写死的按钮，
 *   而是向后端 `/changes/actions` 问来的（可配置审批链：加一级会签只改字典）。
 *
 * ★ 执行与验证**不在** transition 里：它们要在同一个事务里改 N 个对象，
 *   失败要整体回滚，所以各自是一个端点。前端按动作码路由过去 ——
 *   按钮的**来源**仍然是 /actions，只有"点下去打哪个端点"是按码分的。
 */
export const changeApi = {
  issues: (params) => request.get('/changes/issues', { params }),
  createIssue: (payload) => request.post('/changes/issues', payload),
  /**
   * 变更问题的证据附件（UC-CHG-01 AC-2）。
   *
   * ★ 必须"先传文件、再挂附件"两步：上传接口只认字节，不知道这份文件属于谁；
   *   挂载时才判"这个问题你能不能看"。合成一步会让上传成为匿名写入口。
   * ★ 附件没有自己的权限，继承问题的可见性（后端 requireVisibleIssue）。
   */
  issueAttachments: (issueId) => request.get(`/changes/issues/${issueId}/attachments`),
  addIssueAttachment: (issueId, payload) => request.post(`/changes/issues/${issueId}/attachments`, payload),
  removeIssueAttachment: (issueId, attachmentId) =>
    request.delete(`/changes/issues/${issueId}/attachments/${attachmentId}`),
  page: (params) => request.get('/changes', { params }),
  createEcr: (payload) => request.post('/changes/ecr', payload),
  detail: (id) => request.get(`/changes/${id}`),
  /** 反查影响项候选（不落库）：机器算、人勾选 */
  suggest: (id, seedPartIds) => request.post(`/changes/${id}/affected/suggest`, { seedPartIds }),
  addAffected: (id, items) => request.post(`/changes/${id}/affected`, { items }),
  /** 影响分析（代码算，不依赖 AI 开关）；seedPartIds 不传 = 取本单已有的物料类影响项 */
  impact: (id, seedPartIds) =>
    request.get(`/changes/${id}/impact`, { params: { seedPartIds: seedPartIds?.length ? seedPartIds.join(',') : undefined } }),
  /** 导出 xlsx（必须 responseType:'blob'，见 bomApi.exportStructure 的注释） */
  impactExport: (id, seedPartIds) =>
    request.get(`/changes/${id}/impact/export`, {
      params: { seedPartIds: seedPartIds?.length ? seedPartIds.join(',') : undefined },
      responseType: 'blob'
    }),
  removeAffected: (id, itemId) => request.delete(`/changes/${id}/affected/${itemId}`),
  /** 标记"内容已改完"：只是说改完了，把 A 变成 B 是 execute 的事 */
  markDone: (id, itemId) => request.post(`/changes/${id}/affected/${itemId}/done`, {}),
  transition: (id, action, comment) => request.post(`/changes/${id}/transition`, { action, comment }),
  /** 当前用户在某状态下能点哪些动作 */
  actions: (stateCode) => request.get('/changes/actions', { params: { stateCode } }),

  /**
   * 处置策略清单：字典里的码 + 代码里谁实现了它 + 缺口。
   *
   * ★ 两份清单不一致时系统不报错，要等执行到那一项才炸 —— 所以必须并排看。
   */
  strategies: () => request.get('/changes/strategies'),

  // ---- UC-CHG-03 业务锁 ----
  lock: (id) => request.post(`/changes/${id}/lock`, {}),
  unlock: (id) => request.post(`/changes/${id}/unlock`, {}),
  /** 这个对象正被哪些未关闭的变更单动（"正在 ECO-xxx 变更中"） */
  locks: (targetType, targetId) => request.get('/changes/locks', { params: { targetType, targetId } }),

  // ---- UC-CHG-04 执行 / UC-CHG-05 验证 ----
  execute: (id) => request.post(`/changes/${id}/execute`, {}),
  verify: (id, pass, comment) => request.post(`/changes/${id}/verify`, { pass, comment }),
  /** 这个对象被变号替代成了什么（查旧件时给"已被 XXXX 替代"） */
  replacement: (targetType, targetId) => request.get('/changes/replacement', { params: { targetType, targetId } }),

  // ---- UC-CHG-05 AC-5 紧急快车道（能力 CHANGE_EMERGENCY 默认关闭） ----
  /** ECR 跳过评审直接生成 ECO，并在 ECO 上记补签欠账；理由必填 */
  emergency: (id, reason) => request.post(`/changes/${id}/emergency`, { reason }),
  /** 事后补签（不改状态）；补签人不能是批准快车道的人 */
  countersign: (id, pass, comment) => request.post(`/changes/${id}/countersign`, { pass, comment }),
  pendingCountersign: () => request.get('/changes/countersign/pending'),

  // ---- UC-CHG-04 AC-5 执行日志 ----
  /**
   * 这张单的完整操作链（时间正序，不分页）。
   *
   * ★ 正序不是随手选的：这是一条<b>流程</b>，读它是为了回答「它是怎么走到现在这个状态的」。
   *   倒序适合"最近发生了什么"，但那个问题属于首页简报，不属于这张单的档案页。
   */
  logs: (id) => request.get(`/changes/${id}/logs`),

  /** 跨单检索：按单号 / 动作 / 操作人 / 日期范围 */
  pageLogs: (params) => request.get('/change-logs', { params })
}

/**
 * 变更通知单（UC-CHG-06）。
 *
 * ★ 签收挂在**回执**上（recipients/{rid}/ack），不挂在通知单上：一张单有多个收件人，
 *   "签收这张单"说不清是谁签的。是不是你的回执由后端判，按钮显隐只是体验。
 */
export const noticeApi = {
  ofChange: (changeId) => request.get(`/changes/${changeId}/notices`),
  create: (changeId, payload) => request.post(`/changes/${changeId}/notices`, payload),
  get: (id) => request.get(`/change-notices/${id}`),
  issue: (id) => request.post(`/change-notices/${id}/issue`, {}),
  unacked: (id) => request.get(`/change-notices/${id}/unacked`),
  mine: () => request.get('/change-notices/mine'),
  read: (rid) => request.post(`/change-notices/recipients/${rid}/read`, {}),
  ack: (rid) => request.post(`/change-notices/recipients/${rid}/ack`, {}),
  /** 带 changeId 时返回每个组针对该单的解析结果（会通知到谁、为什么） */
  groups: (changeId) => request.get('/notify-groups', { params: { changeId } }),

  // ---- 通知组维护（P3）----
  /**
   * 维护端清单：**含已停用**，带静态成员原始行。
   *
   * ★ 和 groups() 是两个端点，不要合并：groups() 回答"签发时能选哪些组"，
   *   这里回答"这些组怎么配的"。合并就要靠参数区分语义，一旦用错，
   *   编辑页会把"解析结果"当成"配置"回存 —— 规则就被固化成名单了。
   *
   * @param previewChangeId 非空时给出试解析结果（这个组对这张单会通知谁、为什么）
   */
  adminGroups: (previewChangeId) =>
    request.get('/notify-groups/admin', { params: { previewChangeId } }),

  /** 新建（无 id）/ 修改（有 id）。members 整份替换 */
  saveGroup: (payload) => request.post('/notify-groups', payload),

  /** 启停。停用后不能用于签发 —— 这是个有后果的开关 */
  setGroupEnabled: (id, value) => request.put(`/notify-groups/${id}/enabled`, null, { params: { value } }),

  deleteGroup: (id) => request.delete(`/notify-groups/${id}`)
}

/* ---------------------------------------------------------------------------
   工艺域（docs/31）：工艺路线 → 工序 → 工步，PBOM 行挂工序；EBOM → PBOM 转换
   ---------------------------------------------------------------------------
   ★★ 路径参数是 **routeCode 不是 id**：路线编码在客户现场是人会说出口的东西
      （"R2026100001 那条线"），排障时可以直接从对话里抄。后端同理（见
      ProcessRouteController 类注释），前端不要"顺手"把它换成内部 id。

   ★ 转换必须走 preview → apply 两步，**不能合并成一个带 dryRun 的接口**：
      一个接口两种行为时，很容易在"用户点了保存"的分支里误把 dryRun 传成
      false，于是预览按钮变成落库按钮。分开之后落库只能被显式调用。

   ★ apply 要**回传整行**而不是只回传候选编号：只回编号意味着服务端要用
      当时的规则重算一遍，而规则是数据 —— 从预览到确认之间工艺主管完全可能
      改了一条损耗率，于是"你确认的 3%"和"实际写进去的 5%"不是同一个东西，
      且没人查得出来。
   --------------------------------------------------------------------------- */
export const processApi = {
  // ---- 路线 ----
  page: (params) => request.get('/process/routes', { params }),
  detail: (routeCode) => request.get(`/process/routes/${routeCode}`),
  create: (payload) => request.post('/process/routes', payload),
  update: (routeCode, payload) => request.put(`/process/routes/${routeCode}`, payload),
  remove: (routeCode) => request.delete(`/process/routes/${routeCode}`),

  /**
   * 状态流转。toState 是**状态编码**，不是动作名 ——
   * 可走的路径由生命周期模板 3003 的数据决定，写死端点等于把状态机搬进前端。
   */
  transition: (routeCode, toState) =>
    request.post(`/process/routes/${routeCode}/transition`, null, { params: { toState } }),
  /** 可流转目标（按钮来源，不写死在前端） */
  transitions: (stateCode) => request.get('/process/routes/transitions', { params: { stateCode } }),
  /** 新建路线时的版本下拉（只回已发布版本：工艺策划的依据是定稿图纸） */
  revisionOptions: (keyword, limit = 20) =>
    request.get('/process/routes/revision-options', { params: { keyword, limit } }),

  // ---- 工序 ----
  addOperation: (routeCode, payload) => request.post(`/process/routes/${routeCode}/operations`, payload),
  /** 从标准工序库插入（值拷贝；opNo 不传则自动分配为当前最大号 + 10） */
  addOperationFromStd: (routeCode, stdOpId, opNo) =>
    request.post(`/process/routes/${routeCode}/operations/from-std`, null, { params: { stdOpId, opNo } }),
  updateOperation: (routeCode, operationId, payload) =>
    request.put(`/process/routes/${routeCode}/operations/${operationId}`, payload),
  deleteOperation: (routeCode, operationId) =>
    request.delete(`/process/routes/${routeCode}/operations/${operationId}`),

  // ---- 工步 ----
  addStep: (routeCode, operationId, payload) =>
    request.post(`/process/routes/${routeCode}/operations/${operationId}/steps`, payload),
  updateStep: (routeCode, stepId, payload) =>
    request.put(`/process/routes/${routeCode}/steps/${stepId}`, payload),
  deleteStep: (routeCode, stepId) =>
    request.delete(`/process/routes/${routeCode}/steps/${stepId}`),

  // ---- PBOM 行（★ 挂工序，不挂父件）----
  lines: (routeCode) => request.get(`/process/routes/${routeCode}/lines`),
  addLine: (routeCode, payload) => request.post(`/process/routes/${routeCode}/lines`, payload),
  updateLine: (routeCode, lineId, payload) =>
    request.put(`/process/routes/${routeCode}/lines/${lineId}`, payload),
  deleteLine: (routeCode, lineId) => request.delete(`/process/routes/${routeCode}/lines/${lineId}`),

  // ---- 转换（UC-PR-05）----
  rules: () => request.get('/process/transform/rules'),
  toggleRule: (ruleCode, enabled) =>
    request.post(`/process/transform/rules/${ruleCode}/toggle`, null, { params: { enabled } }),
  preview: (routeCode, structureId) =>
    request.get('/process/transform/preview', { params: { routeCode, structureId } }),
  apply: (routeCode, cmd) => request.post('/process/transform/apply', cmd, { params: { routeCode } }),
  diff: (routeCode, structureId) =>
    request.get('/process/transform/diff', { params: { routeCode, structureId } })
}

/* ---------------------------------------------------------------------------
   多站点 / 多产线 MBOM 变体（docs/32 · §2.4）
   ---------------------------------------------------------------------------
   ★ 变体身份 = 父件版本 × 视图 × 站点 × 产线，落在 bom_structure 的唯一键上，
     所以「同一个版本能不能再建一个站点的 MBOM」由数据库回答。
   ★ resolve 是核心：调用方只说"我是 A 厂 2 线"，系统按
     「产线级 > 站点级 > 通用」回退，并回 reason 说明为什么给这一棵。
   --------------------------------------------------------------------------- */
export const mbomApi = {
  /** 变体清单。partRevisionId 为空 = 跨版本看全厂 MBOM */
  list: (params) => request.get('/mbom/variants', { params }),

  /** 站点 / 产线主数据（新建变体的下拉源） */
  sites: (onlyEnabled = true) =>
    request.get('/mbom/variants/sites', { params: { onlyEnabled } }),

  /** 解析：这个上下文该用哪一棵 MBOM */
  resolve: (params) => request.get('/mbom/variants/resolve', { params }),

  /** 从源结构派生出新变体 */
  derive: (payload) => request.post('/mbom/variants', payload),

  /** 两个变体的差异（按物料聚合） */
  compare: (fromStructureId, toStructureId) =>
    request.get('/mbom/variants/compare', { params: { fromStructureId, toStructureId } })
}

/* ---------------------------------------------------------------------------
   引用位与外部状态（P1.5）
   ---------------------------------------------------------------------------
   ★ 外部引用**不落业务表的列** —— 工艺路线、项目任务、质量单都挂在
     sys_object_ref 上，靠 sys_ref_domain 登记"这个域能被谁引用"。
     所以"接一个新系统"是插一行域，不是加一列、不是发一次版。
     前端因此**不能**把 refType 写成下拉框枚举：它来自域自己的 refTypesJson，
     固化一份前端认识的清单，客户加一种类型那天它就静默地变成错的。
   --------------------------------------------------------------------------- */
export const refApi = {
  domains: (onlyAvailable = false) =>
    request.get('/refs/domains', { params: { onlyAvailable } }),
  saveDomain: (payload) => request.post('/refs/domains', payload),
  setDomainEnabled: (id, enabled) =>
    request.post(`/refs/domains/${id}/enabled`, null, { params: { enabled } }),
  removeDomain: (id) => request.delete(`/refs/domains/${id}`),

  listByOwner: (ownerType, ownerId) =>
    request.get('/refs/objects', { params: { ownerType, ownerId } }),
  saveRef: (payload) => request.post('/refs/objects', payload),
  updateRef: (id, payload) => request.put(`/refs/objects/${id}`, payload),
  removeRef: (id) => request.delete(`/refs/objects/${id}`),
  /** 引用巡检（UC-EXT-03 AC-8）：立即巡检 / 失效清单 */
  inspect: () => request.post('/refs/inspect'),
  staleRefs: () => request.get('/refs/objects/stale'),
  whereUsed: (domainCode, refCode) =>
    request.get('/refs/objects/where-used', { params: { domainCode, refCode } }),

  extStates: (ownerType, ownerId) =>
    request.get('/refs/ext-states', { params: { ownerType, ownerId } }),
  saveExtState: (payload) => request.post('/refs/ext-states', payload),
  removeExtState: (id) => request.delete(`/refs/ext-states/${id}`)
}

/* ---------------------------------------------------------------------------
   密级与水印（P1.5）
   ---------------------------------------------------------------------------
   ★ 密级比较只比 rank，不比字典编码的字符串顺序：
     今天 PUBLIC < INTERNAL < SECRET 恰好按字母序成立，明天客户插一个密级
     在中间，靠字符串比较的实现会在那一天静默失效 —— 而失效形态是"该拦的没拦住"。
     rank 由后端 SecurityLevelVO 给出，前端不要自己排序也不要自己比大小。
   --------------------------------------------------------------------------- */
export const securityApi = {
  levels: () => request.get('/security/levels'),
  mine: () => request.get('/security/me'),
  ofDoc: (docId) => request.get(`/security/docs/${docId}`),
  /** 降密必须带 reason；不带会被后端以 40010 拒绝 */
  setLevel: (docId, level, reason) =>
    request.put(`/security/docs/${docId}`, null, { params: { level, reason } })
}

/* ---------------------------------------------------------------------------
   产品与物料分类（P2+）
   ---------------------------------------------------------------------------
   ★ 分类树的 id / parentId 一律按字符串处理（docs/20 坑 11：前端绝不能 Number() 一个雪花 id）。
     树本身由前端用 parentId 组装 —— 后端返回的是扁平列表，
     因为"树怎么展开"是视图的事，不该让后端为两种 UI 返回两种结构。
   ★ 移动 = 改 parentId：防环与子树路径重写都在后端，前端不要自己剪枝判断能不能拖。
   --------------------------------------------------------------------------- */
export const classificationApi = {
  tree: () => request.get('/classifications'),
  get: (id) => request.get(`/classifications/${id}`),
  save: (payload) => request.post('/classifications', payload),
  update: (id, payload) => request.put(`/classifications/${id}`, payload),
  remove: (id) => request.delete(`/classifications/${id}`),
  /** 覆盖语义：传进去的 partIds 即"这批物料归到这个分类" */
  assign: (id, partIds) => request.post(`/classifications/${id}/parts`, { partIds }),
  partsUnder: (id) => request.get(`/classifications/${id}/parts`)
}

/* ---------------------------------------------------------------------------
   物料使用统计（P2+）
   ---------------------------------------------------------------------------
   ★★ stale 与 generalReason 必须展示：统计天然滞后于 BOM，
     只给数字不给"还算不算数"，用户会把过期统计当成事实去决定"这个件能不能停用"。
   --------------------------------------------------------------------------- */
export const usageApi = {
  stat: (partId) => request.get(`/usage-stats/parts/${partId}`),
  top: ({ limit = 20, onlyGeneral = false } = {}) =>
    request.get('/usage-stats/top', { params: { limit, onlyGeneral } }),
  threshold: () => request.get('/usage-stats/threshold'),
  rebuild: (payload) => request.post('/usage-stats/rebuild', payload)
}

/* ---------------------------------------------------------------------------
   受控发放（P2+）
   ---------------------------------------------------------------------------
   ★ 签收是**本人**的动作，不用"改文档"权限 —— 车间工人要能签收他收到的图纸。
     是不是他的副本由服务端判定，前端只是把按钮显示出来。
   ★ EMAIL/OA 渠道必须有 NOTIFY_CHANNEL 插件，否则后端 40025；
     这个判断也在后端（插件是否真的可用，前端无从得知）。
   --------------------------------------------------------------------------- */
export const distributionApi = {
  create: (payload) => request.post('/distributions', payload),
  issue: (id) => request.post(`/distributions/${id}/issue`),
  close: (id) => request.post(`/distributions/${id}/close`),
  cancel: (id) => request.post(`/distributions/${id}/cancel`),
  ack: (targetId) => request.post(`/distributions/targets/${targetId}/ack`),
  /** 回收必须带 reason：没理由的回收在台账上无法解释 */
  recall: (targetId, reason) =>
    request.post(`/distributions/targets/${targetId}/recall`, null, { params: { reason } }),
  get: (id) => request.get(`/distributions/${id}`),
  list: (params) => request.get('/distributions', { params }),
  myPending: () => request.get('/distributions/my-pending'),
  /** 未签收清单（催签用） */
  unacked: (id) => request.get(`/distributions/${id}/unacked`),
  /** 策略驱动的自动发放；没命中策略时 data 为 null（≠ 命中了但一个对象都没有） */
  auto: (docRevisionId, changeId) =>
    request.post('/distributions/auto', null, { params: { docRevisionId, changeId } })
}

/* ---------------------------------------------------------------------------
   打印管控（P2+）
   ---------------------------------------------------------------------------
   ★ 管的是**份数与审批**，不是"能不能发起"：车间打印图纸是正常工作，
     把它并进写权限，结果只有两条 —— 放开写权限（管控形同虚设）或车间打不了图纸。
   ★ maxCopies / remainingCopies 由后端按策略快照算出，前端不要自己减：
     策略改了之后前端自己算的那份就是错的，而错的方向是"多打了没人知道"。
   --------------------------------------------------------------------------- */
export const printApi = {
  apply: (payload) => request.post('/print-requests', payload),
  approve: (id) => request.post(`/print-requests/${id}/approve`),
  reject: (id) => request.post(`/print-requests/${id}/reject`),
  /** 登记实际打印份数：累加，不是覆盖 */
  register: (id, copies) => request.post(`/print-requests/${id}/register`, null, { params: { copies } }),
  cancel: (id) => request.post(`/print-requests/${id}/cancel`),
  get: (id) => request.get(`/print-requests/${id}`),
  list: (params) => request.get('/print-requests', { params }),
  mine: () => request.get('/print-requests/mine'),
  /** 生成打印件（带水印 PDF）；只有审批通过的申请才产得出 */
  render: (id) => request.post(`/print-requests/${id}/render`),
  /** 已生成过的打印件（不重新渲染） */
  fileOf: (id) => request.get(`/print-requests/${id}/file`)
}

/* ---------------------------------------------------------------------------
   替代料管理（P2+，管理面）
   ---------------------------------------------------------------------------
   ★★ candidates 与 list 的区别是"能不能用"，这个判断由服务端下：
     单向替代（SUBSTITUTE/UPGRADE）反着用会把已停产的旧料领回产线。
     前端不要拿两个 id 的大小猜方向 —— 那个猜测是随机的。
   ★ 停用 ≠ 删除：停用后 list 里还在（当量要留着），candidates 里消失。
   --------------------------------------------------------------------------- */
export const alternateApi = {
  list: (partId) => request.get(`/alternates/parts/${partId}`),
  candidates: (partId) => request.get(`/alternates/parts/${partId}/candidates`),
  save: (payload) => request.post('/alternates', payload),
  remove: (id) => request.delete(`/alternates/${id}`),
  setEnabled: (id, enabled) =>
    request.post(`/alternates/${id}/enabled`, null, { params: { enabled } })
}

/**
 * 企业报表 / 看板（只读）。kind：PART / DOC / BOM / CHANGE；params：{ from, to, orgId }，期间含两端。
 * ★ 数值型 Long 按字符串下发，画图前要 Number()（只用于展示，不是 id）
 */
export const reportApi = {
  dashboard: (params) => request.get('/reports/dashboard', { params }),
  orgs: () => request.get('/reports/orgs'),
  report: (kind, params) => request.get(`/reports/${kind}`, { params }),
  exportXlsx: (kind, params) => request.get(`/reports/${kind}/export`, { params, responseType: 'blob' })
}

/**
 * 临时任务。动作按钮以详情的 actions 为准（后端按当前用户算），前端不重算权限。
 * ★ id 字符串原样传（雪花 ID，docs/20 坑 11）
 */
export const taskApi = {
  page: (params) => request.get('/tasks', { params }),
  summary: () => request.get('/tasks/summary'),
  assignees: (keyword) => request.get('/tasks/assignees', { params: { keyword } }),
  detail: (id) => request.get(`/tasks/${id}`),
  create: (payload) => request.post('/tasks', payload),
  update: (id, payload) => request.put(`/tasks/${id}`, payload),
  claim: (id) => request.post(`/tasks/${id}/claim`),
  start: (id) => request.post(`/tasks/${id}/start`),
  transfer: (id, toUserId, comment) => request.post(`/tasks/${id}/transfer`, { toUserId, comment }),
  done: (id, resultNote) => request.post(`/tasks/${id}/done`, { resultNote }),
  cancel: (id, comment) => request.post(`/tasks/${id}/cancel`, { comment }),
  reopen: (id, comment) => request.post(`/tasks/${id}/reopen`, { comment })
}

/**
 * 站点 / 产线主数据（{@code /api/md/prod-sites}）—— 多站点 MBOM 变体的两个维度。
 *
 * ★ 为什么单独一组而不是塞进 metaApi：它是<b>可写的业务主数据</b>，
 *   有启用/停用、有引用计数、删除会被拦——跟"字典/单位"那种静态枚举不是一回事。
 *   混在一起，将来给主数据加权限位时就得连枚举一起授，授权粒度会失控。
 */
export const prodSiteApi = {
  /** 树形清单：站点为顶层，其下挂产线；节点带 usageCount（被引用次数） */
  tree: (onlyEnabled = false) => request.get('/md/prod-sites', { params: { onlyEnabled } }),
  create: (payload) => request.post('/md/prod-sites', payload),
  update: (id, payload) => request.put(`/md/prod-sites/${id}`, payload),
  toggle: (id, enabled) => request.post(`/md/prod-sites/${id}/toggle`, null, { params: { enabled } }),
  remove: (id) => request.delete(`/md/prod-sites/${id}`)
}

/**
 * 标准工序库（{@code /api/md/std-operations}）—— 可复用的工序模板。
 *
 * ★ 插入路线是**值拷贝**不是引用：拷出去的工序与模板从此无关
 *   （工艺文件不随模板漂移）；追溯看工序 remark 的"来自标准工序 GX-XXX"前缀。
 * ★ opTypeLabel 由后端从字典带出 —— 工序类型是客户业务词汇（可加"喷丸/探伤"），
 *   前端不维护镜像。
 */
export const stdOperationApi = {
  page: (params) => request.get('/md/std-operations', { params }),
  /** 不分页清单（"从标准工序库插入"下拉用，后端限 200 条） */
  all: (params) => request.get('/md/std-operations/all', { params }),
  create: (payload) => request.post('/md/std-operations', payload),
  update: (id, payload) => request.put(`/md/std-operations/${id}`, payload),
  remove: (id) => request.delete(`/md/std-operations/${id}`)
}

/**
 * 模型配置（{@code /api/admin/llm-settings}）。
 *
 * ★ 密钥是**只进不出**的：只有 save 能带 secretValue，读回来永远只有
 *   secretConfigured + secretHint（末四位）。前端也不要在 localStorage 里留一份，
 *   那等于把"页面能改"升级成"浏览器里存着明文"。
 */
export const llmSettingsApi = {
  /** 全部模型登记 + 主密钥是否可用 + 月度上限 */
  settings: () => request.get('/admin/llm-settings'),

  /** 本月用量：调用数 / token / 花费 / 按模型分组 */
  usage: () => request.get('/admin/llm-settings/usage'),

  /** 保存白名单字段（baseUrl/model/maxTokens/单价）+ 密钥来源与值 */
  save: (pluginCode, payload) => request.put(`/admin/llm-settings/models/${pluginCode}`, payload),

  /** 连通性自检：真发一次最小请求，回延迟与模型回显名 */
  test: (pluginCode) => request.post(`/admin/llm-settings/models/${pluginCode}/test`, null, { timeout: 120000 }),

  /** 删除库里存的密钥（回到"没配密钥"）。env: 来源不可用这个 */
  clearSecret: (pluginCode) => request.delete(`/admin/llm-settings/models/${pluginCode}/secret`),

  /** 改月度预算上限；null = 不设上限 */
  saveBudget: (limitCny) => request.put('/admin/llm-settings/budget', { limitCny })
}

// Ids are strings throughout: JavaScript cannot hold 64-bit integers.

/** Part applications and duplicate rules. */
export const partApplicationApi = {
  page: (params) => request.get('/part-applications', { params }),
  detail: (id) => request.get(`/part-applications/${id}`),
  save: (id, payload) => (id ? request.put(`/part-applications/${id}`, payload) : request.post('/part-applications', payload)),
  /** action: submit / cancel / approve / reject */
  act: (id, action, comment) => request.post(`/part-applications/${id}/${action}`, { comment })
}

export const dupRuleApi = {
  list: () => request.get('/dup-rules'),
  save: (id, payload) => (id ? request.put(`/dup-rules/${id}`, payload) : request.post('/dup-rules', payload)),
  remove: (id) => request.delete(`/dup-rules/${id}`),
  check: (payload) => request.post('/dup-rules/check', payload),
  scan: () => request.get('/dup-rules/scan', { timeout: 120000 })
}

export const workbenchApi = {
  mine: () => request.get('/workbench')
}

export const docSearchApi = {
  search: (params) => request.get('/doc-search', { params }),
  status: () => request.get('/doc-search/status'),
  rebuild: () => request.post('/doc-search/rebuild')
}

/** Recycle bin of documents and folders, and permissions of folders. */
export const docFolderApi = {
  recycle: () => request.get('/docs/recycle'),
  restoreDoc: (id) => request.post(`/docs/recycle/docs/${id}/restore`),
  restoreFolder: (id) => request.post(`/docs/recycle/folders/${id}/restore`),
  moveDoc: (id, folderId) => request.put(`/docs/${id}/folder`, { folderId }),
  acl: (id) => request.get(`/docs/folders/${id}/acl`),
  saveAcl: (id, grants) => request.put(`/docs/folders/${id}/acl`, { grants }),
  grantees: (id) => request.get(`/docs/folders/${id}/grantees`)
}

/** Baselines named by a change, comparison export, impact graph and print layouts. */
export const changeExtraApi = {
  baselines: (id) => request.get(`/changes/${id}/baselines`),
  addBaseline: (id, payload) => request.post(`/changes/${id}/baselines`, payload),
  removeBaseline: (id, refId) => request.delete(`/changes/${id}/baselines/${refId}`),
  changesOfBaseline: (id) => request.get(`/bom/baselines/${id}/changes`),
  exportDiff: (fromId, toId) => request.get('/bom/baselines/compare/export', { params: { fromId, toId }, responseType: 'blob' }),
  graph: (id, seedPartIds) =>
    request.get(`/changes/${id}/impact/graph`, { params: { seedPartIds: seedPartIds?.length ? seedPartIds.join(',') : undefined } }),
  printTemplates: (bizType, all) => request.get('/print-templates', { params: { bizType, all } }),
  savePrintTemplate: (id, payload) => (id ? request.put(`/print-templates/${id}`, payload) : request.post('/print-templates', payload)),
  removePrintTemplate: (id) => request.delete(`/print-templates/${id}`)
}

export const processCardApi = {
  page: (params) => request.get('/process/cards', { params }),
  generate: (payload) => request.post('/process/cards', payload),
  detail: (id) => request.get(`/process/cards/${id}`),
  remove: (id) => request.delete(`/process/cards/${id}`),
  /** action: submit / approve / reject / obsolete */
  act: (id, action, comment) => request.post(`/process/cards/${id}/${action}`, { comment }),
  issue: (id, payload) => request.post(`/process/cards/${id}/issues`, payload),
  ack: (issueId) => request.post(`/process/cards/issues/${issueId}/ack`),
  recall: (issueId) => request.post(`/process/cards/issues/${issueId}/recall`),
  templates: (all) => request.get('/process/cards/templates', { params: { all } }),
  saveTemplate: (id, payload) => (id ? request.put(`/process/cards/templates/${id}`, payload) : request.post('/process/cards/templates', payload)),
  removeTemplate: (id) => request.delete(`/process/cards/templates/${id}`)
}

export const processResourceApi = {
  page: (params) => request.get('/process/resources', { params }),
  save: (id, payload) => (id ? request.put(`/process/resources/${id}`, payload) : request.post('/process/resources', payload)),
  remove: (id) => request.delete(`/process/resources/${id}`),
  usage: (id) => request.get(`/process/resources/${id}/usage`),
  ofRoute: (routeId) => request.get(`/process/resources/of-route/${routeId}`),
  bind: (operationId, payload) => request.post(`/process/resources/of-operation/${operationId}`, payload),
  unbind: (linkId) => request.delete(`/process/resources/links/${linkId}`),
  formulas: () => request.get('/process/resources/formulas'),
  saveFormula: (id, payload) => (id ? request.put(`/process/resources/formulas/${id}`, payload) : request.post('/process/resources/formulas', payload)),
  removeFormula: (id) => request.delete(`/process/resources/formulas/${id}`),
  calculate: (id, values) => request.post(`/process/resources/formulas/${id}/calculate`, values)
}

export const qualityApi = {
  page: (params) => request.get('/quality/issues', { params }),
  summary: () => request.get('/quality/summary'),
  detail: (id) => request.get(`/quality/issues/${id}`),
  save: (id, payload) => (id ? request.put(`/quality/issues/${id}`, payload) : request.post('/quality/issues', payload)),
  transition: (id, action, text) => request.post(`/quality/issues/${id}/transition`, { action, text }),
  requestChange: (id) => request.post(`/quality/issues/${id}/change`),
  inspections: (params) => request.get('/quality/inspections', { params }),
  saveInspection: (id, payload) => (id ? request.put(`/quality/inspections/${id}`, payload) : request.post('/quality/inspections', payload)),
  removeInspection: (id) => request.delete(`/quality/inspections/${id}`),
  trace: (partId) => request.get(`/quality/trace/${partId}`)
}

export const projectApi = {
  page: (params) => request.get('/projects', { params }),
  detail: (id) => request.get(`/projects/${id}`),
  save: (id, payload) => (id ? request.put(`/projects/${id}`, payload) : request.post('/projects', payload)),
  remove: (id) => request.delete(`/projects/${id}`),
  setMembers: (id, members) => request.put(`/projects/${id}/members`, { members }),
  transition: (id, action, reason) => request.post(`/projects/${id}/transition`, { action, reason }),
  tasks: (id) => request.get(`/projects/${id}/tasks`),
  saveTask: (id, taskId, payload) =>
    taskId ? request.put(`/projects/${id}/tasks/${taskId}`, payload) : request.post(`/projects/${id}/tasks`, payload),
  removeTask: (id, taskId) => request.delete(`/projects/${id}/tasks/${taskId}`),
  setPredecessors: (id, taskId, predecessors) => request.put(`/projects/${id}/tasks/${taskId}/predecessors`, { predecessors }),
  reschedule: (id) => request.post(`/projects/${id}/reschedule`),
  report: (taskId, payload) => request.post(`/projects/tasks/${taskId}/report`, payload),
  deliverables: (id) => request.get(`/projects/${id}/deliverables`),
  saveDeliverable: (id, deliverableId, payload) =>
    deliverableId ? request.put(`/projects/${id}/deliverables/${deliverableId}`, payload) : request.post(`/projects/${id}/deliverables`, payload),
  removeDeliverable: (id, deliverableId) => request.delete(`/projects/${id}/deliverables/${deliverableId}`),
  submitDeliverable: (deliverableId, payload) => request.post(`/projects/deliverables/${deliverableId}/submit`, payload),
  reviewDeliverable: (deliverableId, approve, comment) => request.post(`/projects/deliverables/${deliverableId}/review`, { approve, comment }),
  timesheets: (params) => request.get('/projects/timesheets', { params }),
  book: (payload) => request.post('/projects/timesheets', payload),
  submitHours: (from, to) => request.post('/projects/timesheets/submit', { from, to }),
  reviewHours: (ids, approve, comment) => request.post('/projects/timesheets/review', { ids, approve, comment })
}

export const configuratorApi = {
  page: (params) => request.get('/configurator/items', { params }),
  detail: (id) => request.get(`/configurator/items/${id}`),
  save: (id, payload) => (id ? request.put(`/configurator/items/${id}`, payload) : request.post('/configurator/items', payload)),
  remove: (id) => request.delete(`/configurator/items/${id}`),
  saveVariable: (id, variableId, payload) =>
    variableId ? request.put(`/configurator/items/${id}/variables/${variableId}`, payload) : request.post(`/configurator/items/${id}/variables`, payload),
  removeVariable: (id, variableId) => request.delete(`/configurator/items/${id}/variables/${variableId}`),
  saveRule: (id, ruleId, payload) =>
    ruleId ? request.put(`/configurator/items/${id}/rules/${ruleId}`, payload) : request.post(`/configurator/items/${id}/rules`, payload),
  removeRule: (id, ruleId) => request.delete(`/configurator/items/${id}/rules/${ruleId}`),
  check: (id) => request.get(`/configurator/items/${id}/check`),
  evaluate: (id, selection) => request.post(`/configurator/items/${id}/evaluate`, selection),
  createInstance: (id, payload) => request.post(`/configurator/items/${id}/instances`, payload),
  instances: (params) => request.get('/configurator/instances', { params }),
  instance: (id) => request.get(`/configurator/instances/${id}`),
  removeInstance: (id) => request.delete(`/configurator/instances/${id}`),
  exportInstance: (id) => request.get(`/configurator/instances/${id}/export`, { responseType: 'blob' })
}
