# 架构与接口总览

## 1. 定位

面向离散制造的产品生命周期管理（PLM），覆盖物料、BOM、工程变更、工艺、文档五域。
AI 是系统的一部分而不是外挂：检索、起草、校验、解释走模型；写操作按自治等级分级，
发布 / 变更批准 / 权限变更这类签字位保留人工动作。

## 2. 模块结构

```
plm-common/   通用模型、响应体、异常、工具
plm-core/     领域实体、Mapper、服务、SPI、任务、安全（权限/ACL/密钥）
plm-web/      控制器、配置、启动入口 —— 产物 plm-web/target/ai-plm.jar
plm-ui/       Vue 3 + Element Plus；路由与侧栏由 src/modules/registry.js 派生
sql/          Flyway 迁移；V1_68__public_baseline.sql 是基线，之后是增量
```

后端是单体应用，一个 jar 进程。前端独立构建，开发期由 Vite 代理 `/api` 到后端。

## 3. 请求链路与认证

所有 `/api/**` 请求先进 `JwtAuthFilter`：

1. 命中白名单 → 放行；
2. 取 `Authorization: Bearer <token>` → 验签、取 `userId` / `tenantId` 写入上下文；
3. 失败 → 返回 `70001`。

**白名单（5 条，前缀匹配）**

| 路径 | 为什么放行 |
|---|---|
| `/api/auth/login` | 登录本身 |
| `/api/meta/` | 前端启动时要拿字典和菜单 |
| `/actuator/health` | 探活 |
| `/actuator/prometheus` | 指标抓取（前提：`/actuator` 不出公网） |
| `/error` | 错误转发 |

> ⚠️ `/actuator/**` 的白名单靠网络拓扑兜底。如果把后端端口直接暴露到公网，
> 指标端点就成了信息泄漏面。生产只暴露反向代理。

**统一响应体**（HTTP 状态恒为 200，成败看 `code`）：

```json
{"code":0,"message":"ok","data":{...},"traceId":"...","success":true}
```

| code | 含义 |
|---|---|
| `0` | 成功 |
| `70001` | 未登录或令牌失效 |
| `70012` | 无权限（消息里会列出缺哪个权限位） |
| `10004` | 系统内部错误 |
| `20005` | 业务校验失败（示例：引用的类型不存在） |

> 注意 `10004` 也会兜住"路径不存在"，排查时先看 `traceId` 对应的堆栈。

## 4. 数据模型

121 张表，全部**不建物理外键**（一致性由应用层保证）。按前缀分域：

| 前缀 | 张数 | 内容 |
|---|---|---|
| `sys_` | 27 | 租户、用户、角色、ACL、审计、导入作业、插件、密钥与用量、通知组、迁移批次、集群锁、打印模板 |
| `md_` | 22 | 主数据：类型定义、字典、IBA、生命周期、编号规则与计数器、查重规则、版本规则、分类、单位、视图、站点、标准工序 |
| `doc_` | 11 | 文档、版本、迭代、正文索引、签章位、发放、打印申请、密级与安全策略 |
| `bom_` | 8 | 结构、行、闭包、快照、基线、替代组 |
| `change_` | 9 | 变更请求、变更单、受影响项、引用的基线、通知、行动日志 |
| `ai_` | 6 | 自治策略、草稿、建议、简报、调用计量、基线指标 |
| `part` / `part_` | 8 | 物料、版本、迭代、物料申请、替代、ERP 投影、引用统计 |
| `process_` | 11 | 工艺路线、工序、工步、工艺 BOM 行、转换规则、工艺卡片、资源与工装、定额公式 |
| `project` / `project_` | 6 | 项目、任务、前后置、输出物、成员、工时 |
| `config_` | 4 | 可配置产品、变量、规则、实例 |
| `quality_` | 2 | 质量问题、检验结果 |
| 其他 | 7 | `effectivity`(2)、`work_`(2)、`attachment`、`folder`、`vault_file` |

主线关系（概念上）：

```
物料 part ──1:N── 版本 part_revision ──1:N── 迭代 part_iteration
                    │
                    ├── BOM 结构 bom_structure ── bom_line ── bom_closure（祖先/后代闭包）
                    ├── 工艺路线 process_route ── process_operation ── process_step
                    └── 文档关联 doc_part_link ── doc_revision ── doc_iteration
变更 change_request ── change_affected_item ── 关闭时驱动发放 doc_distribution
```

