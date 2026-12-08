# 文档索引

本目录只保留**对外**需要的文档。内网设计文档共 33 份（编号 01–33），不随仓库发布 ——
其中的客户信息、内部决策记录与本机路径不适合公开。

源码注释里出现的 `docs/NN` 指内网文档编号（NN = 01…33）。按主题对照：

| 注释里的话题 | 看这里 |
|---|---|
| 数据模型、BOM、生效性、IBA | [architecture](architecture.md) §4 |
| 权限位、ACL、能力、安全级别 | [architecture](architecture.md) §5 |
| 认证、白名单、错误码 | [architecture](architecture.md) §3 |
| 异步执行、转换作业、任务 | [architecture](architecture.md) §6 |
| 文件仓库（vault）、附件 | [architecture](architecture.md) §6 |
| 前端模块、路由、侧栏 | [architecture](architecture.md) §2 |
| 部署、容器、生产形态 | `deployment.md`（待补） |
| 从零加一个新业务域 | `development.md`（待补） |
| 15 分钟学会用 | `quickstart.md`（待补） |
| 踩过的坑 | 不公开；对使用者有影响的已并入 [architecture](architecture.md) §8 |

## 已发布

| 文档 | 内容 |
|---|---|
| [architecture.md](architecture.md) | 模块结构、请求链路与认证、数据模型、权限模型、运行时要点、接口分域、已知限制 |

## 待补

| 文档 | 内容 | 为什么需要 |
|---|---|---|
| `deployment.md` | 单机 compose → 生产形态、备份与恢复、监控 | 现在只有本地跑法，没有上线路径 |
| `development.md` | 新增业务域的完整链路（表 → 实体 → 服务 → 控制器 → 前端注册） | 二次开发目前只能靠读代码 |
| `quickstart.md` | 建物料 → 建 BOM → 发起变更 → 发布文档 | 系统能跑起来，但不知道下一步点什么 |
