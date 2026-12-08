# 快速上手（约 15 分钟）

> 本文的每一步都在**全新空库 + 首次启动**的环境里实际跑通过，命令与返回码都是真实输出。
> 文中出现的 `P000001`、`ECR000001`、`D000001` 是空库取号的真实结果，你机器上会从 1 开始。

## 0. 先确认服务已经起来

| 项 | 值 |
|---|---|
| 前端 | <http://127.0.0.1:4210> |
| 后端 | <http://127.0.0.1:18082> |
| 健康检查 | <http://127.0.0.1:18082/actuator/health> → `{"status":"UP"}` |
| 演示账号 | `admin` / `Abcd@1234`（另有 `engineer`、`viewer`，同一口令） |

启动方法见 [README](../README.md)（本地）或 [deployment](deployment.md)（服务器）。

> **先分清一件事**：本项目所有接口的 HTTP 状态码都是 **200**，成功与否看响应体里的 `code`
> 字段。`code=0` 才是成功。用 curl 或 Postman 调试时别只看 HTTP 状态。

## 1. 五个核心概念

| 概念 | 是什么 | 在系统里体现为 |
|---|---|---|
| 物料（Part） | 一个零件 / 部件的身份，编码由系统按规则取号，**不接受手填** | `P000001` |
| 版本（Revision） | 物料的大版本 A→B→C，各有独立 BOM 与状态 | `A`、`B` |
| 小版本（Iteration） | 同一大版本内的检出/检入次数，`A.1`、`A.2` | 每次检入 +1 |
| BOM 结构 | 父件某个版本在某个视图下的组成 | `DESIGN` 视图 |
| 变更（ECR/ECO） | 改动申请与执行单，带影响分析 | `ECR000001` |

生命周期只有一条主链：**工作中（INWORK）→ 审核中（UNDER_REVIEW）→ 已发布（RELEASED）**。

> **两条硬闸门**（不是配置，是写死的规则）：
> 1. 只有**已发布**的版本才能建 BOM 结构；
> 2. 只有**已发布**的物料才能作为子件加进 BOM。
>
> 先发布再搭结构，是 PLM 与"文件夹 + Excel"最本质的区别：发布过的东西不能被悄悄改掉。

## 2. 建第一个物料

**界面上**：左侧 `产品管理 → 物料主数据 → 新建`，填名称，**类型选"机械件"**。

**★ 必须选具体类型**（机械件 / 电气件 / 标准件 / 原材料），不要选顶层的"物料"：

```
选"物料"  → {"code":20003,"message":"类型 PART 未绑定策略（md_type_policy），无法取号与初始化生命周期"}
选"机械件" → {"code":0,...}  取号 P000001，状态 INWORK，版本 A.1
```

原因：顶层类型是抽象根（`root_type_code=PART`），不挂编码规则与生命周期模板；
真正可取号的是它下面的软类型（`SOFT_TYPE`）。这不是缺陷，是"类型即策略"的设计 ——
想让某类物料有自己的编码前缀，加一个软类型就行，不用改代码。

**命令行等价操作**：

```bash
TOKEN=$(curl -s -X POST http://127.0.0.1:18082/api/auth/login \
  -H "Content-Type: application/json" \
  -d '{"username":"admin","password":"Abcd@1234"}' \
  | python -c "import sys,json;print(json.load(sys.stdin)['data']['token'])")

curl -s -X POST http://127.0.0.1:18082/api/parts \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"name":"演示件","typeId":2011,"unit":"件"}'
```

软类型 ID（`md_type_definition`，随基线数据给出）：
`2011` 机械件 · `2012` 电气件 · `2013` 标准件 · `2014` 原材料 · `2021` 工程图纸 · `2022` 规格书。

## 3. 发布物料

界面上在物料详情点「提交审核」→「发布」。命令行：

```bash
# INWORK → UNDER_REVIEW
curl -s -X POST http://127.0.0.1:18082/api/parts/<PART_ID>/state \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"toState":"UNDER_REVIEW","comment":"提交审核"}'

# UNDER_REVIEW → RELEASED
curl -s -X POST http://127.0.0.1:18082/api/parts/<PART_ID>/state \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"toState":"RELEASED","comment":"发布"}'
```

