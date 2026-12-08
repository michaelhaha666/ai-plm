# 作者与联系方式

## 作者

**周大圣** · FDE 工程师 · 20 年 IT 从业

制造业 AI 落地一线，做过离散制造场景下 PLM / APS / QMS / MES / 企业知识库 / 智能客服等系统的完整落地。
本项目是把「AI 原生的 PLM 应该长什么样」完整实现出来的一份参考实现 —— 不是演示壳子，
是可部署、可二次开发、能进生产的工作底座。

| 渠道 | 地址 |
|---|---|
| GitHub | <https://github.com/michaelhaha666> |
| 邮箱 | <michaelhaha666@gmail.com> |
| 微信 | `dsai812` |

> 加微信请说明来意（例如：PLM 私有化部署 / FDE 培训 / 企业智能体定制），
> 一句话说明你的行业和现在卡在哪，回复会快很多。

## 这个项目想解决什么

传统 PLM 的用法是「人把数据录进去，系统帮你管住」——所以上线后最大的成本永远是**录入和整理**。
本项目的假设相反：**录入、整理、检索、起草、解释这些动作默认交给 AI，人只做判断和签字。**

代码里体现为：写操作按 L0–L4 自治分级，签字位（发布 / 变更批准 / 权限变更 / 对外下发）最高 L2；
AI 的每个能力都有开关和自治级别，关掉入口就消失，不是靠约定。

## 我能提供什么

| 服务 | 说明 | 适合谁 |
|---|---|---|
| **PLM / APS 私有化部署** | 内网单机或多实例部署、U9 / Oracle ERP 对接、备份与监控、上线陪跑 | 有 ERP 但缺研发数据管理的制造企业 |
| **二次开发** | 按你的业务加域（工艺、变更、文档受控、供应商协同等），沿用本项目的权限与迁移体系 | 已有 IT 团队、需要一个底座的企业 |
| **FDE 培训 / 咨询** | FDE（Forward Deployed Engineer）方法论、制造业 AI 落地路径、本项目完整代码走读 | 想转型 AI 落地的工程师、想建内部 AI 能力的团队 |
| **企业智能体定制** | 把 AI 接进你已有的系统（ERP / MES / 钉钉 / 企微），而不是让你换一套系统 | 有存量系统、不想推倒重来的企业 |
| **学习材料 / 工具包** | AI 落地实操手册、提示词与脚本模板、项目代码走读材料 | 个人学习、小团队起步 |

## 遇到问题怎么办

| 情况 | 走哪 |
|---|---|
| 跑不起来、报错、结果不对 | [GitHub Issues](https://github.com/michaelhaha666/ai-plm/issues) —— **首选**，公开可检索，别人也能受益 |
| 想加功能、觉得哪里不好用 | [功能需求模板](https://github.com/michaelhaha666/ai-plm/issues/new?template=feature.yml) |
| 商务合作、私有化、定制开发、培训 | 微信 `dsai812` 或邮箱，说明来意即可 |
| 安全漏洞 | **不要开公开 Issue**，直接发邮件到 <michaelhaha666@gmail.com>，见 [SECURITY.md](SECURITY.md) |

## 贡献

欢迎 Issue 与 PR。提交前请确认：

1. `mvn -q -pl plm-web -am package -DskipTests` 能过；
2. 空库启动后表齐全（当前基线为 96 张业务表）；
3. 不改 `sql/` 下**已发布**的迁移文件（要改数据就新增一个迁移，见 [docs/development.md](docs/development.md)）；
4. 新接口的写操作带权限校验（`aclService.requireDomainPerm`）。

细节见 [CONTRIBUTING.md](CONTRIBUTING.md)。

## 许可

Apache License 2.0，见 [LICENSE](LICENSE)。

使用时请保留 `LICENSE` 与本文件的署名信息。Apache-2.0 §4 要求保留版权声明与 NOTICE，
这条不是形式 —— 它保证代码被二次分发时，作者与出处仍然可追溯。
