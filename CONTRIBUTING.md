# 贡献指南

欢迎 Issue 与 PR。这份文档只写"怎么在这里干活"，不重复 README 的安装步骤。

## 1. 开始之前

先确认你已经能跑起来：见 [README](README.md) 的「快速开始」。跑不起来就别急着改代码 —— 否则你分不清是环境问题还是改动问题。

技术栈：JDK 21 · Spring Boot 3.5 · MyBatis-Plus · Flyway · MySQL 8 · Vue 3 + Element Plus + Vite。

## 2. 提 Issue 之前

| 先做 | 为什么 |
|---|---|
| `curl http://127.0.0.1:18082/actuator/health` 是否 `UP` | 区分"服务没起来"和"接口有 bug" |
| 看响应体的 `code`，不是 HTTP 状态码 | 本项目状态码恒为 200，成败全看 `code`（`70001` 未登录、`70012` 权限位不足） |
| 搜一下已有 Issue | 重复问题会消耗双方的注意力 |
| 贴完整 JSON 和日志片段（含 `traceId`） | 有了 `traceId` 我能直接定位到那一次请求 |

## 3. 提交 PR 的自查表

**这四条是硬要求，不满足会被打回。** 前两条自己跑一遍就能确认。

| # | 检查 | 命令 |
|---|---|---|
| 1 | 后端能编译打包 | `mvn -q -pl plm-web -am package -DskipTests` |
| 2 | 前端能构建 | `cd plm-ui && npm ci && npm run build` |
| 3 | 没改**已发布**的迁移文件 | `git diff --name-only origin/main -- sql/` 应为空（新增文件除外） |
| 4 | 新增的写接口带了权限校验 | 见下方 §5 |

改动了 `sql/` 或权限逻辑的 PR，请在描述里写清"改了什么数据 / 影响哪些角色"，这两块出错代价最高。

## 4. 数据库迁移：只新增，不改旧

`sql/` 同时是**设计产物**和 **Flyway 迁移目录**。迁移文件被执行过后，Flyway 会把它的 CRC32 校验和写进 `flyway_schema_history`；下次启动重算一遍，不一致就抛 `Migration checksum mismatch` 并**拒绝启动**。

所以：

- ✅ 要改结构或数据 → **新增**一个迁移文件；
- ❌ 不要改任何已发布迁移里的**任何字符**（包括注释、空格）；
- ❌ 不要删、不要重命名、不要重排编号。

版本号取当前最大 +1（当前基线是 `V1_68`，下一个是 `V1_69`）。

写数据修正的范例：原 `V1_5` 里有旧邮箱，正确做法不是改 `V1_5`，而是新增一条迁移：

```sql
-- V1_69__fix_seed_email.sql
UPDATE sys_user SET email = REPLACE(email, '@old.example', '@aiplm.local');
```

## 5. 权限校验：不要用 `@PreAuthorize`

本项目不用 Spring Security 的注解式鉴权，而是两层模型：

- **功能权限位**（`READ / CREATE / UPDATE / DELETE / CHECKOUT / PUBLISH …`）—— 由角色决定；
- **对象级 ACL** —— 按容器 / 对象授权，决定能看见、能改哪些对象。

写接口的校验写法：

```java
aclService.requireDomainPerm(UserContext.get(), AclTargets.PART, PermBits.UPDATE);
```

`@PreAuthorize` 在这个项目里是**不生效的**（没有开方法级安全），写了会造成"看起来有校验、实际没有"的假象 —— 这是最危险的一类错误。

权限位定义见 `plm-common/.../constant/PermBits.java`，目标类型见 `plm-core/.../security/AclTargets.java`。

## 6. 分支与提交信息

- 分支：`feat/<一句话>`、`fix/<一句话>`、`docs/<一句话>`；
- 提交信息用中文或英文都行，但格式统一为 `type(scope): 说明`，
  例：`fix(bom): 加行时缺 structureId 报 10001`；
- 一个 PR 只做一件事。顺手改的格式问题单独提。

## 7. 代码风格

- 后端不强制格式化工具，但请与周边代码保持一致（4 空格缩进、行宽 ~120）；
- **雪花 ID 到前端是字符串，不要 `Number()`** —— 超过 2^53 会精度丢失，这是踩过的坑；
- 路径一律用绝对路径或基于 `${user.dir}`，不要写死本机盘符；
- 新增配置项要给默认值，并在 README 的环境变量表里补一行。

## 8. 你能贡献什么（不止代码）

| 类型 | 价值 |
|---|---|
| 在真实企业环境里跑通并反馈差异 | 比自己写十个功能更有用 |
| 把报错信息和你的场景写清楚 | 直接改进文档和错误提示 |
| 补文档里的"卡住点" | 下载人最需要的就是这个 |
| 翻译英文 README | 扩大项目覆盖面 |

## 9. 许可

提交 PR 即表示你同意以 [Apache-2.0](LICENSE) 授权你的贡献。