字段名是 `toState`（不是 `state`）。传错的表现是
`{"code":60001,"message":"不能从 INWORK 流转到 null；当前可走：[UNDER_REVIEW]"}` ——
这条报错其实很有用：它把**当前合法去向**直接列了出来。
不确定下一步能去哪时，先查 `GET /api/parts/{id}/transitions`。

## 4. 搭第一个 BOM

**界面上**：`产品结构 → BOM 结构 → 选父件（选到版本 A）→ 设计视图 → 加子件行`。

**命令行**（父件、子件都必须已发布）：

```bash
# ① 建结构（父件的 revisionId，不是 partId）
curl -s -X POST http://127.0.0.1:18082/api/bom/structures \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"parentPartRevisionId":<REVISION_ID>,"viewCode":"DESIGN"}'

# ② 加一行（body 里的 structureId 也要带，否则报 10001）
curl -s -X POST http://127.0.0.1:18082/api/bom/structures/<STRUCTURE_ID>/lines \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"structureId":<STRUCTURE_ID>,"childPartId":<CHILD_PART_ID>,"quantity":2,"unit":"件"}'

# ③ 读回树
curl -s http://127.0.0.1:18082/api/bom/structures/<STRUCTURE_ID>/tree \
  -H "Authorization: Bearer $TOKEN"
```

行号由系统按 10/20/30 自动排（真实返回 `"lineNumber":"10"`），不用手填。

## 5. 发起一张变更单

**界面上**：`变更管理 → 变更单（ECR / ECO）→ 新建`，勾选受影响物料。

```bash
curl -s -X POST http://127.0.0.1:18082/api/changes/ecr \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"name":"演示变更","description":"演示","category":"DESIGN","priority":"NORMAL",
       "seedPartIds":[<PART_ID>]}'
# → {"changeNo":"ECR000001","stateCode":"DRAFT",...}
```

路径是 **`/api/changes`**（复数），`/api/change` 会 404。建出来是 `DRAFT`，
之后走「提交 → 评审 → 批准 → 执行 → 关闭」，每一步都会写进变更日志（`GET /api/changes/{id}/logs`）。

## 6. 建第一份文档

顺序不能颠倒：**先上传文件拿到 `fileId`，再建文档**。

```bash
# ① 上传
curl -s -X POST http://127.0.0.1:18082/api/files/upload \
  -H "Authorization: Bearer $TOKEN" -F "file=@/path/to/你的文件.pdf"
# → data.id = fileId

# ② 建文档
curl -s -X POST http://127.0.0.1:18082/api/docs \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"name":"演示文档","typeId":2022,"fileId":<FILE_ID>}'
# → {"docNumber":"D000001","revision":"A","version":"A.1","stateCode":"INWORK",...}
```

直接建文档会报 `{"code":40005,"message":"请先上传文件再建文档（fileId 为空）"}`。
文件落在 `var/vault`（`PLM_VAULT_ROOT`）下，按内容哈希分目录、同名文件只存一份。

## 7. 常见拦截速查

| code | 消息 | 真实含义 / 怎么办 |
|---|---|---|
| `20003` | 类型 PART 未绑定策略 | 建物料时选了顶层类型，改选 2011/2012/2013/2014 |
| `20022` | 父件版本当前状态为 INWORK | 先发布父件，再建 BOM |
| `20021` | 子件当前状态为 INWORK | 先发布子件，再加行 |
| `10001` | 必须指定 BOM 结构 | 加行的 body 里补 `structureId` |
| `60001` | 不能从 X 流转到 null | 状态字段名写错（应为 `toState`），或该跳转不合法 |
| `40005` | 请先上传文件再建文档 | 先调 `/api/files/upload` |
| `70001` | 未登录或登录已失效 | token 过期或没带 `Authorization` |
| `70012` | 缺少权限位 | 该账号的角色没有这个操作权限，去 `系统管理 → 权限` 配 |

## 8. 下一步

| 想做的事 | 看哪 |
|---|---|
| 换成我自己的组织、账号、编码规则 | `系统管理 → 组织 / 用户 / 编码规则` |
| 部署到服务器、配 HTTPS、备份 | [deployment](deployment.md) |
| 加一个新业务模块（新表 + 新接口 + 新菜单） | [development](development.md) |
| AI 能力（检索、起草、异常识别）在哪、怎么关 | [architecture](architecture.md) §6 |
