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
| 部署、容器、生产形态 | [deployment](deployment.md) |
| 从零加一个新业务域 | [development](development.md) |
| 15 分钟学会用 | [quickstart](quickstart.md) |
| 踩过的坑 | 不公开；对使用者有影响的已并入 [architecture](architecture.md) §8、[quickstart](quickstart.md) §7 |

## 已发布

| 文档 | 内容 |
|---|---|
| [quickstart.md](quickstart.md) | 五步上手（建物料 → 发布 → 搭 BOM → 发起变更 → 建文档），每条命令在空库上实跑过；附 8 个拦截码的含义与处置 |
| [architecture.md](architecture.md) | 模块结构、请求链路与认证、数据模型、权限模型、运行时要点、接口分域、已知限制 |
| [deployment.md](deployment.md) | 三种部署形态、环境变量、备份恢复、健康检查与排障；未实测的项已明确标注 |
| [deploy-aliyun.md](deploy-aliyun.md) | 部署到阿里云（公网 Demo / 单机生产）：选型与内存下限、安全组、镜像加速、备案、演示态加固、不装 Docker 的退路 |
| [development.md](development.md) | 新增业务域的完整链路与验收自查表、常见坑 |

仓库根目录另有三份：

| 文件 | 内容 |
|---|---|
| [../SECURITY.md](../SECURITY.md) | 漏洞报告渠道、安全默认值清单（哪些上线前必须改）、已知安全边界 |
| [../CONTRIBUTING.md](../CONTRIBUTING.md) | 提 Issue / PR 的自查表、迁移文件规则、权限校验写法 |
| [../CHANGELOG.md](../CHANGELOG.md) | 版本记录与已验证清单 |
| [../TIMELINE.md](../TIMELINE.md) | 开发时间线（191 次提交 / 13 个工作日），说明代码的形成过程 |

界面截图在 [images/](images/)（`dashboard.png` / `parts-list.png` / `part-detail.png` / `bom-structure.png`）。

## 待补

| 文档 | 内容 | 为什么需要 |
|---|---|---|
| `process.md` | 工艺路线（路线 / 工序 / MBOM 转换）的使用与扩展 | 工艺域的入口多、闸门多，目前只能靠读代码 |