「生效性」为独立机制：`effectivity` + `effectivity_ref`，按日期/批次/序列号决定某个版本在什么条件下生效。

## 5. 权限模型

两层，缺一不可：

| 层 | 载体 | 作用 |
|---|---|---|
| 功能权限位 | `sys_role` 的 `perm_bits` + `sys_user_role` | READ / CREATE / UPDATE / DELETE / CHECKOUT / PUBLISH … 接口层强制校验 |
| 对象级 ACL | `sys_acl_entry`（按容器或对象授权） | 决定这个人能看见、能改哪些对象 |

权限位按位或合并。种子数据在 `CONTAINER/0` 上给了三条授权：

| 账号 | perm_bits | 能力 |
|---|---|---|
| `admin` | 255 | 全部 |
| `engineer` | 203 | 读、改、检出、建版本、建对象（**不含删除**） |
| `viewer` | 1 | 只读 |

**`plm.security.acl-bootstrap-allow` 为 `false`**：

> 租户内一条 ACL 都没有时，返回 0 权限 = 全部拒绝。

所以**新建租户必须先配 CONTAINER 授权**，否则该租户下所有人都没有权限。
这是默认拒绝的正确表现，不是故障。

## 6. 运行时要点

- **数据库迁移**：Flyway 在启动时执行 `sql/` 下的迁移。`validate-on-migrate=true` ——
  改已应用文件（哪怕只改一个空格）会导致校验和不匹配、应用拒绝启动。**要改结构就新增文件。**
- **文件仓库**：`plm.vault.root` 指向附件根目录，元数据在 `vault_file`，内容按哈希去重存储。
  必须用绝对路径，否则换启动方式（从项目根 vs 从 `plm-web/`）会让旧附件全部找不到。
- **模型密钥**：`sys_secret` 里存 AES-256-GCM 加密后的密文（每次写入重生成 IV），
  加密根密钥来自 `PLM_SECRET_KEY`。未配置时启动日志会告警，此时只能用环境变量方式配模型密钥。
- **异步**：导入、转换、批量操作走 `sys_conversion_job` / `sys_import_job`，有独立执行器与重试。
- **AI**：`ai_autonomy_policy` 定义 L0–L4 自治等级与签字位；`ai_draft` 存待人工确认的草稿；
  `ai_llm_usage` 记调用量与预算。

## 7. 接口分域

56 个 Controller，375 个端点注解。

| 域 | 一级路径 | Controller | 端点数 |
|---|---|---|---|
| 物料 | `/api/parts`、`/api/alternates` | 2 | 16 |
| BOM | `/api/bom/**` | 5 | 43 |
| 变更 | `/api/changes`、`/api/change-logs` | 2 | 26 |
| 文档 | `/api/docs`、`/api/files`、`/api/distributions`、`/api/print-requests`、`/api/security` | 6 | 61 |
| 工艺 | `/api/process/**`、`/api/mbom/**` | 3 | 25 |
| 主数据 | `/api/md/**`、`/api/classifications`、`/api/policies`、`/api/refs` | 13 | 72 |
| AI | `/api/ai/**` | 7 | 41 |
| 系统管理 | `/api/admin/**`、`/api/auth`、`/api/meta`、`/api/tasks`、`/api/reports`、`/api/usage-stats` | 10 | 53 |
| 集成与迁移 | `/api/imports`、`/api/import-templates`、`/api/integration`、`/api/external-systems`、`/api/migration`、`/api/cluster` | 6 | 24 |
| 其他 | 根路径（变更通知、MCP 入口） | 2 | 14 |

接口契约以代码为准：控制器方法上的 `@GetMapping` / `@PostMapping` 与请求 DTO 即权威定义。
本项目没有单独的 OpenAPI 文件。

## 8. 已知限制

- V1_68 基线（96 张表）是整库快照，之后的脚本是增量。升级请看 `sql/` 新增文件，不要就地改。
- 数据库仅支持 MySQL 8，未在 MariaDB / PostgreSQL 上验证。
- `md_` 主数据模型可配置，但**类型、编号规则、生命周期**三者之间有一致性约束，
  改之前先读对应的验证逻辑（`MdTypeController` / `MdNumberRuleController` / `MdLifecycleController`）。
- 未内置多租户隔离的自动化测试，跨租户隔离靠 `tenant_id` 条件 + MyBatis 拦截器保证。
- 前端首屏包体较大（约 1.37 MB minified），未做路由级懒加载的进一步拆分。
