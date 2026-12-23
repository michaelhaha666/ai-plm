# AI_PLM

面向离散制造的产品生命周期管理系统。覆盖物料、BOM、工程变更、工艺、文档五大域。
AI 参与方式是原生的：录入、整理、检索、起草、解释默认由 AI 完成，人负责判断和签字；
写操作按自治分级，发布 / 变更批准 / 权限变更这类签字位保留人工确认。

JDK 21 · Spring Boot 3.5 · MyBatis-Plus · Flyway · MySQL 8 · Vue 3 + Element Plus。
许可证见 [LICENSE](LICENSE)（Apache-2.0）。

> **English** — An AI-native PLM reference implementation for discrete manufacturing, covering
> parts, BOM, engineering change, routing and controlled documents. Data entry, cleanup, search,
> drafting and explanation are handled by AI by default; humans make judgement calls and sign off.
> Writes are graded by autonomy level, with publication / change-approval / permission changes held
> for human confirmation. Deployable and extensible — a working base, not a demo shell.
> Stack: JDK 21 · Spring Boot 3.5 · MyBatis-Plus · Flyway · MySQL 8 · Vue 3 + Element Plus.
> Licensed under Apache-2.0.

## 在线演示

打开 [AI_PLM 登录页](http://47.109.56.231:8086/#/login?prompt=login)，使用下方共享账号体验。

| 登录信息 | 值 |
|---|---|
| 账号 | `aiplm-demo` |
| 密码 | `Izx1DxRKcVUo6F114NBa` |

可体验物料、BOM、工艺路线、文档和工程变更的常用操作。演示账号可以新增和修改业务数据，删除、改密、系统管理和外部集成配置由正式实例维护。

演示环境使用隔离的共享样例数据，访客的演示操作对其他访客可见。请只使用公开样例。当前入口使用 HTTP。

## 界面预览

> 以下截图取自本仓库代码 + 自带演示数据（13 个物料 / 5 棵 BOM），未经修图。

**企业看板** —— 物料总数、BOM 发布率、变更积压、按日趋势、状态与类别分布

<img src="docs/images/dashboard.png" width="900" alt="企业看板">

**物料主数据** —— 编码按类型策略自动取号，状态、版本、检出一屏可见

<img src="docs/images/parts-list.png" width="900" alt="物料主数据">

**物料详情** —— 属性、版本历史、AI 分类建议（右侧「给建议」由 AI 从已有分类里挑，采纳后写回）

<img src="docs/images/part-detail.png" width="900" alt="物料详情">

**BOM 结构** —— 设计 BOM 与制造 BOM 是两棵独立结构，改一棵不动另一棵；已发布结构要改须走变更单

<img src="docs/images/bom-structure.png" width="900" alt="BOM 结构">

## 环境要求

| 组件 | 版本 | 备注 |
|---|---|---|
| JDK | 21 | `java -version` 须为 21.x |
| Maven | 3.9+ | |
| Node.js | 20+ | 本项目在 22.23.4 上完成构建验证 |
| MySQL | 8.0 | 也可用自带的 `docker-compose.yml`（容器内 MySQL 8） |

## 快速开始：Windows

装好 Docker Desktop、JDK 21、Maven 3.9+ 和 Node.js 20+，在项目根目录双击 `start-all.cmd`。
数据库初始化和前后端启动完成后，浏览器会打开[登录页](http://127.0.0.1:4210/#/login?prompt=login)。

| 本地组件 | 地址 |
|---|---|
| Web 界面 | `127.0.0.1:4210` |
| API | `127.0.0.1:18082` |
| MySQL | `127.0.0.1:13316` |

## 快速开始：macOS / Linux

三个终端，依次执行。命令都在**项目根目录**下跑。

**1. 起数据库**

```bash
docker compose up -d
```

不想用 Docker 也可以：自建一个空的 MySQL 8 库，再用下面的 `PLM_DB_*` 环境变量指向它。

**2. 起后端**

```bash
mvn -q -pl plm-web -am package -DskipTests

PLM_DB_PORT=13316 \
PLM_DB_NAME=ai_plm \
PLM_DB_PASSWORD=plm123456 \
PLM_SQL_DIR="$PWD/sql" \
PLM_VAULT_ROOT="$PWD/var/vault" \
java -jar plm-web/target/ai-plm.jar --server.port=18082
```

首次启动时 Flyway 会按顺序执行 `sql/` 里的脚本，自动建出 121 张表 ——
**不要手工导 SQL，也不要改 `sql/` 里的文件**（改了校验和，下次启动会直接失败）。

看到 `Tomcat started on port 18082` 就成功了。验证：

```bash
curl http://127.0.0.1:18082/actuator/health
# {"status":"UP","groups":["liveness","readiness"]}
```

> ### ⚠️ 只在本机开发用：默认 profile 是 `dev`，带身份旁路
>
> `application.yml` 里 `spring.profiles.active` 默认是 **`dev`**，而 `application-dev.yml` 里
> `plm.security.dev-header-auth: true` —— 意思是**任何请求只要带一个 `X-User-Id` 头，就能以该用户身份操作**，
> 不需要登录、不需要令牌。实测确认：
>
> ```bash
> curl "http://127.0.0.1:18082/api/parts?page=1&size=2" -H "X-User-Id: 12001"
> # {"code":0,"message":"ok","data":{"total":13,...}}    ← 未登录却拿到了数据
> curl "http://127.0.0.1:18082/api/parts?page=1&size=2"
> # {"code":70001,"message":"未登录或登录已失效"}
> ```
>
> 这个开关的存在是为了开发期调接口方便，**它只允许在 dev profile 下为 true**（非 dev 时应用会拒绝启动），
> 所以它不会被误带上生产。但**只要你把服务暴露到本机以外（局域网、公网、云主机），就必须先换 profile**：
>
> ```bash
> java -jar plm-web/target/ai-plm.jar --spring.profiles.active=prod --server.port=18082
> ```
>
> 并且按 [docs/deployment.md](docs/deployment.md) 配好 `PLM_DB_*`、`PLM_SECURITY_JWT_SECRET`、`PLM_SECRET_KEY`。
> **不要用 `dev` profile 上线** —— 那等于没有认证。

**3. 起前端**

```bash
cd plm-ui
npm ci
npm run dev
```

打开 <http://127.0.0.1:4210/#/login?prompt=login>。

**4. 灌演示数据（可选）**

`seed-demo.cmd` 是 Windows 用的，它内部走 `docker exec`。在 macOS / Linux 上直接导 SQL，效果相同：

```bash
mysql -h127.0.0.1 -P13316 -uroot -pplm123456 --default-character-set=utf8mb4 ai_plm < tools/demo/demo_seed.sql
```

导入后会得到 13 个物料、5 棵 BOM 结构（减速机总成 → 箱体总成 → 箱体 / 密封垫 …）。

本地演示账号为 `admin / Abcd@1234`。另有 `engineer`（可建可改不可删）和 `viewer`（只读），
密码相同。此账号和数据库默认密码仅用于本地开发。

## 环境变量

| 变量 | 默认值 | 说明 |
|---|---|---|
| `PLM_DB_PORT` | `13316` | 数据库端口 |
| `PLM_DB_NAME` | `ai_plm` | 库名 |
| `PLM_DB_USER` | `root` | |
| `PLM_DB_PASSWORD` | `plm123456` | |
| `PLM_SQL_DIR` | `${user.dir}/sql` | Flyway 迁移目录。目录不存在时应用**拒绝启动**（有意为之） |
| `PLM_VAULT_ROOT` | `${user.dir}/var/vault` | 附件存储根。请用绝对路径，否则换启动方式会导致旧附件全部找不到 |
| `PLM_SECRET_KEY` | 无 | 32 字节 Base64 或 64 位十六进制。未配置时启动日志会打一条 WARN，模型密钥只能走环境变量方式配置 |
| `PLM_SECURITY_JWT_SECRET` | 开发默认值 | **生产必须换**，否则任何人拿到仓库里的默认值就能伪造令牌 |

生成一个 `PLM_SECRET_KEY`：

```bash
openssl rand -base64 32
```

## 权限模型：默认拒绝

权限分两层：

- **功能权限位**（READ / CREATE / UPDATE / DELETE / CHECKOUT / PUBLISH …）—— 由角色的权限位决定，接口层强制校验。
- **对象级 ACL** —— 按容器 / 对象授权，决定这个人能看见、能改哪些对象。

`plm.security.acl-bootstrap-allow` 当前为 **`false`**：

> 租户里**一条 ACL 都没有**时，不再默认放行，而是全部拒绝。

种子数据已在 `CONTAINER/0` 上给三个演示账号配好授权（admin=255 / engineer=203 / viewer=1），
所以开箱即用。

> **当前版本只有单租户。** `TenantContext` 的兜底值是常量 `1`，仓库里**没有**租户管理界面或接口，
> `sys_tenant` 只有一行种子数据。所以你不需要为「新建租户」做任何配置。
> 如果你自己要加租户功能，记得在**创建租户的同一个事务里**给创建者写一条
> `sys_acl_entry(tenant_id, 'CONTAINER', 0, 'USER', 创建者id, 255)` ——
> 否则新租户下所有人都会被默认拒绝，看起来像"登录了但什么都点不动"。

## 导入与 AI

- 通用设计 BOM 模板接受物料编码、版本、父项、名称、用量、层级和单位。先预览并检查提示，再确认提交。
- 从「系统管理 → 模型配置」设置模型密钥、单价和预算。公有云模型的初始路由为公开和内部数据。
- 「AI 工作台」提供自然语言检索和写操作草稿审阅。批准和发布由有权限的人员完成。

## 目录

```
plm-common/   通用模型与工具
plm-core/     领域模型、服务、SPI、任务
plm-web/      控制器、配置、启动入口（产物: plm-web/target/ai-plm.jar）
plm-ui/       Vue 3 前端（路由与侧栏由 modules/registry.js 派生）
sql/          Flyway 迁移；V1_68 是基线，之后是逐版本增量
tests/        接口测试（`tests/api_smoke.py`，只依赖 Python 标准库）
tools/        演示数据与辅助脚本
deploy/       容器化部署素材
```

## 文档

| 文档 | 内容 |
|---|---|
| [docs/quickstart.md](docs/quickstart.md) | 15 分钟上手：建物料 → 发布 → 搭 BOM → 发起变更 → 建文档，附常见拦截码速查 |
| [docs/architecture.md](docs/architecture.md) | 模块结构、认证与白名单、121 张表的分域、两层权限模型、接口分域 |
| [docs/deployment.md](docs/deployment.md) | 本机开发 / 单机生产 / 可选能力叠加（TLS、对象存储、监控、备份）与排障 |
| [docs/deploy-aliyun.md](docs/deploy-aliyun.md) | 部署到阿里云挂公网 Demo：选型与内存下限、安全组、镜像加速、备案、演示态加固 |
| [docs/development.md](docs/development.md) | 新增业务域的完整链路：迁移 → 实体 → Mapper → Service → Controller → 前端注册 → 权限 |
| [docs/README.md](docs/README.md) | 文档索引；源码注释里的 `docs/NN` 指内网文档编号，那里有主题对照表 |

## 关于作者

**周大圣** · FDE 工程师 · 20 年 IT 从业

制造业 AI 落地一线，做过离散制造场景下 PLM / APS / QMS / MES / 企业知识库 / 智能客服系统的完整落地。
本项目的立场是：**PLM 的成本不该是录入，AI 应该把录入、整理、检索、起草都接过去，人只判断和签字。**

如果你需要的不只是代码，**按你是谁走对应的入口** —— 不用先加微信也能拿到价值：

| 你是 | 先做什么（免费、自助） | 要聊再走 |
|---|---|---|
| **个人 / 学习者**（学 FDE、想转制造业 AI 落地） | 直接读源码、[TIMELINE.md](TIMELINE.md) 与 [docs/](docs/README.md) | 学习路径和代码走读可[发邮件](mailto:michaelhaha666@gmail.com)或联系微信 `dsai812` |
| **企业 IT / 运维 / 数字化负责人** | 看 [部署文档](docs/deployment.md)、[SECURITY.md](SECURITY.md)、[LICENSE](LICENSE)，了解部署、ERP 对接与许可条件 | 可公开复现的部署问题提 [Issue](https://github.com/michaelhaha666/ai-plm/issues)，企业对接需求[发邮件](mailto:michaelhaha666@gmail.com) |
| **要培训 / 咨询 / 定制** | 看下面的服务矩阵 | 微信 `dsai812`，一句话说明行业和现在卡在哪 |

| 需要什么 | 我提供 |
|---|---|
| PLM / APS 私有化部署、U9 / Oracle ERP 对接、二次开发 | 内网单机或多实例部署、备份监控、上线陪跑 |
| FDE 培训 / 咨询 | 制造业 AI 落地路径 + 本项目完整代码走读 |
| 企业智能体定制 | 把 AI 接进你已有的 ERP / MES / 钉钉 / 企微，不要求换系统 |

| 渠道 | 地址 | 适合 |
|---|---|---|
| Issues | [ai-plm/issues](https://github.com/michaelhaha666/ai-plm/issues) | 可公开的 Bug、功能建议和部署问题 |
| 邮箱 | [michaelhaha666@gmail.com](mailto:michaelhaha666@gmail.com) | 学习咨询、企业对接、安全漏洞（标题以 `[SECURITY]` 开头） |
| 微信 | `dsai812`（加好友请说明来意） | 一对一、急事、培训与定制 |
| 作者主页 | [@michaelhaha666](https://github.com/michaelhaha666) | 服务清单与全部入口汇总 |

公开反馈请走 **Issues**。安全漏洞请通过邮件私下报告。
完整服务清单与联系说明见 [AUTHORS.md](AUTHORS.md)。

## 已知限制

- `sql/` 里的 V1_68 基线是整库快照，之后的脚本是增量。要改结构请新增迁移文件，不要改已有文件。
- 三维预览支持 STEP、IGES、BREP、glTF、OBJ、STL。SolidWorks 等厂商私有格式需要另购商业组件，请从 CAD 导出 STEP。
- 不直接对接 MES，生产数据经 ERP 中转。
- 全文检索读不了扫描件（没有文字层）和旧版 .doc / .xls / .ppt。
- 数据库为 MySQL 8；未在 MariaDB 上验证。
- 前端首次 `npm ci` 需要联网（约 89 个包）。

## 测试

```bash
mvn -pl plm-core -am test                                        # 单元测试
PLM_BASE=http://127.0.0.1:18082 python tests/api_smoke.py        # 接口测试，需要已启动的后台
```

接口测试会写入数据，不要对正式环境运行。每次推送到 main 和每个 PR 都会在全新的 MySQL 8 上自动跑一遍。

## 许可证

STEP / IGES 预览使用未修改的 [occt-import-js](https://github.com/kovacsv/occt-import-js)（LGPL-2.1），
它是浏览器按需下载的独立文件，许可证随前端一起发布在 `licenses/occt-import-js/`。

Apache License 2.0，全文见 [LICENSE](LICENSE)。

Copyright 2026 AI_PLM contributors

二次分发时请保留本文件的版权与许可声明；若修改过源码，在文件头注明改动即可（Apache-2.0 §4）。
