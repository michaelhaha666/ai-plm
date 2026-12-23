# 二次开发

> 本文是**新增一个业务域**的完整链路：表 → 实体 → Mapper → Service → Controller → 前端注册 → 权限。
> 每一步都用仓库里已有的真实代码举例，不写"照这个思路改"这种话。

## 一、四个模块各管什么

| 模块 | 职责 | 什么时候动它 |
|---|---|---|
| `plm-common` | 与业务无关的模型与工具：`R<T>`、`PageResult<T>`、`BaseEntity`/`BaseTimeEntity`、`PermBits`、异常、trace | 加权限位、加通用返回结构 |
| `plm-core` | 领域实体（`domain/`）、Mapper、Service 与实现（`service/impl/`）、SPI、定时任务（`job/`）、AI 工具（`ai/`） | 绝大多数业务改动都在这里 |
| `plm-web` | Controller、配置、认证过滤器、启动类 | 加接口、改配置 |
| `plm-ui` | Vue 3 前端，路由与侧栏**由 `src/modules/registry.js` 派生**，不手写 | 加页面、加入口 |

依赖方向是单向的：`plm-web → plm-core → plm-common`。反过来引用会编译失败。

## 二、第一步：加表（迁移文件）

数据库结构**只有一条真相**：`sql/` 下的 Flyway 迁移。`V1_68__public_baseline.sql` 是基线，之后每次改动新增一个文件。

新增表就是新增一个迁移文件，**编号必须接着往下取**：

```
sql/V1_69__your_feature.sql
```

四条硬规则：

1. **不许改已应用的迁移。** Flyway 记的是 `CRC32(逐行拼接，不含换行)`，改任何字符（含注释、空格）
   → 下次启动抛 `Migration checksum mismatch`，应用拒绝启动。要补说明写文档，不要回头改文件。
2. **合并发布之后不要重排编号。** 编号是身份，不是顺序。
3. **不建物理外键。** 全库一致性由应用层保证（`sql/` 里所有表都没有 `FOREIGN KEY`）。
   这不是偷懒：外键会让"删一条主数据"变成跨表连锁，在 PLM 里代价过高。
4. **字符集显式写**：`DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci`。

模板：

