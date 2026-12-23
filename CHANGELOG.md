# 变更记录

格式参考 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/)，
版本号遵循 [语义化版本](https://semver.org/lang/zh-CN/)。

## [未发布]

### 界面

- 全站换新视觉：冷绿中性底色、石油青强调色，统一页头、卡片、表格与空状态，新增深色模式
- 新增命令面板（Ctrl K）：直接跳转页面、搜索物料与 BOM
- 概览、企业看板、BOM 编辑器、模块说明页与登录页重做；手机宽度可用
- 没有权限的管理页不再出现在菜单里，直接访问时给出说明

### 修复

- 用默认模板导入新物料，图号、材料等选填列全空时，提交报"系统内部错误"
- 服务器时区不是东八区时，看板把今天新建的物料算到昨天
- 请求参数格式不对时返回明确提示，不再报"系统内部错误"
- 补上 `backup-job.sh`、`backup-cron.sh` 依赖的 `db-backup.sh`、`db-restore.sh`、`alert.sh`

## [1.0.0] - 2026-12-08

首个对外发布版本。

### 覆盖范围

- **物料域**：物料主数据、版本、迭代、状态流转（`INWORK → UNDER_REVIEW → RELEASED`）、取号规则按类型策略驱动
- **BOM 域**：多视图 BOM 结构、父子件行、用量与单位、树形展开
- **变更域**：ECR 发起、影响物料、变更单流转
- **工艺域**：工序主数据、MBOM 关联
- **文档域**：受控文档、密级、水印、分类规则、文件仓库（本地 vault）
- **主数据域**：类型定义、编码规则、字典、分类树、策略配置
- **平台域**：认证（JWT）、两层权限（权限位 + 对象级 ACL）、组织与角色、审计、异步任务、导入与集成、AI 能力（检索 / 起草 / 分类 / 简报）

### 数据

- 单一 Flyway 基线 `V1_68__public_baseline.sql`，空库启动自动建 **96 张业务表**（+ 1 张 `flyway_schema_history`）
- 全部表无物理外键，一致性由应用层保证
- 演示数据 `tools/demo/demo_seed.sql`：13 个物料、5 棵 BOM 结构、11 行 BOM

### 部署

- `docker-compose.yml`：本地开发库（MySQL 8，端口 13316）
- `docker-compose.prod.yml` / `docker-compose.tls.yml` / `docker-compose.backup.yml`：生产形态与可选能力叠加
- `start-all.cmd`（Windows 一键）/ `dev.cmd`（开发入口）

### 已验证

以下都是在空库、干净环境实测通过的，不是推断：

- 空库启动 → Flyway 建 96 张业务表，17.4 秒
- `docker compose up -d` → 容器健康检查 `healthy`
- 后端 `prod`/`dev` 启动 → `/actuator/health` 返回 `UP`
- 演示账号 `admin / Abcd@1234` 登录成功
- `mvn -q -pl plm-web -am package -DskipTests` → 产出 `ai-plm.jar`
- `npm ci` → `npm run build` → `npm run dev`（4210），Vite 代理调后端成功
- 未登录访问 → `code=70001`；低权限账号删物料 → `code=70012` 并报出缺哪个权限位

### 已知限制

| 限制 | 说明 |
|---|---|
| 单租户 | `TenantContext` 兜底常量 `1`，无租户管理界面 |
| 数据库 | 只在 MySQL 8 上验证，未验证 MariaDB |
| 默认 profile 是 `dev` | dev 下 `dev-header-auth: true`，可用 `X-User-Id` 冒充身份。**上线必须换 `prod`**，见 [SECURITY](SECURITY.md) |
| 无分布式锁 | 多实例部署时取号与任务调度未做跨节点互斥 |
| 前端包体 | 单 chunk 超过 500kB，未做路由级拆包 |

---

## 版本号约定

- **主版本**：数据库基线不兼容变更（需要重建库或数据迁移脚本）
- **次版本**：新增业务域或接口，向后兼容
- **修订号**：修 bug、改文档、改提示文案
