# AI_PLM

面向离散制造的产品生命周期管理系统。覆盖物料、BOM、工程变更、工艺、文档五大域。
AI 参与方式是原生的：录入、整理、检索、起草、解释默认由 AI 完成，人负责判断和签字；
写操作按自治分级，发布 / 变更批准 / 权限变更这类签字位保留人工确认。

JDK 21 · Spring Boot 3.5 · MyBatis-Plus · Flyway · MySQL 8 · Vue 3 + Element Plus。
许可证见 [LICENSE](LICENSE)（Apache-2.0）。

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

首次启动时 Flyway 会把 `sql/V1_68__public_baseline.sql` 执行到空库，自动建出 96 张表 ——
**不要手工导 SQL，也不要改 `sql/` 里的文件**（改了校验和，下次启动会直接失败）。

看到 `Tomcat started on port 18082` 就成功了。验证：

```bash
curl http://127.0.0.1:18082/actuator/health
# {"status":"UP","groups":["liveness","readiness"]}
```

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
所以开箱即用。但**新建租户必须先配 CONTAINER 授权**，否则该租户下所有人都没有权限 ——
这是「默认拒绝」的正确表现，不是故障。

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
sql/          Flyway 迁移；对外版本为单文件 V1_68 基线
tools/        演示数据与辅助脚本
deploy/       容器化部署素材
```

## 文档

| 文档 | 内容 |
|---|---|
| [docs/quickstart.md](docs/quickstart.md) | 15 分钟上手：建物料 → 发布 → 搭 BOM → 发起变更 → 建文档，附常见拦截码速查 |
| [docs/architecture.md](docs/architecture.md) | 模块结构、认证与白名单、96 张表的分域、两层权限模型、接口分域 |
| [docs/deployment.md](docs/deployment.md) | 本机开发 / 单机生产 / 可选能力叠加（TLS、对象存储、监控、备份）与排障 |
| [docs/development.md](docs/development.md) | 新增业务域的完整链路：迁移 → 实体 → Mapper → Service → Controller → 前端注册 → 权限 |
| [docs/README.md](docs/README.md) | 文档索引；源码注释里的 `docs/NN` 指内网文档编号，那里有主题对照表 |

## 关于作者

**michaelhuah666** · <https://github.com/michaelhuah666>

制造业 AI 落地工程师，做过离散制造场景下的 PLM / APS / 知识库 / 智能客服系统的落地。
本项目的立场是：**PLM 的成本不该是录入，AI 应该把录入、整理、检索、起草都接过去，人只判断和签字。**

如果你需要的不只是代码：

| 需要什么 | 怎么联系 |
|---|---|
| 私有化部署 / ERP 对接 / 二次开发 | 提 [Issue](https://github.com/michaelhuah666/ai-plm/issues) 说明场景，或见 [AUTHORS](AUTHORS.md) |
| FDE 培训（面向制造业的 AI 落地方法与本项目代码走读） | 同上 |
| 企业智能体定制（把 AI 接进你已有的系统，而不是换一套系统） | 同上 |

Bug 与功能建议请走 **Issues**（公开可检索，别人也能受益）。作者与联系方式详见 [AUTHORS.md](AUTHORS.md)。

## 已知限制

- `sql/` 里的基线是整库快照，不是逐版本增量。要改结构请新增迁移文件，不要改已有文件。
- 数据库为 MySQL 8；未在 MariaDB 上验证。
- 前端首次 `npm ci` 需要联网（约 89 个包）。

## 许可证

Apache License 2.0，全文见 [LICENSE](LICENSE)。

Copyright 2026 AI_PLM contributors

二次分发时请保留本文件的版权与许可声明；若修改过源码，在文件头注明改动即可（Apache-2.0 §4）。