```sql
-- V1_69__your_feature.sql
CREATE TABLE IF NOT EXISTS `your_entity` (
  `id`          BIGINT UNSIGNED NOT NULL COMMENT '雪花 ID',
  `tenant_id`   BIGINT UNSIGNED NOT NULL DEFAULT 1,
  `code`        VARCHAR(64)  NOT NULL,
  `name`        VARCHAR(200) NOT NULL,
  `deleted_at`  BIGINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '0=未删',
  `created_by`  BIGINT UNSIGNED NULL,
  `created_at`  DATETIME(3) NULL,
  `updated_by`  BIGINT UNSIGNED NULL,
  `updated_at`  DATETIME(3) NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_code` (`tenant_id`,`code`,`deleted_at`),
  KEY `idx_name` (`name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='你的业务对象';
```

## 三、第二步：实体

实体放在 `plm-core/src/main/java/com/aiplm/plm/core/domain/`，继承 `BaseTimeEntity`
（带 `createdBy/createdAt/updatedBy/updatedAt`）或 `BaseEntity`（再加 `deletedAt` 逻辑删除）。

```java
@Getter
@Setter
@ToString(callSuper = true)
@TableName("your_entity")
public class YourEntity extends BaseEntity {

    private Long tenantId;
    private String code;
    private String name;
}
```

两个约定：

- **主键是雪花 ID（`Long`），但序列化到前端是字符串。** 前端一律**不要** `Number()` 转换 ——
  雪花 ID 超过 2^53，`Number()` 会丢精度，表现是"点进去查不到这条数据"。这类 bug 只在数据量大了以后才出现。
- 布尔/枚举字段不要用数据库的 `ENUM` 类型，用 `VARCHAR` + 应用层枚举，加值不用改表。

## 四、第三步：Mapper

MyBatis-Plus，继承 `BaseMapper` 就有基本 CRUD：

```java
@Mapper
public interface YourEntityMapper extends BaseMapper<YourEntity> {
}
```

复杂查询写 XML 或注解时有一条**安全红线**：

```xml
<!-- ✅ 用 #{} -->
WHERE name LIKE CONCAT('%', #{keyword}, '%')

<!-- ❌ 用 ${} 拼字符串 = SQL 注入入口 -->
ORDER BY ${sortField}
```

如果确实需要"按用户传入的列名排序"，做法是白名单映射（把前端传的 `"name"` 映射到代码里写死的列名），
绝不要把变量直接拼进 SQL。

## 五、第四步：Service

接口放 `service/`，实现放 `service/impl/`。项目里普遍用 `XxxServiceImpl implements XxxService`，
VO 定义在 Service 接口内部（`record`），Controller 直接返回它 —— 少一层转换，也少一处不一致。

不在 Controller 里写业务逻辑：状态闸门（能不能发布、能不能加 BOM 行）、取号、审计、权限
都在 Service 里做。Controller 只做参数接收与返回包装。

## 六、第五步：Controller

```java
@RestController
@RequestMapping("/api/your-feature")
public class YourFeatureController {

    private final YourFeatureService service;
    private final AclService aclService;

    public YourFeatureController(YourFeatureService service, AclService aclService) {
        this.service = service;
        this.aclService = aclService;
    }

    @GetMapping
    public R<PageResult<YourFeatureService.ItemVO>> page(
            @RequestParam(defaultValue = "1") long current,
            @RequestParam(defaultValue = "20") long size,
            @RequestParam(required = false) String keyword) {
        return R.ok(service.page(current, size, keyword));
    }

    @PostMapping
    public R<YourFeatureService.ItemVO> create(@Valid @RequestBody CreateYourCmd cmd) {
        aclService.requireDomainPerm(UserContext.get(), AclTargets.PART, PermBits.CREATE);
        return R.ok(service.create(cmd));
    }
}
```

三条必须遵守的约定：

1. **返回值一律包 `R<>`。** HTTP 状态码恒为 200，成败看 `code`。
   业务拒绝用 `throw new BizException(code, msg)`，由全局异常处理器转成 `R`。
2. **写操作必须过权限校验。** 项目不用 `@PreAuthorize` 注解，而是显式调用
   `aclService.requireDomainPerm(user, AclTargets.XXX, PermBits.YYY)`。
   域（`AclTargets`）：`PART / BOM / DOC / CHANGE / PROCESS / FILE / MD / SYS / CONTAINER / FOLDER / EFFECTIVITY`。
   位（`PermBits`）：`READ / UPDATE / DELETE / CHECKOUT / CHANGE_STATE / MANAGE_PERM / CREATE_REVISION / CREATE`。
   位值一旦发布**不可重排**（历史数据按位解释），新增权限只能往后加位。
3. **不要给请求 DTO 加"编号"字段。** 编码由编码规则取号，接受客户端传编码等于绕过规则。

认证是统一的：`JwtAuthFilter` 单点拦截，白名单只有 5 条（`/api/auth/login`、`/api/meta/`、
`/actuator/health`、`/actuator/prometheus`、`/error`）。新接口默认就要 token，不用额外配置。

## 七、第六步：前端注册

前端菜单**不是手写的**，路由和侧栏都从注册表派生：

```
plm-ui/src/modules/registry.js   ← 唯一真相（MODULE_GROUPS）
plm-ui/src/router/index.js       ← 由 registry 生成，别改
```

在 `MODULE_GROUPS` 对应分组里加一条：

```js
{
  key: 'your-feature',
  path: 'your-feature',
  title: '你的功能',
  icon: 'Files',            // Element Plus 图标名
  status: 'READY',          // READY / PARTIAL / PLANNED / RESERVED
  tables: ['your_entity'],  // 该模块已建好的表（框架页会显示行数）
  ai: []                    // 页面上的 AI 能力，key 对应 /api/ai/status
}
```

`status` 四个取值不能合并，每个含义不同：

| 值 | 含义 |
|---|---|
| `READY` | 功能可用 |
| `PARTIAL` | 主路径通了，周边（批量、全局维护）待补 |
| `PLANNED` | 已规划未开发，表通常已就位 |
| `RESERVED` | 有意预留，能力开关默认关。**不要说成"待开发"** —— 那会造成进度假象 |

接口封装加在 `plm-ui/src/api/index.js`，按域分成 `xxxApi` 对象导出。

## 八、第七步：验证

```bash
# 后端编译（-am 会带上 plm-common / plm-core）
mvn -q -pl plm-web -am compile

# 空库全量建表（这是最能暴露迁移问题的一步）
mvn -q -pl plm-web -am package -DskipTests
java -jar plm-web/target/ai-plm.jar --server.port=18082   # 需先备好 PLM_DB_* / PLM_SQL_DIR / PLM_VAULT_ROOT

# 前端
cd plm-ui && npm run build
```

**验收自查表**（每次改动都过一遍，都是踩过坑的）：

| 检查项 | 为什么 |
|---|---|
| 空库能建出全部表 | 迁移断号/语法错误只在空库暴露，开发库跑过就看不出来 |
| 新接口不带 token 返回 `70001` | 白名单只有 5 条，新接口不该被放行 |
| 低权限账号做写操作返回 `70012` | 权限位是否真的生效，不能只看管理员能过 |
| 前端 id 没做 `Number()` | 雪花 ID 精度丢失是"只在生产数据量下才出现"的 bug |
| 列表分页总数与实际一致 | 常见的假绿：只测第一页 |
| 改了数据后 `GET` 能读回 | 写接口返回 `code=0` 不等于落库正确 |

## 九、常见坑

| 现象 | 原因 |
|---|---|
| 启动报 `Migration checksum mismatch` | 改了已应用的迁移文件 |
| 启动报 `Unable to resolve location` | `PLM_SQL_DIR` 指错 |
| 新接口 404 | Controller 路径与前端 `api/index.js` 不一致（本项目用复数：`/api/changes`） |
| 保存报 `类型 XXX 未绑定策略` | 用了顶层类型，没挂 `md_type_policy`；要用具体软类型 |
| 页面能进但列表 403/70012 | 该账号角色缺权限位，去 `系统管理 → 权限` 配 |
| 容器里报 `AccessDeniedException` 写 `/data/...` | 挂载目录属主不是 uid 10001 |

更多运行期约束见 [architecture](architecture.md)，上手流程见 [quickstart](quickstart.md)。
