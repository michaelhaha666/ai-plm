
/*!40101 SET @OLD_CHARACTER_SET_CLIENT=@@CHARACTER_SET_CLIENT */;
/*!40101 SET @OLD_CHARACTER_SET_RESULTS=@@CHARACTER_SET_RESULTS */;
/*!40101 SET @OLD_COLLATION_CONNECTION=@@COLLATION_CONNECTION */;
/*!50503 SET NAMES utf8mb4 */;
/*!40103 SET @OLD_TIME_ZONE=@@TIME_ZONE */;
/*!40103 SET TIME_ZONE='+00:00' */;
/*!40014 SET @OLD_UNIQUE_CHECKS=@@UNIQUE_CHECKS, UNIQUE_CHECKS=0 */;
/*!40014 SET @OLD_FOREIGN_KEY_CHECKS=@@FOREIGN_KEY_CHECKS, FOREIGN_KEY_CHECKS=0 */;
/*!40101 SET @OLD_SQL_MODE=@@SQL_MODE, SQL_MODE='NO_AUTO_VALUE_ON_ZERO' */;
/*!40111 SET @OLD_SQL_NOTES=@@SQL_NOTES, SQL_NOTES=0 */;
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `ai_autonomy_policy` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `op_code` varchar(64) NOT NULL COMMENT '操作类型编码，如 PART_SEARCH / ECR_DRAFT / PART_RELEASE',
  `name` varchar(100) NOT NULL,
  `module_code` varchar(32) NOT NULL COMMENT '所属业务域（与 AclTargets 同一套取值：PART/BOM/DOC/CHG/MD/SYS）',
  `op_kind` varchar(16) NOT NULL COMMENT 'READ=只读（恒 L0）/ WRITE=写操作',
  `current_level` tinyint NOT NULL DEFAULT '2' COMMENT '当前自治级别 0~4：0 只读 / 1 建议 / 2 起草-确认 / 3 执行+抽检 / 4 自主',
  `max_level` tinyint NOT NULL DEFAULT '2' COMMENT '上限。签字位与不可撤销操作恒 ≤2（CHECK 约束兜底）',
  `signoff` tinyint(1) NOT NULL DEFAULT '0' COMMENT '签字位：发布 / ECO 批准 / 权限变更 / 对外下发 —— 责任主体必须是人',
  `undoable` tinyint(1) NOT NULL DEFAULT '0' COMMENT '能否一键撤销到执行前状态；不能撤销的最高 L2（docs/21 §3.6 规则 4）',
  `sample_rate` decimal(5,4) DEFAULT NULL COMMENT 'L3 抽检比例（0~1）；L3 以下无意义',
  `promote_rule_json` json DEFAULT NULL COMMENT '升级阈值（采纳率/修改率/撤销率 + 最小样本量）；NULL = 尚未量本底，不得升级',
  `demote_rule_json` json DEFAULT NULL COMMENT '自动降级阈值（撤销率/抽检不合格率）；NULL = 尚未量本底',
  `description` varchar(500) DEFAULT NULL,
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_autonomy_op` (`tenant_id`,`op_code`,`deleted_at`),
  KEY `idx_autonomy_module` (`module_code`),
  CONSTRAINT `ck_autonomy_level_cap` CHECK ((`current_level` <= `max_level`)),
  CONSTRAINT `ck_autonomy_level_range` CHECK (((`current_level` between 0 and 4) and (`max_level` between 0 and 4))),
  CONSTRAINT `ck_autonomy_read_l0` CHECK (((`op_kind` <> _utf8mb4'READ') or ((`current_level` = 0) and (`max_level` = 0)))),
  CONSTRAINT `ck_autonomy_signoff_cap` CHECK (((`signoff` = 0) or (`max_level` <= 2))),
  CONSTRAINT `ck_autonomy_undo_cap` CHECK (((`undoable` = 1) or (`max_level` <= 2)))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='AI 自治级别（L0~L4）：级别是数据，升降级 = 改一行，签字位上限由 CHECK 钉死';
/*!40101 SET character_set_client = @saved_cs_client */;

INSERT INTO `ai_autonomy_policy` VALUES (8600,1,'PART_SEARCH','一句话检索','PART','READ',0,0,0,0,NULL,NULL,NULL,'AI 只调用只读工具，不落库',0,1,'2026-12-03 02:32:04.417',NULL,'2026-12-03 02:32:04.417'),(8601,1,'BOM_DIFF_SUMMARY','BOM 差异摘要','BOM','READ',0,0,0,0,NULL,NULL,NULL,'差异由代码算出，AI 只写摘要',0,1,'2026-12-03 02:32:04.417',NULL,'2026-12-03 02:32:04.417'),(8602,1,'WHERE_USED_EXPLAIN','反查影响解释','BOM','READ',0,0,0,0,NULL,NULL,NULL,'影响项集合由闭包表算出，AI 只解释（输出必须是计算结果的子集）',0,1,'2026-12-03 02:32:04.417',NULL,'2026-12-03 02:32:04.417'),(8610,1,'BOM_IMPORT_MAPPING','BOM 导入列映射','BOM','WRITE',2,3,0,1,NULL,NULL,NULL,'映射结果只影响导入预览，可撤销',0,1,'2026-12-03 02:32:04.417',NULL,'2026-12-03 02:32:04.417'),(8611,1,'PART_ATTR_FILL','草稿态物料属性填充','PART','WRITE',2,3,0,1,1.0000,NULL,NULL,'仅限检出中的工作副本；撤销 = 恢复执行前属性快照（V1_30 起可升 L3，100% 抽检起步）',0,1,'2026-12-03 02:32:04.417',NULL,'2026-12-03 02:32:08.699'),(8612,1,'ECR_DRAFT','ECR 起草','CHG','WRITE',2,2,0,0,NULL,NULL,NULL,'P3 样板域（UC-AI-03）：AI 起草、人确认后才建 ECR；建成的 ECR 带 AI 标记。不可撤销（ECR 一建就有编号与审批链），上限 L2',0,1,'2026-12-03 02:32:04.417',NULL,'2026-12-03 02:32:08.701'),(8620,1,'PART_RELEASE','发布 / 作废已发布对象','PART','WRITE',2,2,1,0,NULL,NULL,NULL,'签字位：\"已发布\"是不可变边界',0,1,'2026-12-03 02:32:04.417',NULL,'2026-12-03 02:32:04.417'),(8621,1,'ECO_APPROVE','ECO 批准与执行','CHG','WRITE',2,2,1,0,NULL,NULL,NULL,'签字位：唯一跨域批量写的操作',0,1,'2026-12-03 02:32:04.417',NULL,'2026-12-03 02:32:04.417'),(8622,1,'PERM_CHANGE','权限 / 角色 / 密级变更','SYS','WRITE',2,2,1,0,NULL,NULL,NULL,'签字位：AI 给自己或他人提权是最高风险',0,1,'2026-12-03 02:32:04.417',NULL,'2026-12-03 02:32:04.417'),(8623,1,'EXTERNAL_PUBLISH','对外下发（ERP / MES）','BOM','WRITE',2,2,1,0,NULL,NULL,NULL,'签字位：下发后 PLM 侧撤不回',0,1,'2026-12-03 02:32:04.417',NULL,'2026-12-03 02:32:04.417'),(8624,1,'ECO_REVIEW_SUMMARY','变更审批摘要','CHG','READ',0,0,0,0,NULL,NULL,NULL,'代码算出审批要看的事实（影响项 / 未发布对象 / 锁 / 紧急 / 通知单），AI 只写摘要；引用编码必须出自计算结果',0,1,'2026-12-03 02:32:08.703',NULL,'2026-12-03 02:32:08.703'),(8625,1,'NOTICE_COMPOSE','通知单正文起草','CHG','READ',0,0,0,0,NULL,NULL,NULL,'只产出文字填进表单、不落库；人修改后自己点发布（P3 AI 验收 ④）',0,1,'2026-12-03 02:32:08.703',NULL,'2026-12-03 02:32:08.703'),(8626,1,'IMPACT_EXPLAIN','影响分析逐项解释','CHG','READ',0,0,0,0,NULL,NULL,NULL,'影响项 / 候选与风险标记由代码算出，AI 只逐项解释；引用编码必须出自计算结果，AI 没写到的项给代码说明',0,1,'2026-12-03 02:32:10.358',NULL,'2026-12-03 02:32:10.358'),(8627,1,'WORKBENCH_BRIEFING','工作台每日简报','SYS','READ',0,0,0,0,NULL,NULL,NULL,'待办事实由代码按当前用户权限算出，AI 只写简报；同日事实不变复用缓存，不重复花额度',0,1,'2026-12-03 02:32:10.358',NULL,'2026-12-03 02:32:10.358'),(8628,1,'BOM_ANOMALY_HINT','BOM 语义异常提示','BOM','READ',0,0,0,0,NULL,NULL,NULL,'规则与统计由代码判，AI 只判材质与件是否相符；只提示、不改 BOM；AI 只能点本 BOM 里的行',0,1,'2026-12-03 02:32:11.052',NULL,'2026-12-03 02:32:11.052'),(8629,1,'PART_CLASSIFY_SUGGEST','物料分类建议','PART','WRITE',1,2,0,0,NULL,NULL,NULL,'L1：已归类的相似件投票 + AI 在现有分类树里挑；人点选才归类（走分类服务、审计记人）',0,1,'2026-12-03 02:32:11.199',NULL,'2026-12-03 02:32:11.199'),(8630,1,'CLASSIFICATION_TREE_DRAFT','分类树起草','MD','WRITE',2,2,0,0,NULL,NULL,NULL,'L2：代码从未归类物料名里提取核心词与件数，AI 把核心词组织成两层分类树；管理员确认才建节点',0,1,'2026-12-03 02:32:11.199',NULL,'2026-12-03 02:32:11.199'),(8631,1,'DOC_SECURITY_SUGGEST','密级与发放范围建议','DOC','WRITE',1,2,0,0,NULL,NULL,NULL,'L1：密级候选（关联件的文档密级 + AI 读标题与正文）与发放对象候选（同件 / 同类文档的历史发放）；建议本身不是签字位（签字位只有 4 个，C17-9 锁定），采纳 = 人改密级，上限 L2',0,1,'2026-12-03 02:32:11.199',NULL,'2026-12-03 02:32:11.199'),(8632,1,'IMPORT_TEMPLATE_DRAFT','导入模板起草','SYS','WRITE',2,2,0,0,NULL,NULL,NULL,'L2：以同业务类型的模板为字段全集与规则来源，AI 只判断样例文件的列对应哪个字段；管理员确认才建模板',0,1,'2026-12-03 02:32:11.199',NULL,'2026-12-03 02:32:11.199'),(8633,1,'INTEGRATION_DIAGNOSE','集成失败诊断','MD','READ',0,0,0,0,NULL,NULL,NULL,'失败归类、现状事实与重放建议由代码判，AI 只写结论 / 原因 / 建议；与代码建议相反时以代码为准；重放由人点',0,1,'2026-12-03 02:32:11.252',NULL,'2026-12-03 02:32:11.252');
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `ai_briefing` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `user_id` bigint unsigned NOT NULL COMMENT '简报是给谁的（事实按此人的权限算）',
  `brief_date` date NOT NULL,
  `facts_hash` char(64) NOT NULL COMMENT '事实 JSON 的 SHA-256：事实一变就重写，不会拿旧简报讲新情况',
  `facts_json` json DEFAULT NULL COMMENT '写这份简报时依据的事实（追溯"AI 当时看到了什么"）',
  `brief_text` text,
  `model_ref` varchar(128) DEFAULT NULL,
  `prompt_version` varchar(64) DEFAULT NULL,
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_briefing` (`tenant_id`,`user_id`,`brief_date`,`facts_hash`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='工作台每日简报缓存（只存 AI 写的；同人同日同事实复用）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `ai_draft` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `op_code` varchar(64) NOT NULL COMMENT '操作类型 → ai_autonomy_policy.op_code',
  `status` varchar(16) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING / CONFIRMED / REJECTED / STALE / FAILED / EXPIRED',
  `target_type` varchar(50) NOT NULL COMMENT '目标业务域（AclTargets）',
  `target_id` bigint unsigned DEFAULT NULL,
  `target_name` varchar(255) DEFAULT NULL COMMENT '给人看的目标标识，如物料编码',
  `summary` varchar(500) NOT NULL COMMENT '一句话说明这份草稿要做什么（审阅队列的标题）',
  `payload_json` json NOT NULL COMMENT 'AI 起草的动作参数',
  `final_payload_json` json DEFAULT NULL COMMENT '确认时实际执行的参数（人可改）',
  `modified` tinyint(1) NOT NULL DEFAULT '0' COMMENT '人确认前是否改过参数',
  `before_json` json DEFAULT NULL COMMENT '起草时的目标状态快照；确认时不一致 → STALE',
  `after_json` json DEFAULT NULL COMMENT '★ L3 执行后快照：撤销前重算现状与它比，不一致（执行后又被人改过）就拒绝撤销',
  `preview_json` json DEFAULT NULL COMMENT '变更预览（字段级 旧值 → 新值），确认卡片直接渲染它',
  `reason` varchar(500) DEFAULT NULL COMMENT '拒绝理由 / 过期或失败原因',
  `result_json` varchar(2000) DEFAULT NULL COMMENT '确认后的执行回执（如导入任务号），由 DraftAction.apply 返回',
  `sampled` tinyint(1) NOT NULL DEFAULT '0' COMMENT 'L3 执行时是否被抽中人工复核（按 ai_autonomy_policy.sample_rate）',
  `review_state` varchar(16) DEFAULT NULL COMMENT 'L3 抽检：PENDING 待复核 / PASS 复核通过 / FAIL 复核不通过（FAIL 即自动撤销）',
  `reviewed_by` bigint unsigned DEFAULT NULL,
  `reviewed_at` datetime(3) DEFAULT NULL,
  `undone_by` bigint unsigned DEFAULT NULL,
  `undone_at` datetime(3) DEFAULT NULL,
  `undo_reason` varchar(500) DEFAULT NULL,
  `autonomy_level` tinyint NOT NULL COMMENT '起草时生效的自治级别快照',
  `ai_session_id` varchar(64) DEFAULT NULL,
  `model_ref` varchar(128) DEFAULT NULL,
  `prompt_version` varchar(64) DEFAULT NULL,
  `confirmed_by` bigint unsigned DEFAULT NULL COMMENT '具名确认 / 拒绝的人 → sys_user.id',
  `decided_at` datetime(3) DEFAULT NULL,
  `expires_at` datetime(3) NOT NULL COMMENT '超过即 EXPIRED，不能再确认',
  `created_by` bigint unsigned DEFAULT NULL COMMENT '以谁的身份起草（发起 AI 的那个人）',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  KEY `idx_draft_queue` (`tenant_id`,`status`,`created_at`),
  KEY `idx_draft_target` (`target_type`,`target_id`),
  KEY `idx_draft_session` (`ai_session_id`),
  KEY `idx_draft_review` (`tenant_id`,`review_state`,`created_at`),
  CONSTRAINT `ck_draft_decided` CHECK (((`status` not in (_utf8mb4'CONFIRMED',_utf8mb4'REJECTED')) or ((`confirmed_by` is not null) and (`decided_at` is not null)))),
  CONSTRAINT `ck_draft_executed` CHECK (((`status` not in (_utf8mb4'EXECUTED',_utf8mb4'UNDONE')) or (`autonomy_level` >= 3))),
  CONSTRAINT `ck_draft_review` CHECK (((`review_state` is null) or (`review_state` in (_utf8mb4'PENDING',_utf8mb4'PASS',_utf8mb4'FAIL')))),
  CONSTRAINT `ck_draft_status` CHECK ((`status` in (_utf8mb4'PENDING',_utf8mb4'CONFIRMED',_utf8mb4'REJECTED',_utf8mb4'STALE',_utf8mb4'FAILED',_utf8mb4'EXPIRED',_utf8mb4'EXECUTED',_utf8mb4'UNDONE'))),
  CONSTRAINT `ck_draft_undone` CHECK (((`status` <> _utf8mb4'UNDONE') or ((`undone_by` is not null) and (`undone_at` is not null))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='AI 起草-确认（L2）的草稿：确认前业务表零变化，审阅队列的数据源';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `ai_llm_usage` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `plugin_code` varchar(64) NOT NULL,
  `model` varchar(128) DEFAULT NULL COMMENT '厂商返回的实际模型名（别名会被转到新模型，以这里为准）',
  `data_level` varchar(16) DEFAULT NULL COMMENT '本次发送数据的最高密级',
  `prompt_tokens` int DEFAULT NULL,
  `completion_tokens` int DEFAULT NULL,
  `cost_cny` decimal(12,6) DEFAULT NULL COMMENT '★ 按插件 config_json 里的单价折算；单价未配时为 NULL（预算闸门会把它当作"无法证明没超"）',
  `duration_ms` int DEFAULT NULL,
  `created_by` bigint unsigned DEFAULT NULL COMMENT '发起人（AI 不拥有人没有的权限，花的钱也记在人头上）',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  KEY `idx_usage_month` (`tenant_id`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='模型调用用量与折算金额（月度预算闸门的依据）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `ai_metric_baseline` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `window_days` int NOT NULL COMMENT '统计窗口（天）',
  `window_start` datetime(3) NOT NULL,
  `window_end` datetime(3) NOT NULL,
  `metrics_json` json NOT NULL COMMENT '量出来的全部指标（与 /api/ai/metrics 返回同形）',
  `note` varchar(500) NOT NULL COMMENT '★ 必填：数据来源与用途，如"客户试运行第 2~4 周，用于定 PART_ATTR_FILL 升 L3 阈值"',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  KEY `idx_baseline_time` (`tenant_id`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='减人指标本底快照（只追加；定自治升级阈值与模块减人目标的依据）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `ai_suggestion` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `op_code` varchar(64) NOT NULL COMMENT 'ai_autonomy_policy.op_code',
  `target_type` varchar(32) NOT NULL,
  `target_id` bigint unsigned DEFAULT NULL,
  `target_name` varchar(255) DEFAULT NULL,
  `candidates_json` json NOT NULL COMMENT '给人看的候选（含来源 CODE / AI 与理由），顺序即推荐顺序',
  `status` varchar(16) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING / ADOPTED / DISMISSED',
  `chosen_index` int DEFAULT NULL COMMENT '人选了第几个（0 起）；非 0 说明没选 AI 排第一的那个',
  `chosen_json` json DEFAULT NULL COMMENT '多选（如发放对象）时选中的全部序号；单选时与 chosen_index 一致',
  `decided_by` bigint unsigned DEFAULT NULL,
  `decided_at` datetime(3) DEFAULT NULL,
  `model_ref` varchar(128) DEFAULT NULL,
  `prompt_version` varchar(64) DEFAULT NULL,
  `ai_session_id` varchar(64) DEFAULT NULL,
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  KEY `idx_sugg_op_time` (`tenant_id`,`op_code`,`created_at`),
  KEY `idx_sugg_target` (`tenant_id`,`target_type`,`target_id`),
  CONSTRAINT `ck_sugg_status` CHECK ((`status` in (_utf8mb4'PENDING',_utf8mb4'ADOPTED',_utf8mb4'DISMISSED')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='L1 建议留痕：AI 给的候选与人的选择（采纳率的唯一来源）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `attachment` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `owner_type` varchar(30) NOT NULL COMMENT 'PART/DOC/CHANGE_ORDER/…',
  `owner_id` bigint unsigned NOT NULL,
  `file_id` bigint unsigned NOT NULL,
  `purpose` varchar(50) DEFAULT NULL COMMENT '主文件/附件/预览图/轻量化',
  `sort_order` int NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '最后修改时间，由 DB 维护（应用不写）',
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  KEY `idx_att_owner` (`owner_type`,`owner_id`),
  KEY `idx_att_file` (`file_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='通用附件';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `bom_baseline` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `baseline_code` varchar(64) NOT NULL COMMENT '基线编码（人可读，如 BASE-2026-DVT1）',
  `name` varchar(200) NOT NULL,
  `part_id` bigint unsigned DEFAULT NULL COMMENT '顶层物料（这棵树是谁的）',
  `part_revision_id` bigint unsigned DEFAULT NULL COMMENT '★ 顶层物料的**具体版本**：基线必须锁版本，否则"基线"指向的是会变的东西',
  `structure_id` bigint unsigned DEFAULT NULL COMMENT '来源 BOM 结构',
  `snapshot_id` bigint unsigned DEFAULT NULL COMMENT '★ 定格的那一份快照；写入后不再变（重指 = 另一条基线）',
  `frozen_hash` char(64) DEFAULT NULL COMMENT '★ 冻结时的内容指纹（= 当时 bom_snapshot.content_hash）；判"当前是否已偏离基线"用它',
  `frozen_node_count` int DEFAULT NULL COMMENT '冻结时的节点数',
  `frozen_json` json DEFAULT NULL COMMENT '★ 冻结时的整棵展开树副本：快照会被重发布覆盖 / 被撤销删除，基线内容不能跟着没',
  `state` varchar(20) NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT/FROZEN/RELEASED/OBSOLETE',
  `description` text,
  `baseline_date` date DEFAULT NULL COMMENT '基线日期（业务口径，可早于建单时间）',
  `frozen_at` datetime(3) DEFAULT NULL,
  `frozen_by` bigint unsigned DEFAULT NULL,
  `released_at` datetime(3) DEFAULT NULL,
  `change_id` bigint unsigned DEFAULT NULL COMMENT '由哪张变更单建立（可空：也能手工基线化）',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bl_code` (`tenant_id`,`baseline_code`,`deleted_at`),
  KEY `idx_bl_part` (`part_id`,`state`),
  KEY `idx_bl_snapshot` (`snapshot_id`),
  KEY `idx_bl_change` (`change_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='BOM 基线（命名 + 冻结的正式配置，与每次发布生成的快照**不是一回事**）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `bom_closure` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `structure_id` bigint unsigned NOT NULL COMMENT '限定在同一棵 BOM 树内，跨树不混',
  `ancestor_part_id` bigint unsigned NOT NULL,
  `descendant_part_id` bigint unsigned NOT NULL,
  `depth` smallint NOT NULL COMMENT '1=直接子件',
  `path_line` varchar(500) DEFAULT NULL COMMENT '行号路径 10/20/30，用于定位',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bom_closure` (`structure_id`,`ancestor_part_id`,`descendant_part_id`),
  KEY `idx_bc_desc` (`structure_id`,`descendant_part_id`,`depth`) COMMENT '反查「这个零件被哪些父件用到」',
  KEY `idx_bc_anc` (`structure_id`,`ancestor_part_id`,`depth`),
  KEY `idx_bc_desc_part` (`descendant_part_id`,`tenant_id`,`depth`) COMMENT '全局反查：这个零件被哪些父件用到（跨结构）'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='BOM 闭包表（祖先-后代物化，用于反查与快速展开）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `bom_line` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `structure_id` bigint unsigned NOT NULL,
  `line_number` varchar(20) NOT NULL COMMENT 'BOM 行号 10/20/30…（留间隔便于插行）',
  `child_part_id` bigint unsigned NOT NULL COMMENT '子件主数据',
  `child_revision_id` bigint unsigned DEFAULT NULL COMMENT 'NULL=非精确引用(跟随最新)；非空=锁定到该大版本',
  `resolved_revision_id` bigint unsigned DEFAULT NULL COMMENT '非精确引用的解析缓存，展开时直接 JOIN',
  `quantity` decimal(18,6) NOT NULL DEFAULT '1.000000',
  `unit` varchar(30) DEFAULT NULL,
  `find_number` varchar(500) DEFAULT NULL COMMENT '位号/元件序号，电子件如 R1,R2,C5；机械件为件号标注',
  `reference_designator_type` varchar(30) DEFAULT NULL COMMENT '位号类型：单一/范围/列表',
  `optional` tinyint(1) NOT NULL DEFAULT '0' COMMENT '可选件：非必备装配件',
  `phantom` tinyint(1) NOT NULL DEFAULT '0' COMMENT '虚拟件：不产生实物，展开时下钻',
  `sort_order` int NOT NULL DEFAULT '0',
  `remark` varchar(500) DEFAULT NULL,
  `unit_cost` decimal(18,6) DEFAULT NULL COMMENT '单位成本快照，用于成本卷积（仅冗余，权威在 ERP）',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bom_line_no` (`structure_id`,`line_number`,`deleted_at`),
  KEY `idx_bl_child_part` (`child_part_id`),
  KEY `idx_bl_child_rev` (`child_revision_id`),
  KEY `idx_bl_resolved` (`resolved_revision_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='BOM 行（对应 Windchill WTPartUsageLink / docdoku PartUsageLink）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `bom_snapshot` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `structure_id` bigint unsigned NOT NULL,
  `snapshot_json` json NOT NULL COMMENT '展开后的整棵树，节点含 line/depth/path/partNumber/qty/findNo',
  `node_count` int NOT NULL DEFAULT '0',
  `max_depth` int NOT NULL DEFAULT '0',
  `content_hash` char(64) NOT NULL COMMENT 'SHA-256，用于快速判等与差异比对',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '最后修改时间，由 DB 维护（应用不写）',
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bom_snap` (`structure_id`),
  KEY `idx_snap_hash` (`content_hash`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='BOM 快照（已发布 BOM 的预展开结果）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `bom_structure` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `parent_part_revision_id` bigint unsigned NOT NULL COMMENT 'BOM 归属的父件大版本',
  `view_code` varchar(50) NOT NULL DEFAULT 'DESIGN' COMMENT '设计/制造/采购视图，与父件视图可不同',
  `state_code` varchar(50) NOT NULL DEFAULT 'INWORK' COMMENT 'BOM 自身状态：草稿/已发布',
  `source` varchar(30) NOT NULL DEFAULT 'MANUAL' COMMENT 'MANUAL/CAD_IMPORT/ERP_SYNC/COPY_FROM',
  `source_ref` varchar(200) DEFAULT NULL COMMENT '来源标识（如 CAD 装配体文件名）',
  `node_count` int NOT NULL DEFAULT '0' COMMENT '展开后总节点数，冗余加速',
  `max_depth` int NOT NULL DEFAULT '0' COMMENT '最大层级，冗余加速',
  `content_hash` char(64) DEFAULT NULL COMMENT '内容指纹缓存（walk 规范形 SHA-256，BomContentFingerprint 计算）；NULL=未计算或已被子孙结构改动失效。快照新鲜度以此比对，不用时间戳（E7，docs/13 §11）',
  `published_at` datetime(3) DEFAULT NULL,
  `published_by` bigint unsigned DEFAULT NULL,
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `site_code` varchar(32) NOT NULL DEFAULT '*' COMMENT '站点/工厂；*=通用（未分站点）。★ NOT NULL + 默认值参与唯一键，NULL 会让唯一约束失效',
  `line_code` varchar(32) NOT NULL DEFAULT '*' COMMENT '产线；*=该站点下全产线通用',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bom_struct` (`parent_part_revision_id`,`view_code`,`site_code`,`line_code`,`deleted_at`),
  KEY `idx_bom_state` (`state_code`),
  KEY `idx_bom_site` (`tenant_id`,`site_code`,`line_code`,`deleted_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='BOM 结构头（父件大版本 × 视图）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `bom_substitute` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `bom_line_id` bigint unsigned NOT NULL COMMENT '挂载点：某一行 BOM',
  `source_part_id` bigint unsigned NOT NULL COMMENT '被替代方（=该行的 child_part）',
  `substitute_part_id` bigint unsigned NOT NULL COMMENT '替代件',
  `substitute_type` varchar(20) NOT NULL DEFAULT 'EQUIVALENT' COMMENT 'EQUIVALENT=完全等同 / PARTIAL=部分可替 / COMPLETE=完全替代 / SUBSTITUTE=备选',
  `quantity` decimal(18,6) NOT NULL DEFAULT '1.000000' COMMENT '1 个原件的替换用量（可为分数）',
  `unit` varchar(30) DEFAULT NULL,
  `priority` int NOT NULL DEFAULT '1' COMMENT '多替代件时优先序，越小越先',
  `enabled` tinyint(1) NOT NULL DEFAULT '1',
  `remark` varchar(500) DEFAULT NULL,
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_bom_sub` (`bom_line_id`,`substitute_part_id`,`deleted_at`),
  KEY `idx_bs_sub_part` (`substitute_part_id`),
  KEY `idx_bs_src_part` (`source_part_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='BOM 行替代件（局部替代）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `bom_substitute_group` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `parent_part_revision_id` bigint unsigned NOT NULL,
  `group_code` varchar(50) NOT NULL,
  `name` varchar(200) NOT NULL,
  `atomic_replace` tinyint(1) NOT NULL DEFAULT '1' COMMENT '1=必须整组替换，不允许拆开换',
  `state_code` varchar(50) NOT NULL DEFAULT 'DRAFT' COMMENT '仅 RELEASED 参与下游解析',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sub_group` (`parent_part_revision_id`,`group_code`,`deleted_at`),
  KEY `idx_sg_state` (`state_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='成组替代组头';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `bom_substitute_group_member` (
  `id` bigint unsigned NOT NULL,
  `group_id` bigint unsigned NOT NULL,
  `member_side` varchar(20) NOT NULL COMMENT 'SOURCE=原料侧 / SUBSTITUTE=替代侧',
  `bom_line_id` bigint unsigned DEFAULT NULL COMMENT 'SOURCE 侧填此项',
  `part_id` bigint unsigned DEFAULT NULL COMMENT 'SUBSTITUTE 侧填此项',
  `quantity` decimal(18,6) NOT NULL DEFAULT '1.000000',
  `unit` varchar(30) DEFAULT NULL,
  `sort_order` int NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  KEY `idx_sgm_group` (`group_id`,`member_side`),
  KEY `idx_sgm_line` (`bom_line_id`),
  KEY `idx_sgm_part` (`part_id`),
  CONSTRAINT `chk_sgm_side` CHECK ((((`member_side` = _utf8mb4'SOURCE') and (`bom_line_id` is not null) and (`part_id` is null)) or ((`member_side` = _utf8mb4'SUBSTITUTE') and (`part_id` is not null) and (`bom_line_id` is null))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='成组替代成员（N:M）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `change_action_log` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `change_id` bigint unsigned NOT NULL,
  `affected_item_id` bigint unsigned DEFAULT NULL,
  `action` varchar(50) NOT NULL COMMENT 'SUBMIT/APPROVE/REJECT/REVISE/OBSOLETE/RELEASE/CLOSE',
  `from_state` varchar(50) DEFAULT NULL,
  `to_state` varchar(50) DEFAULT NULL,
  `target_type` varchar(30) DEFAULT NULL,
  `target_id` bigint unsigned DEFAULT NULL,
  `detail_json` json DEFAULT NULL,
  `operator_id` bigint unsigned DEFAULT NULL,
  `operated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  KEY `idx_cal_change` (`change_id`,`operated_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='变更操作日志（审计）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `change_affected_item` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `change_id` bigint unsigned NOT NULL COMMENT '所属 ECR 或 ECO',
  `target_type` varchar(30) NOT NULL COMMENT 'PART_REVISION/DOC_REVISION/BOM_LINE/BOM_STRUCTURE',
  `target_id` bigint unsigned NOT NULL,
  `target_revision` varchar(10) DEFAULT NULL COMMENT '受影响时的大版本快照',
  `impact_type` varchar(30) NOT NULL DEFAULT 'REVISE' COMMENT 'REVISE=升版 / REDLINE=红线标记 / OBSOLETE=失效 / NO_CHANGE=评估后确认不影响',
  `source` varchar(20) NOT NULL DEFAULT 'AUTO' COMMENT 'AUTO=系统反查 / MANUAL=人工添加',
  `impact_reason` varchar(500) DEFAULT NULL COMMENT '为什么会受影响（反查路径）',
  `new_revision_id` bigint unsigned DEFAULT NULL COMMENT '执行升版后产生的新版本 id',
  `new_target_id` bigint unsigned DEFAULT NULL COMMENT '变号/替代后指向的新对象 id（RENUMBER 策略时非空）',
  `old_label` varchar(20) DEFAULT NULL COMMENT '执行前的大版本标签（A/B/C），AC-4 的"原版本 → 新版本"左侧',
  `new_label` varchar(20) DEFAULT NULL COMMENT '执行后的大版本标签，AC-4 右侧',
  `exec_state` varchar(20) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/DONE/SKIPPED/FAILED',
  `locked` tinyint(1) NOT NULL DEFAULT '0' COMMENT '业务锁：1 = 被本变更单锁住，任何人（含 ADMIN）不可检出',
  `locked_at` datetime(3) DEFAULT NULL COMMENT '加锁时间',
  `locked_by` bigint unsigned DEFAULT NULL COMMENT '加锁人',
  `exec_note` varchar(500) DEFAULT NULL,
  `exec_at` datetime(3) DEFAULT NULL,
  `exec_by` bigint unsigned DEFAULT NULL,
  `sort_order` int NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL COMMENT '创建人 → sys_user.id；存量数据可为 NULL',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '最后修改时间，由 DB 维护（应用不写）',
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_cai` (`change_id`,`target_type`,`target_id`),
  KEY `idx_cai_change` (`change_id`,`exec_state`),
  KEY `idx_cai_target` (`target_type`,`target_id`) COMMENT '反查：这个物料被哪些未关闭变更影响'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='变更影响项（闭环核心）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `change_issue` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `issue_no` varchar(50) NOT NULL,
  `title` varchar(200) NOT NULL,
  `description` text,
  `source_type` varchar(30) DEFAULT NULL COMMENT 'CUSTOMER客户/INTERNAL内部/SUPPLIER供应商/QUALITY质量/PRODUCTION生产',
  `source_ref` varchar(200) DEFAULT NULL COMMENT '来源单号（客诉单/8D/质量问题单）',
  `initiator` varchar(100) DEFAULT NULL COMMENT '外部提出人（客户名/供应商名，非系统用户）',
  `severity` varchar(20) NOT NULL DEFAULT 'MEDIUM',
  `state_code` varchar(50) NOT NULL DEFAULT 'OPEN' COMMENT 'OPEN/ANALYZING/PLANNED/RESOLVED/CLOSED',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_issue_no` (`tenant_id`,`issue_no`,`deleted_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='变更问题（docdoku ChangeIssue）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `change_item` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `change_no` varchar(50) NOT NULL COMMENT '变更编号，由编码规则生成',
  `change_type` varchar(10) NOT NULL COMMENT 'ECR=变更申请 / ECO=变更单',
  `name` varchar(200) NOT NULL,
  `description` text,
  `priority` varchar(20) NOT NULL DEFAULT 'MEDIUM' COMMENT 'LOW/MEDIUM/HIGH/URGENT',
  `category` varchar(50) DEFAULT NULL COMMENT '设计变更/工艺变更/物料替代/供应商变更',
  `state_code` varchar(50) NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT/SUBMITTED/UNDER_REVIEW/APPROVED/REJECTED/IMPLEMENTING/CLOSED/CANCELLED',
  `author_id` bigint unsigned NOT NULL COMMENT '发起人',
  `assignee_id` bigint unsigned DEFAULT NULL COMMENT '当前受理人',
  `owner_org_id` bigint unsigned DEFAULT NULL,
  `container_id` bigint unsigned DEFAULT NULL,
  `milestone_code` varchar(50) DEFAULT NULL COMMENT '里程碑门槛（docdoku Milestone），如此变更必须在 DVT 节点前关闭',
  `target_date` date DEFAULT NULL COMMENT '要求完成日期',
  `submitted_at` datetime(3) DEFAULT NULL,
  `approved_at` datetime(3) DEFAULT NULL,
  `approved_by` bigint unsigned DEFAULT NULL,
  `closed_at` datetime(3) DEFAULT NULL,
  `process_instance_id` varchar(64) DEFAULT NULL COMMENT '挂工作流实例 id（复杂审批仍走流程引擎）',
  `emergency` tinyint(1) NOT NULL DEFAULT '0' COMMENT '紧急变更：1 = 走快车道（可先执行后补签）',
  `emergency_reason` varchar(500) DEFAULT NULL COMMENT '走快车道的理由（必填 —— "紧急"不能是一个无需解释的状态）',
  `emergency_by` bigint unsigned DEFAULT NULL COMMENT '谁批准走快车道',
  `emergency_at` datetime(3) DEFAULT NULL,
  `executed_before_sign` tinyint(1) NOT NULL DEFAULT '0' COMMENT '★ 是否在审批完成前就执行了（这是快车道的**事实记录**，不是开关）',
  `countersign_state` varchar(20) NOT NULL DEFAULT 'NONE' COMMENT 'NONE/PENDING/DONE/REJECTED；PENDING = 已执行待补签（显性欠账）',
  `countersigned_by` bigint unsigned DEFAULT NULL,
  `countersigned_at` datetime(3) DEFAULT NULL,
  `countersign_comment` varchar(500) DEFAULT NULL,
  `ai_draft_id` bigint unsigned DEFAULT NULL COMMENT '★ 由哪份 AI 草稿确认后建成（NULL = 人手建）。标记的是来源，不是责任：确认人才是责任人',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_change_no` (`tenant_id`,`change_no`,`deleted_at`),
  KEY `idx_ci_type_state` (`change_type`,`state_code`),
  KEY `idx_ci_assignee` (`assignee_id`,`state_code`),
  KEY `idx_ci_countersign` (`countersign_state`,`state_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='变更基表（ECR/ECO 共用，单表+判别列）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `change_notice` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `notice_no` varchar(50) NOT NULL,
  `change_id` bigint unsigned NOT NULL COMMENT '所属 ECO（change_item 中 change_type=ECO）',
  `notice_type` varchar(30) NOT NULL DEFAULT 'EXECUTED' COMMENT 'EXECUTED=执行通知 / PENDING=事先告知 / PLANNED=计划执行',
  `title` varchar(200) NOT NULL,
  `content` text,
  `effectivity_json` json DEFAULT NULL COMMENT '生效性摘要——通知的本质是"何时起生效"',
  `attachment_json` json DEFAULT NULL COMMENT '附件清单（图号+版本）；不填时由 ECO 受影响项自动生成',
  `state` varchar(20) NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT/ISSUED/PARTIAL/CLOSED',
  `channels` varchar(200) DEFAULT NULL COMMENT '本次使用的通道清单，逗号分隔',
  `issued_at` datetime(3) DEFAULT NULL,
  `issued_by` bigint unsigned DEFAULT NULL,
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '最后修改时间，由 DB 维护（应用不写）',
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_notice_no` (`tenant_id`,`notice_no`,`deleted_at`),
  KEY `idx_cn_change` (`change_id`,`state`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='变更通知单（客户需求第25条点名的两大交付物之一）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `change_notice_recipient` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `notice_id` bigint unsigned NOT NULL,
  `group_id` bigint unsigned DEFAULT NULL COMMENT '由通知组展开而来时记录来源，便于解释"为什么通知了他"',
  `recipient_type` varchar(16) NOT NULL DEFAULT 'USER' COMMENT 'USER/ROLE/ORG/EXTERNAL',
  `recipient_id` bigint unsigned DEFAULT NULL,
  `recipient_name` varchar(200) DEFAULT NULL COMMENT '外部收件人',
  `channel_code` varchar(50) NOT NULL DEFAULT 'SYSTEM',
  `ack_state` varchar(20) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/SENT/READ/ACKED/FAILED',
  `sent_at` datetime(3) DEFAULT NULL,
  `read_at` datetime(3) DEFAULT NULL,
  `ack_at` datetime(3) DEFAULT NULL,
  `fail_reason` varchar(500) DEFAULT NULL,
  `attachment_json` json DEFAULT NULL COMMENT '本次通知附带的受控文件清单',
  `created_by` bigint unsigned DEFAULT NULL COMMENT '创建人 → sys_user.id；存量数据可为 NULL',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '最后修改时间，由 DB 维护（应用不写）',
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  PRIMARY KEY (`id`),
  KEY `idx_cnr_notice` (`notice_id`,`ack_state`),
  KEY `idx_cnr_recipient` (`recipient_type`,`recipient_id`,`ack_state`),
  KEY `idx_cnr_group` (`group_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='变更通知收件人与回执';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `change_order_request` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `eco_id` bigint unsigned NOT NULL COMMENT '指向 change_item 中 change_type=ECO 的行',
  `ecr_id` bigint unsigned NOT NULL,
  `created_by` bigint unsigned DEFAULT NULL COMMENT '创建人 → sys_user.id；存量数据可为 NULL',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '最后修改时间，由 DB 维护（应用不写）',
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_eco_ecr` (`eco_id`,`ecr_id`),
  KEY `idx_eor_ecr` (`ecr_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='ECO-ECR 关联';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `change_request_issue` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `ecr_id` bigint unsigned NOT NULL COMMENT '指向 change_item 中 change_type=ECR 的行',
  `issue_id` bigint unsigned NOT NULL,
  `created_by` bigint unsigned DEFAULT NULL COMMENT '创建人 → sys_user.id；存量数据可为 NULL',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '最后修改时间，由 DB 维护（应用不写）',
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ecr_issue` (`ecr_id`,`issue_id`),
  KEY `idx_eri_issue` (`issue_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='ECR-问题 关联';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `config_item` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `item_code` varchar(50) NOT NULL,
  `name` varchar(200) NOT NULL,
  `root_part_id` bigint unsigned DEFAULT NULL COMMENT '该配置的顶层物料',
  `config_spec` json DEFAULT NULL COMMENT '配置规范：{"view":"MANUFACTURE","effectivityDate":"2026-06-01","serial":"SN-088"}',
  `description` varchar(1000) DEFAULT NULL,
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ci_code` (`tenant_id`,`item_code`,`deleted_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='配置项（可配置产品/机型）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `doc` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `doc_number` varchar(100) NOT NULL,
  `name` varchar(200) NOT NULL,
  `type_id` bigint unsigned NOT NULL,
  `container_id` bigint unsigned DEFAULT NULL,
  `container_type` varchar(20) DEFAULT NULL,
  `classification_id` bigint unsigned DEFAULT NULL,
  `folder_id` bigint unsigned DEFAULT NULL,
  `stage_code` varchar(50) DEFAULT NULL,
  `doc_category` varchar(50) DEFAULT NULL COMMENT 'DRAWING图纸/SPEC规格书/REPORT报告/MANUAL手册（软类型驱动）',
  `security_level_code` varchar(50) DEFAULT NULL COMMENT '文档密级 → md_dict(SECURITY_LEVEL)；NULL=由 md_access_policy 按分类推导',
  `security_level_source` varchar(20) DEFAULT NULL COMMENT 'POLICY=新建时按策略自动定级 / MANUAL=人工设定（含走变更单的降密）/ NULL=更早的存量数据，按人工算',
  `description` varchar(1000) DEFAULT NULL,
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_doc_number` (`tenant_id`,`doc_number`,`deleted_at`),
  KEY `idx_doc_type` (`type_id`),
  KEY `idx_doc_folder` (`folder_id`),
  KEY `idx_doc_container` (`container_id`,`container_type`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='文档主数据（对应 Windchill WTDocumentMaster / docdoku DocumentMaster）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `doc_distribution` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `dist_no` varchar(50) NOT NULL,
  `policy_id` bigint unsigned DEFAULT NULL COMMENT '命中的策略',
  `trigger_type` varchar(20) NOT NULL DEFAULT 'MANUAL' COMMENT 'AUTO=发布触发 / MANUAL=人工发起',
  `state` varchar(20) NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT/ISSUED/PARTIAL/CLOSED/CANCELLED',
  `channel_code` varchar(50) NOT NULL DEFAULT 'SYSTEM' COMMENT '字典 DIST_CHANNEL',
  `security_level_code` varchar(50) DEFAULT NULL COMMENT '发放时的密级快照（发放后降密不影响已发副本的定级）',
  `change_id` bigint unsigned DEFAULT NULL COMMENT '因哪个变更单触发发放',
  `issued_at` datetime(3) DEFAULT NULL,
  `issued_by` bigint unsigned DEFAULT NULL,
  `closed_at` datetime(3) DEFAULT NULL,
  `remark` varchar(500) DEFAULT NULL,
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '最后修改时间，由 DB 维护（应用不写）',
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_dist_no` (`tenant_id`,`dist_no`,`deleted_at`),
  KEY `idx_dist_state` (`state`,`created_at`),
  KEY `idx_dist_change` (`change_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='文档发放单（受控副本）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `doc_distribution_target` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `distribution_id` bigint unsigned NOT NULL,
  `doc_revision_id` bigint unsigned NOT NULL COMMENT '发放的**具体版本**——受控副本必须锁版本，不能跟最新',
  `copy_no` varchar(30) DEFAULT NULL COMMENT '受控副本编号，用于回收追溯',
  `grantee_type` varchar(16) NOT NULL COMMENT 'USER/ROLE/ORG/EXTERNAL',
  `grantee_id` bigint unsigned DEFAULT NULL,
  `grantee_name` varchar(200) DEFAULT NULL COMMENT '外部单位/姓名（无系统账号时）',
  `ack_state` varchar(20) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/DELIVERED/ACKED/REJECTED/RECALLED',
  `ack_at` datetime(3) DEFAULT NULL,
  `ack_by` bigint unsigned DEFAULT NULL,
  `ack_signature_id` bigint unsigned DEFAULT NULL COMMENT '签收时产生的签署记录 → doc_signature',
  `recall_at` datetime(3) DEFAULT NULL,
  `recall_reason` varchar(500) DEFAULT NULL,
  `created_by` bigint unsigned DEFAULT NULL COMMENT '创建人 → sys_user.id；存量数据可为 NULL',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '最后修改时间，由 DB 维护（应用不写）',
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  PRIMARY KEY (`id`),
  KEY `idx_ddt_dist` (`distribution_id`,`ack_state`),
  KEY `idx_ddt_doc` (`doc_revision_id`),
  KEY `idx_ddt_grantee` (`grantee_type`,`grantee_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='发放对象与签收（受控副本可回收）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `doc_iteration` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `doc_revision_id` bigint unsigned NOT NULL,
  `iteration` int NOT NULL,
  `display_version` varchar(20) NOT NULL,
  `checked_out` tinyint(1) NOT NULL DEFAULT '0',
  `checked_out_by` bigint unsigned DEFAULT NULL,
  `checked_out_at` datetime(3) DEFAULT NULL,
  `checked_out_comment` varchar(500) DEFAULT NULL,
  `latest` tinyint(1) NOT NULL DEFAULT '1',
  `primary_file_id` bigint unsigned DEFAULT NULL COMMENT '该迭代的主文件（图纸 PDF / 三维模型）',
  `derived_from_iteration_id` bigint unsigned DEFAULT NULL,
  `cad_tool` varchar(100) DEFAULT NULL COMMENT '来源 CAD：SolidWorks/中望/CAXA/NX…',
  `cad_native_name` varchar(255) DEFAULT NULL COMMENT '原生文件名',
  `sheet_size` varchar(20) DEFAULT NULL COMMENT '图幅 A0/A1/A3',
  `sheet_count` int DEFAULT NULL,
  `scale` varchar(30) DEFAULT NULL,
  `author` varchar(100) DEFAULT NULL,
  `material` varchar(200) DEFAULT NULL COMMENT '图纸标题栏材质',
  `weight` varchar(100) DEFAULT NULL COMMENT '图纸标题栏重量',
  `is_lightweight_ready` tinyint(1) NOT NULL DEFAULT '0' COMMENT '轻量化预览是否已生成',
  `remark` varchar(500) DEFAULT NULL,
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `latest_guard` bigint unsigned GENERATED ALWAYS AS (if(((`latest` = 1) and (`deleted_at` = 0)),`doc_revision_id`,NULL)) VIRTUAL COMMENT '生成列：仅当该行为最新迭代时等于 doc_revision_id，用于唯一约束',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_doc_iter` (`doc_revision_id`,`iteration`,`deleted_at`),
  UNIQUE KEY `uk_di_latest` (`latest_guard`),
  KEY `idx_doci_latest` (`doc_revision_id`,`latest`),
  KEY `idx_doci_file` (`primary_file_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='文档小版本（含 CAD 标题栏属性）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `doc_part_link` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `link_type` varchar(20) NOT NULL COMMENT 'DESCRIBES=描述定义 / REFERENCE=参考引用',
  `part_revision_id` bigint unsigned NOT NULL COMMENT '挂物料大版本（与 BOM 挂载粒度对齐）',
  `doc_id` bigint unsigned NOT NULL,
  `doc_revision_id` bigint unsigned DEFAULT NULL COMMENT 'NULL=跟随最新',
  `resolved_revision_id` bigint unsigned DEFAULT NULL COMMENT '非精确引用的解析缓存',
  `is_primary` tinyint(1) NOT NULL DEFAULT '0' COMMENT '是否该物料的主图',
  `category` varchar(50) DEFAULT NULL COMMENT '图纸类型（软类型驱动）',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '最后修改时间，由 DB 维护（应用不写）',
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_dpl` (`part_revision_id`,`doc_id`,`link_type`,`deleted_at`),
  KEY `idx_dpl_doc` (`doc_id`,`link_type`) COMMENT '反查：这个文档被哪些物料引用',
  KEY `idx_dpl_part` (`part_revision_id`,`link_type`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='物料-文档关联（DESCRIBES / REFERENCE）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `doc_print_request` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `req_no` varchar(50) NOT NULL,
  `doc_revision_id` bigint unsigned NOT NULL,
  `policy_id` bigint unsigned DEFAULT NULL,
  `requested_copies` int NOT NULL DEFAULT '1',
  `printed_copies` int NOT NULL DEFAULT '0',
  `max_copies` int DEFAULT NULL COMMENT '策略允许的次数上限快照；NULL=不限',
  `state` varchar(20) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/APPROVED/PRINTING/DONE/REJECTED/CANCELLED',
  `watermark_applied` tinyint(1) NOT NULL DEFAULT '1',
  `print_file_id` bigint unsigned DEFAULT NULL COMMENT '生成出的打印件（带水印 PDF）；NULL=尚未生成',
  `apply_user_id` bigint unsigned NOT NULL,
  `approved_by` bigint unsigned DEFAULT NULL,
  `approved_at` datetime(3) DEFAULT NULL,
  `purpose` varchar(300) DEFAULT NULL COMMENT '打印用途（车间下发/外协加工/评审）',
  `created_by` bigint unsigned DEFAULT NULL COMMENT '创建人 → sys_user.id；存量数据可为 NULL',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '最后修改时间，由 DB 维护（应用不写）',
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_print_req` (`tenant_id`,`req_no`),
  KEY `idx_pr_doc` (`doc_revision_id`),
  KEY `idx_pr_state` (`state`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='打印申请与次数控制';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `doc_ref_link` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `referenced_by_doc_revision_id` bigint unsigned NOT NULL,
  `references_doc_id` bigint unsigned NOT NULL,
  `references_revision_id` bigint unsigned DEFAULT NULL,
  `reference_type` varchar(50) NOT NULL DEFAULT 'DEPENDENCY',
  `as_stored_name` varchar(200) DEFAULT NULL COMMENT '引用在源文件里的原始名',
  `created_by` bigint unsigned DEFAULT NULL COMMENT '创建人 → sys_user.id；存量数据可为 NULL',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '最后修改时间，由 DB 维护（应用不写）',
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_drl` (`referenced_by_doc_revision_id`,`references_doc_id`,`deleted_at`),
  KEY `idx_drl_refs` (`references_doc_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='文档-文档引用';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `doc_revision` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `doc_id` bigint unsigned NOT NULL,
  `revision` varchar(10) NOT NULL,
  `security_level_code` varchar(50) DEFAULT NULL COMMENT '版本级密级覆盖；空=随文档。降密必须走变更单',
  `lifecycle_template_id` bigint unsigned NOT NULL,
  `state_code` varchar(50) NOT NULL,
  `latest` tinyint(1) NOT NULL DEFAULT '1',
  `released_at` datetime(3) DEFAULT NULL,
  `released_by` bigint unsigned DEFAULT NULL,
  `change_order_id` bigint unsigned DEFAULT NULL,
  `description` varchar(1000) DEFAULT NULL,
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `latest_guard` bigint unsigned GENERATED ALWAYS AS (if(((`latest` = 1) and (`deleted_at` = 0)),`doc_id`,NULL)) VIRTUAL COMMENT '生成列：仅当该行为最新大版本时等于 doc_id，用于唯一约束',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_doc_rev` (`doc_id`,`revision`,`deleted_at`),
  UNIQUE KEY `uk_dr_latest` (`latest_guard`),
  KEY `idx_dr_latest` (`doc_id`,`latest`),
  KEY `idx_dr_state` (`state_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='文档大版本';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `doc_sign_slot_role` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `slot_code` varchar(50) NOT NULL COMMENT '签署位 → 字典 SIGN_SLOT 的 dictCode',
  `role_id` bigint unsigned NOT NULL COMMENT '→ sys_role.id（持有该角色的人可签此位）',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_dssr_slot_role` (`tenant_id`,`slot_code`,`role_id`,`deleted_at`),
  KEY `idx_dssr_slot` (`tenant_id`,`slot_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='电子签章：签署位与角色的绑定（没有绑定的位谁也签不了）';
/*!40101 SET character_set_client = @saved_cs_client */;

INSERT INTO `doc_sign_slot_role` VALUES (65101,1,'DESIGN',10011,0,1,'2026-12-03 02:32:18.787',NULL,'2026-12-03 02:32:18.787'),(65102,1,'DESIGN',10002,0,1,'2026-12-03 02:32:18.787',NULL,'2026-12-03 02:32:18.787'),(65103,1,'CHECK',10002,0,1,'2026-12-03 02:32:18.787',NULL,'2026-12-03 02:32:18.787'),(65104,1,'CHECK',10012,0,1,'2026-12-03 02:32:18.787',NULL,'2026-12-03 02:32:18.787'),(65105,1,'CHECK',10016,0,1,'2026-12-03 02:32:18.787',NULL,'2026-12-03 02:32:18.787'),(65106,1,'REVIEW',10013,0,1,'2026-12-03 02:32:18.787',NULL,'2026-12-03 02:32:18.787'),(65107,1,'REVIEW',10016,0,1,'2026-12-03 02:32:18.787',NULL,'2026-12-03 02:32:18.787'),(65108,1,'APPROVE',10013,0,1,'2026-12-03 02:32:18.787',NULL,'2026-12-03 02:32:18.787'),(65109,1,'STANDARDIZE',10013,0,1,'2026-12-03 02:32:18.787',NULL,'2026-12-03 02:32:18.787');
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `doc_signature` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `doc_revision_id` bigint unsigned DEFAULT NULL,
  `doc_iteration_id` bigint unsigned DEFAULT NULL,
  `file_id` bigint unsigned DEFAULT NULL COMMENT '被签文件 → vault_file',
  `slot_code` varchar(50) NOT NULL COMMENT '签署位（设计/校对/审核/批准/标准化），字典 SIGN_SLOT',
  `signer_id` bigint unsigned DEFAULT NULL,
  `signer_name` varchar(100) DEFAULT NULL COMMENT '外部签署人姓名',
  `plugin_code` varchar(64) NOT NULL COMMENT '签署提供者 → sys_plugin(SIGNATURE)',
  `algo_code` varchar(50) DEFAULT NULL COMMENT 'SM2/RSA2048/…',
  `cert_serial` varchar(200) DEFAULT NULL COMMENT '证书序列号；**禁止存私钥**',
  `signature_value` varchar(2000) DEFAULT NULL COMMENT '签名值/指纹',
  `content_digest` char(64) DEFAULT NULL COMMENT '被签文件 SHA-256，防篡改校验的依据',
  `position_json` json DEFAULT NULL COMMENT '签入位置 {"page":1,"x":320,"y":1180,"w":90,"h":28}',
  `signed_at` datetime(3) DEFAULT NULL,
  `timestamp_token` varchar(2000) DEFAULT NULL COMMENT '可信时间戳（TSA）返回',
  `verify_state` varchar(20) NOT NULL DEFAULT 'UNVERIFIED' COMMENT 'UNVERIFIED/VALID/INVALID/REVOKED',
  `verified_at` datetime(3) DEFAULT NULL,
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '最后修改时间，由 DB 维护（应用不写）',
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  KEY `idx_ds_doc` (`doc_revision_id`),
  KEY `idx_ds_file` (`file_id`,`slot_code`),
  KEY `idx_ds_signer` (`signer_id`),
  KEY `idx_ds_verify` (`verify_state`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='电子签章记录（签的是文件+摘要+位置，不落私钥）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `effectivity` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `effectivity_code` varchar(50) NOT NULL,
  `name` varchar(200) NOT NULL,
  `effectivity_type` varchar(20) NOT NULL COMMENT 'DATE/SERIAL/LOT/UNIT',
  `configuration_item_id` bigint unsigned DEFAULT NULL COMMENT '归属的配置项（产品/机型），对应 docdoku ConfigurationItem',
  `start_date` datetime(3) DEFAULT NULL COMMENT 'DATE 型起点',
  `end_date` datetime(3) DEFAULT NULL COMMENT 'DATE 型终点，NULL=无限期',
  `start_serial` varchar(50) DEFAULT NULL COMMENT 'SERIAL 型起点',
  `end_serial` varchar(50) DEFAULT NULL,
  `start_lot` varchar(50) DEFAULT NULL COMMENT 'LOT 型起点',
  `end_lot` varchar(50) DEFAULT NULL,
  `remark` varchar(500) DEFAULT NULL,
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_eff_code` (`tenant_id`,`effectivity_code`,`deleted_at`),
  KEY `idx_eff_type` (`effectivity_type`),
  KEY `idx_eff_date` (`start_date`,`end_date`),
  KEY `idx_eff_ci` (`configuration_item_id`),
  CONSTRAINT `chk_eff_payload` CHECK ((((`effectivity_type` = _utf8mb4'DATE') and (`start_date` is not null)) or ((`effectivity_type` = _utf8mb4'SERIAL') and (`start_serial` is not null)) or ((`effectivity_type` = _utf8mb4'LOT') and (`start_lot` is not null)) or (`effectivity_type` = _utf8mb4'UNIT'))),
  CONSTRAINT `chk_eff_type` CHECK ((`effectivity_type` in (_utf8mb4'DATE',_utf8mb4'SERIAL',_utf8mb4'LOT',_utf8mb4'UNIT')))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='生效性（单表+判别列，替代 docdoku 的 JOINED 继承）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `effectivity_ref` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `effectivity_id` bigint unsigned NOT NULL,
  `target_type` varchar(30) NOT NULL COMMENT 'BOM_LINE/PART_REVISION/DOCUMENT_REVISION',
  `target_id` bigint unsigned NOT NULL,
  `is_exclusion` tinyint(1) NOT NULL DEFAULT '0' COMMENT '1=排除生效（该区间内失效）',
  `created_by` bigint unsigned DEFAULT NULL COMMENT '创建人 → sys_user.id；存量数据可为 NULL',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '最后修改时间，由 DB 维护（应用不写）',
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_eff_ref` (`effectivity_id`,`target_type`,`target_id`),
  KEY `idx_effref_target` (`target_type`,`target_id`) COMMENT '配置解析时按目标反查生效区间'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='生效性挂载关系';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `folder` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `owner_id` bigint unsigned DEFAULT NULL COMMENT '归属容器（产品线/型号/资源库）',
  `owner_type` varchar(20) DEFAULT NULL,
  `parent_id` bigint unsigned DEFAULT NULL,
  `name` varchar(200) NOT NULL,
  `folder_type` varchar(10) NOT NULL DEFAULT 'USER' COMMENT 'SYSTEM/USER',
  `stage_code` varchar(50) DEFAULT NULL,
  `sort_order` int NOT NULL DEFAULT '0',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  PRIMARY KEY (`id`),
  KEY `idx_folder_owner` (`owner_id`,`owner_type`,`stage_code`),
  KEY `idx_folder_parent` (`parent_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='文件夹';
/*!40101 SET character_set_client = @saved_cs_client */;

INSERT INTO `folder` VALUES (9301,1,NULL,NULL,NULL,'设计图纸','SYSTEM',NULL,10,0,NULL,'2026-12-03 02:32:05.276','2026-12-03 02:32:05.276',NULL),(9302,1,NULL,NULL,NULL,'技术文件','SYSTEM',NULL,20,0,NULL,'2026-12-03 02:32:05.276','2026-12-03 02:32:05.276',NULL);
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `md_access_policy` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `policy_code` varchar(64) NOT NULL,
  `name` varchar(100) NOT NULL,
  `policy_type` varchar(32) NOT NULL COMMENT 'SECURITY=密级默认 / DISTRIBUTION=发放 / PRINT=打印 / WATERMARK=水印 / DOWNLOAD=下载管控',
  `capability_code` varchar(64) DEFAULT NULL COMMENT '该策略依赖的能力开关；能力未启用时策略不生效但配置保留。NULL=不受能力开关控制',
  `target_scope` varchar(32) NOT NULL DEFAULT 'DOCUMENT' COMMENT 'DOCUMENT/PART/BOM',
  `condition_json` json DEFAULT NULL COMMENT '匹配条件 {"docCategory":["DRAWING"],"securityLevel":["SECRET"],"state":["RELEASED"]}',
  `action_json` json NOT NULL COMMENT '动作 {"defaultLevel":"INTERNAL"} 或 {"distributeTo":[{"granteeType":"ROLE","granteeCode":"BUYER"}]}',
  `priority` int NOT NULL DEFAULT '100' COMMENT '多策略命中时的优先级，小者先',
  `require_approval` tinyint(1) NOT NULL DEFAULT '0',
  `stop_on_hit` tinyint(1) NOT NULL DEFAULT '1' COMMENT '命中后是否停止继续匹配',
  `enabled` tinyint(1) NOT NULL DEFAULT '1',
  `description` varchar(500) DEFAULT NULL,
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL COMMENT '创建人 → sys_user.id；存量数据可为 NULL',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_access_policy` (`tenant_id`,`policy_code`,`deleted_at`),
  KEY `idx_ap_type` (`policy_type`,`enabled`,`priority`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='受控策略（密级/发放/打印/水印共用，加策略类型不改结构）';
/*!40101 SET character_set_client = @saved_cs_client */;

INSERT INTO `md_access_policy` VALUES (8501,1,'DOC_SEC_BY_CATEGORY','按文档分类定默认密级','SECURITY','DOC_SECURITY','DOCUMENT','{\"docCategory\": [\"DRAWING\"]}','{\"defaultLevel\": \"SECRET\"}',50,0,1,1,'工程图纸默认\"秘密\"',0,NULL,'2026-12-03 02:31:56.536','2026-12-03 02:32:03.700',NULL),(8502,1,'DOC_SEC_DEFAULT','文档密级兜底','SECURITY','DOC_SECURITY','DOCUMENT',NULL,'{\"defaultLevel\": \"INTERNAL\"}',100,0,1,1,'未命中任何分类规则时的兜底值',0,NULL,'2026-12-03 02:31:56.536','2026-12-03 02:32:03.700',NULL),(8511,1,'DOC_WM_RESTRICTED','受限文档水印','WATERMARK','DOC_WATERMARK','DOCUMENT','{\"securityLevel\": [\"SECRET\", \"CONFIDENTIAL\"]}','{\"repeat\": true, \"opacity\": 0.14, \"position\": \"DIAGONAL\", \"template\": \"受控文档 ${userName} ${yyyyMMdd} 禁止外传\", \"pluginCode\": \"WM_TEXT\"}',50,0,1,1,'秘密及以上加重水印，含禁传字样',0,NULL,'2026-12-03 02:31:56.536','2026-12-03 02:32:19.070',NULL),(8512,1,'DOC_WM_DEFAULT','默认浏览水印','WATERMARK','DOC_WATERMARK','DOCUMENT',NULL,'{\"repeat\": true, \"opacity\": 0.08, \"position\": \"DIAGONAL\", \"template\": \"${userName} ${yyyyMMdd}\", \"pluginCode\": \"WM_TEXT\"}',100,0,1,1,'所有文档默认加水印，内容是浏览人+日期',0,NULL,'2026-12-03 02:31:56.536','2026-12-03 02:32:03.703',NULL),(8521,1,'DOC_DIST_DRAWING_RELEASED','图纸发布自动发放','DISTRIBUTION','DOC_DISTRIBUTION','DOCUMENT','{\"state\": [\"RELEASED\"], \"docCategory\": [\"DRAWING\"]}','{\"channel\": \"SYSTEM\", \"needsAck\": true, \"distributeTo\": [{\"granteeCode\": \"DOCADMIN\", \"granteeType\": \"ROLE\"}, {\"granteeCode\": \"BUYER\", \"granteeType\": \"ROLE\"}, {\"granteeCode\": \"PLANNER\", \"granteeType\": \"ROLE\"}, {\"granteeCode\": \"PROCESS\", \"granteeType\": \"ROLE\"}]}',50,0,1,1,'图纸一发布即生成发放单，受控副本锁版本、要签收',0,NULL,'2026-12-03 02:31:56.536','2026-12-03 02:32:03.705',NULL),(8522,1,'DOC_DIST_CHANGE_DRIVEN','变更驱动发放','DISTRIBUTION','DOC_DISTRIBUTION','DOCUMENT','{\"trigger\": \"CHANGE_CLOSED\"}','{\"channel\": \"SYSTEM\", \"needsAck\": true, \"distributeTo\": [{\"granteeCode\": \"NG_CHANGE_DEFAULT\", \"granteeType\": \"GROUP\"}]}',30,0,1,1,'变更单关闭时按通知组发放新版图纸，旧版自动标记待回收',0,NULL,'2026-12-03 02:31:56.536','2026-12-03 02:32:03.705',NULL),(8531,1,'DOC_PRINT_RESTRICTED','受限文档打印审批','PRINT','DOC_PRINT_CONTROL','DOCUMENT','{\"securityLevel\": [\"SECRET\", \"CONFIDENTIAL\"]}','{\"maxCopies\": 1, \"watermark\": true, \"requireApproval\": true}',20,1,1,1,'秘密件打印限 1 份且需审批',0,NULL,'2026-12-03 02:31:56.536','2026-12-03 02:32:03.708',NULL),(8532,1,'DOC_PRINT_DEFAULT','默认打印策略','PRINT','DOC_PRINT_CONTROL','DOCUMENT','{\"docCategory\": [\"DRAWING\"]}','{\"maxCopies\": 2, \"watermark\": true, \"requireApproval\": false}',50,0,1,1,'普通图纸打印 2 份以内免审批，强制水印',0,NULL,'2026-12-03 02:31:56.536','2026-12-03 02:32:03.708',NULL);
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `md_classification` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `cls_code` varchar(50) NOT NULL,
  `name` varchar(100) NOT NULL,
  `parent_id` bigint unsigned DEFAULT NULL,
  `cls_path` varchar(500) NOT NULL DEFAULT '/' COMMENT '路径枚举，便于子树查询',
  `identifier` varchar(100) DEFAULT NULL COMMENT 'API 路由标识',
  `sort_order` int NOT NULL DEFAULT '0',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_cls_code` (`tenant_id`,`cls_code`,`deleted_at`),
  KEY `idx_cls_parent` (`parent_id`),
  KEY `idx_cls_path` (`cls_path`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='分类树';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `md_dict` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `dict_type` varchar(50) NOT NULL COMMENT 'CHANGE_CATEGORY/CHANGE_PRIORITY/SOURCE_TYPE…',
  `dict_code` varchar(50) NOT NULL,
  `dict_label` varchar(100) NOT NULL,
  `ext_json` json DEFAULT NULL,
  `sort_order` int NOT NULL DEFAULT '0',
  `enabled` tinyint(1) NOT NULL DEFAULT '1',
  `is_system` tinyint(1) NOT NULL DEFAULT '0' COMMENT '1=系统内置（流程/引擎依赖，不可删除、不可停用，只能改显示名与排序）',
  `created_by` bigint unsigned DEFAULT NULL COMMENT '创建人 → sys_user.id；存量数据可为 NULL',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间，由 DB 维护（应用不写）',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '最后修改时间，由 DB 维护（应用不写）',
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_dict` (`tenant_id`,`dict_type`,`dict_code`,`deleted_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='通用字典';
/*!40101 SET character_set_client = @saved_cs_client */;

INSERT INTO `md_dict` VALUES (7001,1,'CHANGE_PRIORITY','LOW','低',NULL,10,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7002,1,'CHANGE_PRIORITY','MEDIUM','中',NULL,20,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7003,1,'CHANGE_PRIORITY','HIGH','高',NULL,30,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7004,1,'CHANGE_PRIORITY','URGENT','紧急',NULL,40,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7005,1,'CHANGE_CATEGORY','DESIGN','设计变更',NULL,10,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7006,1,'CHANGE_CATEGORY','PROCESS','工艺变更',NULL,20,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7007,1,'CHANGE_CATEGORY','MATERIAL','物料替代',NULL,30,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7008,1,'CHANGE_CATEGORY','SUPPLIER','供应商变更',NULL,40,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7009,1,'SOURCE_TYPE','CUSTOMER','客户',NULL,10,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7010,1,'SOURCE_TYPE','INTERNAL','内部',NULL,20,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7011,1,'SOURCE_TYPE','QUALITY','质量',NULL,30,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7012,1,'SOURCE_TYPE','PRODUCTION','生产',NULL,40,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7101,1,'MATERIAL','Q235A','碳素结构钢 Q235A','{\"std\": \"GB/T 700-2006\", \"note\": \"不做冲击试验，一般结构件\", \"class\": \"STEEL_CARBON\", \"rel_min\": 235}',10,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7102,1,'MATERIAL','Q235B','碳素结构钢 Q235B','{\"eq\": \"SS400/S235JR\", \"std\": \"GB/T 700-2006\", \"note\": \"最通用，焊接结构件\", \"class\": \"STEEL_CARBON\", \"impact\": \"+20℃ 27J\", \"rel_min\": 235}',11,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7103,1,'MATERIAL','Q235C','碳素结构钢 Q235C','{\"std\": \"GB/T 700-2006\", \"class\": \"STEEL_CARBON\", \"impact\": \"0℃ 27J\", \"rel_min\": 235}',12,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7104,1,'MATERIAL','Q235D','碳素结构钢 Q235D','{\"std\": \"GB/T 700-2006\", \"note\": \"低温环境\", \"class\": \"STEEL_CARBON\", \"impact\": \"-20℃ 27J\", \"rel_min\": 235}',13,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7105,1,'MATERIAL','Q275','碳素结构钢 Q275','{\"std\": \"GB/T 700-2006\", \"class\": \"STEEL_CARBON\", \"rel_min\": 275}',14,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7111,1,'MATERIAL','Q355B','低合金高强度钢 Q355B','{\"eq\": \"S355JR\", \"std\": \"GB/T 1591-2018\", \"note\": \"已替代原 Q345B\", \"class\": \"STEEL_HSLA\", \"impact\": \"+20℃ 34J\", \"rel_min\": 355}',20,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7112,1,'MATERIAL','Q355C','低合金高强度钢 Q355C','{\"std\": \"GB/T 1591-2018\", \"class\": \"STEEL_HSLA\", \"impact\": \"0℃ 34J\", \"rel_min\": 355}',21,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7113,1,'MATERIAL','Q355D','低合金高强度钢 Q355D','{\"std\": \"GB/T 1591-2018\", \"class\": \"STEEL_HSLA\", \"impact\": \"-20℃ 34J\", \"rel_min\": 355}',22,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7114,1,'MATERIAL','Q355E','低合金高强度钢 Q355E','{\"std\": \"GB/T 1591-2018\", \"note\": \"严寒地区\", \"class\": \"STEEL_HSLA\", \"impact\": \"-40℃ 27J\", \"rel_min\": 355}',23,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7115,1,'MATERIAL','Q390','低合金高强度钢 Q390','{\"std\": \"GB/T 1591-2018\", \"class\": \"STEEL_HSLA\", \"rel_min\": 390}',24,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7116,1,'MATERIAL','Q460','低合金高强度钢 Q460','{\"std\": \"GB/T 1591-2018\", \"note\": \"大型起重机臂架\", \"class\": \"STEEL_HSLA\", \"rel_min\": 460}',25,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7121,1,'MATERIAL','20','优质碳素钢 20#','{\"std\": \"GB/T 699-2015\", \"note\": \"渗碳件、韧性要求件\", \"c_avg\": \"0.20%\", \"class\": \"STEEL_CARBON_Q\"}',30,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7122,1,'MATERIAL','35','优质碳素钢 35#','{\"std\": \"GB/T 699-2015\", \"c_avg\": \"0.35%\", \"class\": \"STEEL_CARBON_Q\"}',31,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7123,1,'MATERIAL','45','优质碳素钢 45#','{\"eq\": \"C45/S45C\", \"std\": \"GB/T 699-2015\", \"note\": \"轴类、齿轮最常用\", \"c_avg\": \"0.45%\", \"class\": \"STEEL_CARBON_Q\"}',32,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7124,1,'MATERIAL','50Mn','优质碳素钢 50Mn','{\"std\": \"GB/T 699-2015\", \"note\": \"高锰，耐磨件\", \"class\": \"STEEL_CARBON_Q\"}',33,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7131,1,'MATERIAL','20Cr','合金结构钢 20Cr','{\"eq\": \"AISI 5120\", \"std\": \"GB/T 3077-2015\", \"note\": \"渗碳钢，活塞销/小齿轮\", \"class\": \"STEEL_ALLOY\"}',40,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7132,1,'MATERIAL','40Cr','合金结构钢 40Cr','{\"eq\": \"AISI 5140/EN 41Cr4\", \"std\": \"GB/T 3077-2015\", \"note\": \"调质钢，齿轮/轴/连杆\", \"class\": \"STEEL_ALLOY\"}',41,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7133,1,'MATERIAL','42CrMo','合金结构钢 42CrMo','{\"eq\": \"AISI 4140/EN 42CrMo4\", \"std\": \"GB/T 3077-2015\", \"note\": \"高强度轴、风电主轴\", \"class\": \"STEEL_ALLOY\"}',42,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7134,1,'MATERIAL','20CrMnTi','合金结构钢 20CrMnTi','{\"eq\": \"SAE 8620\", \"std\": \"GB/T 3077-2015\", \"note\": \"渗碳齿轮，硬齿面\", \"class\": \"STEEL_ALLOY\"}',43,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7135,1,'MATERIAL','35CrMo','合金结构钢 35CrMo','{\"eq\": \"AISI 4135\", \"std\": \"GB/T 3077-2015\", \"note\": \"紧固件、汽轮机转子\", \"class\": \"STEEL_ALLOY\"}',44,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7136,1,'MATERIAL','38CrMoAl','合金结构钢 38CrMoAl','{\"std\": \"GB/T 3077-2015\", \"note\": \"氮化钢，渗氮丝杠/缸套\", \"class\": \"STEEL_ALLOY\"}',45,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7137,1,'MATERIAL','20CrMo','合金结构钢 20CrMo','{\"std\": \"GB/T 3077-2015\", \"class\": \"STEEL_ALLOY\"}',46,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7138,1,'MATERIAL','25CrMo','合金结构钢 25CrMo','{\"std\": \"GB/T 3077-2015\", \"class\": \"STEEL_ALLOY\"}',47,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7141,1,'MATERIAL','06Cr19Ni10','不锈钢 06Cr19Ni10 (304)','{\"std\": \"GB/T 1220-2007\", \"note\": \"食品/医疗/防腐\", \"alias\": \"304/0Cr18Ni9\", \"class\": \"STEEL_STAINLESS\"}',50,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7142,1,'MATERIAL','06Cr17Ni12Mo2','不锈钢 06Cr17Ni12Mo2 (316)','{\"std\": \"GB/T 1220-2007\", \"note\": \"含钼，耐氯离子\", \"alias\": \"316/0Cr17Ni12Mo2\", \"class\": \"STEEL_STAINLESS\"}',51,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7143,1,'MATERIAL','12Cr13','不锈钢 12Cr13 (2Cr13)','{\"std\": \"GB/T 1220-2007\", \"note\": \"马氏体，可调质，阀杆/泵轴\", \"class\": \"STEEL_STAINLESS\"}',52,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7144,1,'MATERIAL','GCr15','高碳铬轴承钢 GCr15','{\"std\": \"GB/T 18254\", \"note\": \"滚动轴承内外圈/滚珠\", \"class\": \"STEEL_BEARING\"}',53,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7145,1,'MATERIAL','65Mn','弹簧钢 65Mn','{\"std\": \"GB/T 1222-2016\", \"note\": \"弹簧、卡簧、锯片\", \"class\": \"STEEL_SPRING\"}',54,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7151,1,'MATERIAL','HT200','灰铸铁 HT200','{\"std\": \"GB/T 9439-2023\", \"note\": \"机床床身/箱体，200=最低抗拉MPa\", \"class\": \"CAST_IRON\"}',60,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7152,1,'MATERIAL','HT250','灰铸铁 HT250','{\"std\": \"GB/T 9439-2023\", \"note\": \"高强度铸件\", \"class\": \"CAST_IRON\"}',61,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7153,1,'MATERIAL','QT450-10','球墨铸铁 QT450-10','{\"std\": \"GB/T 1348-2019\", \"note\": \"450=抗拉,10=延伸率%，曲轴/齿轮箱\", \"class\": \"CAST_IRON\"}',62,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7161,1,'MATERIAL','6061-T6','铝合金 6061-T6','{\"std\": \"GB/T 3190-2020\", \"note\": \"通用结构铝，可焊可阳极氧化\", \"class\": \"ALUMINUM\"}',70,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7162,1,'MATERIAL','7075-T6','铝合金 7075-T6','{\"std\": \"GB/T 3190-2020\", \"note\": \"高强铝，航空/夹具\", \"class\": \"ALUMINUM\"}',71,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7163,1,'MATERIAL','2A12','铝合金 2A12 (LY12)','{\"std\": \"GB/T 3190-2020\", \"note\": \"硬铝，旧牌号 LY12\", \"alias\": \"LY12\", \"class\": \"ALUMINUM\"}',72,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7171,1,'MATERIAL','H62','黄铜 H62','{\"std\": \"GB/T 5231\", \"note\": \"含铜62%，通用黄铜\", \"class\": \"COPPER\"}',80,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7172,1,'MATERIAL','ZQSn6-6-3','锡青铜 ZQSn6-6-3','{\"std\": \"GB/T 1176\", \"note\": \"耐磨，轴瓦/蜗轮\", \"class\": \"COPPER\"}',81,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7181,1,'MATERIAL','POM','聚甲醛 POM','{\"note\": \"齿轮/滑块，自润滑\", \"class\": \"PLASTIC\"}',90,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7182,1,'MATERIAL','PA66','尼龙 PA66','{\"note\": \"耐磨耐油，齿轮/导轨\", \"class\": \"PLASTIC\"}',91,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7183,1,'MATERIAL','ABS','ABS','{\"note\": \"外壳/面板\", \"class\": \"PLASTIC\"}',92,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7184,1,'MATERIAL','PTFE','聚四氟乙烯 PTFE','{\"note\": \"耐腐蚀密封件\", \"class\": \"PLASTIC\"}',93,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7185,1,'MATERIAL','PEEK','聚醚醚酮 PEEK','{\"note\": \"高温高强，半导体/医疗\", \"class\": \"PLASTIC\"}',94,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7201,1,'HEAT_TREATMENT','511','退火','{\"std\": \"GB/T 12603-2005\", \"note\": \"软化、消除内应力、改善加工性\", \"type\": \"整体热处理\"}',10,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7202,1,'HEAT_TREATMENT','512','正火','{\"std\": \"GB/T 12603-2005\", \"note\": \"细化晶粒、均匀组织\", \"type\": \"整体热处理\"}',20,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7203,1,'HEAT_TREATMENT','513','淬火','{\"std\": \"GB/T 12603-2005\", \"type\": \"整体热处理\"}',30,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7204,1,'HEAT_TREATMENT','514','淬火和回火','{\"std\": \"GB/T 12603-2005\", \"note\": \"工程上「调质」之外的常规淬回火\", \"type\": \"整体热处理\"}',40,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7205,1,'HEAT_TREATMENT','515','调质','{\"std\": \"GB/T 12603-2005\", \"note\": \"淬火+高温回火，轴类/齿轮最常用\", \"type\": \"整体热处理\"}',50,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7206,1,'HEAT_TREATMENT','516','稳定化处理','{\"std\": \"GB/T 12603-2005\", \"note\": \"尺寸稳定性要求件\", \"type\": \"整体热处理\"}',60,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7207,1,'HEAT_TREATMENT','517','固溶处理','{\"std\": \"GB/T 12603-2005\", \"note\": \"奥氏体不锈钢/铝件\", \"type\": \"整体热处理\"}',70,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7208,1,'HEAT_TREATMENT','518','固溶处理和时效','{\"std\": \"GB/T 12603-2005\", \"note\": \"沉淀硬化，如 17-4PH\", \"type\": \"整体热处理\"}',80,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7211,1,'HEAT_TREATMENT','521','表面淬火和回火','{\"std\": \"GB/T 12603-2005\", \"note\": \"齿面/导轨表面硬化，心部保持韧性\", \"type\": \"表面热处理\"}',90,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7215,1,'HEAT_TREATMENT','531','渗碳','{\"std\": \"GB/T 12603-2005\", \"note\": \"低碳钢表面增碳，配 20CrMnTi 等\", \"type\": \"化学热处理\"}',100,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7216,1,'HEAT_TREATMENT','532','碳氮共渗','{\"std\": \"GB/T 12603-2005\", \"type\": \"化学热处理\"}',101,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7217,1,'HEAT_TREATMENT','533','渗氮','{\"std\": \"GB/T 12603-2005\", \"note\": \"配 38CrMoAl，变形小\", \"type\": \"化学热处理\"}',102,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7218,1,'HEAT_TREATMENT','534','氮碳共渗','{\"std\": \"GB/T 12603-2005\", \"type\": \"化学热处理\"}',103,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7221,1,'HEAT_TREATMENT','513-04','感应淬火','{\"std\": \"GB/T 12603-2005\", \"base\": \"513\", \"note\": \"轴颈/齿面局部硬化\", \"附加\": \"加热方式=04 感应\"}',110,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7222,1,'HEAT_TREATMENT','515-04','感应调质','{\"std\": \"GB/T 12603-2005\", \"base\": \"515\", \"附加\": \"加热方式=04 感应\"}',111,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7223,1,'HEAT_TREATMENT','521-05','火焰表面淬火','{\"std\": \"GB/T 12603-2005\", \"base\": \"521\", \"note\": \"大型件局部硬化\", \"附加\": \"加热方式=05 火焰\"}',112,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7224,1,'HEAT_TREATMENT','513-02','真空淬火','{\"std\": \"GB/T 12603-2005\", \"base\": \"513\", \"note\": \"模具/无氧化要求\", \"附加\": \"加热方式=02 真空\"}',113,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7225,1,'HEAT_TREATMENT','511-St','去应力退火','{\"std\": \"GB/T 12603-2005\", \"base\": \"511\", \"note\": \"焊后/粗加工后必做（附录留少量变形，无相变）\", \"附加\": \"退火工艺=St\"}',114,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7226,1,'HEAT_TREATMENT','511-Sp','球化退火','{\"std\": \"GB/T 12603-2005\", \"base\": \"511\", \"note\": \"轴承钢/工具钢，改善切削性\", \"附加\": \"退火工艺=Sp\"}',115,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7227,1,'HEAT_TREATMENT','514-O','油淬+回火','{\"std\": \"GB/T 12603-2005\", \"base\": \"514\", \"附加\": \"冷却介质=O 油\"}',116,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7228,1,'HEAT_TREATMENT','514-W','水淬+回火','{\"std\": \"GB/T 12603-2005\", \"base\": \"514\", \"note\": \"碳钢类，注意变形与开裂风险\", \"附加\": \"冷却介质=W 水\"}',117,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7229,1,'HEAT_TREATMENT','514-At','等温淬火','{\"std\": \"GB/T 12603-2005\", \"base\": \"514\", \"note\": \"贝氏体，强韧性兼顾、变形小\", \"附加\": \"冷却方式=At\"}',118,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7301,1,'SURFACE_TREATMENT','Fe/Zn5','镀锌 Fe/Zn5','{\"std\": \"GB/T 9799-2024\", \"note\": \"腐蚀轻微，电镀后需涂装\", \"nss_h\": 24, \"thk_um\": 5}',10,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7302,1,'SURFACE_TREATMENT','Fe/Zn8','镀锌 Fe/Zn8','{\"std\": \"GB/T 9799-2024\", \"note\": \"室内潮湿/轻度室外\", \"nss_h\": 48, \"thk_um\": 8}',11,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7303,1,'SURFACE_TREATMENT','Fe/Zn12','镀锌 Fe/Zn12','{\"std\": \"GB/T 9799-2024\", \"note\": \"室外或较强腐蚀\", \"nss_h\": 72, \"thk_um\": 12}',12,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7304,1,'SURFACE_TREATMENT','Fe/Zn18','镀锌 Fe/Zn18','{\"std\": \"GB/T 9799-2024\", \"note\": \"腐蚀严重，如汽车底盘\", \"thk_um\": 18}',13,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7305,1,'SURFACE_TREATMENT','Fe/Zn25','镀锌 Fe/Zn25','{\"std\": \"GB/T 9799-2024\", \"note\": \"腐蚀严重，一般不推荐\", \"thk_um\": 25}',14,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7311,1,'SURFACE_TREATMENT','Fe/Zn12·C','镀锌+彩虹色钝化','{\"std\": \"GB/T 9799-2024\", \"base\": \"Fe/Zn12\", \"nss_h\": 72, \"passivate\": \"C 彩虹色\"}',20,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7312,1,'SURFACE_TREATMENT','Fe/Zn8·B','镀锌+白色钝化','{\"std\": \"GB/T 9799-2024\", \"base\": \"Fe/Zn8\", \"nss_h\": 24, \"passivate\": \"B 白色\"}',21,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7313,1,'SURFACE_TREATMENT','Fe/Zn12·CF','镀锌+彩虹色(三价铬)','{\"std\": \"GB/T 9799-2024\", \"base\": \"Fe/Zn12\", \"note\": \"无六价铬，RoHS 合规\", \"passivate\": \"CF 彩虹色三价铬\"}',22,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7314,1,'SURFACE_TREATMENT','Fe/Zn8·BFS','镀锌+白色(三价铬,封闭)','{\"std\": \"GB/T 9799-2024\", \"base\": \"Fe/Zn8\", \"nss_h\": 48, \"passivate\": \"BFS 白色三价铬+封闭\"}',23,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7315,1,'SURFACE_TREATMENT','Fe/Zn-Ni','锌镍合金电镀','{\"std\": \"GB/T 44150-2024\", \"note\": \"高耐蚀，汽车底盘/制动件\"}',24,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7321,1,'SURFACE_TREATMENT','Fe/Cr','镀硬铬','{\"hv\": \"≥900\", \"std\": \"GB/T 11379-2008\", \"note\": \"液压杆/活塞杆/模具，耐磨\"}',30,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7322,1,'SURFACE_TREATMENT','Fe/Cr·p','松孔镀铬','{\"hv\": \"≥900\", \"std\": \"GB/T 11379-2008\", \"note\": \"储油，如活塞环/缸套\"}',31,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7325,1,'SURFACE_TREATMENT','Fe/Ni20dCr0.5','镀镍+铬 (Ni20 + 双层铬0.5)','{\"std\": \"QC/T 625-2013\", \"note\": \"一般环境，内饰件\", \"cond_no\": 2}',35,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7326,1,'SURFACE_TREATMENT','Fe/Ni35dCr0.5','镀镍+铬 (Ni35 + 双层铬0.5)','{\"std\": \"QC/T 625-2013\", \"note\": \"恶劣环境，外饰/装饰条\", \"cond_no\": 3}',36,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7331,1,'SURFACE_TREATMENT','Fe/Ct·Of','钢铁化学氧化（发黑）','{\"std\": \"QC/T 625-2013\", \"note\": \"防锈+装饰，工具/紧固件，膜薄需涂油\"}',40,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7332,1,'SURFACE_TREATMENT','Fe/Ct·MePhg','磨合磷化','{\"std\": \"QC/T 625-2013\", \"note\": \"变速箱齿轮等，改善磨合\", \"nss_h\": 8}',41,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7333,1,'SURFACE_TREATMENT','Fe/Ct·MePhr','防蚀磷化','{\"std\": \"QC/T 625-2013\", \"note\": \"离合器摩擦片/紧固件\", \"nss_h\": 16}',42,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7341,1,'SURFACE_TREATMENT','Al/Et·A','铝合金硫酸阳极氧化','{\"std\": \"GB/T 8013\", \"note\": \"表面装饰，如装饰条\", \"thk_um\": 10}',50,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7342,1,'SURFACE_TREATMENT','Al/Et·Ahd','铝合金硬质阳极氧化','{\"hv\": \"≥350\", \"std\": \"GB/T 8013\", \"note\": \"耐磨，如活塞/气缸\", \"thk_um\": \"30~50\"}',51,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7351,1,'SURFACE_TREATMENT','HDG','热浸镀锌','{\"std\": \"GB/T 13912\", \"note\": \"厚镀层≥25μm，钢结构件/紧固件大宗\"}',60,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7352,1,'SURFACE_TREATMENT','POWDER_COAT','粉末喷涂（喷塑）','{\"note\": \"外观件/机柜，颜色另注\"}',61,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7353,1,'SURFACE_TREATMENT','E_COAT','电泳涂装','{\"note\": \"复杂件全面覆盖，汽车/农机件\"}',62,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7354,1,'SURFACE_TREATMENT','SANDBLAST','喷砂','{\"note\": \"前处理/清理，非最终防腐层\"}',63,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7355,1,'SURFACE_TREATMENT','NONE','无表面处理','{\"note\": \"显式声明，避免空值与「未填」混淆\"}',64,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7401,1,'SHEET_SIZE','A0','A0 841×1189','{\"a\": 25, \"b\": 841, \"c\": 10, \"l\": 1189, \"std\": \"GB/T 14689-2008\"}',10,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7402,1,'SHEET_SIZE','A1','A1 594×841','{\"a\": 25, \"b\": 594, \"c\": 10, \"l\": 841, \"std\": \"GB/T 14689-2008\"}',20,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7403,1,'SHEET_SIZE','A2','A2 420×594','{\"a\": 25, \"b\": 420, \"c\": 10, \"l\": 594, \"std\": \"GB/T 14689-2008\"}',30,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7404,1,'SHEET_SIZE','A3','A3 297×420','{\"a\": 25, \"b\": 297, \"c\": 5, \"l\": 420, \"std\": \"GB/T 14689-2008\", \"note\": \"最常用\"}',40,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7405,1,'SHEET_SIZE','A4','A4 210×297','{\"a\": 25, \"b\": 210, \"c\": 5, \"l\": 297, \"std\": \"GB/T 14689-2008\"}',50,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7411,1,'SHEET_SIZE','A3×3','A3×3 420×891','{\"b\": 420, \"l\": 891, \"std\": \"GB/T 14689-2008\", \"note\": \"加长幅面，长明细表\"}',60,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7412,1,'SHEET_SIZE','A2×3','A2×3 594×1261','{\"b\": 594, \"l\": 1261, \"std\": \"GB/T 14689-2008\"}',61,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7413,1,'SHEET_SIZE','A1×3','A1×3 841×1783','{\"b\": 841, \"l\": 1783, \"std\": \"GB/T 14689-2008\"}',62,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7414,1,'SHEET_SIZE','A0×2','A0×2 1189×1682','{\"b\": 1189, \"l\": 1682, \"std\": \"GB/T 14689-2008\", \"note\": \"大型装配图/总图\"}',63,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7501,1,'MATERIAL_CLASS','STEEL_CARBON','碳素钢',NULL,10,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7502,1,'MATERIAL_CLASS','STEEL_HSLA','低合金高强度钢',NULL,20,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7503,1,'MATERIAL_CLASS','STEEL_ALLOY','合金结构钢',NULL,30,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7504,1,'MATERIAL_CLASS','STEEL_STAINLESS','不锈钢',NULL,40,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7505,1,'MATERIAL_CLASS','STEEL_BEARING','轴承钢',NULL,50,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7506,1,'MATERIAL_CLASS','STEEL_SPRING','弹簧钢',NULL,60,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7507,1,'MATERIAL_CLASS','STEEL_TOOL','工具钢',NULL,70,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7508,1,'MATERIAL_CLASS','CAST_IRON','铸铁',NULL,80,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7509,1,'MATERIAL_CLASS','CAST_STEEL','铸钢',NULL,90,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7510,1,'MATERIAL_CLASS','ALUMINUM','铝合金',NULL,100,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7511,1,'MATERIAL_CLASS','COPPER','铜及铜合金',NULL,110,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7512,1,'MATERIAL_CLASS','PLASTIC','工程塑料',NULL,120,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7513,1,'MATERIAL_CLASS','RUBBER','橡胶',NULL,130,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7514,1,'MATERIAL_CLASS','OTHER','其他',NULL,140,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7601,1,'PART_SOURCE_TYPE','MAKE','自制件',NULL,10,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7602,1,'PART_SOURCE_TYPE','BUY','外购件',NULL,20,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7603,1,'PART_SOURCE_TYPE','PHANTOM','虚拟件',NULL,30,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(7604,1,'PART_SOURCE_TYPE','OUTSOURCE','委外件',NULL,40,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(8101,1,'SECURITY_LEVEL','PUBLIC','公开','{\"rank\": 10, \"watermark\": false, \"needClearance\": false}',10,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(8102,1,'SECURITY_LEVEL','INTERNAL','内部','{\"rank\": 20, \"watermark\": true, \"needClearance\": false}',20,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(8103,1,'SECURITY_LEVEL','SECRET','秘密','{\"rank\": 30, \"watermark\": true, \"needClearance\": true}',30,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(8104,1,'SECURITY_LEVEL','CONFIDENTIAL','机密','{\"rank\": 40, \"watermark\": true, \"needClearance\": true, \"printApproval\": true}',40,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(8111,1,'SIGN_SLOT','DESIGN','设计','{\"order\": 10, \"requiredForRelease\": true}',10,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(8112,1,'SIGN_SLOT','CHECK','校对','{\"order\": 20, \"requiredForRelease\": true}',20,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(8113,1,'SIGN_SLOT','REVIEW','审核','{\"order\": 30, \"requiredForRelease\": true}',30,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(8114,1,'SIGN_SLOT','APPROVE','批准','{\"order\": 40, \"requiredForRelease\": true}',40,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(8115,1,'SIGN_SLOT','STANDARDIZE','标准化','{\"order\": 50, \"requiredForRelease\": false}',50,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(8121,1,'CHANGE_IMPACT_STRATEGY','REVISE','升版','{\"order\": 10, \"createsRevision\": true}',10,1,1,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:06.918',NULL,0),(8122,1,'CHANGE_IMPACT_STRATEGY','REDLINE','红线标记','{\"order\": 20, \"createsRevision\": false}',20,1,1,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:06.918',NULL,0),(8123,1,'CHANGE_IMPACT_STRATEGY','OBSOLETE','失效','{\"order\": 30, \"createsRevision\": false}',30,1,1,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:06.918',NULL,0),(8124,1,'CHANGE_IMPACT_STRATEGY','RENUMBER','变号','{\"order\": 40, \"createsNewPart\": true, \"createsRevision\": true}',40,1,1,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:06.918',NULL,0),(8125,1,'CHANGE_IMPACT_STRATEGY','NO_CHANGE','确认不影响','{\"order\": 50, \"createsRevision\": false}',50,1,1,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:06.918',NULL,0),(8131,1,'NOTIFY_CHANNEL','SYSTEM','站内','{\"order\": 10, \"pluginCode\": \"NOTIFY_SYSTEM\"}',10,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(8132,1,'NOTIFY_CHANNEL','EMAIL','邮件','{\"order\": 20, \"pluginCode\": \"NOTIFY_EMAIL\"}',20,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(8133,1,'NOTIFY_CHANNEL','OA','协同办公','{\"order\": 30, \"pluginCode\": \"NOTIFY_OA\"}',30,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(8141,1,'DIST_CHANNEL','SYSTEM','系统签收','{\"order\": 10, \"needsAck\": true}',10,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(8142,1,'DIST_CHANNEL','EMAIL','邮件送达','{\"order\": 20, \"needsAck\": false}',20,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(8143,1,'DIST_CHANNEL','OA','协同办公','{\"order\": 30, \"needsAck\": true}',30,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(8144,1,'DIST_CHANNEL','PRINT','纸质发放','{\"order\": 40, \"needsAck\": true}',40,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(8151,1,'PART_CATEGORY','PRODUCT','产品','{\"order\": 10, \"isRoot\": true, \"isLeafLevel\": false}',10,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(8152,1,'PART_CATEGORY','ASSEMBLY','总成','{\"order\": 20, \"isRoot\": false, \"isLeafLevel\": false}',20,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(8153,1,'PART_CATEGORY','COMPONENT','部件','{\"order\": 30, \"isRoot\": false, \"isLeafLevel\": false}',30,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(8154,1,'PART_CATEGORY','PART','零件','{\"order\": 40, \"isRoot\": false, \"isLeafLevel\": true}',40,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(8155,1,'PART_CATEGORY','RAW_MATERIAL','原材料','{\"order\": 50, \"isRoot\": false, \"isLeafLevel\": true, \"weightRequired\": true}',50,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(8161,1,'SUPPLY_TYPE','WAREHOUSE','库领件','{\"order\": 10}',10,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(8162,1,'SUPPLY_TYPE','CUSTOMER','甲供件','{\"order\": 20}',20,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(8171,1,'ADVANCE_MATERIAL','YES','是','{\"order\": 10}',10,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(8172,1,'ADVANCE_MATERIAL','NO','否','{\"order\": 20}',20,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(8180,1,'CHANGE_STATE','DRAFT','草稿','{\"order\": 10, \"terminal\": false}',10,1,0,NULL,'2026-12-03 02:32:06.064','2026-12-03 02:32:06.064',NULL,0),(8181,1,'CHANGE_STATE','SUBMITTED','已提交','{\"order\": 20, \"terminal\": false}',20,1,0,NULL,'2026-12-03 02:32:06.064','2026-12-03 02:32:06.064',NULL,0),(8182,1,'CHANGE_STATE','UNDER_REVIEW','评审中','{\"order\": 30, \"terminal\": false}',30,1,0,NULL,'2026-12-03 02:32:06.064','2026-12-03 02:32:06.064',NULL,0),(8183,1,'CHANGE_STATE','APPROVED','已批准','{\"order\": 40, \"terminal\": false}',40,1,0,NULL,'2026-12-03 02:32:06.064','2026-12-03 02:32:06.064',NULL,0),(8184,1,'CHANGE_STATE','REJECTED','已驳回','{\"order\": 50, \"terminal\": true}',50,1,0,NULL,'2026-12-03 02:32:06.064','2026-12-03 02:32:06.064',NULL,0),(8185,1,'CHANGE_STATE','IMPLEMENTING','执行中','{\"order\": 60, \"terminal\": false}',60,1,0,NULL,'2026-12-03 02:32:06.064','2026-12-03 02:32:06.064',NULL,0),(8186,1,'CHANGE_STATE','VERIFYING','待验证','{\"order\": 70, \"terminal\": false}',70,1,0,NULL,'2026-12-03 02:32:06.064','2026-12-03 02:32:06.064',NULL,0),(8187,1,'CHANGE_STATE','CLOSED','已关闭','{\"order\": 80, \"terminal\": true}',80,1,0,NULL,'2026-12-03 02:32:06.064','2026-12-03 02:32:06.064',NULL,0),(8188,1,'CHANGE_STATE','CANCELLED','已取消','{\"order\": 90, \"terminal\": true}',90,1,0,NULL,'2026-12-03 02:32:06.064','2026-12-03 02:32:06.064',NULL,0),(8190,1,'CHANGE_TRANSITION','SUBMIT','提交','{\"to\": \"SUBMITTED\", \"from\": [\"DRAFT\"], \"order\": 10, \"needComment\": false, \"requiredRole\": null}',10,1,1,NULL,'2026-12-03 02:32:06.064','2026-12-03 02:32:06.918',NULL,0),(8191,1,'CHANGE_TRANSITION','START_REVIEW','开始评审','{\"to\": \"UNDER_REVIEW\", \"from\": [\"SUBMITTED\"], \"order\": 20, \"needComment\": false, \"requiredRole\": \"CCB\"}',20,1,1,NULL,'2026-12-03 02:32:06.064','2026-12-03 02:32:06.918',NULL,0),(8192,1,'CHANGE_TRANSITION','APPROVE','批准','{\"to\": \"APPROVED\", \"from\": [\"SUBMITTED\", \"UNDER_REVIEW\"], \"order\": 30, \"needComment\": false, \"requiredRole\": \"CCB\"}',30,1,1,NULL,'2026-12-03 02:32:06.064','2026-12-03 02:32:06.918',NULL,0),(8193,1,'CHANGE_TRANSITION','REJECT','驳回','{\"to\": \"REJECTED\", \"from\": [\"SUBMITTED\", \"UNDER_REVIEW\"], \"order\": 40, \"needComment\": true, \"requiredRole\": \"CCB\"}',40,1,1,NULL,'2026-12-03 02:32:06.064','2026-12-03 02:32:06.918',NULL,0),(8194,1,'CHANGE_TRANSITION','IMPLEMENT','执行变更','{\"to\": \"IMPLEMENTING\", \"from\": [\"APPROVED\"], \"order\": 50, \"needComment\": false, \"requiredRole\": \"CCB\"}',50,1,1,NULL,'2026-12-03 02:32:06.064','2026-12-03 02:32:06.918',NULL,0),(8195,1,'CHANGE_TRANSITION','VERIFY','提交验证','{\"to\": \"VERIFYING\", \"from\": [\"IMPLEMENTING\"], \"order\": 60, \"needComment\": false, \"requiredRole\": \"CCB\"}',60,1,1,NULL,'2026-12-03 02:32:06.064','2026-12-03 02:32:06.918',NULL,0),(8196,1,'CHANGE_TRANSITION','CLOSE','关闭','{\"to\": \"CLOSED\", \"from\": [\"VERIFYING\"], \"order\": 70, \"needComment\": false, \"requiredRole\": \"CCB\"}',70,1,1,NULL,'2026-12-03 02:32:06.064','2026-12-03 02:32:06.918',NULL,0),(8197,1,'CHANGE_TRANSITION','CANCEL','取消','{\"to\": \"CANCELLED\", \"from\": [\"DRAFT\", \"SUBMITTED\", \"UNDER_REVIEW\", \"APPROVED\", \"IMPLEMENTING\"], \"order\": 80, \"needComment\": true, \"requiredRole\": \"CCB\"}',80,1,1,NULL,'2026-12-03 02:32:06.064','2026-12-03 02:32:06.918',NULL,0),(8198,1,'CHANGE_TRANSITION','REWORK','验证不通过，退回执行','{\"to\": \"IMPLEMENTING\", \"from\": [\"VERIFYING\"], \"order\": 65, \"needComment\": true, \"requiredRole\": \"CCB\"}',65,1,1,NULL,'2026-12-03 02:32:06.806','2026-12-03 02:32:06.918',NULL,0),(8210,1,'CHANGE_ISSUE_SOURCE','CUSTOMER','客户','{\"order\": 10}',10,1,0,NULL,'2026-12-03 02:32:06.064','2026-12-03 02:32:06.064',NULL,0),(8211,1,'CHANGE_ISSUE_SOURCE','INTERNAL','内部','{\"order\": 20}',20,1,0,NULL,'2026-12-03 02:32:06.064','2026-12-03 02:32:06.064',NULL,0),(8212,1,'CHANGE_ISSUE_SOURCE','SUPPLIER','供应商','{\"order\": 30}',30,1,0,NULL,'2026-12-03 02:32:06.064','2026-12-03 02:32:06.064',NULL,0),(8213,1,'CHANGE_ISSUE_SOURCE','QUALITY','质量','{\"order\": 40}',40,1,0,NULL,'2026-12-03 02:32:06.064','2026-12-03 02:32:06.064',NULL,0),(8214,1,'CHANGE_ISSUE_SOURCE','PRODUCTION','生产','{\"order\": 50}',50,1,0,NULL,'2026-12-03 02:32:06.064','2026-12-03 02:32:06.064',NULL,0),(8215,1,'CHANGE_ISSUE_STATE','OPEN','待处理','{\"order\": 10}',10,1,0,NULL,'2026-12-03 02:32:06.064','2026-12-03 02:32:06.064',NULL,0),(8216,1,'CHANGE_ISSUE_STATE','ANALYZING','分析中','{\"order\": 20}',20,1,0,NULL,'2026-12-03 02:32:06.064','2026-12-03 02:32:06.064',NULL,0),(8217,1,'CHANGE_ISSUE_STATE','PLANNED','已列入变更','{\"order\": 30}',30,1,0,NULL,'2026-12-03 02:32:06.064','2026-12-03 02:32:06.064',NULL,0),(8218,1,'CHANGE_ISSUE_STATE','RESOLVED','已解决','{\"order\": 40}',40,1,0,NULL,'2026-12-03 02:32:06.064','2026-12-03 02:32:06.064',NULL,0),(8219,1,'CHANGE_ISSUE_STATE','CLOSED','已关闭','{\"order\": 50}',50,1,0,NULL,'2026-12-03 02:32:06.064','2026-12-03 02:32:06.064',NULL,0),(8240,1,'ALTERNATE_TYPE','PARTIAL','部分替代（仅部分工况）','{\"note\": \"适用范围受限，方向仍是双向\", \"bidirectional\": 1}',15,1,0,NULL,'2026-12-03 02:32:06.985','2026-12-03 02:32:06.985',NULL,0),(8241,1,'ALTERNATE_TYPE','EQUIVALENT','等同替代（双向可换）','{\"note\": \"谁的库存有就领谁，MRP 可自由择一\", \"bidirectional\": 1}',10,1,0,NULL,'2026-12-03 02:32:06.985','2026-12-03 02:32:06.985',NULL,0),(8242,1,'ALTERNATE_TYPE','SUBSTITUTE','单向替代（新料替旧料）','{\"note\": \"只允许指定方向使用，反向领用会导致旧料回流\", \"bidirectional\": 0}',20,1,0,NULL,'2026-12-03 02:32:06.985','2026-12-03 02:32:06.985',NULL,0),(8243,1,'ALTERNATE_TYPE','UPGRADE','升级替代（旧料用完不再采购）','{\"note\": \"采购需按此做断点计划\", \"breakpoint\": 1, \"bidirectional\": 0}',30,1,0,NULL,'2026-12-03 02:32:06.985','2026-12-03 02:32:06.985',NULL,0),(8244,1,'ALTERNATE_TYPE','COMPLETE','完全替代','{\"note\": \"全工况可替代\", \"bidirectional\": 1}',25,1,0,NULL,'2026-12-03 02:32:06.985','2026-12-03 02:32:06.985',NULL,0),(8250,1,'CHANGE_SPECIAL_ACTION','COUNTERSIGN','事后补签（紧急变更）','{\"from\": [\"APPROVED\", \"IMPLEMENTING\", \"VERIFYING\"], \"order\": 10, \"needComment\": true, \"requiredRole\": \"CCB\"}',10,1,0,NULL,'2026-12-03 02:32:07.846','2026-12-03 02:32:07.846',NULL,0),(8301,1,'UNIT_GROUP','UNIT_GROUP_QTY','数量单位','{\"desc\": \"当前只有数量单位一组；W 列恒为此值\"}',10,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:00.624',NULL,0),(8311,1,'REVISION_SET','A','版本 A','{\"order\": 1, \"plmRevision\": \"A\"}',10,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:19.077',NULL,0),(8312,1,'REVISION_SET','B','版本 B','{\"order\": 2, \"plmRevision\": \"B\"}',20,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:19.077',NULL,0),(8313,1,'REVISION_SET','C','版本 C','{\"order\": 3, \"plmRevision\": \"C\"}',30,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:19.077',NULL,0),(8314,1,'REVISION_SET','D','版本 D','{\"order\": 4, \"plmRevision\": \"D\"}',40,1,0,NULL,'2026-12-03 02:32:00.624','2026-12-03 02:32:19.077',NULL,0),(8315,1,'AI_BUDGET','MONTHLY_CNY','AI 模型调用月度预算（元）','{\"source\": \"客户答复 2026-10-20（docs/22 Q-AI-5）\", \"warnRatio\": 0.8}',10,1,0,NULL,'2026-12-03 02:32:08.984','2026-12-03 02:32:19.081',NULL,0),(8316,1,'TASK_CATEGORY','REVIEW','评审','{\"order\": 10}',10,1,0,NULL,'2026-12-03 02:32:11.703','2026-12-03 02:32:11.703',NULL,0),(8317,1,'TASK_CATEGORY','RESEARCH','调研','{\"order\": 20}',20,1,0,NULL,'2026-12-03 02:32:11.703','2026-12-03 02:32:11.703',NULL,0),(8318,1,'TASK_CATEGORY','SUPPORT','支援','{\"order\": 30}',30,1,0,NULL,'2026-12-03 02:32:11.703','2026-12-03 02:32:11.703',NULL,0),(8319,1,'TASK_CATEGORY','OTHER','其他','{\"order\": 40}',40,1,0,NULL,'2026-12-03 02:32:11.703','2026-12-03 02:32:11.703',NULL,0),(8610,1,'PART_SOURCE_TYPE','PROCESS_PART','工艺件','{\"createdBy\": \"PROCESS\", \"entersPartMaster\": true}',50,1,0,1,'2026-12-03 02:32:16.648','2026-12-03 02:32:17.613',NULL,0),(8620,1,'PROCESS_ROUTE_TYPE','MAIN','主线','{\"desc\": \"正常生产走的路线\"}',10,1,0,1,'2026-12-03 02:32:16.651','2026-12-03 02:32:17.613',NULL,0),(8621,1,'PROCESS_ROUTE_TYPE','REWORK','返修线','{\"desc\": \"不良品返修专用\"}',20,1,0,1,'2026-12-03 02:32:16.655','2026-12-03 02:32:17.613',NULL,0),(8622,1,'PROCESS_ROUTE_TYPE','PROTO','试制线','{\"desc\": \"样机/小批试制\"}',30,1,0,1,'2026-12-03 02:32:16.656','2026-12-03 02:32:17.613',NULL,0),(8623,1,'PROCESS_ROUTE_TYPE','ALT','替代线','{\"desc\": \"产能不足时启用的替代路径\"}',40,1,0,1,'2026-12-03 02:32:16.658','2026-12-03 02:32:17.613',NULL,0),(8630,1,'PROCESS_OP_TYPE','MACHINING','机加工',NULL,10,1,0,1,'2026-12-03 02:32:16.661','2026-12-03 02:32:17.613',NULL,0),(8631,1,'PROCESS_OP_TYPE','ASSEMBLY','装配',NULL,20,1,0,1,'2026-12-03 02:32:16.663','2026-12-03 02:32:17.613',NULL,0),(8632,1,'PROCESS_OP_TYPE','INSPECT','检验',NULL,30,1,0,1,'2026-12-03 02:32:16.664','2026-12-03 02:32:17.613',NULL,0),(8633,1,'PROCESS_OP_TYPE','OUTSOURCE','外协','{\"desc\": \"外协是周期最长环节，工时必填（UC-PR-02 AC-5）\", \"requireTime\": true}',40,1,0,1,'2026-12-03 02:32:16.666','2026-12-03 02:32:17.613',NULL,0),(8634,1,'PROCESS_OP_TYPE','TRANSFER','转运',NULL,50,1,0,1,'2026-12-03 02:32:16.669','2026-12-03 02:32:17.613',NULL,0),(8635,1,'PROCESS_OP_TYPE','STORE','入库',NULL,60,1,0,1,'2026-12-03 02:32:16.671','2026-12-03 02:32:17.613',NULL,0),(8640,1,'PROCESS_ITEM_ROLE','NORMAL','普通物料',NULL,10,1,0,1,'2026-12-03 02:32:16.673','2026-12-03 02:32:17.613',NULL,0),(8641,1,'PROCESS_ITEM_ROLE','CONSUMABLE','辅料',NULL,20,1,0,1,'2026-12-03 02:32:16.675','2026-12-03 02:32:17.613',NULL,0),(8642,1,'PROCESS_ITEM_ROLE','TOOLING','工装',NULL,30,1,0,1,'2026-12-03 02:32:16.678','2026-12-03 02:32:17.613',NULL,0),(8643,1,'PROCESS_ITEM_ROLE','PACK','包材','{\"desc\": \"口径 3：包材归 EBOM 管，PBOM 只继承不维护\", \"source\": \"EBOM\"}',40,1,0,1,'2026-12-03 02:32:16.679','2026-12-03 02:32:17.613',NULL,0),(8644,1,'PROCESS_ITEM_ROLE','PROCESS_PART','工艺件',NULL,50,1,0,1,'2026-12-03 02:32:16.681','2026-12-03 02:32:17.613',NULL,0),(8645,1,'PROCESS_ITEM_ROLE','OUTSOURCE','外协件',NULL,60,1,0,1,'2026-12-03 02:32:16.683','2026-12-03 02:32:17.613',NULL,0),(8646,1,'PROCESS_ITEM_ROLE','SHORTAGE','缺号件',NULL,70,1,0,1,'2026-12-03 02:32:16.685','2026-12-03 02:32:17.613',NULL,0);
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `md_iba` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `iba_code` varchar(50) NOT NULL COMMENT '属性编码',
  `name` varchar(100) NOT NULL,
  `data_type` varchar(20) NOT NULL DEFAULT 'STRING' COMMENT 'STRING/INTEGER/DECIMAL/BOOLEAN/DATE/DATETIME/ENUM/URL/REFERENCE',
  `default_value` varchar(500) DEFAULT NULL,
  `constraints_json` json DEFAULT NULL COMMENT '{"min":0,"max":100,"regex":"...","enum":["A","B"]}',
  `searchable` tinyint(1) NOT NULL DEFAULT '0' COMMENT '=1 时值落到 md_iba_value.value_text 并建索引',
  `required` tinyint(1) NOT NULL DEFAULT '0',
  `description` varchar(500) DEFAULT NULL,
  `sort_order` int NOT NULL DEFAULT '0',
  `enabled` tinyint(1) NOT NULL DEFAULT '1',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_iba_code` (`tenant_id`,`iba_code`,`deleted_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='IBA 可互换属性定义（对应 Windchill IBA / docdoku InstanceAttributeTemplate）';
/*!40101 SET character_set_client = @saved_cs_client */;

INSERT INTO `md_iba` VALUES (8101,1,'MATERIAL','材质','ENUM',NULL,'{\"enum\": [\"Q235A\", \"Q235B\", \"Q235C\", \"Q235D\", \"Q275\", \"Q355B\", \"Q355C\", \"Q355D\", \"Q355E\", \"Q390\", \"Q460\", \"20\", \"35\", \"45\", \"50Mn\", \"20Cr\", \"40Cr\", \"42CrMo\", \"20CrMnTi\", \"35CrMo\", \"38CrMoAl\", \"20CrMo\", \"25CrMo\", \"06Cr19Ni10\", \"06Cr17Ni12Mo2\", \"12Cr13\", \"GCr15\", \"65Mn\", \"HT200\", \"HT250\", \"QT450-10\", \"6061-T6\", \"7075-T6\", \"2A12\", \"H62\", \"ZQSn6-6-3\", \"POM\", \"PA66\", \"ABS\", \"PTFE\", \"PEEK\"]}',1,1,'材质牌号。候选值取自 md_dict(dict_type=MATERIAL)，与图纸标题栏可原文比对；枚举变更后需重跑 V1_7 末尾的刷新段',10,1,0,1,'2026-12-03 02:31:57.332',NULL,'2026-12-03 02:31:57.332'),(8102,1,'SURFACE_TREATMENT','表面处理','ENUM',NULL,'{\"enum\": [\"Fe/Zn5\", \"Fe/Zn8\", \"Fe/Zn12\", \"Fe/Zn18\", \"Fe/Zn25\", \"Fe/Zn12·C\", \"Fe/Zn8·B\", \"Fe/Zn12·CF\", \"Fe/Zn8·BFS\", \"Fe/Zn-Ni\", \"Fe/Cr\", \"Fe/Cr·p\", \"Fe/Ni20dCr0.5\", \"Fe/Ni35dCr0.5\", \"Fe/Ct·Of\", \"Fe/Ct·MePhg\", \"Fe/Ct·MePhr\", \"Al/Et·A\", \"Al/Et·Ahd\", \"HDG\", \"POWDER_COAT\", \"E_COAT\", \"SANDBLAST\", \"NONE\"]}',1,1,'表面处理/镀覆代号。候选值取自 md_dict(dict_type=SURFACE_TREATMENT)',20,1,0,1,'2026-12-03 02:31:57.332',NULL,'2026-12-03 02:31:57.332'),(8103,1,'WEIGHT','重量','DECIMAL',NULL,'{\"max\": 1000000, \"min\": 0}',1,0,'单件重量，单位 kg。数值型 —— value_num 投影支持范围检索',30,1,0,1,'2026-12-03 02:31:57.332',NULL,'2026-12-03 02:31:57.332'),(8401,1,'SUPPLY_TYPE','库领甲供','ENUM',NULL,'{\"enum\": [\"WAREHOUSE\", \"CUSTOMER\"], \"dictType\": \"SUPPLY_TYPE\", \"enumLabels\": {\"CUSTOMER\": \"甲供件\", \"WAREHOUSE\": \"库领件\"}}',1,0,'ERP 侧供应方式；由导入通道回填，PLM 侧不做权威',0,1,0,NULL,'2026-12-03 02:31:57.849',NULL,'2026-12-03 02:31:57.849'),(8402,1,'ADVANCE_MATERIAL','是否提前料','ENUM',NULL,'{\"enum\": [\"YES\", \"NO\"], \"dictType\": \"ADVANCE_MATERIAL\", \"enumLabels\": {\"NO\": \"否\", \"YES\": \"是\"}}',1,0,'是否需提前备料；由导入通道回填',0,1,0,NULL,'2026-12-03 02:31:57.849',NULL,'2026-12-03 02:31:57.849');
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `md_iba_value` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `entity_type` varchar(50) NOT NULL COMMENT 'PART/DOCUMENT/CHANGE_ORDER…',
  `entity_id` bigint unsigned NOT NULL,
  `owner_type` varchar(50) DEFAULT NULL COMMENT '值最终归属的业务对象类型：PART/DOCUMENT/CHANGE_ORDER…',
  `owner_id` bigint unsigned DEFAULT NULL COMMENT '值最终归属的业务对象 id（PART_ITERATION 行填 part.id）',
  `iba_code` varchar(50) NOT NULL,
  `value_json` json DEFAULT NULL,
  `value_text` varchar(500) DEFAULT NULL,
  `value_num` decimal(24,6) DEFAULT NULL,
  `created_by` bigint unsigned DEFAULT NULL COMMENT '创建人 → sys_user.id；存量数据可为 NULL',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_iba_value` (`entity_type`,`entity_id`,`iba_code`),
  KEY `idx_iba_search` (`iba_code`,`value_text`),
  KEY `idx_iba_num` (`iba_code`,`value_num`),
  KEY `idx_iba_entity` (`entity_type`,`entity_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='IBA 属性值';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `md_lifecycle_state` (
  `id` bigint unsigned NOT NULL,
  `template_id` bigint unsigned NOT NULL,
  `state_code` varchar(50) NOT NULL COMMENT 'INWORK/UNDER_REVIEW/RELEASED/OBSOLETE…',
  `display_name` varchar(100) NOT NULL,
  `is_frozen` tinyint(1) NOT NULL DEFAULT '0' COMMENT '冻结态：不可检出修改',
  `is_released` tinyint(1) NOT NULL DEFAULT '0' COMMENT '已发布态：可作为 BOM 基线',
  `sort_order` int NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_lc_state` (`template_id`,`state_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='生命周期状态';
/*!40101 SET character_set_client = @saved_cs_client */;

INSERT INTO `md_lifecycle_state` VALUES (3101,3001,'INWORK','工作中',0,0,10),(3102,3001,'UNDER_REVIEW','审核中',0,0,20),(3103,3001,'RELEASED','已发布',1,1,30),(3104,3001,'OBSOLETE','已废弃',1,0,40),(3105,3001,'ARCHIVED','已归档',1,0,50),(3111,3002,'INWORK','工作中',0,0,10),(3112,3002,'UNDER_REVIEW','审核中',1,0,20),(3113,3002,'RELEASED','已发布',1,1,30),(3114,3002,'ARCHIVED','已归档',1,0,40),(3121,3003,'INWORK','编制中',0,0,10),(3122,3003,'UNDER_REVIEW','审批中',1,0,20),(3123,3003,'RELEASED','已发布',1,1,30),(3124,3003,'OBSOLETE','已废弃',1,0,40),(3125,3003,'ARCHIVED','已归档',1,0,50);
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `md_lifecycle_template` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `template_code` varchar(50) NOT NULL,
  `name` varchar(100) NOT NULL,
  `template_rev` varchar(10) NOT NULL DEFAULT 'A' COMMENT '模板自身大版本；配置变更即升版',
  `initial_state_code` varchar(50) NOT NULL,
  `description` varchar(500) DEFAULT NULL,
  `is_active` tinyint(1) NOT NULL DEFAULT '1',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_lc_tmpl` (`tenant_id`,`template_code`,`template_rev`,`deleted_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='生命周期模板（含自身版本）';
/*!40101 SET character_set_client = @saved_cs_client */;

INSERT INTO `md_lifecycle_template` VALUES (3001,1,'STANDARD','标准生命周期','A','INWORK',NULL,1,0,NULL,'2026-12-03 02:31:52.961',NULL,'2026-12-03 02:31:52.961'),(3002,1,'DOC_STANDARD','文档生命周期','A','INWORK',NULL,1,0,NULL,'2026-12-03 02:32:04.769',NULL,'2026-12-03 02:32:04.769'),(3003,1,'PROCESS_ROUTE','工艺路线生命周期','A','INWORK','与物料同构的状态编码（INWORK/UNDER_REVIEW/RELEASED/OBSOLETE/ARCHIVED），但实例独立：工艺改动不推动物料状态',1,0,NULL,'2026-12-03 02:32:17.129',NULL,'2026-12-03 02:32:17.129');
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `md_lifecycle_transition` (
  `id` bigint unsigned NOT NULL,
  `template_id` bigint unsigned NOT NULL,
  `from_state_code` varchar(50) NOT NULL,
  `to_state_code` varchar(50) NOT NULL,
  `transition_type` varchar(20) NOT NULL DEFAULT 'PROMOTE' COMMENT 'PROMOTE=推进 / DEMOTE=回退',
  `required_role_id` bigint unsigned DEFAULT NULL COMMENT '空=任何有改状态权限的人；非空=指定角色',
  `process_key` varchar(128) DEFAULT NULL COMMENT '需走审批时，挂钩的流程模板 key',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_lc_trans` (`template_id`,`from_state_code`,`to_state_code`),
  KEY `idx_lc_trans_from` (`template_id`,`from_state_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='生命周期流转规则';
/*!40101 SET character_set_client = @saved_cs_client */;

INSERT INTO `md_lifecycle_transition` VALUES (3201,3001,'INWORK','UNDER_REVIEW','PROMOTE',NULL,NULL),(3202,3001,'UNDER_REVIEW','RELEASED','PROMOTE',NULL,NULL),(3203,3001,'UNDER_REVIEW','INWORK','DEMOTE',NULL,NULL),(3204,3001,'RELEASED','OBSOLETE','PROMOTE',NULL,NULL),(3205,3001,'OBSOLETE','ARCHIVED','PROMOTE',NULL,NULL),(3211,3002,'INWORK','UNDER_REVIEW','PROMOTE',NULL,NULL),(3212,3002,'UNDER_REVIEW','RELEASED','PROMOTE',NULL,NULL),(3213,3002,'UNDER_REVIEW','INWORK','DEMOTE',NULL,NULL),(3214,3002,'RELEASED','ARCHIVED','PROMOTE',NULL,NULL),(3221,3003,'INWORK','UNDER_REVIEW','PROMOTE',NULL,NULL),(3222,3003,'UNDER_REVIEW','RELEASED','PROMOTE',NULL,NULL),(3223,3003,'UNDER_REVIEW','INWORK','DEMOTE',NULL,NULL),(3224,3003,'RELEASED','OBSOLETE','PROMOTE',NULL,NULL),(3225,3003,'OBSOLETE','ARCHIVED','PROMOTE',NULL,NULL);
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `md_number_rule` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `rule_code` varchar(50) NOT NULL,
  `name` varchar(100) NOT NULL,
  `applicable_type` varchar(50) DEFAULT NULL COMMENT '适用的 OOTB 根类型；空=通用',
  `applicable_classification_id` bigint unsigned DEFAULT NULL COMMENT '适用的分类（md_classification.id）；NULL = 不限分类',
  `enabled` tinyint(1) NOT NULL DEFAULT '1',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_num_rule` (`tenant_id`,`rule_code`,`deleted_at`),
  KEY `idx_number_rule_cls` (`tenant_id`,`applicable_classification_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='编码规则';
/*!40101 SET character_set_client = @saved_cs_client */;

INSERT INTO `md_number_rule` VALUES (9101,1,'PART_NUMBER','物料编码（示例：P + 6 位流水）','PART',NULL,1,0,NULL,'2026-12-03 02:31:56.618',NULL,'2026-12-03 02:31:56.618'),(9102,1,'DOC_NUMBER','文档编码（示例：D + 6 位流水）','DOC',NULL,1,0,NULL,'2026-12-03 02:32:04.782',NULL,'2026-12-03 02:32:04.782'),(9103,1,'CHANGE_ISSUE','变更问题编号（IS + 6 位流水）','CHANGE',NULL,1,0,NULL,'2026-12-03 02:32:06.071',NULL,'2026-12-03 02:32:06.071'),(9104,1,'ECR_NUMBER','变更申请编号（ECR + 6 位流水）','CHANGE',NULL,1,0,NULL,'2026-12-03 02:32:06.071',NULL,'2026-12-03 02:32:06.071'),(9105,1,'ECO_NUMBER','变更单编号（ECO + 6 位流水）','CHANGE',NULL,1,0,NULL,'2026-12-03 02:32:06.071',NULL,'2026-12-03 02:32:06.071'),(9106,1,'DIST_NUMBER','发放单号（DIST + yyyy + 6 位流水）','DOC',NULL,1,0,NULL,'2026-12-03 02:32:06.996',NULL,'2026-12-03 02:32:06.996'),(9107,1,'PRINT_NUMBER','打印申请单号（PRT + yyyy + 6 位流水）','DOC',NULL,1,0,NULL,'2026-12-03 02:32:06.996',NULL,'2026-12-03 02:32:06.996'),(9108,1,'CN_NUMBER','变更通知单号（CN + yyyy + 6 位流水）','CHANGE',NULL,1,0,NULL,'2026-12-03 02:32:07.427',NULL,'2026-12-03 02:32:07.427'),(9109,1,'TASK_NUMBER','临时任务编号（TSK + 6 位流水）','TASK',NULL,1,0,NULL,'2026-12-03 02:32:11.700',NULL,'2026-12-03 02:32:11.700'),(9110,1,'PROCESS_ROUTE_NO','工艺路线编码（R + 年月 + 4 位流水）','PROCESS_ROUTE',NULL,1,0,NULL,'2026-12-03 02:32:17.149',NULL,'2026-12-03 02:32:17.149');
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `md_number_segment` (
  `id` bigint unsigned NOT NULL,
  `rule_id` bigint unsigned NOT NULL,
  `sort_order` int NOT NULL,
  `segment_type` varchar(20) NOT NULL,
  `fixed_value` varchar(100) DEFAULT NULL COMMENT 'CONST 段的字面值',
  `date_format` varchar(20) DEFAULT NULL COMMENT 'YYYYMMDD 等',
  `serial_length` int DEFAULT NULL COMMENT 'SERIAL 段补零宽度',
  `serial_start` bigint NOT NULL DEFAULT '1',
  `current_value` bigint NOT NULL DEFAULT '0',
  `reset_policy` varchar(20) NOT NULL DEFAULT 'NEVER' COMMENT 'NEVER/YEARLY/MONTHLY/DAILY',
  `reset_key` varchar(128) DEFAULT NULL COMMENT '当前周期标识（周期键|序列隔离键），跨周期即归零',
  `description` varchar(200) DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_seg_rule` (`rule_id`,`sort_order`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='编码规则段';
/*!40101 SET character_set_client = @saved_cs_client */;

INSERT INTO `md_number_segment` VALUES (9111,9101,10,'CONST','P',NULL,NULL,1,0,'NEVER',NULL,'固定前缀：P = Part'),(9112,9101,20,'SERIAL',NULL,NULL,6,1,0,'NEVER',NULL,'6 位流水，左补零'),(9121,9102,10,'CONST','D',NULL,NULL,1,0,'NEVER',NULL,'固定前缀：D = Document'),(9122,9102,20,'SERIAL',NULL,NULL,6,1,0,'NEVER',NULL,'6 位流水，左补零'),(9131,9103,10,'CONST','IS',NULL,NULL,1,0,'NEVER',NULL,'固定前缀：IS = Issue'),(9132,9103,20,'SERIAL',NULL,NULL,6,1,0,'NEVER',NULL,'6 位流水，左补零'),(9133,9104,10,'CONST','ECR',NULL,NULL,1,0,'NEVER',NULL,'固定前缀：ECR = Change Request'),(9134,9104,20,'SERIAL',NULL,NULL,6,1,0,'NEVER',NULL,'6 位流水，左补零'),(9135,9105,10,'CONST','ECO',NULL,NULL,1,0,'NEVER',NULL,'固定前缀：ECO = Change Order'),(9136,9105,20,'SERIAL',NULL,NULL,6,1,0,'NEVER',NULL,'6 位流水，左补零'),(9141,9106,10,'CONST','DIST-',NULL,NULL,1,0,'NEVER',NULL,'固定前缀：DIST = Distribution'),(9142,9106,20,'YEAR',NULL,'yyyy',NULL,1,0,'NEVER',NULL,'年份：便于按年分卷归档'),(9143,9106,30,'SERIAL',NULL,NULL,6,1,0,'YEARLY',NULL,'6 位流水，按年重置，左补零'),(9144,9107,10,'CONST','PRT-',NULL,NULL,1,0,'NEVER',NULL,'固定前缀：PRT = Print'),(9145,9107,20,'YEAR',NULL,'yyyy',NULL,1,0,'NEVER',NULL,'年份'),(9146,9107,30,'SERIAL',NULL,NULL,6,1,0,'YEARLY',NULL,'6 位流水，按年重置，左补零'),(9147,9108,10,'CONST','CN-',NULL,NULL,1,0,'NEVER',NULL,'固定前缀：CN = Change Notice'),(9148,9108,20,'YEAR',NULL,'yyyy',NULL,1,0,'NEVER',NULL,'年份：通知单按年分卷归档'),(9149,9108,30,'SERIAL',NULL,NULL,6,1,0,'YEARLY',NULL,'6 位流水，按年重置，左补零'),(9150,9109,10,'CONST','TSK',NULL,NULL,1,0,'NEVER',NULL,'固定前缀：TSK = Task'),(9151,9109,20,'SERIAL',NULL,NULL,6,1,0,'NEVER',NULL,'6 位流水，左补零'),(9161,9110,10,'CONST','R',NULL,NULL,1,0,'NEVER',NULL,'固定前缀 R = Route'),(9162,9110,20,'MONTH',NULL,'yyyyMM',NULL,1,0,'NEVER',NULL,'年月四位'),(9163,9110,30,'SERIAL',NULL,NULL,4,1,0,'MONTHLY',NULL,'4 位流水，每月从 1 起');
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `md_prod_site` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `site_code` varchar(32) NOT NULL COMMENT '站点/产线编码，如 SH / NJ / LINE-02；* 为保留的「通用」值，不落库为普通行',
  `site_name` varchar(200) DEFAULT NULL,
  `kind` varchar(20) NOT NULL DEFAULT 'SITE' COMMENT 'SITE=站点/工厂；LINE=产线（挂在某站点下）',
  `parent_code` varchar(32) NOT NULL DEFAULT '*' COMMENT '上级；产线挂站点，站点顶层为 *',
  `sort_order` int NOT NULL DEFAULT '100',
  `enabled` tinyint(1) NOT NULL DEFAULT '1',
  `remark` varchar(500) DEFAULT NULL,
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_mps_code` (`tenant_id`,`site_code`,`deleted_at`),
  KEY `idx_mps_parent` (`tenant_id`,`parent_code`,`deleted_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='站点与产线（多站点 MBOM 变体的维度）';
/*!40101 SET character_set_client = @saved_cs_client */;

INSERT INTO `md_prod_site` VALUES (8701,1,'SH','上海厂','SITE','*',10,1,NULL,0,1,'2026-12-03 02:32:17.746',NULL,'2026-12-03 02:32:17.746'),(8702,1,'NJ','南京厂','SITE','*',20,1,NULL,0,1,'2026-12-03 02:32:17.752',NULL,'2026-12-03 02:32:17.752'),(8711,1,'SH-L1','上海厂 1 线','LINE','SH',10,1,NULL,0,1,'2026-12-03 02:32:17.754',NULL,'2026-12-03 02:32:17.754'),(8712,1,'SH-L2','上海厂 2 线','LINE','SH',20,1,NULL,0,1,'2026-12-03 02:32:17.756',NULL,'2026-12-03 02:32:17.756');
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `md_stage` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `stage_code` varchar(50) NOT NULL,
  `name` varchar(100) NOT NULL,
  `owner_id` bigint unsigned DEFAULT NULL COMMENT '归属产品线/型号；NULL=全局模板',
  `owner_type` varchar(10) DEFAULT NULL COMMENT 'LINE/MODEL',
  `managed_object_types` varchar(500) DEFAULT NULL COMMENT '本阶段可管理的对象类型，逗号分隔',
  `icon` varchar(100) DEFAULT NULL,
  `color` varchar(10) DEFAULT NULL,
  `sort_order` int NOT NULL DEFAULT '0',
  `default_folders` json DEFAULT NULL COMMENT '建阶段时自动创建的文件夹名列表',
  `created_by` bigint unsigned DEFAULT NULL COMMENT '创建人 → sys_user.id；存量数据可为 NULL',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间，由 DB 维护（应用不写）',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '最后修改时间，由 DB 维护（应用不写）',
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_stage` (`tenant_id`,`owner_type`,`owner_id`,`stage_code`,`deleted_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='研发阶段';
/*!40101 SET character_set_client = @saved_cs_client */;

INSERT INTO `md_stage` VALUES (5001,1,'CONCEPT','概念',NULL,NULL,NULL,NULL,NULL,10,NULL,NULL,'2026-12-03 02:32:00.813','2026-12-03 02:32:00.813',NULL,0),(5002,1,'DESIGN','设计',NULL,NULL,NULL,NULL,NULL,20,NULL,NULL,'2026-12-03 02:32:00.813','2026-12-03 02:32:00.813',NULL,0),(5003,1,'PROTOTYPE','样机',NULL,NULL,NULL,NULL,NULL,30,NULL,NULL,'2026-12-03 02:32:00.813','2026-12-03 02:32:00.813',NULL,0),(5004,1,'PILOT','小批',NULL,NULL,NULL,NULL,NULL,40,NULL,NULL,'2026-12-03 02:32:00.813','2026-12-03 02:32:00.813',NULL,0),(5005,1,'MP','量产',NULL,NULL,NULL,NULL,NULL,50,NULL,NULL,'2026-12-03 02:32:00.813','2026-12-03 02:32:00.813',NULL,0);
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `md_std_operation` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `op_code` varchar(40) NOT NULL COMMENT '标准工序码，客户自己的编码体系（如 GX-QMC）',
  `op_name` varchar(200) NOT NULL COMMENT '工序名称',
  `op_type` varchar(20) NOT NULL DEFAULT 'MACHINING' COMMENT '字典 PROCESS_OP_TYPE，与 process_operation.op_type 同源',
  `work_center_code` varchar(64) DEFAULT NULL COMMENT '工作中心编码（主数据在 ERP/MES，只引用不校验）',
  `setup_time_min` decimal(10,2) NOT NULL DEFAULT '0.00' COMMENT '准终时间 Te（分钟），与 process_operation 同口径',
  `run_time_min` decimal(10,2) NOT NULL DEFAULT '0.00' COMMENT '单件时间 Tp（分钟）',
  `batch_size` int NOT NULL DEFAULT '1' COMMENT '摊派批量 n；Tc = Tp + Te/n 读时算',
  `is_key_op` tinyint(1) NOT NULL DEFAULT '0' COMMENT '关键工序',
  `is_inspection_op` tinyint(1) NOT NULL DEFAULT '0' COMMENT '检验工序（MES 报工强控点）',
  `remark` varchar(500) DEFAULT NULL,
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_mso_code` (`tenant_id`,`op_code`,`deleted_at`),
  KEY `idx_mso_type` (`tenant_id`,`op_type`,`deleted_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='标准工序库（可复用工序模板，插入路线为值拷贝）';
/*!40101 SET character_set_client = @saved_cs_client */;

INSERT INTO `md_std_operation` VALUES (8801,1,'GX-QMC','去毛刺','MACHINING','WC-QM',5.00,2.00,20,0,0,'机加工后通用',0,1,'2026-12-03 02:32:18.944',NULL,'2026-12-03 02:32:18.944'),(8802,1,'GX-XY','清洗','TRANSFER','WC-XY',10.00,1.50,50,0,0,'装配前通用',0,1,'2026-12-03 02:32:18.952',NULL,'2026-12-03 02:32:18.952'),(8803,1,'GX-ZJ','终检','INSPECT','WC-ZJ',5.00,6.00,1,1,1,'关键+检验，出厂前必设',0,1,'2026-12-03 02:32:18.953',NULL,'2026-12-03 02:32:18.953'),(8804,1,'GX-BZ','包装入库','STORE','WC-BZ',15.00,3.00,10,0,0,NULL,0,1,'2026-12-03 02:32:18.955',NULL,'2026-12-03 02:32:18.955'),(8805,1,'GX-SS','时效处理','OUTSOURCE','WC-SS',0.00,1440.00,1,1,0,'外协：默认按 1 天周期估工时，实际按外协厂报价调整',0,1,'2026-12-03 02:32:18.957',NULL,'2026-12-03 02:32:18.957');
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `md_type_definition` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `type_code` varchar(50) NOT NULL,
  `name` varchar(100) NOT NULL,
  `type_kind` varchar(20) NOT NULL DEFAULT 'SOFT_TYPE' COMMENT 'OOTB=内置实体 / SOFT_TYPE=软类型',
  `parent_id` bigint unsigned DEFAULT NULL COMMENT '父类型，软类型可多层继承',
  `root_type_code` varchar(50) DEFAULT NULL COMMENT '所属 OOTB 根，PART/DOCUMENT/CHANGE 等',
  `domain_code` varchar(64) DEFAULT NULL COMMENT '业务域：产品主数据/结构设计/电子设计…',
  `icon` varchar(50) DEFAULT NULL,
  `description` varchar(500) DEFAULT NULL,
  `sort_order` int NOT NULL DEFAULT '0',
  `enabled` tinyint(1) NOT NULL DEFAULT '1',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_type_code` (`tenant_id`,`type_code`,`deleted_at`),
  KEY `idx_type_parent` (`parent_id`),
  KEY `idx_type_root` (`root_type_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='类型定义（OOTB实体 + 软类型统一）';
/*!40101 SET character_set_client = @saved_cs_client */;

INSERT INTO `md_type_definition` VALUES (2001,1,'PART','物料','OOTB',NULL,'PART',NULL,NULL,NULL,0,1,0,NULL,'2026-12-03 02:31:52.947',NULL,'2026-12-03 02:31:52.947'),(2002,1,'DOCUMENT','文档','OOTB',NULL,'DOCUMENT',NULL,NULL,NULL,0,1,0,NULL,'2026-12-03 02:31:52.947',NULL,'2026-12-03 02:31:52.947'),(2003,1,'CHANGE','变更','OOTB',NULL,'CHANGE',NULL,NULL,NULL,0,1,0,NULL,'2026-12-03 02:31:52.947',NULL,'2026-12-03 02:31:52.947'),(2011,1,'MECHANICAL_PART','机械件','SOFT_TYPE',2001,'PART',NULL,NULL,NULL,0,1,0,NULL,'2026-12-03 02:31:52.947',NULL,'2026-12-03 02:31:52.954'),(2012,1,'ELECTRICAL_PART','电气件','SOFT_TYPE',2001,'PART',NULL,NULL,NULL,0,1,0,NULL,'2026-12-03 02:31:52.947',NULL,'2026-12-03 02:31:52.954'),(2013,1,'STANDARD_PART','标准件','SOFT_TYPE',2001,'PART',NULL,NULL,NULL,0,1,0,NULL,'2026-12-03 02:31:52.947',NULL,'2026-12-03 02:31:52.954'),(2014,1,'RAW_MATERIAL','原材料','SOFT_TYPE',2001,'PART',NULL,NULL,NULL,0,1,0,NULL,'2026-12-03 02:31:52.947',NULL,'2026-12-03 02:31:52.954'),(2021,1,'DRAWING','工程图纸','SOFT_TYPE',2002,'DOCUMENT',NULL,NULL,NULL,0,1,0,NULL,'2026-12-03 02:31:52.947',NULL,'2026-12-03 02:31:52.958'),(2022,1,'SPEC','规格书','SOFT_TYPE',2002,'DOCUMENT',NULL,NULL,NULL,0,1,0,NULL,'2026-12-03 02:31:52.947',NULL,'2026-12-03 02:31:52.958');
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `md_type_iba` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `type_id` bigint unsigned NOT NULL,
  `iba_id` bigint unsigned NOT NULL,
  `required` tinyint(1) DEFAULT NULL COMMENT 'NULL=继承 md_iba.required；0/1=覆写',
  `searchable` tinyint(1) DEFAULT NULL COMMENT 'NULL=继承 md_iba.searchable；0/1=覆写',
  `default_value` varchar(500) DEFAULT NULL,
  `sort_order` int NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL COMMENT '创建人 → sys_user.id；存量数据可为 NULL',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '最后修改时间，由 DB 维护（应用不写）',
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_type_iba` (`type_id`,`iba_id`),
  KEY `idx_tiba_iba` (`iba_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='类型-属性分配';
/*!40101 SET character_set_client = @saved_cs_client */;

INSERT INTO `md_type_iba` VALUES (8201,1,2011,8101,NULL,NULL,NULL,10,NULL,'2026-12-03 02:31:57.341','2026-12-03 02:32:00.858',NULL),(8202,1,2011,8102,0,NULL,NULL,20,NULL,'2026-12-03 02:31:57.341','2026-12-03 02:32:00.858',NULL),(8203,1,2011,8103,NULL,NULL,NULL,30,NULL,'2026-12-03 02:31:57.341','2026-12-03 02:32:00.858',NULL),(8501,1,2011,8401,0,NULL,NULL,110,NULL,'2026-12-03 02:31:57.851','2026-12-03 02:32:00.858',NULL),(8502,1,2011,8402,NULL,NULL,NULL,120,NULL,'2026-12-03 02:31:57.851','2026-12-03 02:32:00.858',NULL);
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `md_type_policy` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `type_id` bigint unsigned NOT NULL,
  `lifecycle_template_id` bigint unsigned DEFAULT NULL,
  `version_rule_id` bigint unsigned DEFAULT NULL,
  `number_rule_id` bigint unsigned DEFAULT NULL,
  `classification_id` bigint unsigned DEFAULT NULL,
  `created_by` bigint unsigned DEFAULT NULL COMMENT '创建人 → sys_user.id；存量数据可为 NULL',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_type_policy` (`type_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='类型策略绑定：一个类型一套生命周期/版本/编码规则';
/*!40101 SET character_set_client = @saved_cs_client */;

INSERT INTO `md_type_policy` VALUES (9201,1,2011,3001,4001,9101,NULL,NULL,'2026-12-03 02:31:56.628','2026-12-03 02:31:56.628',NULL),(9202,1,2012,3001,4001,9101,NULL,NULL,'2026-12-03 02:31:56.628','2026-12-03 02:31:56.628',NULL),(9203,1,2013,3001,4001,9101,NULL,NULL,'2026-12-03 02:31:56.628','2026-12-03 02:31:56.628',NULL),(9204,1,2014,3001,4001,9101,NULL,NULL,'2026-12-03 02:31:56.628','2026-12-03 02:31:56.628',NULL),(9211,1,2021,3002,4001,9102,NULL,NULL,'2026-12-03 02:32:04.785','2026-12-03 02:32:04.785',NULL),(9212,1,2022,3002,4001,9102,NULL,NULL,'2026-12-03 02:32:04.785','2026-12-03 02:32:04.785',NULL);
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `md_unit` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `unit_code` varchar(50) NOT NULL,
  `name` varchar(50) NOT NULL,
  `quantity_type` varchar(50) DEFAULT NULL COMMENT '量纲：MASS/LENGTH/TIME/COUNT',
  `is_si` tinyint(1) NOT NULL DEFAULT '0',
  `base_unit_code` varchar(50) DEFAULT NULL COMMENT '同量纲基准单位',
  `factor` decimal(24,12) NOT NULL DEFAULT '1.000000000000' COMMENT '基准值 = 当前值 × factor + shift',
  `unit_shift` decimal(24,12) NOT NULL DEFAULT '0.000000000000',
  `sort_order` int NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL COMMENT '创建人 → sys_user.id；存量数据可为 NULL',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间，由 DB 维护（应用不写）',
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '最后修改时间，由 DB 维护（应用不写）',
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_unit` (`tenant_id`,`unit_code`,`deleted_at`),
  KEY `idx_unit_qtype` (`quantity_type`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='计量单位（含量纲换算）';
/*!40101 SET character_set_client = @saved_cs_client */;

INSERT INTO `md_unit` VALUES (6001,1,'PCS','个','COUNT',1,'PCS',1.000000000000,0.000000000000,0,NULL,'2026-12-03 02:32:00.932','2026-12-03 02:32:00.932',NULL,0),(6002,1,'SET','套','COUNT',0,'PCS',1.000000000000,0.000000000000,0,NULL,'2026-12-03 02:32:00.932','2026-12-03 02:32:00.932',NULL,0),(6003,1,'KG','千克','MASS',1,'KG',1.000000000000,0.000000000000,0,NULL,'2026-12-03 02:32:00.932','2026-12-03 02:32:00.932',NULL,0),(6004,1,'G','克','MASS',0,'KG',0.001000000000,0.000000000000,0,NULL,'2026-12-03 02:32:00.932','2026-12-03 02:32:00.932',NULL,0),(6005,1,'M','米','LENGTH',1,'M',1.000000000000,0.000000000000,0,NULL,'2026-12-03 02:32:00.932','2026-12-03 02:32:00.932',NULL,0),(6006,1,'MM','毫米','LENGTH',0,'M',0.001000000000,0.000000000000,0,NULL,'2026-12-03 02:32:00.932','2026-12-03 02:32:00.932',NULL,0),(6101,1,'T','吨','MASS',0,'KG',1000.000000000000,0.000000000000,10,NULL,'2026-12-03 02:32:00.932','2026-12-03 02:32:00.932',NULL,0),(6102,1,'M2','平方米','AREA',1,'M2',1.000000000000,0.000000000000,20,NULL,'2026-12-03 02:32:00.932','2026-12-03 02:32:00.932',NULL,0),(6103,1,'M3','立方米','VOLUME',1,'M3',1.000000000000,0.000000000000,30,NULL,'2026-12-03 02:32:00.932','2026-12-03 02:32:00.932',NULL,0),(6104,1,'L','升','VOLUME',0,'M3',0.001000000000,0.000000000000,40,NULL,'2026-12-03 02:32:00.932','2026-12-03 02:32:00.932',NULL,0),(6105,1,'H','小时','TIME',1,'H',1.000000000000,0.000000000000,50,NULL,'2026-12-03 02:32:00.932','2026-12-03 02:32:00.932',NULL,0),(6106,1,'D','天','TIME',0,'H',24.000000000000,0.000000000000,60,NULL,'2026-12-03 02:32:00.932','2026-12-03 02:32:00.932',NULL,0),(6107,1,'PAIR','对','COUNT',0,'PCS',1.000000000000,0.000000000000,70,NULL,'2026-12-03 02:32:00.932','2026-12-03 02:32:00.932',NULL,0),(6108,1,'ROLL','卷','COUNT',0,'PCS',1.000000000000,0.000000000000,80,NULL,'2026-12-03 02:32:00.932','2026-12-03 02:32:00.932',NULL,0),(6109,1,'BOX','箱','COUNT',0,'PCS',1.000000000000,0.000000000000,90,NULL,'2026-12-03 02:32:00.932','2026-12-03 02:32:00.932',NULL,0),(6110,1,'LOT','批','COUNT',0,'PCS',1.000000000000,0.000000000000,100,NULL,'2026-12-03 02:32:00.932','2026-12-03 02:32:00.932',NULL,0);
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `md_version_rule` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `rule_code` varchar(50) NOT NULL,
  `name` varchar(100) NOT NULL,
  `sequence_json` json NOT NULL COMMENT '["A","B","C",…] 或 {"pattern":"SEQ","width":2}',
  `applicable_type` varchar(50) DEFAULT NULL,
  `enabled` tinyint(1) NOT NULL DEFAULT '1',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL COMMENT '创建人 → sys_user.id；存量数据可为 NULL',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ver_rule` (`tenant_id`,`rule_code`,`deleted_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='版本序列规则';
/*!40101 SET character_set_client = @saved_cs_client */;

INSERT INTO `md_version_rule` VALUES (4001,1,'ALPHA_NO_IOQSZ','字母序列（跳过I/O/Q/S/Z）','[\"A\", \"B\", \"C\", \"D\", \"E\", \"F\", \"G\", \"H\", \"J\", \"K\", \"L\", \"M\", \"N\", \"P\", \"R\", \"T\", \"U\", \"V\", \"W\", \"X\", \"Y\"]',NULL,1,0,NULL,'2026-12-03 02:31:52.979','2026-12-03 02:31:52.979',NULL);
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `md_view` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `view_code` varchar(50) NOT NULL COMMENT 'DESIGN/MANUFACTURE/PURCHASE/SERVICE',
  `name` varchar(100) NOT NULL,
  `view_role` varchar(20) NOT NULL DEFAULT 'TRANSFORM' COMMENT 'NATIVE=原生视图(可独立建结构) / TRANSFORM=转换视图 / REFERENCE=只读参考',
  `is_primary` tinyint(1) NOT NULL DEFAULT '0' COMMENT '是否发布基准视图（全租户应恰有一个）',
  `code_prefix` varchar(10) DEFAULT NULL COMMENT '该视图下 BOM 行号/派生编码的前缀（可选）',
  `capability_code` varchar(64) DEFAULT NULL COMMENT '关联能力开关；未启用时前端不展示该视图',
  `description` varchar(500) DEFAULT NULL,
  `config_json` json DEFAULT NULL COMMENT '视图参数（列集合/是否允许替代料/默认生效性粒度…）',
  `sort_order` int NOT NULL DEFAULT '0',
  `enabled` tinyint(1) NOT NULL DEFAULT '1',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL COMMENT '创建人 → sys_user.id；存量数据可为 NULL',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_view_code` (`tenant_id`,`view_code`,`deleted_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='视图定义';
/*!40101 SET character_set_client = @saved_cs_client */;

INSERT INTO `md_view` VALUES (1001,1,'DESIGN','设计视图','NATIVE',1,NULL,'BOM_MULTI_VIEW',NULL,'{\"allowSubstitute\": true, \"isSourceOfTruth\": true, \"allowEffectivity\": true, \"defaultEffectivity\": \"DATE\"}',10,1,0,NULL,'2026-12-03 02:31:52.934','2026-12-03 02:31:56.510',NULL),(1002,1,'MANUFACTURE','制造视图','TRANSFORM',0,NULL,'BOM_MULTI_VIEW',NULL,'{\"lockStructure\": false, \"allowSubstitute\": true, \"allowEffectivity\": true, \"defaultEffectivity\": \"DATE\"}',20,1,0,NULL,'2026-12-03 02:31:52.934','2026-12-03 02:31:56.513',NULL),(1003,1,'PURCHASE','采购视图','TRANSFORM',0,NULL,'BOM_MULTI_VIEW',NULL,'{\"readonlyFields\": [\"quantity\"], \"allowSubstitute\": false, \"allowEffectivity\": false}',30,1,0,NULL,'2026-12-03 02:31:52.934','2026-12-03 02:31:56.515',NULL),(1004,1,'SERVICE','服务视图','REFERENCE',0,NULL,'BOM_MULTI_VIEW',NULL,'{\"forSpareParts\": true, \"allowSubstitute\": true, \"allowEffectivity\": true}',40,1,0,NULL,'2026-12-03 02:31:52.934','2026-12-03 02:31:56.517',NULL),(1005,1,'PROCESS','工艺视图','TRANSFORM',0,NULL,'PROCESS_REF','【预留】工艺 BOM(PBOM) 视图。待客户确认 PLM 是否管工艺（见 docs/09 S3）。启用路径：capability PROCESS_REF 打开 → 本视图 enabled=1 → 配转换规则','{\"forProcess\": true, \"allowSubstitute\": false, \"allowEffectivity\": true}',50,1,0,NULL,'2026-12-03 02:31:56.518','2026-12-03 02:32:18.440',NULL);
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `md_view_transition` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `from_view_code` varchar(50) NOT NULL,
  `to_view_code` varchar(50) NOT NULL,
  `condition_status` varchar(50) DEFAULT NULL COMMENT '要求源视图处于该生命周期状态才允许转换',
  `condition_view_latest` tinyint(1) NOT NULL DEFAULT '1' COMMENT '仅允许对最新版本做转换',
  `transform_policy` varchar(20) NOT NULL DEFAULT 'COPY_BOM' COMMENT 'COPY_BOM=复制结构 / DERIVE_BOM=按规则派生 / MANUAL=人工搭建',
  `auto_create` tinyint(1) NOT NULL DEFAULT '0' COMMENT '目标视图无结构时自动创建',
  `copy_rules_json` json DEFAULT NULL COMMENT '派生规则：字段映射、行过滤（如剔除虚拟件、按属性筛选）',
  `sort_order` int NOT NULL DEFAULT '0',
  `enabled` tinyint(1) NOT NULL DEFAULT '1',
  `created_by` bigint unsigned DEFAULT NULL COMMENT '创建人 → sys_user.id；存量数据可为 NULL',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_view_trans` (`tenant_id`,`from_view_code`,`to_view_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='视图转换规则（设计BOM→制造BOM 的闸门）';
/*!40101 SET character_set_client = @saved_cs_client */;

INSERT INTO `md_view_transition` VALUES (1101,1,'DESIGN','MANUFACTURE','RELEASED',1,'DERIVE_BOM',1,'{\"mapFields\": [\"quantity\", \"unit\"], \"excludeSourceType\": [\"PHANTOM\"], \"renameLineByPrefix\": false, \"requireChildReleased\": false}',0,1,NULL,'2026-12-03 02:31:52.940','2026-12-03 02:31:56.519',NULL),(1102,1,'MANUFACTURE','PURCHASE','RELEASED',1,'COPY_BOM',0,'{\"mapFields\": [\"quantity\", \"unit\"], \"excludeSourceType\": [\"MAKE\"], \"skipSubAssemblies\": false}',0,1,NULL,'2026-12-03 02:31:52.940','2026-12-03 02:31:56.522',NULL),(1201,1,'DESIGN','PURCHASE','RELEASED',1,'COPY_BOM',0,'{\"mapFields\": [\"quantity\", \"unit\"], \"excludeSourceType\": [\"MAKE\", \"PHANTOM\"]}',10,1,NULL,'2026-12-03 02:31:56.524','2026-12-03 02:31:56.524',NULL),(1202,1,'DESIGN','SERVICE','RELEASED',1,'COPY_BOM',0,'{\"mapFields\": [\"quantity\", \"unit\"], \"markAsSpare\": true}',20,1,NULL,'2026-12-03 02:31:56.524','2026-12-03 02:31:56.524',NULL),(1203,1,'DESIGN','PROCESS','RELEASED',1,'MANUAL',0,'{\"note\": \"预留：工艺视图由工艺工程师人工搭建，或由 CAPP 导入\"}',30,0,NULL,'2026-12-03 02:31:56.524','2026-12-03 02:31:56.524',NULL);
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `part` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `part_number` varchar(100) NOT NULL COMMENT '物料编码，由编码规则生成',
  `name` varchar(200) NOT NULL,
  `type_id` bigint unsigned NOT NULL COMMENT '软类型，指向 md_type_definition',
  `container_id` bigint unsigned DEFAULT NULL COMMENT '归属产品线/型号，对应 ck_plm 的 container_oid',
  `container_type` varchar(20) DEFAULT NULL COMMENT 'PRODUCT_LINE/PRODUCT_MODEL/LIBRARY',
  `classification_id` bigint unsigned DEFAULT NULL,
  `cls_code` varchar(50) DEFAULT NULL COMMENT '自由格式分类参考码',
  `part_category` varchar(30) DEFAULT NULL COMMENT '种类：PRODUCT/ASSEMBLY/COMPONENT/PART/RAW_MATERIAL → md_dict(PART_CATEGORY)；结构校验递归要用',
  `folder_id` bigint unsigned DEFAULT NULL,
  `stage_code` varchar(50) DEFAULT NULL COMMENT '研发阶段：概念/设计/样机/小批/量产',
  `unit` varchar(30) DEFAULT NULL COMMENT '基本计量单位',
  `material_text` varchar(200) DEFAULT NULL COMMENT '材料原文（CAD/标题栏灌入，脏文本）',
  `material_id` bigint unsigned DEFAULT NULL COMMENT '材料字典值 → md_dict(dict_type=MATERIAL)',
  `surface_text` varchar(200) DEFAULT NULL COMMENT '表面处理原文',
  `surface_id` bigint unsigned DEFAULT NULL COMMENT '表面处理字典值 → md_dict(dict_type=SURFACE_TREATMENT)',
  `heat_treatment_text` varchar(200) DEFAULT NULL COMMENT '热处理原文',
  `heat_treatment_id` bigint unsigned DEFAULT NULL COMMENT '热处理字典值 → md_dict(dict_type=HEAT_TREATMENT)',
  `source_type` varchar(20) NOT NULL DEFAULT 'MAKE' COMMENT 'MAKE=自制/BUY=外购/PHANTOM=虚拟件/OUTSOURCE=外协/PROCESS_PART=工艺件（PBOM 中间件）',
  `superseded_by` bigint DEFAULT NULL COMMENT '被哪个物料替代（变号产生的新物料 id）',
  `availability` varchar(20) NOT NULL DEFAULT 'AVAILABLE' COMMENT 'AVAILABLE可用/SHORTAGE短缺/BLOCKED停用待替；替代件推荐按它排序（E30）',
  `is_std` tinyint(1) NOT NULL DEFAULT '0' COMMENT '标准件标记',
  `drawing_no` varchar(100) DEFAULT NULL COMMENT '图号（CAD 标题栏 / ERP 检索键）',
  `prod_drawing_no` varchar(100) DEFAULT NULL COMMENT '生产图号（APS 排产检索键）',
  `thumbnail` varchar(500) DEFAULT NULL,
  `description` varchar(1000) DEFAULT NULL,
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_part_number` (`tenant_id`,`part_number`,`deleted_at`),
  KEY `idx_part_type` (`type_id`),
  KEY `idx_part_container` (`container_id`,`container_type`),
  KEY `idx_part_cls` (`classification_id`),
  KEY `idx_part_name` (`name`),
  KEY `idx_part_material` (`material_id`),
  KEY `idx_part_surface` (`surface_id`),
  KEY `idx_part_heat` (`heat_treatment_id`),
  KEY `idx_part_cls_code` (`tenant_id`,`cls_code`),
  KEY `idx_part_drawing` (`tenant_id`,`drawing_no`),
  KEY `idx_part_prod_drawing` (`tenant_id`,`prod_drawing_no`),
  KEY `idx_part_category` (`tenant_id`,`part_category`),
  KEY `idx_part_availability` (`availability`),
  KEY `idx_part_superseded` (`tenant_id`,`superseded_by`),
  FULLTEXT KEY `ft_part_name` (`name`) /*!50100 WITH PARSER `ngram` */ 
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='物料主数据（对应 Windchill WTPartMaster / docdoku PartMaster）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `part_alternate` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `part_low_id` bigint unsigned NOT NULL COMMENT '恒取 id 较小者，保证有序对唯一',
  `part_high_id` bigint unsigned NOT NULL,
  `source_part_id` bigint unsigned DEFAULT NULL COMMENT '单向替代（SUBSTITUTE/UPGRADE）时的被替代方（旧料）；双向替代为 NULL',
  `alternate_type` varchar(20) NOT NULL DEFAULT 'EQUIVALENT',
  `alternate_quantity` decimal(18,6) NOT NULL DEFAULT '1.000000',
  `enabled` tinyint(1) NOT NULL DEFAULT '1',
  `remark` varchar(500) DEFAULT NULL,
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_part_alt` (`part_low_id`,`part_high_id`,`deleted_at`),
  KEY `idx_pa_high` (`part_high_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='全局替代料关系（双向、主数据级）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `part_erp_projection` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `part_id` bigint unsigned NOT NULL COMMENT '→ part.id',
  `sys_code` varchar(64) NOT NULL COMMENT '来自哪个外部系统',
  `source_system` varchar(64) NOT NULL COMMENT '数据来源（=sys_code）；下发到同一系统时据此跳过回写（UC-INT-02 AC-3）',
  `erp_item_code` varchar(100) DEFAULT NULL COMMENT 'ERP 侧料号（可能与 PLM 编码不同）',
  `std_cost` decimal(18,4) DEFAULT NULL COMMENT '标准成本',
  `currency` varchar(8) DEFAULT NULL,
  `stock_qty` decimal(18,4) DEFAULT NULL COMMENT '现存量',
  `stock_unit` varchar(30) DEFAULT NULL,
  `synced_at` datetime(3) NOT NULL COMMENT '本次回读时间',
  `raw_json` json DEFAULT NULL COMMENT '原始记录（排查用）',
  `created_by` bigint unsigned DEFAULT NULL COMMENT '创建人 → sys_user.id；后台任务为 NULL',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；后台任务为 NULL',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_pep` (`tenant_id`,`part_id`,`sys_code`),
  KEY `idx_pep_sys` (`sys_code`,`synced_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='ERP 成本/库存只读投影（PLM 侧不可编辑，UC-INT-02 AC-1）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `part_iteration` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `part_revision_id` bigint unsigned NOT NULL,
  `iteration` int NOT NULL COMMENT '小版本序号 A.1 → iteration=1',
  `display_version` varchar(20) NOT NULL COMMENT '展示用 A.1 / A.2 / B.1',
  `checked_out` tinyint(1) NOT NULL DEFAULT '0' COMMENT '检出锁：唯一性由 uk_pi_checkout 保证',
  `checked_out_by` bigint unsigned DEFAULT NULL,
  `checked_out_at` datetime(3) DEFAULT NULL,
  `checked_out_comment` varchar(500) DEFAULT NULL,
  `latest` tinyint(1) NOT NULL DEFAULT '1' COMMENT '该大版本下是否最新迭代',
  `primary_file_id` bigint unsigned DEFAULT NULL COMMENT '主文件（三维模型/图纸），指向 vault_file',
  `derived_from_iteration_id` bigint unsigned DEFAULT NULL,
  `effectivity_json` json DEFAULT NULL COMMENT '该迭代自身的生效性快照（冗余，便于快速判定）',
  `remark` varchar(500) DEFAULT NULL COMMENT '检入备注',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `checkout_guard` bigint unsigned GENERATED ALWAYS AS (if(((`checked_out` = 1) and (`deleted_at` = 0)),`part_revision_id`,NULL)) VIRTUAL COMMENT '生成列：仅当已检出时等于 revision_id，用于唯一约束',
  `latest_guard` bigint unsigned GENERATED ALWAYS AS (if(((`latest` = 1) and (`deleted_at` = 0)),`part_revision_id`,NULL)) VIRTUAL COMMENT '生成列：仅当该行为最新迭代时等于 part_revision_id，用于唯一约束',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_part_iter` (`part_revision_id`,`iteration`,`deleted_at`),
  UNIQUE KEY `uk_pi_checkout` (`checkout_guard`),
  UNIQUE KEY `uk_pi_latest` (`latest_guard`),
  KEY `idx_pi_latest` (`part_revision_id`,`latest`),
  KEY `idx_pi_file` (`primary_file_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='物料小版本（Iteration）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `part_revision` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `part_id` bigint unsigned NOT NULL,
  `revision` varchar(10) NOT NULL COMMENT '大版本 A/B/C…，发布后不可改',
  `view_code` varchar(50) NOT NULL DEFAULT 'DESIGN' COMMENT '该版本所属视图',
  `lifecycle_template_id` bigint unsigned NOT NULL COMMENT '出生时固化的模板 id，改配置不追溯改写历史',
  `state_code` varchar(50) NOT NULL COMMENT '当前生命周期状态',
  `latest` tinyint(1) NOT NULL DEFAULT '1' COMMENT '是否为该物料最新大版本',
  `released_at` datetime(3) DEFAULT NULL COMMENT '发布时间，非空即冻结',
  `released_by` bigint unsigned DEFAULT NULL,
  `derived_from_revision_id` bigint unsigned DEFAULT NULL COMMENT '由哪个版本派生（升版留痕）',
  `change_order_id` bigint unsigned DEFAULT NULL COMMENT '因哪个变更单产生本版本，变更闭环的关键回链',
  `description` varchar(1000) DEFAULT NULL,
  `revision_reason` varchar(500) DEFAULT NULL COMMENT '本次修订原因（设计错误/降本/客户要求/工艺性改善…）',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `latest_guard` bigint unsigned GENERATED ALWAYS AS (if(((`latest` = 1) and (`deleted_at` = 0)),`part_id`,NULL)) VIRTUAL COMMENT '生成列：仅当该行为最新大版本时等于 part_id，用于唯一约束',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_part_rev` (`part_id`,`revision`,`view_code`,`deleted_at`),
  UNIQUE KEY `uk_pr_latest` (`latest_guard`,`view_code`),
  KEY `idx_part_rev_latest` (`part_id`,`latest`),
  KEY `idx_part_rev_state` (`state_code`),
  KEY `idx_part_rev_co` (`change_order_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='物料大版本（Revision）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `part_usage_stat` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `part_id` bigint unsigned NOT NULL,
  `model_count` int NOT NULL DEFAULT '0' COMMENT '被多少个产品型号使用',
  `usage_count` int NOT NULL DEFAULT '0' COMMENT '被引用的 BOM 行总数',
  `last_used_at` datetime(3) DEFAULT NULL,
  `is_general_part` tinyint(1) NOT NULL DEFAULT '0' COMMENT '是否判定为通用件',
  `refreshed_at` datetime(3) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_pus_part` (`part_id`),
  KEY `idx_pus_general` (`is_general_part`,`usage_count`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='物料复用统计（通用件识别）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `process_bom_line` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `route_id` bigint unsigned NOT NULL COMMENT '冗余路由：整条路线一次取全（挂工序也能查到路线）',
  `operation_id` bigint unsigned NOT NULL COMMENT '★ 挂工序不挂父件：同一零件可在多站各投一次',
  `line_number` varchar(20) NOT NULL COMMENT '行号 10/20/30',
  `child_part_id` bigint unsigned NOT NULL,
  `child_revision_id` bigint unsigned DEFAULT NULL COMMENT 'NULL=跟随最新；非空=锁定大版本',
  `quantity` decimal(18,6) NOT NULL DEFAULT '1.000000' COMMENT '★ 净用量，损耗不折进来',
  `unit` varchar(30) DEFAULT NULL,
  `scrap_rate` decimal(6,4) NOT NULL DEFAULT '0.0000' COMMENT '★ 损耗率单独一列（0~1）；折进数量就查不出报废余量',
  `item_role` varchar(20) NOT NULL DEFAULT 'NORMAL' COMMENT 'NORMAL/CONSUMABLE/TOOLING/PACK/PROCESS_PART/OUTSOURCE/SHORTAGE',
  `find_number` varchar(500) DEFAULT NULL,
  `source_line_number` varchar(20) DEFAULT NULL COMMENT '来源于 EBOM 的哪一行（反向 diff 的双匹配键之一）',
  `source_structure_id` bigint unsigned DEFAULT NULL COMMENT '来源于哪个 EBOM 结构（持续同步的锚点）',
  `remark` varchar(500) DEFAULT NULL,
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_pbl_no` (`operation_id`,`line_number`,`deleted_at`),
  KEY `idx_pbl_route` (`route_id`),
  KEY `idx_pbl_child` (`child_part_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='PBOM 行（挂工序；净用量 + 损耗率分离）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `process_operation` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `route_id` bigint unsigned NOT NULL COMMENT '→ process_route.id',
  `op_no` varchar(20) NOT NULL COMMENT '工序号 10/20/30（留间隔便于插站，如插 15）',
  `op_name` varchar(200) NOT NULL,
  `op_type` varchar(20) NOT NULL DEFAULT 'MACHINING' COMMENT 'MACHINING/ASSEMBLY/INSPECT/OUTSOURCE/TRANSFER/STORE',
  `work_center_code` varchar(64) DEFAULT NULL COMMENT '工作中心编码（主数据在 ERP/MES，这里只引用）',
  `setup_time_min` decimal(10,2) NOT NULL DEFAULT '0.00' COMMENT '准终时间 Te：一批一次（口径 7），单位分钟',
  `run_time_min` decimal(10,2) NOT NULL DEFAULT '0.00' COMMENT '单件时间 Tp：一件一次，单位分钟；Ts/Tr 已含在内',
  `batch_size` int NOT NULL DEFAULT '1' COMMENT '摊派批量 n；Tc = Tp + Te/n，Tc 不存列、读时算',
  `is_key_op` tinyint(1) NOT NULL DEFAULT '0' COMMENT '关键工序',
  `is_inspection_op` tinyint(1) NOT NULL DEFAULT '0' COMMENT '检验工序（MES 报工强控点）',
  `source_part_id` bigint unsigned DEFAULT NULL COMMENT '投什么料 → part.id',
  `out_part_id` bigint unsigned DEFAULT NULL COMMENT '产出什么（工艺件/中间件在此产生）→ part.id',
  `remark` varchar(500) DEFAULT NULL,
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_pop_no` (`route_id`,`op_no`,`deleted_at`),
  KEY `idx_pop_route` (`route_id`,`op_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='工序（工艺路线第二层）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `process_route` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `part_id` bigint unsigned NOT NULL COMMENT '冗余：便于按物料查全部版本路线',
  `part_revision_id` bigint unsigned NOT NULL COMMENT '★ 挂大版本不挂物料（A 版在产线上跑，B 版不能动它的工艺）',
  `route_code` varchar(64) NOT NULL COMMENT '路线编码，规则 9110 自动发号或人工指定',
  `route_name` varchar(200) DEFAULT NULL,
  `route_type` varchar(20) NOT NULL DEFAULT 'MAIN' COMMENT 'MAIN/REWORK/PROTO/ALT',
  `site_code` varchar(32) NOT NULL DEFAULT '*' COMMENT '站点/产线；*=未分站点。★ NOT NULL + 默认值参与唯一键，NULL 会让唯一约束失效',
  `state_code` varchar(50) NOT NULL DEFAULT 'INWORK' COMMENT '与物料同构：INWORK/UNDER_REVIEW/RELEASED/OBSOLETE/ARCHIVED',
  `lifecycle_template_id` bigint unsigned NOT NULL DEFAULT '3003' COMMENT '→ md_lifecycle_template 3003（形状复用 S5，实例独立）',
  `version_label` varchar(20) NOT NULL DEFAULT 'R1' COMMENT '路线自身版本 R1/R2…（与物料大版本 A/B 是两回事）',
  `content_hash` varchar(64) DEFAULT NULL COMMENT '下发幂等指纹：结构变了才重发',
  `published_at` datetime(3) DEFAULT NULL,
  `source_ebom_structure_id` bigint unsigned DEFAULT NULL COMMENT '生成它的 EBOM 结构（持续同步的锚点，口径 6）',
  `remark` varchar(500) DEFAULT NULL,
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_pr_route` (`part_revision_id`,`route_type`,`site_code`,`deleted_at`),
  UNIQUE KEY `uk_pr_code` (`tenant_id`,`route_code`,`deleted_at`),
  KEY `idx_pr_part` (`tenant_id`,`part_id`),
  KEY `idx_pr_state` (`tenant_id`,`state_code`,`deleted_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='工艺路线（一物料版本可有多条：主线/返修/试制/替代）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `process_step` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `operation_id` bigint unsigned NOT NULL COMMENT '→ process_operation.id',
  `step_no` varchar(20) NOT NULL COMMENT '工步号 1/2/3（步是顺序动作，不需要留间隔）',
  `step_text` varchar(2000) DEFAULT NULL COMMENT '工步内容（作业指导的正文）',
  `param_json` json DEFAULT NULL COMMENT '工艺参数键值对（转速/进给/切深/扭矩）；★ 不建列，新增参数不改表',
  `tool_code` varchar(64) DEFAULT NULL COMMENT '刀具/工装编码；★ 只存引用，不校验存在性 —— 工装库在 MES（口径 8）',
  `gauge_code` varchar(64) DEFAULT NULL COMMENT '量具编码；同上',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_pst_no` (`operation_id`,`step_no`,`deleted_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='工步（工艺路线第三层）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `process_transform_rule` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `rule_code` varchar(64) NOT NULL COMMENT '规则编码；每个 strategy 可有多条规则',
  `name` varchar(200) NOT NULL,
  `seq` int NOT NULL DEFAULT '100' COMMENT '执行顺序，从小到大',
  `strategy` varchar(64) NOT NULL COMMENT '策略实现码：DROP_PHANTOM / SCRAP_BY_CATEGORY / ROLE_BY_SOURCE_TYPE / MANUAL_ADD_PROCESS_PART …',
  `when_json` json DEFAULT NULL COMMENT '命中条件：{"sourceType":[],"partCategory":[],"supplyType":[]}；空=全部命中',
  `then_json` json DEFAULT NULL COMMENT '动作参数：{"action":"DROP_LINE"} / {"scrapRate":0.03} / {"itemRole":"OUTSOURCE"}',
  `review` varchar(10) NOT NULL DEFAULT 'AUTO' COMMENT 'AUTO=自动进候选 / CONFIRM=必须逐条勾选 / MANUAL=只出待办',
  `enabled` tinyint(1) NOT NULL DEFAULT '1' COMMENT '0=不参与（改数据即改行为，不用发版）',
  `remark` varchar(500) DEFAULT NULL,
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ptr_code` (`tenant_id`,`rule_code`,`deleted_at`),
  KEY `idx_ptr_seq` (`tenant_id`,`enabled`,`seq`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='EBOM→PBOM 转换规则（数据驱动）';
/*!40101 SET character_set_client = @saved_cs_client */;

INSERT INTO `process_transform_rule` VALUES (8701,1,'PHANTOM_FILTER','虚拟件消解',10,'DROP_PHANTOM','{\"sourceType\": [\"PHANTOM\"]}','{\"action\": \"DROP_LINE\"}','CONFIRM',1,'口径 1：虚拟件靠物料主数据属性识别（part.source_type=PHANTOM）。★ 必须逐条确认 —— 漏一个车间就少一件',0,NULL,'2026-12-03 02:32:17.419',NULL,'2026-12-03 02:32:17.419'),(8702,1,'SCRAP_RAW_MATERIAL','原材料下料损耗',20,'SCRAP_BY_CATEGORY','{\"partCategory\": [\"RAW_MATERIAL\"]}','{\"scrapRate\": 0.0300}','AUTO',1,'原材料下料有切头切尾；3% 是默认值，客户按实际工艺调整（改 then_json 即可，不用发版）',0,NULL,'2026-12-03 02:32:17.426',NULL,'2026-12-03 02:32:17.426'),(8703,1,'SCRAP_STANDARD_PART','标准件装配损耗',30,'SCRAP_BY_CATEGORY','{\"partCategory\": [\"PART\"]}','{\"scrapRate\": 0.0100}','AUTO',1,'紧固件/密封件装配过程有掉落与损坏',0,NULL,'2026-12-03 02:32:17.427',NULL,'2026-12-03 02:32:17.427'),(8704,1,'OUTSOURCE_STRIP','外协件剥离',40,'ROLE_BY_SOURCE_TYPE','{\"sourceType\": [\"OUTSOURCE\"]}','{\"itemRole\": \"OUTSOURCE\"}','AUTO',1,'外协件整块移出车间自制范围，成本核算口径要跟着改',0,NULL,'2026-12-03 02:32:17.429',NULL,'2026-12-03 02:32:17.429'),(8705,1,'PACK_INHERIT','包材继承（不另建）',50,'ROLE_BY_SOURCE_TYPE','{\"sourceType\": [\"BUY\"], \"partNumberPrefix\": [\"PACK-\"]}','{\"itemRole\": \"PACK\"}','AUTO',1,'口径 3：包材归 EBOM 管，PBOM 只继承标记不重复维护。★ PACK- 只是示例前缀，客户按自己的包材编码规则改 when_json；未命中不等于丢行，包材会按普通物料继承',0,NULL,'2026-12-03 02:32:17.430',NULL,'2026-12-03 02:32:17.430'),(8706,1,'ADD_PROCESS_PART','工艺件新增（拆中间件）',60,'MANUAL_ADD_PROCESS_PART',NULL,NULL,'MANUAL',1,'口径 2：中间件由工艺设计师建、进物料主数据；规则与 AI 都替不了，系统只出待办',0,NULL,'2026-12-03 02:32:17.432',NULL,'2026-12-03 02:32:17.432'),(8707,1,'REBUILD_HIERARCHY','父子关系重构（按装配先后）',70,'MANUAL_REBUILD_HIERARCHY',NULL,NULL,'MANUAL',1,'上层父件必须晚于下层子件装配；这是工艺判断，不做自动推导',0,NULL,'2026-12-03 02:32:17.434',NULL,'2026-12-03 02:32:17.434'),(8708,1,'ADD_CONSUMABLE','辅料补充',80,'MANUAL_ADD_CONSUMABLE',NULL,NULL,'MANUAL',1,'最容易被漏，漏了就发不了货；条目因厂而异，用模板导入补',0,NULL,'2026-12-03 02:32:17.435',NULL,'2026-12-03 02:32:17.435');
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `sys_acl_entry` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `target_type` varchar(32) NOT NULL COMMENT 'CONTAINER/DOCUMENT/PART/...',
  `target_id` bigint unsigned NOT NULL,
  `grantee_type` varchar(16) NOT NULL COMMENT 'USER/ROLE/ORG',
  `grantee_id` bigint unsigned NOT NULL,
  `perm_bits` bigint unsigned NOT NULL DEFAULT '0' COMMENT '位图：1读 2改 4删 8检出 16改状态 32改权限 64建版本',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '最后修改时间，由 DB 维护（应用不写）',
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_acl` (`target_type`,`target_id`,`grantee_type`,`grantee_id`),
  KEY `idx_acl_grantee` (`grantee_type`,`grantee_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='对象级权限';
/*!40101 SET character_set_client = @saved_cs_client */;

INSERT INTO `sys_acl_entry` VALUES (14001,1,'CONTAINER',0,'ROLE',10001,255,1,'2026-12-03 02:31:57.097','2026-12-03 02:32:01.262',NULL),(14002,1,'CONTAINER',0,'ROLE',10002,203,1,'2026-12-03 02:31:57.097','2026-12-03 02:32:01.262',NULL),(14003,1,'CONTAINER',0,'ROLE',10003,1,1,'2026-12-03 02:31:57.097','2026-12-03 02:32:01.262',NULL),(14011,1,'CONTAINER',0,'ROLE',10011,203,1,'2026-12-03 02:32:09.512','2026-12-03 02:32:09.512',NULL),(14012,1,'CONTAINER',0,'ROLE',10012,203,1,'2026-12-03 02:32:09.512','2026-12-03 02:32:09.512',NULL),(14013,1,'CONTAINER',0,'ROLE',10013,223,1,'2026-12-03 02:32:09.512','2026-12-03 02:32:09.512',NULL),(14014,1,'CONTAINER',0,'ROLE',10014,1,1,'2026-12-03 02:32:09.512','2026-12-03 02:32:09.512',NULL),(14015,1,'CONTAINER',0,'ROLE',10015,1,1,'2026-12-03 02:32:09.512','2026-12-03 02:32:09.512',NULL),(14016,1,'CONTAINER',0,'ROLE',10016,1,1,'2026-12-03 02:32:09.512','2026-12-03 02:32:09.512',NULL),(14017,1,'CONTAINER',0,'ROLE',10017,1,1,'2026-12-03 02:32:09.512','2026-12-03 02:32:09.512',NULL),(14101,1,'EFFECTIVITY',0,'ROLE',10015,3,1,'2026-12-03 02:32:11.759','2026-12-03 02:32:11.759',NULL),(14102,1,'CHANGE',0,'ROLE',10016,129,1,'2026-12-03 02:32:11.762','2026-12-03 02:32:11.762',NULL),(14111,1,'CONTAINER',0,'ROLE',10004,1,1,'2026-12-03 02:32:13.905','2026-12-03 02:32:13.905',NULL),(14112,1,'CHANGE',0,'ROLE',10004,3,1,'2026-12-03 02:32:13.908','2026-12-03 02:32:13.908',NULL),(14202,1,'PROCESS',0,'ROLE',10012,147,1,'2026-12-03 02:32:17.162','2026-12-03 02:32:17.162',NULL),(14203,1,'PROCESS',0,'ROLE',10011,1,1,'2026-12-03 02:32:17.165','2026-12-03 02:32:17.165',NULL),(14204,1,'PROCESS',0,'ROLE',10015,1,1,'2026-12-03 02:32:17.167','2026-12-03 02:32:17.167',NULL);
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `sys_api_key` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `key_name` varchar(100) NOT NULL COMMENT 'Key 名称，供人识别（如「张三-只读检索」）',
  `user_id` bigint unsigned NOT NULL COMMENT '以谁的身份运行：决定数据可见域与工具可见性；不可为空',
  `token_prefix` varchar(16) NOT NULL COMMENT '明文前 8~16 位（sk-plm-AbCd），仅用于界面展示与检索',
  `token_digest` char(64) NOT NULL COMMENT 'SHA-256(明文 token) 十六进制；明文不落库',
  `scopes` varchar(500) DEFAULT NULL COMMENT '工具白名单（逗号分隔）；NULL=不额外裁剪，完全按 user_id 权限',
  `purpose` varchar(50) DEFAULT NULL COMMENT '用途：MCP_AGENT/ERP_SYNC/CI_JOB，便于按用途批量吊销',
  `expires_at` datetime(3) DEFAULT NULL COMMENT '过期时间；NULL=长期有效',
  `revoked_at` datetime(3) DEFAULT NULL COMMENT '吊销时间；非空即失效（保留行以便审计追溯）',
  `last_used_at` datetime(3) DEFAULT NULL,
  `last_used_ip` varchar(64) DEFAULT NULL,
  `call_count` bigint unsigned NOT NULL DEFAULT '0' COMMENT '累计调用次数，用于发现异常 Key',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_apikey_digest` (`token_digest`),
  UNIQUE KEY `uk_apikey_prefix` (`token_prefix`,`deleted_at`),
  KEY `idx_apikey_user` (`user_id`),
  KEY `idx_apikey_tenant` (`tenant_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='API Key（MCP/集成）：身份是 user_id，不是租户';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `sys_audit_log` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `operator_id` bigint unsigned DEFAULT NULL,
  `actor_type` varchar(16) NOT NULL DEFAULT 'HUMAN' COMMENT '谁动的手：HUMAN=人 / AI=AI / SYSTEM=系统任务。存量行一律视为 HUMAN（V1_15 之前没有 AI 实现）',
  `ai_mode` varchar(16) DEFAULT NULL COMMENT 'actor_type=AI 时：READ=只读调用 / DRAFT=起草（待人确认）/ EXECUTE=直接执行（L3/L4）；人做时为 NULL',
  `confirmed_by` bigint unsigned DEFAULT NULL COMMENT 'AI 草稿的具名确认人 → sys_user.id；未确认或无需确认时为 NULL',
  `api_key_id` bigint unsigned DEFAULT NULL COMMENT '经外部 Key 调用时的 sys_api_key.id（UC-AI-03 AC-2）；站内 AI 调用为 NULL',
  `model_ref` varchar(128) DEFAULT NULL COMMENT '模型标识：插件编码/模型名，如 LLM_DEEPSEEK/deepseek-chat；未调用模型的 AI 操作为 NULL',
  `prompt_version` varchar(64) DEFAULT NULL COMMENT '提示词版本（如 ai-search@1）；换提示词即换版本号，效果漂移可按版本比对',
  `autonomy_level` tinyint DEFAULT NULL COMMENT '执行时生效的自治级别 0~4（ai_autonomy_policy 当时的值快照）',
  `ai_session_id` varchar(64) DEFAULT NULL COMMENT '同一轮 AI 对话（一次提问内的多步工具调用）共用一个会话号，用于串起多条审计',
  `operator_ip` varchar(64) DEFAULT NULL,
  `user_agent` varchar(512) DEFAULT NULL,
  `action` varchar(50) NOT NULL COMMENT 'CREATE/UPDATE/DELETE/CHECKOUT/CHECKIN/RELEASE/PROMOTE/GRANT…',
  `target_type` varchar(50) NOT NULL,
  `target_id` bigint unsigned DEFAULT NULL,
  `target_name` varchar(255) DEFAULT NULL,
  `before_json` json DEFAULT NULL,
  `after_json` json DEFAULT NULL,
  `result` varchar(20) NOT NULL DEFAULT 'SUCCESS',
  `error_message` varchar(500) DEFAULT NULL,
  `duration_ms` int DEFAULT NULL,
  `created_by` bigint unsigned DEFAULT NULL COMMENT '创建人 → sys_user.id；存量数据可为 NULL',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '最后修改时间，由 DB 维护（应用不写）',
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  PRIMARY KEY (`id`),
  KEY `idx_al_target` (`target_type`,`target_id`,`created_at`),
  KEY `idx_al_operator` (`operator_id`,`created_at`),
  KEY `idx_al_actor` (`actor_type`,`created_at`),
  KEY `idx_al_module_actor` (`target_type`,`actor_type`,`created_at`),
  KEY `idx_al_ai_session` (`ai_session_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='操作审计日志';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `sys_capability` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `cap_code` varchar(64) NOT NULL COMMENT '能力编码，如 DOC_SIGN / PROCESS_REF',
  `name` varchar(100) NOT NULL,
  `category` varchar(32) NOT NULL DEFAULT 'GENERAL' COMMENT '能力分组：EXT=扩展内核 / DOC=文档 / STRUCT=结构 / MD=主数据 / CHG=变更 / INT=集成 / AI=智能',
  `maturity` varchar(16) NOT NULL DEFAULT 'GA' COMMENT 'GA=已实现 / BETA=试验 / RESERVED=预留（结构在位、代码未启用）',
  `enabled` tinyint(1) NOT NULL DEFAULT '0' COMMENT '本租户是否启用；RESERVED 能力恒为 0',
  `config_json` json DEFAULT NULL COMMENT '能力参数，由实现自解释；加参数不改表',
  `depends_on` varchar(200) DEFAULT NULL COMMENT '依赖的 cap_code，逗号分隔；启用前校验存在且已启用',
  `blocked_by` varchar(500) DEFAULT NULL COMMENT '未启用的前置条件（人话，给运维看）',
  `requires_plugin_type` varchar(32) DEFAULT NULL COMMENT '该能力生效所需的插件类型（sys_plugin.plugin_type）；NULL=不依赖插件。缺插件时能力"已启用但不生效"，并给出可读原因，不抛异常',
  `description` varchar(500) DEFAULT NULL,
  `sort_order` int NOT NULL DEFAULT '0',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_cap_code` (`tenant_id`,`cap_code`,`deleted_at`),
  KEY `idx_cap_cat` (`category`,`enabled`),
  KEY `idx_cap_maturity` (`maturity`,`enabled`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='能力开关与成熟度登记（"做/不做"的唯一落点）';
/*!40101 SET character_set_client = @saved_cs_client */;

INSERT INTO `sys_capability` VALUES (8201,1,'EXT_CAPABILITY_CORE','能力开关内核','EXT','GA',1,NULL,NULL,NULL,NULL,'能力登记表的读写与依赖校验；关闭它等于关闭所有可配置能力',10,0,NULL,'2026-12-03 02:31:56.484',NULL,'2026-12-03 02:31:56.484'),(8202,1,'DOC_SECURITY','文档密级管控','DOC','GA',1,NULL,NULL,NULL,NULL,'密级字典 + 人员密级 + ACL rank 比较；降密必须走变更单',110,0,NULL,'2026-12-03 02:31:56.484',NULL,'2026-12-03 02:31:56.484'),(8203,1,'DOC_WATERMARK','浏览水印','DOC','GA',1,NULL,NULL,NULL,'WATERMARK','水印内容模板化（浏览人+日期），由策略表驱动',120,0,NULL,'2026-12-03 02:31:56.484',NULL,'2026-12-03 02:32:03.587'),(8204,1,'DOC_DISTRIBUTION','受控发放','DOC','GA',1,NULL,NULL,NULL,NULL,'发布触发或人工发起的受控副本分发，锁版本、可回收、要签收',130,0,NULL,'2026-12-03 02:31:56.484',NULL,'2026-12-03 02:32:07.323'),(8205,1,'DOC_PRINT_CONTROL','打印管控','DOC','GA',1,NULL,NULL,NULL,NULL,'打印需申请、次数受策略约束、强制加水印',140,0,NULL,'2026-12-03 02:31:56.484',NULL,'2026-12-03 02:31:56.484'),(8206,1,'DOC_SIGN','电子签章','DOC','BETA',0,NULL,'DOC_DISTRIBUTION',NULL,'SIGNATURE','签章值=文件摘要+签名+位置，不落私钥。需先在 sys_plugin(SIGNATURE) 启用至少一个提供者',150,0,NULL,'2026-12-03 02:31:56.484',NULL,'2026-12-03 02:32:03.589'),(8207,1,'DOC_PREVIEW','图纸轻量预览','DOC','GA',1,NULL,NULL,NULL,'CONVERTER','对 CAD/图纸生成浏览态产物（PDF/GLTF），不装 CAD 也能看。实际能力取决于已启用的 CONVERTER 插件',160,0,NULL,'2026-12-03 02:31:56.484',NULL,'2026-12-03 02:32:03.591'),(8208,1,'DOC_OFFICE_EDIT','Office 在线协作编辑','DOC','RESERVED',0,NULL,NULL,'暂无可用在线编辑组件',NULL,'预留：在线编辑组件 + 多人协同。结构位在 doc_iteration 主文件上，启用时接协作服务即可',170,0,NULL,'2026-12-03 02:31:56.484',NULL,'2026-12-03 02:31:56.484'),(8209,1,'DOC_FULLTEXT','全文检索','DOC','RESERVED',0,NULL,NULL,'AI 检索可部分替代，结构化属性检索优先',NULL,'预留：文件内容级全文索引。当前以 md_iba_value 属性检索 + AI 问答替代',180,0,NULL,'2026-12-03 02:31:56.484',NULL,'2026-12-03 02:31:56.484'),(8210,1,'DOC_SCAN_QUERY','扫码识图','DOC','RESERVED',0,NULL,NULL,'需现场终端与条码体系配合',NULL,'预留：车间工位扫码快速查图（客户需求第 19 条 SOP 传现场一体机）',190,0,NULL,'2026-12-03 02:31:56.484',NULL,'2026-12-03 02:31:56.484'),(8211,1,'BOM_MULTI_VIEW','BOM 多视图','STRUCT','GA',1,NULL,NULL,NULL,NULL,'视图集合由 md_view 数据定义，不在代码里枚举。当前预置 设计/制造/采购/服务(+工艺预留)',210,0,NULL,'2026-12-03 02:31:56.484',NULL,'2026-12-03 02:31:56.484'),(8212,1,'BOM_SUBSTRUCTURE_RELEASE','子结构级发布','STRUCT','GA',1,NULL,'BOM_MULTI_VIEW',NULL,NULL,'支持产品子 BOM 单独发布并传下游用于提前采购（客户需求第 21 条、ETO 边设计边采购的直接要求）',220,0,NULL,'2026-12-03 02:31:56.484',NULL,'2026-12-03 02:31:56.484'),(8213,1,'BOM_COMPARE','BOM 比较','STRUCT','GA',1,NULL,NULL,NULL,NULL,'读侧能力，不落表（照 odooplm 的 plm_compare_bom 判断）',230,0,NULL,'2026-12-03 02:31:56.484',NULL,'2026-12-03 02:31:56.484'),(8214,1,'BOM_BASELINE','基线管理','STRUCT','GA',1,NULL,'BOM_MULTI_VIEW',NULL,NULL,'快照表已具备；作为\"某时点的正式配置\"供变更与追溯引用',240,0,NULL,'2026-12-03 02:31:56.484',NULL,'2026-12-03 02:31:56.484'),(8215,1,'BOM_IMPORT_EXCEL','BOM Excel 导入','STRUCT','GA',1,NULL,'MD_BATCH_IMPORT',NULL,NULL,'两阶段导入（全量校验 → 提交），规则来自 sys_import_template',250,0,NULL,'2026-12-03 02:31:56.484',NULL,'2026-12-03 02:31:56.484'),(8216,1,'BOM_CONFIGURATOR','超级BOM/变量配置','STRUCT','RESERVED',0,NULL,NULL,'客户为按单设计(ETO)、单件小批量，参数化配置收益有限；先保 config_item + 生效性',NULL,'预留：变量管理 + 配置条件规则引擎。当前仅 config_item + 四种生效性粒度',260,0,NULL,'2026-12-03 02:31:56.484',NULL,'2026-12-03 02:31:56.484'),(8217,1,'MD_BATCH_IMPORT','批量导入与自动发号','MD','GA',1,NULL,NULL,NULL,NULL,'来图制造场景：导入的设计明细无编码时自动发号并回填 BOM（客户需求第 16 条）',310,0,NULL,'2026-12-03 02:31:56.484',NULL,'2026-12-03 02:31:56.484'),(8218,1,'MD_REVERSE_LOOKUP','物料反查','MD','GA',1,NULL,NULL,NULL,NULL,'「这个物料被哪些父件用到」——走 bom_closure，判定能否停用的前置依据',320,0,NULL,'2026-12-03 02:31:56.484',NULL,'2026-12-03 02:31:56.484'),(8219,1,'MD_USAGE_STAT','引用次数统计','MD','GA',1,NULL,NULL,NULL,NULL,'part_usage_stat 的刷新与通用件识别',330,0,NULL,'2026-12-03 02:31:56.484',NULL,'2026-12-03 02:31:56.484'),(8220,1,'MD_PART_APPLICATION','物料申请单','MD','RESERVED',0,NULL,NULL,'待客户确认是否有独立的物料申请审批流',NULL,'预留：基础(标准化)物料申请 / 提前物料申请单据。当前物料由设计直接创建',340,0,NULL,'2026-12-03 02:31:56.484',NULL,'2026-12-03 02:31:56.484'),(8221,1,'MD_DUP_CHECK','物料查重规则','MD','RESERVED',0,NULL,NULL,'需客户给出按分类的查重口径',NULL,'预留：按分类定义不同查重规则（竞品有 5 条三级功能）',350,0,NULL,'2026-12-03 02:31:56.484',NULL,'2026-12-03 02:31:56.484'),(8222,1,'CHG_IMPACT_AUTO','变更影响自动分析','CHG','GA',1,NULL,NULL,NULL,NULL,'从 BOM 闭包表 + 文档引用反查自动生成 change_affected_item',410,0,NULL,'2026-12-03 02:31:56.484',NULL,'2026-12-03 02:31:56.484'),(8223,1,'CHG_NOTICE','变更通知单','CHG','GA',1,NULL,'CHG_IMPACT_AUTO',NULL,NULL,'客户需求第 25 条点名的两大交付物之一（变更申请单 / 变更通知单），通知组驱动收件人',420,0,NULL,'2026-12-03 02:31:56.484',NULL,'2026-12-03 02:32:07.848'),(8224,1,'CHG_STRATEGY_EXPIRE','变更策略·失效','CHG','GA',1,NULL,NULL,NULL,NULL,'影响项处置策略之一：直接失效而不升版',430,0,NULL,'2026-12-03 02:31:56.484',NULL,'2026-12-03 02:31:56.484'),(8225,1,'CHG_STRATEGY_RENUMBER','变更策略·变号','CHG','GA',1,NULL,NULL,NULL,NULL,'影响项处置策略之一：物料编码变更（属新物料而非新版）。落 change_affected_item.new_target_id',440,0,NULL,'2026-12-03 02:31:56.484',NULL,'2026-12-03 02:31:56.484'),(8226,1,'PROCESS_REF','工艺数据引用','INT','BETA',1,NULL,NULL,'等客户确认 PLM 是否要管工艺（业务蓝图实施范围含工艺BOM与工艺路线，与 S3 有冲突）',NULL,'预留：BOM 行/物料版本可挂工艺路线与工艺卡片引用。工艺数据由 CAPP/ERP 主，PLM 只存引用，见 sys_object_ref',510,0,NULL,'2026-12-03 02:31:56.484',NULL,'2026-12-03 02:32:18.438'),(8227,1,'PROJECT_REF','项目数据引用','INT','RESERVED',0,NULL,NULL,'等客户确认研发项目管理归属',NULL,'预留：物料/BOM 归属到项目任务（客户操作手册整章讲项目管理）。走 sys_object_ref',520,0,NULL,'2026-12-03 02:31:56.484',NULL,'2026-12-03 02:31:56.484'),(8228,1,'QMS_REF','质量数据引用','INT','RESERVED',0,NULL,NULL,NULL,NULL,'预留：物料/BOM 关联质量问题单与检验结果',530,0,NULL,'2026-12-03 02:31:56.484',NULL,'2026-12-03 02:31:56.484'),(8229,1,'WORKBENCH','个人工作台','EXT','RESERVED',0,NULL,NULL,'优先级低于变更闭环',NULL,'预留：我的待办/我的文档/消息/审批中心/任务中心。竞品有 29 条三级功能，纯体验项',610,0,NULL,'2026-12-03 02:31:56.484',NULL,'2026-12-03 02:31:56.484'),(8230,1,'AI_MCP','AI 助手（PLM-MCP）','AI','BETA',1,NULL,'AI_CORE',NULL,NULL,'PLM-MCP 对外端点（POST /mcp，JSON-RPC 2.0 单路由、无会话）。外部 AI 用 sys_api_key 鉴权，以 Key 绑定用户的身份运行；tools/list 按该用户 ACL（及 Key 的 scopes）裁剪，与站内 AI 共用同一工具注册表',710,0,NULL,'2026-12-03 02:31:56.484',NULL,'2026-12-03 02:32:04.640'),(8231,1,'BOM_SUBSTITUTE','BOM 替代料','STRUCT','GA',1,NULL,'BOM_MULTI_VIEW',NULL,NULL,'行级替代 / 全局替代 / 成组替代。关闭后替代料入口不展示，已有替代数据保留不删',270,0,NULL,'2026-12-03 02:31:57.848',NULL,'2026-12-03 02:31:57.848'),(8232,1,'BOM_EFFECTIVITY','BOM 生效性','STRUCT','GA',1,NULL,NULL,NULL,NULL,'四种粒度 DATE/SERIAL/LOT/UNIT。关闭后 BOM 按\"全量生效\"解析，已配生效性数据保留不删',280,0,NULL,'2026-12-03 02:31:57.848',NULL,'2026-12-03 02:31:57.848'),(8233,1,'MD_CLASSIFICATION','产品与物料分类','MD','GA',1,NULL,NULL,NULL,NULL,'分类树维护与物料归属调整；查重口径、编码规则分组、通用件识别都按分类切片',334,0,NULL,'2026-12-03 02:32:06.983',NULL,'2026-12-03 02:32:06.983'),(8240,1,'AI_CORE','AI 基座（总开关）','AI','BETA',1,NULL,NULL,NULL,NULL,'关闭 = 所有 AI 入口（站内检索 / 属性填充 / 工具层 / PLM-MCP）消失、人工路径完整可用（AI-D6）。本身不要求站内模型：要调模型的场景各自声明 requires_plugin_type',700,0,1,'2026-12-03 02:32:04.326',NULL,'2026-12-03 02:32:04.636'),(8241,1,'AI_SEARCH','一句话检索','AI','BETA',1,NULL,'AI_CORE',NULL,'LLM_PROVIDER','PA 样板场景：自然语言问题 → 只读工具调用 → 带出处的回答；结构化筛选仍保留为兜底',705,0,1,'2026-12-03 02:32:04.326',NULL,'2026-12-03 02:32:04.638'),(8242,1,'AI_ATTR_FILL','AI 属性填充','AI','BETA',1,NULL,'AI_CORE',NULL,'LLM_PROVIDER','PA 样板（L2）：从原文抽取属性 → 起草草稿 → 人确认后才落库',710,0,1,'2026-12-03 02:32:04.576',NULL,'2026-12-03 02:32:04.638'),(8243,1,'AI_DIFF_SUMMARY','BOM 差异摘要','AI','BETA',1,NULL,'AI_CORE',NULL,'LLM_PROVIDER','PA 样板（L0）：差异由代码算出，AI 只写摘要；摘要引用的编码必须出自差异结果',715,0,1,'2026-12-03 02:32:04.693',NULL,'2026-12-03 02:32:04.693'),(8244,1,'AI_WHERE_USED_EXPLAIN','反查影响解释','AI','BETA',1,NULL,'AI_CORE',NULL,'LLM_PROVIDER','PA 样板（L0）：反查集合由闭包表算出，AI 只解释波及范围；解释引用的编码必须出自反查结果',720,0,1,'2026-12-03 02:32:04.693',NULL,'2026-12-03 02:32:04.693'),(8245,1,'AI_IMPORT_MAP','BOM 导入列映射','AI','BETA',1,NULL,'AI_CORE',NULL,'LLM_PROVIDER','PA 样板（L2）：客户 Excel 表头千奇百怪时由 AI 推断「列 → 字段」，人确认后才按映射校验；AI 只能选模板已定义的字段，选中不存在的字段一律拦截',725,0,1,'2026-12-03 02:32:05.561',NULL,'2026-12-03 02:32:05.561'),(8246,1,'CHANGE_CORE','变更管理内核','CHANGE','GA',1,NULL,NULL,NULL,NULL,'三段式变更闭环：问题 → ECR（影响评估）→ ECO（执行）。关闭 = 变更入口全部拒绝并给出原因；已有关闭的变更单仍可查',800,0,1,'2026-12-03 02:32:06.075',NULL,'2026-12-03 02:32:06.075'),(8249,1,'CHANGE_EMERGENCY','紧急变更快车道','CHANGE','BETA',0,NULL,'CHANGE_CORE',NULL,NULL,'★ 默认关闭：允许先执行后补签。开着的时候\"紧急\"会成为常态，而三个月后没人记得哪次是真紧急。未启用时端点明确拒绝',830,0,1,'2026-12-03 02:32:07.849',NULL,'2026-12-03 02:32:07.849'),(8251,1,'AI_ECR_DRAFT','AI 起草变更申请','AI','BETA',1,NULL,'AI_CORE',NULL,'LLM_PROVIDER','P3 样板（L2）：自然语言 + 问题单 → ECR 草稿，人确认后才建；建成的 ECR 带 AI 标记',735,0,1,'2026-12-03 02:32:08.868',NULL,'2026-12-03 02:32:08.868'),(8252,1,'AI_CHANGE_SUMMARY','变更审批摘要','AI','BETA',1,NULL,'AI_CORE',NULL,'LLM_PROVIDER','P3 样板（L0）：审批事实由代码算出，AI 只写摘要；摘要引用的编码必须出自计算结果',740,0,1,'2026-12-03 02:32:08.868',NULL,'2026-12-03 02:32:08.868'),(8253,1,'AI_NOTICE_COMPOSE','通知单正文起草','AI','BETA',1,NULL,'AI_CORE',NULL,'LLM_PROVIDER','P3 样板（L0）：AI 起草通知单正文填进表单，人改完自己发布；模型不可用时给模板正文',745,0,1,'2026-12-03 02:32:08.868',NULL,'2026-12-03 02:32:08.868'),(8254,1,'AI_IMPACT_EXPLAIN','影响分析逐项解释','AI','BETA',1,NULL,'AI_CORE',NULL,'LLM_PROVIDER','L0：反查出的每个影响项 / 候选，AI 逐项解释反查路径与风险；风险标记由代码判，AI 不能增删条目',750,0,1,'2026-12-03 02:32:10.360',NULL,'2026-12-03 02:32:10.360'),(8255,1,'AI_BRIEFING','工作台每日简报','AI','BETA',1,NULL,'AI_CORE',NULL,'LLM_PROVIDER','L0：待我审批 / 我的检出 / 即将超期 / 异常由代码算，AI 写成几句话；模型不可用时给代码拼的简报',755,0,1,'2026-12-03 02:32:10.360',NULL,'2026-12-03 02:32:10.360'),(8256,1,'AI_BOM_ANOMALY','BOM 语义异常提示','AI','BETA',1,NULL,'AI_CORE',NULL,'LLM_PROVIDER','L0：用量反常 / 疑似漏件 / 单位与小数用量由代码判，材质与件类型不符由 AI 判；只提示不改 BOM。模型不可用时规则与统计照常',760,0,1,'2026-12-03 02:32:11.054',NULL,'2026-12-03 02:32:11.054'),(8257,1,'AI_CLASSIFY_SUGGEST','分类建议与分类树起草','AI','BETA',1,NULL,'AI_CORE',NULL,'LLM_PROVIDER','L1 物料分类建议 + L2 分类树起草；AI 只能在给定的核心词 / 现有分类里选，不能造',765,0,1,'2026-12-03 02:32:11.201',NULL,'2026-12-03 02:32:11.201'),(8258,1,'AI_DOC_SECURITY_SUGGEST','密级与发放范围建议','AI','BETA',1,NULL,'AI_CORE',NULL,'LLM_PROVIDER','L1：密级只能从已登记的密级里选；发放对象只从历史发放里统计，AI 不提新对象',770,0,1,'2026-12-03 02:32:11.201',NULL,'2026-12-03 02:32:11.201'),(8259,1,'AI_IMPORT_TEMPLATE','导入模板起草','AI','BETA',1,NULL,'AI_CORE',NULL,'LLM_PROVIDER','L2：样例 Excel → 新模板草稿（列映射由 AI 判断，规则与字典绑定沿用基础模板）',775,0,1,'2026-12-03 02:32:11.201',NULL,'2026-12-03 02:32:11.201'),(8260,1,'AI_ROLE_SUGGEST','角色授权建议','AI','BETA',1,NULL,'AI_CORE',NULL,'LLM_PROVIDER','L2 签字位：按岗位描述在已有角色里选；不得建议管理员角色；确认人须有授权管理权限',780,0,1,'2026-12-03 02:32:11.201',NULL,'2026-12-03 02:32:11.201'),(8261,1,'AI_INTEGRATION_DIAGNOSE','集成失败诊断','AI','BETA',1,NULL,'AI_CORE',NULL,'LLM_PROVIDER','L0：集成日志失败归类与重放建议由代码判，AI 解释原因；不重放、不改外部系统配置',785,0,1,'2026-12-03 02:32:11.253',NULL,'2026-12-03 02:32:11.253'),(8262,1,'EFF_UNIT_REQUIRE_CONFIG_ITEM','UNIT 生效性强制配置项','EFF','GA',1,NULL,NULL,NULL,NULL,'UNIT 型生效性写侧必须带配置项。关闭后回到\"不给即不限定\"的旧行为（存量数据不受影响，只影响新写入）',160,0,NULL,'2026-12-03 02:32:15.358',NULL,'2026-12-03 02:32:15.358');
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `sys_cluster_lock` (
  `lock_name` varchar(64) NOT NULL COMMENT '锁名：业务语义（job:xxx:yyy），不是类名',
  `owner` varchar(128) NOT NULL DEFAULT '' COMMENT '持有者：主机名:pid:随机串',
  `locked_until` datetime(3) NOT NULL DEFAULT '1970-01-01 00:00:00.000' COMMENT '租约到期；此刻之前他人不能抢',
  `acquired_at` datetime(3) DEFAULT NULL COMMENT '本次租约开始时间',
  `renew_at` datetime(3) DEFAULT NULL COMMENT '最近一次续租时间（排障用：看它是否还在心跳）',
  `note` varchar(255) NOT NULL DEFAULT '' COMMENT '人读备注：当前在做什么',
  PRIMARY KEY (`lock_name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='集群任务租约锁（DB CAS，无外部协调器）';
/*!40101 SET character_set_client = @saved_cs_client */;

INSERT INTO `sys_cluster_lock` VALUES ('job:conversion:drain','','1970-01-01 00:00:00.000','2026-12-03 02:35:18.568','2026-12-03 02:35:18.568',''),('job:conversion:recover','','1970-01-01 00:00:00.000','2026-12-03 02:34:52.358','2026-12-03 02:34:52.358',''),('job:integration:drain','','1970-01-01 00:00:00.000','2026-12-03 02:35:16.733','2026-12-03 02:35:16.733',''),('job:integration:nightly-scan','','1970-01-01 00:00:00.000',NULL,NULL,'集成夜间全量扫描'),('job:integration:pull','','1970-01-01 00:00:00.000','2026-12-03 02:33:36.194','2026-12-03 02:33:36.194',''),('job:integration:recover','','1970-01-01 00:00:00.000','2026-12-03 02:34:56.440','2026-12-03 02:34:56.440',''),('job:integration:ref-inspect','','1970-01-01 00:00:00.000',NULL,NULL,'引用完整性巡检'),('job:usage-stat:refresh','','1970-01-01 00:00:00.000',NULL,NULL,'物料复用统计每日全量重建');
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `sys_conversion_job` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `source_file_id` bigint unsigned NOT NULL COMMENT '源文件 → vault_file',
  `target_format` varchar(20) NOT NULL COMMENT 'PDF/GLTF/JT/SVG/PNG',
  `purpose` varchar(30) NOT NULL DEFAULT 'PREVIEW' COMMENT 'PREVIEW=轻量预览 / THUMBNAIL=缩略图 / PUBLISH=出版级',
  `plugin_code` varchar(64) DEFAULT NULL COMMENT '命中的转换器；NULL=尚未路由（或无可路由插件）',
  `owner_type` varchar(32) DEFAULT NULL COMMENT '产物回填目标：DOC_ITERATION/PART_ITERATION',
  `owner_id` bigint unsigned DEFAULT NULL,
  `output_file_id` bigint unsigned DEFAULT NULL COMMENT '转换产物 → vault_file',
  `state` varchar(20) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/RUNNING/DONE/FAILED/SKIPPED/UNSUPPORTED',
  `priority` int NOT NULL DEFAULT '100',
  `try_count` int NOT NULL DEFAULT '0',
  `duration_ms` int DEFAULT NULL,
  `error_message` varchar(1000) DEFAULT NULL,
  `requested_by` bigint unsigned DEFAULT NULL,
  `created_by` bigint unsigned DEFAULT NULL COMMENT '创建人 → sys_user.id；存量数据可为 NULL',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '最后修改时间，由 DB 维护（应用不写）',
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  `started_at` datetime(3) DEFAULT NULL,
  `finished_at` datetime(3) DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_conv_job` (`source_file_id`,`target_format`,`purpose`),
  KEY `idx_cj_state` (`state`,`priority`,`created_at`),
  KEY `idx_cj_owner` (`owner_type`,`owner_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='轻量化/格式转换任务（异步，不阻塞上传）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `sys_external_system` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `sys_code` varchar(64) NOT NULL COMMENT 'U9/ORACLE_ERP/APS/MES/CAD_SW',
  `name` varchar(128) NOT NULL,
  `base_url` varchar(512) NOT NULL,
  `exchange_type` varchar(16) NOT NULL DEFAULT 'API' COMMENT 'API=接口直连 / FILE=文件级交换（接口未开放时的降级，UC-INT-01 AC-5）',
  `exchange_dir` varchar(500) DEFAULT NULL COMMENT 'FILE 模式交换目录（绝对路径）；空=取 plm.integration.exchange-root/<sys_code>',
  `outbound_biz_types` varchar(200) DEFAULT NULL COMMENT '接收哪些下发，逗号分隔：PART_MASTER,BOM；空=不接收下发',
  `inbound_enabled` tinyint(1) NOT NULL DEFAULT '0' COMMENT '1=定时从该系统回读成本/库存（UC-INT-02）',
  `auth_type` varchar(16) NOT NULL DEFAULT 'NONE' COMMENT 'NONE/BASIC/TOKEN/OAUTH2',
  `auth_username` varchar(128) DEFAULT NULL,
  `auth_secret` varchar(1024) DEFAULT NULL COMMENT '密文存储，禁止明文',
  `enabled` tinyint(1) NOT NULL DEFAULT '1',
  `description` varchar(512) DEFAULT NULL,
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL COMMENT '创建人 → sys_user.id；存量数据可为 NULL',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ext_sys` (`tenant_id`,`sys_code`,`deleted_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='外部系统注册（ERP/APS/MES/CAD）';
/*!40101 SET character_set_client = @saved_cs_client */;

INSERT INTO `sys_external_system` VALUES (9330001,1,'ERP','ERP','file://exchange','FILE',NULL,'PART_MASTER,BOM,PROCESS_ROUTE',1,'NONE',NULL,NULL,1,'ERP 接口未开放前按文件级交换：下发写 out/，回读读 in/（UC-INT-01 AC-5）。接口开放后改 exchange_type=API 即可',0,NULL,'2026-12-03 02:32:09.412','2026-12-03 02:32:17.559',NULL),(9330002,1,'MES','车间 MES','file://exchange','FILE',NULL,'PBOM',0,'NONE',NULL,NULL,1,'接收 PBOM（作业指导的结构依据）与实际工时回读的预留位；接口未开放前走文件交换',0,NULL,'2026-12-03 02:32:17.505','2026-12-03 02:32:17.505',NULL);
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `sys_import_error` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `job_id` bigint unsigned NOT NULL,
  `row_no` int NOT NULL,
  `col_key` varchar(16) DEFAULT NULL COMMENT 'Excel 列字母',
  `field_name` varchar(64) DEFAULT NULL,
  `rule_code` varchar(50) NOT NULL COMMENT '对应规则编码，如 R-03 / R-21 / R-31',
  `message` varchar(500) NOT NULL COMMENT '导入校验错误说明',
  `raw_value` varchar(500) DEFAULT NULL,
  `severity` varchar(10) NOT NULL DEFAULT 'ERROR' COMMENT 'ERROR=阻断提交 / WARN=可提交但提示',
  `created_by` bigint unsigned DEFAULT NULL COMMENT '创建人 → sys_user.id；存量数据可为 NULL',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '最后修改时间，由 DB 维护（应用不写）',
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  PRIMARY KEY (`id`),
  KEY `idx_imp_err_job` (`job_id`,`row_no`),
  KEY `idx_imp_err_rule` (`rule_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='导入错误明细：一次给全部错误（不遇错即停）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `sys_import_job` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `job_no` varchar(50) NOT NULL,
  `tpl_code` varchar(64) NOT NULL,
  `file_id` bigint unsigned DEFAULT NULL COMMENT '源文件 → vault_file',
  `mode` varchar(24) NOT NULL DEFAULT 'VALIDATE_THEN_COMMIT' COMMENT 'VALIDATE_ONLY=仅校验出报告 / VALIDATE_THEN_COMMIT=两阶段',
  `total_rows` int NOT NULL DEFAULT '0',
  `ok_rows` int NOT NULL DEFAULT '0',
  `error_rows` int NOT NULL DEFAULT '0',
  `state` varchar(20) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/VALIDATING/READY/COMMITTING/DONE/FAILED/CANCELLED',
  `auto_number` tinyint(1) NOT NULL DEFAULT '0' COMMENT '空编码是否自动发号（来图制造场景 = 1，对应客户需求第 16 条）',
  `col_mapping_json` varchar(2000) DEFAULT NULL COMMENT '本次使用的列映射 {列字母:字段名}；NULL=用模板 columns_json',
  `generated_count` int NOT NULL DEFAULT '0' COMMENT '自动发号数量',
  `root_part_revision_id` bigint unsigned DEFAULT NULL COMMENT '导入落到哪个父件大版本（BOM 类模板用）',
  `submitted_at` datetime(3) DEFAULT NULL,
  `finished_at` datetime(3) DEFAULT NULL,
  `result_json` json DEFAULT NULL COMMENT '汇总报告：{"created":N,"updated":N,"skipped":N}',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '最后修改时间，由 DB 维护（应用不写）',
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_imp_job` (`tenant_id`,`job_no`,`deleted_at`),
  KEY `idx_imp_job_state` (`state`,`created_at`),
  KEY `idx_imp_job_file` (`file_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='导入任务（两阶段：先全量校验 → 再提交）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `sys_import_template` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `tpl_code` varchar(64) NOT NULL,
  `name` varchar(100) NOT NULL,
  `biz_type` varchar(50) NOT NULL COMMENT 'DESIGN_BOM/PROCESS_BOM/PART_MASTER/DOC_LIST/PART_APPLICATION',
  `file_kind` varchar(16) NOT NULL DEFAULT 'EXCEL',
  `header_row` int NOT NULL DEFAULT '1',
  `data_start_row` int NOT NULL DEFAULT '2',
  `sheet_index` int NOT NULL DEFAULT '0',
  `columns_json` json NOT NULL COMMENT '[{"col":"A","field":"clsCode","label":"物料分类","required":1,"rule":"LEN8_PREFIX_K"}]',
  `rules_json` json DEFAULT NULL COMMENT '模板校验规则',
  `key_fields_json` json DEFAULT NULL COMMENT '判重键字段名列表 ["parentCode","partNumber"]',
  `dict_bind_json` json DEFAULT NULL COMMENT '字段→字典绑定 {"partCategory":"PART_CATEGORY"}',
  `defaults_json` json DEFAULT NULL COMMENT '导入落库默认值 {"typeCode":"MECHANICAL_PART","viewCode":"DESIGN","buildBom":true,...}',
  `enabled` tinyint(1) NOT NULL DEFAULT '1',
  `version_no` int NOT NULL DEFAULT '1',
  `description` varchar(500) DEFAULT NULL,
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL COMMENT '创建人 → sys_user.id；存量数据可为 NULL',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_imp_tpl` (`tenant_id`,`tpl_code`,`deleted_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='导入模板：列映射与校验规则全数据化（加模板不改代码）';
/*!40101 SET character_set_client = @saved_cs_client */;

INSERT INTO `sys_import_template` VALUES (8601,1,'DESIGN_BOM_STD','通用设计 BOM 导入模板','DESIGN_BOM','EXCEL',1,2,0,'[{\"col\": \"A\", \"field\": \"partNumber\", \"label\": \"物料编码\", \"required\": 0, \"autoNumberWhenEmpty\": true}, {\"col\": \"B\", \"field\": \"partRevision\", \"label\": \"物料版本\", \"required\": 1}, {\"col\": \"C\", \"field\": \"parentCode\", \"label\": \"父项编码\", \"required\": 1}, {\"col\": \"D\", \"field\": \"parentRevision\", \"label\": \"父项版本\", \"required\": 1}, {\"col\": \"E\", \"field\": \"name\", \"label\": \"物料名称\", \"required\": 1}, {\"col\": \"F\", \"field\": \"nodeQty\", \"label\": \"用量\", \"required\": 0}, {\"col\": \"G\", \"field\": \"levelNo\", \"label\": \"层级\", \"required\": 0}, {\"col\": \"H\", \"field\": \"unit\", \"label\": \"单位\", \"required\": 1}, {\"col\": \"I\", \"field\": \"partCategory\", \"label\": \"物料种类\", \"required\": 0}, {\"col\": \"J\", \"field\": \"partSourceType\", \"label\": \"来源类型\", \"required\": 0}, {\"col\": \"K\", \"field\": \"seqNo\", \"label\": \"序号\", \"required\": 0}]','[{\"code\": \"BOM_ROOT\", \"desc\": \"首行须标明根件\", \"when\": {\"rowNo\": 2}, \"error\": \"第 2 行的父项编码和父项版本应填写 root\", \"assert\": \"parentCode==root && parentRevision==root\"}, {\"code\": \"BOM_DUPLICATE\", \"desc\": \"同一父项下的子件须唯一\", \"when\": {\"scope\": \"SAME_PARENT\"}, \"error\": \"第 ${row} 行与第 ${conflictRow} 行的父项和子件重复\", \"assert\": \"unique:[childPartNumber,childRevision]\"}, {\"code\": \"BOM_LEVEL\", \"desc\": \"子件层级须连续\", \"when\": {\"field\": \"levelNo\"}, \"error\": \"第 ${row} 行的层级不连续\", \"assert\": \"equalsParentLevel+1\"}]','[\"parentCode\", \"partNumber\"]','{\"unit\": \"MD_UNIT\", \"partCategory\": \"PART_CATEGORY\", \"partSourceType\": \"PART_SOURCE_TYPE\"}','{\"ibaMap\": {}, \"refMap\": {}, \"buildBom\": true, \"typeCode\": \"MECHANICAL_PART\", \"viewCode\": \"DESIGN\", \"containerType\": \"LIBRARY\", \"revisionMapFrom\": \"REVISION_SET\", \"createMissingParts\": true}',1,2,'通用列映射。先预览和校验，再确认导入。',0,NULL,'2026-12-03 02:31:56.544','2026-12-03 02:32:19.074',NULL);
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `sys_integration_log` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `sys_code` varchar(64) NOT NULL,
  `direction` varchar(10) NOT NULL COMMENT 'OUT=PLM下发 / IN=外部回写',
  `exchange_type` varchar(16) DEFAULT NULL COMMENT '实际走的交换方式 API/FILE',
  `biz_type` varchar(50) NOT NULL COMMENT 'PART_MASTER/BOM/PURCHASE_ORDER/INVENTORY',
  `biz_id` bigint unsigned DEFAULT NULL COMMENT '本地对象 id',
  `biz_key` varchar(100) DEFAULT NULL COMMENT '业务键，如物料编码',
  `idem_key` varchar(200) DEFAULT NULL COMMENT '幂等键；(tenant_id, sys_code, idem_key) 唯一（UC-INT-01 AC-2）',
  `payload_json` json DEFAULT NULL COMMENT '报文（大报文可只存摘要+文件路径）',
  `result` varchar(20) NOT NULL COMMENT 'PENDING 待派发 / SENDING 派发中 / SUCCESS / FAILED（next_retry_at 非空=在重试队列）/ SKIPPED 不再是发布态',
  `error_message` varchar(1000) DEFAULT NULL,
  `retry_count` int NOT NULL DEFAULT '0',
  `next_retry_at` datetime(3) DEFAULT NULL COMMENT '下次派发时间；NULL=不在队列',
  `exchange_ref` varchar(500) DEFAULT NULL COMMENT 'FILE=写出的文件名；API=对方回执',
  `duration_ms` int DEFAULT NULL,
  `created_by` bigint unsigned DEFAULT NULL COMMENT '创建人 → sys_user.id；存量数据可为 NULL',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '最后修改时间，由 DB 维护（应用不写）',
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_il_idem` (`tenant_id`,`sys_code`,`idem_key`),
  KEY `idx_il_sys_biz` (`sys_code`,`biz_type`,`biz_id`),
  KEY `idx_il_result` (`result`,`created_at`),
  KEY `idx_il_queue` (`result`,`next_retry_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='集成日志（可重放）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `sys_migration_batch` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `batch_no` varchar(64) NOT NULL COMMENT '批次号，全局唯一，如 MIG-20261024-0001',
  `name` varchar(200) NOT NULL COMMENT '批次名称，如「2026 上线历史数据导入」',
  `mode` varchar(16) NOT NULL DEFAULT 'DRY_RUN' COMMENT 'DRY_RUN=只校验不落库 / COMMIT=校验全绿才落库',
  `state` varchar(16) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/RUNNING/DONE/FAILED/CANCELLED',
  `stage_count` int NOT NULL DEFAULT '0' COMMENT '阶段数：分类 / 主数据 / BOM / 文档',
  `stage_done` int NOT NULL DEFAULT '0',
  `total_rows` int NOT NULL DEFAULT '0',
  `ok_rows` int NOT NULL DEFAULT '0',
  `error_rows` int NOT NULL DEFAULT '0',
  `report_file_id` bigint unsigned DEFAULT NULL COMMENT '错误行报告文件（CSV）→ vault_file',
  `remark` varchar(500) DEFAULT NULL,
  `started_at` datetime DEFAULT NULL COMMENT '开始执行时刻',
  `finished_at` datetime DEFAULT NULL COMMENT '执行结束时刻',
  `deleted_at` bigint NOT NULL DEFAULT '0',
  `created_at` datetime DEFAULT NULL,
  `created_by` bigint DEFAULT NULL,
  `updated_at` datetime DEFAULT NULL,
  `updated_by` bigint DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_mig_batch_no` (`tenant_id`,`batch_no`,`deleted_at`),
  KEY `idx_mig_batch_state` (`tenant_id`,`state`,`deleted_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='历史数据迁移批次';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `sys_migration_stage` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `batch_id` bigint unsigned NOT NULL COMMENT '→ sys_migration_batch.id',
  `seq` int NOT NULL COMMENT '执行顺序，从小到大；前一阶段失败则不再继续',
  `stage_code` varchar(64) NOT NULL COMMENT 'CLASSIFICATION / PART_MASTER / BOM / DOC',
  `tpl_code` varchar(64) NOT NULL COMMENT '→ sys_import_template.tpl_code',
  `file_id` bigint unsigned NOT NULL COMMENT '源文件 → vault_file',
  `col_mapping_json` json DEFAULT NULL COMMENT '列映射覆盖；NULL=用模板默认映射',
  `auto_number` tinyint NOT NULL DEFAULT '0' COMMENT '空编码是否自动发号',
  `job_no` varchar(64) DEFAULT NULL COMMENT '本阶段对应的导入任务号',
  `state` varchar(16) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/RUNNING/READY/COMMITTED/FAILED/SKIPPED',
  `total_rows` int NOT NULL DEFAULT '0',
  `ok_rows` int NOT NULL DEFAULT '0',
  `error_rows` int NOT NULL DEFAULT '0',
  `message` varchar(1000) DEFAULT NULL,
  `deleted_at` bigint NOT NULL DEFAULT '0',
  `created_at` datetime DEFAULT NULL,
  `created_by` bigint DEFAULT NULL,
  `updated_at` datetime DEFAULT NULL,
  `updated_by` bigint DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_mig_stage_seq` (`batch_id`,`seq`,`deleted_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='迁移阶段（有序）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `sys_notify_group` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `group_code` varchar(64) NOT NULL,
  `name` varchar(100) NOT NULL,
  `group_type` varchar(20) NOT NULL DEFAULT 'STATIC' COMMENT 'STATIC=固定名单 / DYNAMIC=规则解析',
  `rule_json` json DEFAULT NULL COMMENT 'DYNAMIC 解析规则 {"roles":["CCB"],"orgs":["DESIGN_DEPT"],"includeOwner":true,"includeAuthor":true}',
  `channel_code` varchar(50) DEFAULT NULL COMMENT '默认通道，成员可覆写',
  `description` varchar(500) DEFAULT NULL,
  `enabled` tinyint(1) NOT NULL DEFAULT '1',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL COMMENT '创建人 → sys_user.id；存量数据可为 NULL',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_notify_group` (`tenant_id`,`group_code`,`deleted_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='通知组（静态名单或规则解析）';
/*!40101 SET character_set_client = @saved_cs_client */;

INSERT INTO `sys_notify_group` VALUES (8701,1,'NG_CCB','变更管理组','DYNAMIC','{\"roles\": [\"CCB\"]}','SYSTEM','所有变更管理员的集合',1,0,NULL,'2026-12-03 02:31:56.551','2026-12-03 02:31:56.551',NULL),(8702,1,'NG_DESIGN','设计部门','DYNAMIC','{\"orgs\": [\"DESIGN_DEPT\"], \"scope\": {\"categories\": [\"DESIGN\"]}}','SYSTEM','设计部门全员',1,0,NULL,'2026-12-03 02:31:56.551','2026-12-03 02:32:11.480',NULL),(8703,1,'NG_CHANGE_DEFAULT','变更通知默认组','DYNAMIC','{\"roles\": [\"CCB\"], \"scope\": {\"always\": true}, \"includeOwner\": true, \"includeAuthor\": true, \"includeAffectedOwner\": true}','SYSTEM','变更通知默认收件人：CCB + 发起人 + 受理人 + 受影响对象的负责人。用规则而非名单，避免半年后没人知道该加谁',1,0,NULL,'2026-12-03 02:31:56.551','2026-12-03 02:32:11.478',NULL);
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `sys_notify_group_member` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `group_id` bigint unsigned NOT NULL,
  `member_type` varchar(16) NOT NULL DEFAULT 'USER' COMMENT 'USER/ROLE/ORG',
  `member_id` bigint unsigned NOT NULL,
  `channel_code` varchar(50) DEFAULT NULL COMMENT '覆写默认通道',
  `created_by` bigint unsigned DEFAULT NULL COMMENT '创建人 → sys_user.id；存量数据可为 NULL',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '最后修改时间，由 DB 维护（应用不写）',
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ngm` (`group_id`,`member_type`,`member_id`),
  KEY `idx_ngm_member` (`member_type`,`member_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='通知组成员（STATIC 组用）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `sys_object_ext_state` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `owner_type` varchar(32) NOT NULL,
  `owner_id` bigint unsigned NOT NULL,
  `domain_code` varchar(32) NOT NULL,
  `state_code` varchar(50) NOT NULL COMMENT '外部域状态值，语义由外部域解释（如 ERP 的 PURCHASE_OBSOLETE）',
  `state_label` varchar(100) DEFAULT NULL,
  `is_blocking` tinyint(1) NOT NULL DEFAULT '0' COMMENT '该状态是否阻断本地业务（如采购停用阻断"可采购"闸门）',
  `valid_from` datetime(3) DEFAULT NULL,
  `valid_to` datetime(3) DEFAULT NULL,
  `synced_at` datetime(3) DEFAULT NULL,
  `remark` varchar(500) DEFAULT NULL,
  `created_by` bigint unsigned DEFAULT NULL COMMENT '创建人 → sys_user.id；存量数据可为 NULL',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_obj_ext_state` (`owner_type`,`owner_id`,`domain_code`),
  KEY `idx_extstate_domain` (`domain_code`,`state_code`,`is_blocking`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='通用外部状态投影（本地状态与外部状态分离）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `sys_object_ref` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `owner_type` varchar(32) NOT NULL COMMENT '挂载方：PART_REVISION/BOM_LINE/BOM_STRUCTURE/DOC_REVISION/CHANGE_ITEM',
  `owner_id` bigint unsigned NOT NULL,
  `domain_code` varchar(32) NOT NULL COMMENT '引用所属域 → sys_ref_domain',
  `ref_type` varchar(50) NOT NULL COMMENT '被引用对象类型：PROCESS_ROUTE/PROJECT_TASK/QUALITY_ORDER…',
  `ref_code` varchar(200) NOT NULL COMMENT '被引用对象的业务编码（跨系统稳定键）',
  `ref_name` varchar(300) DEFAULT NULL,
  `ref_revision` varchar(50) DEFAULT NULL,
  `ref_url` varchar(1000) DEFAULT NULL,
  `ref_payload` json DEFAULT NULL COMMENT '引用附带快照字段，避免每次回源',
  `sync_state` varchar(20) NOT NULL DEFAULT 'MANUAL' COMMENT 'MANUAL=人工维护 / SYNCED=已同步 / STALE=源已失效',
  `synced_at` datetime(3) DEFAULT NULL,
  `is_primary` tinyint(1) NOT NULL DEFAULT '0' COMMENT '同类型多引用时标记主引用（如主工艺路线）',
  `sort_order` int NOT NULL DEFAULT '0',
  `remark` varchar(500) DEFAULT NULL,
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_obj_ref` (`owner_type`,`owner_id`,`domain_code`,`ref_type`,`ref_code`,`deleted_at`),
  KEY `idx_objref_owner` (`owner_type`,`owner_id`),
  KEY `idx_objref_target` (`domain_code`,`ref_type`,`ref_code`) COMMENT '反查：这条外部对象被谁引用',
  KEY `idx_objref_stale` (`sync_state`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='通用跨域引用（工艺/项目/质量一律走这里，不建物理外键）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `sys_org` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `org_code` varchar(50) NOT NULL,
  `name` varchar(100) NOT NULL,
  `parent_id` bigint unsigned DEFAULT NULL COMMENT '自引用树',
  `org_path` varchar(500) NOT NULL DEFAULT '/' COMMENT '路径枚举 /1/12/135/，用于子树查询',
  `sort_order` int NOT NULL DEFAULT '0',
  `enabled` tinyint(1) NOT NULL DEFAULT '1',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_org_code` (`tenant_id`,`org_code`,`deleted_at`),
  KEY `idx_org_parent` (`parent_id`),
  KEY `idx_org_path` (`org_path`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='组织架构';
/*!40101 SET character_set_client = @saved_cs_client */;

INSERT INTO `sys_org` VALUES (11001,1,'DEMO_ENGINEERING','示例组织',NULL,'/11001/',10,1,0,1,'2026-12-03 02:31:57.072',NULL,'2026-12-03 02:32:19.065'),(11002,1,'DEMO_DESIGN','设计部',11001,'/11001/11002/',20,1,0,1,'2026-12-03 02:31:57.072',NULL,'2026-12-03 02:32:19.065');
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `sys_plugin` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `plugin_code` varchar(64) NOT NULL,
  `plugin_type` varchar(32) NOT NULL COMMENT 'CONVERTER/SIGNATURE/NOTIFY_CHANNEL/WATERMARK/IMPORT_VALIDATOR/MD_PROVIDER',
  `name` varchar(100) NOT NULL,
  `impl_ref` varchar(255) NOT NULL COMMENT 'Spring Bean 名或全限定类名；由插件工厂解析，不改代码换实现',
  `config_json` json DEFAULT NULL COMMENT '插件参数（不含密钥）',
  `secret_ref` varchar(255) DEFAULT NULL COMMENT '密钥/证书的密文引用；禁止明文',
  `supported_keys` varchar(1000) DEFAULT NULL COMMENT '支持的能力键，逗号分隔（如 pdf,dwg,step）；供路由选择插件',
  `supported_targets` varchar(255) DEFAULT NULL COMMENT '能产出的目标格式，逗号分隔，小写',
  `priority` int NOT NULL DEFAULT '100' COMMENT '同类型多实现时路由优先级，小者优先',
  `builtin` tinyint(1) NOT NULL DEFAULT '0' COMMENT '内置实现（随系统发布）',
  `enabled` tinyint(1) NOT NULL DEFAULT '1',
  `description` varchar(500) DEFAULT NULL,
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL COMMENT '创建人 → sys_user.id；存量数据可为 NULL',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_plugin` (`tenant_id`,`plugin_type`,`plugin_code`,`deleted_at`),
  KEY `idx_plugin_route` (`plugin_type`,`enabled`,`priority`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='插件注册表：所有 SPI 扩展点的统一入口';
/*!40101 SET character_set_client = @saved_cs_client */;

INSERT INTO `sys_plugin` VALUES (8401,1,'NOTIFY_SYSTEM','NOTIFY_CHANNEL','站内通知','notifyChannelSystem',NULL,NULL,NULL,NULL,10,1,1,'默认通道，无需外部依赖',0,NULL,'2026-12-03 02:31:56.502','2026-12-03 02:31:56.502',NULL),(8402,1,'NOTIFY_EMAIL','NOTIFY_CHANNEL','邮件通知','notifyChannelEmail','{\"from\": \"\", \"useTls\": false, \"smtpHost\": \"\", \"smtpPort\": 25}',NULL,NULL,NULL,20,1,0,'需填 SMTP 参数后启用',0,NULL,'2026-12-03 02:31:56.502','2026-12-03 02:31:56.502',NULL),(8403,1,'NOTIFY_OA','NOTIFY_CHANNEL','OA 协同推送','notifyChannelOa',NULL,NULL,NULL,NULL,30,1,0,'需 OA 侧接口开通',0,NULL,'2026-12-03 02:31:56.502','2026-12-03 02:31:56.502',NULL),(8411,1,'CONV_PDF_RASTER','CONVERTER','PDF 光栅化预览','converterPdfRaster','{\"dpi\": 110, \"maxPages\": 50, \"generateThumbnail\": true}',NULL,'pdf,png,jpg,jpeg,tif,tiff,svg',NULL,10,1,1,'把 PDF/图片转成浏览器可直出的位图与缩略图；无外部依赖，装机即用',0,NULL,'2026-12-03 02:31:56.502','2026-12-03 02:31:56.502',NULL),(8412,1,'CONV_OFFICE_PDF','CONVERTER','Office 转 PDF','converterOffice2Pdf','{\"engine\": \"LIBREOFFICE\", \"sofficePath\": \"\"}',NULL,'doc,docx,xls,xlsx,ppt,pptx',NULL,20,1,0,'需安装 LibreOffice 并填 sofficePath；用于 Office 文档的只读预览',0,NULL,'2026-12-03 02:31:56.502','2026-12-03 02:31:56.502',NULL),(8413,1,'CONV_DWG_SVG','CONVERTER','DWG/DXF 转 SVG','converterDwg2Svg','{\"engine\": \"ODA\", \"libraryPath\": \"\"}',NULL,'dwg,dxf',NULL,30,1,0,'需 ODA 或同类库；二维图纸在线浏览的关键一环',0,NULL,'2026-12-03 02:31:56.502','2026-12-03 02:31:56.502',NULL),(8414,1,'CONV_CAD_GLTF','CONVERTER','三维轻量化转 GLTF','converterCad2Gltf','{\"maxTriangles\": 2000000, \"tessellation\": 0.05}',NULL,'step,stp,jt,igs,iges,prt,sldprt,sldasm,catpart',NULL,40,0,0,'需商业转换器；决定\"不装 CAD 也能看三维\"能否兑现（G1-6）',0,NULL,'2026-12-03 02:31:56.502','2026-12-03 02:31:56.502',NULL),(8415,1,'CONV_CAD_JT','CONVERTER','三维转 JT','converterCad2Jt',NULL,NULL,'step,stp,igs,iges',NULL,50,0,0,'备选轻量化路线；与 GLTF 二选一即可',0,NULL,'2026-12-03 02:31:56.502','2026-12-03 02:31:56.502',NULL),(8421,1,'SIGN_IMAGE','SIGNATURE','图片签章','signatureImage','{\"stampDir\": \"/vault/stamps\", \"allowUpload\": true}',NULL,'sign,image',NULL,10,1,1,'把签名图/印章图按 position_json 贴到指定位置。满足\"审签信息签入图纸\"的起步形态',0,NULL,'2026-12-03 02:31:56.502','2026-12-03 02:32:09.458',NULL),(8422,1,'SIGN_CA_SM2','SIGNATURE','国密 SM2 CA 签章','signatureCaSm2','{\"caUrl\": \"\", \"caAppId\": \"\"}',NULL,'sign,sm2',NULL,5,0,0,'需 CA 服务开通；国密合规场景使用',0,NULL,'2026-12-03 02:31:56.502','2026-12-03 02:32:09.460',NULL),(8423,1,'SIGN_TSA','SIGNATURE','可信时间戳','signatureTsa','{\"tsaUrl\": \"\"}',NULL,'tsa',NULL,30,0,0,'为签章附加可信时间；法律效力增强项',0,NULL,'2026-12-03 02:31:56.502','2026-12-03 02:32:09.462',NULL),(8431,1,'WM_TEXT','WATERMARK','文字水印','watermarkText','{\"font\": \"SimSun\", \"color\": \"#808080\", \"rotate\": -30, \"fontSize\": 14}',NULL,NULL,NULL,10,1,1,'内容模板与透明度由 md_access_policy(WATERMARK) 提供，本插件只负责渲染',0,NULL,'2026-12-03 02:31:56.502','2026-12-03 02:31:56.502',NULL),(8441,1,'IV_BOM_STANDARD','IMPORT_VALIDATOR','BOM 规则校验器','importValidatorBom','{\"maxErrors\": 500, \"collectAllErrors\": true}',NULL,NULL,NULL,10,1,1,'按模板校验 BOM 导入数据并汇总错误',0,NULL,'2026-12-03 02:31:56.502','2026-12-03 02:32:19.072',NULL),(8451,1,'MDP_LOCAL','MD_PROVIDER','本地主数据','mdProviderLocal',NULL,NULL,NULL,NULL,10,1,1,'默认：PLM 是物料编码唯一发号源（S1 方案 1）',0,NULL,'2026-12-03 02:31:56.502','2026-12-03 02:31:56.502',NULL),(8452,1,'MDP_ERP','MD_PROVIDER','ERP 物料镜像','mdProviderErp',NULL,NULL,NULL,NULL,20,1,0,'S1 降级方案 2 时启用：接收 ERP 物料 + PLM 侧质量闸门（未补全分类/软类型/图纸的物料禁止进 BOM）',0,NULL,'2026-12-03 02:31:56.502','2026-12-03 02:32:11.317',NULL),(8460,1,'LLM_DEEPSEEK','LLM_PROVIDER','DeepSeek（公有云）','openAiCompatibleLlmProvider','{\"model\": \"deepseek-flash\", \"baseUrl\": \"https://api.deepseek.com\", \"maxTokens\": 4096, \"timeoutMs\": 60000, \"priceSource\": \"DeepSeek 官方价目表 2026-10-20，deepseek-flash 峰时价、不计缓存折扣\", \"priceInputPerMTokCny\": 2, \"priceOutputPerMTokCny\": 8}','env:DEEPSEEK_API_KEY','PUBLIC,INTERNAL',NULL,100,0,1,'公有云模型：只接收 PUBLIC/INTERNAL 数据（受限及以上不出厂，docs/21 §6 第 7 条） [密钥来源：环境变量 DEEPSEEK_API_KEY；如需在界面里改，改成 db:LLM_DEEPSEEK]',0,1,'2026-12-03 02:32:04.327','2026-12-03 02:32:19.079',NULL),(8461,1,'LLM_ZHIPU','LLM_PROVIDER','智谱 GLM（公有云）','openAiCompatibleLlmProvider','{\"model\": \"glm-4-plus\", \"baseUrl\": \"https://open.bigmodel.cn/api/paas/v4\", \"maxTokens\": 4096, \"timeoutMs\": 60000}','env:ZHIPU_API_KEY','PUBLIC,INTERNAL',NULL,200,0,0,'备选模型：默认停用。切换 = 改 enabled/priority 一行，不改代码、不重启（验收 4）',0,1,'2026-12-03 02:32:04.327','2026-12-03 02:32:04.327',NULL);
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `sys_ref_domain` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `domain_code` varchar(32) NOT NULL COMMENT 'CAPP/PROJECT/MES/QMS/ERP/APS/ECM…',
  `name` varchar(100) NOT NULL,
  `integration_mode` varchar(20) NOT NULL DEFAULT 'REFERENCE' COMMENT 'REFERENCE=仅存引用(数据不落地) / MIRROR=镜像只读 / SYNC=双向同步',
  `is_local_authority` tinyint(1) NOT NULL DEFAULT '0' COMMENT 'PLM 是否为该域的主权方',
  `sys_code` varchar(64) DEFAULT NULL COMMENT '对应 sys_external_system.sys_code；无系统的线下域留空',
  `ref_types_json` json DEFAULT NULL COMMENT '可被引用的对象类型清单 [{"code":"PROCESS_ROUTE","name":"工艺路线"}]',
  `capability_code` varchar(64) DEFAULT NULL COMMENT '关联能力开关；未启用时前端不展示引用入口',
  `enabled` tinyint(1) NOT NULL DEFAULT '1',
  `description` varchar(500) DEFAULT NULL,
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL COMMENT '创建人 → sys_user.id；存量数据可为 NULL',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ref_domain` (`tenant_id`,`domain_code`,`deleted_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='外部域注册：跨域引用的"型"（工艺/项目/质量…）';
/*!40101 SET character_set_client = @saved_cs_client */;

INSERT INTO `sys_ref_domain` VALUES (8301,1,'CAPP','工艺设计(CAPP)','REFERENCE',0,NULL,'[{\"code\": \"PROCESS_ROUTE\", \"name\": \"工艺路线\"}, {\"code\": \"PROCESS_CARD\", \"name\": \"工艺卡片\"}, {\"code\": \"WORK_CENTER\", \"name\": \"工作中心\"}, {\"code\": \"STANDARD_OPERATION\", \"name\": \"标准工序\"}, {\"code\": \"MATERIAL_QUOTA\", \"name\": \"材料定额\"}]','PROCESS_REF',1,'工艺数据由 CAPP/ERP 主。PLM 只挂引用，不建工艺表（S3 的 Out of Scope 靠这里兑现）',0,NULL,'2026-12-03 02:31:56.495','2026-12-03 02:31:56.495',NULL),(8302,1,'PROJECT','研发项目','REFERENCE',0,NULL,'[{\"code\": \"PROJECT\", \"name\": \"项目\"}, {\"code\": \"PROJECT_TASK\", \"name\": \"项目任务\"}, {\"code\": \"MILESTONE\", \"name\": \"里程碑\"}]','PROJECT_REF',1,'项目任务与 BOM 任务的耦合是客户现有工作方式；先只做引用，不接管计划',0,NULL,'2026-12-03 02:31:56.495','2026-12-03 02:31:56.495',NULL),(8303,1,'MES','制造执行(MES)','REFERENCE',0,'MES','[{\"code\": \"WORK_ORDER\", \"name\": \"生产工单\"}, {\"code\": \"AS_BUILT_SN\", \"name\": \"装机序列号\"}]',NULL,1,'只用于回答「这个物料被哪些工单用到」；不回写、不接管执行',0,NULL,'2026-12-03 02:31:56.495','2026-12-03 02:31:56.495',NULL),(8304,1,'QMS','质量管理','REFERENCE',0,NULL,'[{\"code\": \"QUALITY_ORDER\", \"name\": \"质量问题单\"}, {\"code\": \"INSPECTION\", \"name\": \"检验记录\"}]','QMS_REF',1,'质量问题单可作为变更问题的来源（change_issue.source_type=QUALITY 已预留）',0,NULL,'2026-12-03 02:31:56.495','2026-12-03 02:31:56.495',NULL),(8305,1,'ERP','企业资源计划','SYNC',0,'ERP','[{\"code\": \"PURCHASE_ORDER\", \"name\": \"采购订单\"}, {\"code\": \"INVENTORY_BATCH\", \"name\": \"库存批次\"}, {\"code\": \"SUPPLIER\", \"name\": \"供应商\"}]',NULL,1,'唯一 SYNC 域，但仅限\"库存/成本/供应商\"回读与\"物料/BOM\"下发；字段级主权见 docs/05 §4.3',0,NULL,'2026-12-03 02:31:56.495','2026-12-03 02:32:11.315',NULL),(8306,1,'APS','排产计划','REFERENCE',0,'APS','[{\"code\": \"SCHEDULE_ORDER\", \"name\": \"排产订单\"}]',NULL,1,'注意：APS 不在 PLM 下游，从 ERP 取订单。此处登记仅为将来\"某物料被排给哪张单\"的反查',0,NULL,'2026-12-03 02:31:56.495','2026-12-03 02:31:56.495',NULL),(8307,1,'ECM','协同办公','REFERENCE',0,NULL,'[{\"code\": \"OA_DOC\", \"name\": \"OA 文单\"}]',NULL,1,'审批结果回执引用；不做流程穿透',0,NULL,'2026-12-03 02:31:56.495','2026-12-03 02:31:56.495',NULL);
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `sys_role` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `role_code` varchar(50) NOT NULL,
  `name` varchar(100) NOT NULL,
  `role_type` varchar(20) NOT NULL DEFAULT 'BUSINESS' COMMENT 'PLATFORM=系统内置不可改 / BUSINESS=自定义',
  `description` varchar(500) DEFAULT NULL,
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_role_code` (`tenant_id`,`role_code`,`deleted_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='角色';
/*!40101 SET character_set_client = @saved_cs_client */;

INSERT INTO `sys_role` VALUES (10001,1,'ADMIN','系统管理员','PLATFORM','全部权限。内置不可删——否则可能把自己锁在门外',0,1,'2026-12-03 02:31:57.079',NULL,'2026-12-03 02:31:57.079'),(10002,1,'ENGINEER','工程师（旧）','BUSINESS','V1_5 遗留角色，与 DESIGNER（设计工程师）权限相同；客户签字后二选一，届时可下线',0,1,'2026-12-03 02:31:57.079',NULL,'2026-12-03 02:32:19.011'),(10003,1,'VIEWER','只读用户','BUSINESS','只能查看与检索，用于车间/采购等旁看岗位',0,1,'2026-12-03 02:31:57.079',NULL,'2026-12-03 02:31:57.079'),(10004,1,'CCB','变更控制委员会','BUSINESS','变更域的签字位：评估影响项、批准/驳回 ECR、执行与关闭 ECO。ADMIN 之外的唯一签字主体',0,1,'2026-12-03 02:32:06.061',NULL,'2026-12-03 02:32:06.061'),(10011,1,'DESIGNER','设计工程师','BUSINESS','建草稿、检出检入、提 ECR；不能发布（发布是签字位）',0,1,'2026-12-03 02:32:09.508',NULL,'2026-12-03 02:32:09.508'),(10012,1,'PROCESS','工艺工程师','BUSINESS','建工艺视图；权限同设计工程师',0,1,'2026-12-03 02:32:09.508',NULL,'2026-12-03 02:32:09.508'),(10013,1,'DOCADMIN','文档管理员','BUSINESS','文件库全权：含发布 / 作废 / 归档，管受控发放',0,1,'2026-12-03 02:32:09.508',NULL,'2026-12-03 02:32:09.508'),(10014,1,'BUYER','采购','BUSINESS','只读，只关心已发布数据',0,1,'2026-12-03 02:32:09.508',NULL,'2026-12-03 02:32:09.508'),(10015,1,'PLANNER','生产计划','BUSINESS','只读（\"可写生效性\"待 S4 签字后按域细分）',0,1,'2026-12-03 02:32:09.508',NULL,'2026-12-03 02:32:09.508'),(10016,1,'QA','质量','BUSINESS','只读（\"可提 ECR\"待 S4 签字后按域细分）',0,1,'2026-12-03 02:32:09.508',NULL,'2026-12-03 02:32:09.508'),(10017,1,'SERVICE','售后/服务','BUSINESS','只读服务视图',0,1,'2026-12-03 02:32:09.508',NULL,'2026-12-03 02:32:09.508');
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `sys_secret` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `secret_key` varchar(64) NOT NULL COMMENT '逻辑名，如 LLM_DEEPSEEK；secret_ref 写 db:LLM_DEEPSEEK',
  `cipher_text` varchar(4096) NOT NULL COMMENT 'AES-256-GCM 密文（Base64）；禁止明文',
  `iv` varchar(32) NOT NULL COMMENT '每次写入重新生成的 12 字节 IV（Base64）',
  `key_version` varchar(16) NOT NULL DEFAULT 'v1' COMMENT '主密钥版本，用于识别"换过主密钥"的情况',
  `note` varchar(255) DEFAULT NULL COMMENT '这枚密钥是干什么的（给人看）',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_secret` (`tenant_id`,`secret_key`,`deleted_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='加密存放的密钥（主密钥在环境变量 PLM_SECRET_KEY）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `sys_tenant` (
  `id` bigint unsigned NOT NULL COMMENT '雪花ID',
  `tenant_code` varchar(50) NOT NULL COMMENT '租户编码',
  `name` varchar(200) NOT NULL,
  `status` varchar(20) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/ACTIVE/SUSPENDED',
  `contact_name` varchar(100) DEFAULT NULL,
  `contact_phone` varchar(30) DEFAULT NULL,
  `valid_from` date DEFAULT NULL,
  `valid_to` date DEFAULT NULL,
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_tenant_code` (`tenant_code`,`deleted_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='租户';
/*!40101 SET character_set_client = @saved_cs_client */;

INSERT INTO `sys_tenant` VALUES (1,'platform','平台层（配置共享）','ACTIVE',NULL,NULL,NULL,NULL,0,NULL,'2026-12-03 02:31:47.266',NULL,'2026-12-03 02:31:47.266');
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `sys_user` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `username` varchar(50) NOT NULL,
  `password` varchar(200) NOT NULL COMMENT 'BCrypt',
  `display_name` varchar(100) DEFAULT NULL,
  `email` varchar(100) DEFAULT NULL,
  `phone` varchar(30) DEFAULT NULL,
  `clearance_level` varchar(50) DEFAULT NULL COMMENT '人员密级上限 → md_dict(SECURITY_LEVEL)；ACL 校验时比较 rank',
  `org_id` bigint unsigned DEFAULT NULL,
  `enabled` tinyint(1) NOT NULL DEFAULT '1',
  `locked` tinyint(1) NOT NULL DEFAULT '0',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_user_username` (`tenant_id`,`username`,`deleted_at`),
  KEY `idx_user_org` (`org_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='用户';
/*!40101 SET character_set_client = @saved_cs_client */;

INSERT INTO `sys_user` VALUES (12001,1,'admin','$2a$10$QsQiFV9TgqMl2QsycKhSWOOe/uqeqZjNT2wjKJRTM2Ya3dWYYwGwi','系统管理员','admin@aiplm.local',NULL,'CONFIDENTIAL',11001,1,0,0,1,'2026-12-03 02:31:57.087',NULL,'2026-12-03 02:32:11.985'),(12002,1,'engineer','$2a$10$QsQiFV9TgqMl2QsycKhSWOOe/uqeqZjNT2wjKJRTM2Ya3dWYYwGwi','演示工程师','engineer@aiplm.local',NULL,'SECRET',11002,1,0,0,1,'2026-12-03 02:31:57.087',NULL,'2026-12-03 02:32:19.067'),(12003,1,'viewer','$2a$10$QsQiFV9TgqMl2QsycKhSWOOe/uqeqZjNT2wjKJRTM2Ya3dWYYwGwi','演示阅览员','viewer@aiplm.local',NULL,'INTERNAL',11002,1,0,0,1,'2026-12-03 02:31:57.087',NULL,'2026-12-03 02:32:19.067');
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `sys_user_role` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `user_id` bigint unsigned NOT NULL,
  `role_id` bigint unsigned NOT NULL,
  `created_by` bigint unsigned DEFAULT NULL COMMENT '创建人 → sys_user.id；存量数据可为 NULL',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '最后修改时间，由 DB 维护（应用不写）',
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_user_role` (`user_id`,`role_id`),
  KEY `idx_ur_role` (`role_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='用户-角色';
/*!40101 SET character_set_client = @saved_cs_client */;

INSERT INTO `sys_user_role` VALUES (13001,1,12001,10001,NULL,'2026-12-03 02:31:57.090','2026-12-03 02:32:02.965',NULL),(13002,1,12002,10002,NULL,'2026-12-03 02:31:57.090','2026-12-03 02:32:02.965',NULL),(13003,1,12003,10003,NULL,'2026-12-03 02:31:57.090','2026-12-03 02:32:02.965',NULL);
/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `vault_file` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `file_name` varchar(255) NOT NULL,
  `file_ext` varchar(20) DEFAULT NULL,
  `file_size` bigint NOT NULL DEFAULT '0',
  `mime_type` varchar(100) DEFAULT NULL,
  `storage_type` varchar(20) NOT NULL DEFAULT 'LOCAL' COMMENT 'LOCAL/NAS/S3/MinIO',
  `storage_bucket` varchar(128) DEFAULT NULL,
  `storage_path` varchar(500) NOT NULL COMMENT '相对路径，禁止绝对路径（迁库会断）',
  `content_hash` char(64) NOT NULL COMMENT 'SHA-256，同文件只存一份',
  `ref_count` int NOT NULL DEFAULT '0' COMMENT '引用计数，归零才允许物理删',
  `is_checked_in` tinyint(1) NOT NULL DEFAULT '1',
  `source_type` varchar(20) NOT NULL DEFAULT 'UPLOAD' COMMENT 'UPLOAD/URL/CAD_SYNC',
  `source_url` varchar(2000) DEFAULT NULL,
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL COMMENT '最后修改人 → sys_user.id；存量数据可为 NULL',
  PRIMARY KEY (`id`),
  KEY `idx_vf_hash` (`content_hash`),
  KEY `idx_vf_name` (`file_name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='电子仓库文件（Vault，不存 BLOB）';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `work_task` (
  `id` bigint unsigned NOT NULL COMMENT '雪花 ID',
  `tenant_id` bigint unsigned NOT NULL,
  `task_no` varchar(32) NOT NULL COMMENT '任务编号（TASK_NUMBER 规则）',
  `title` varchar(200) NOT NULL,
  `description` text,
  `category` varchar(32) NOT NULL COMMENT '字典 TASK_CATEGORY',
  `priority` varchar(16) NOT NULL DEFAULT 'MEDIUM' COMMENT '字典 CHANGE_PRIORITY（与变更共用一套优先级）',
  `state_code` varchar(16) NOT NULL DEFAULT 'OPEN' COMMENT 'OPEN 待开始 / IN_PROGRESS 进行中 / DONE 已完成 / CANCELLED 已取消',
  `assignee_id` bigint unsigned DEFAULT NULL COMMENT '执行人；为空 = 待认领',
  `due_date` date DEFAULT NULL COMMENT '截止日（含当天）',
  `ref_type` varchar(32) DEFAULT NULL COMMENT '关联对象类型：PART / DOC / CHANGE',
  `ref_id` bigint unsigned DEFAULT NULL COMMENT '关联对象 id（物料 / 文档存主对象 id，不存版本）',
  `result_note` varchar(1000) DEFAULT NULL COMMENT '完成说明（完成时必填）',
  `started_at` datetime(3) DEFAULT NULL,
  `done_at` datetime(3) DEFAULT NULL COMMENT '完成或取消的时间',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_work_task_no` (`tenant_id`,`task_no`,`deleted_at`),
  KEY `idx_work_task_assignee` (`tenant_id`,`assignee_id`,`state_code`),
  KEY `idx_work_task_creator` (`tenant_id`,`created_by`,`state_code`),
  KEY `idx_work_task_ref` (`tenant_id`,`ref_type`,`ref_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='临时任务';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40101 SET @saved_cs_client     = @@character_set_client */;
/*!50503 SET character_set_client = utf8mb4 */;
CREATE TABLE `work_task_log` (
  `id` bigint unsigned NOT NULL COMMENT '雪花 ID',
  `tenant_id` bigint unsigned NOT NULL,
  `task_id` bigint unsigned NOT NULL,
  `action` varchar(16) NOT NULL COMMENT 'CREATE / START / TRANSFER / DONE / CANCEL / REOPEN',
  `from_state` varchar(16) DEFAULT NULL,
  `to_state` varchar(16) DEFAULT NULL,
  `from_assignee` bigint unsigned DEFAULT NULL,
  `to_assignee` bigint unsigned DEFAULT NULL,
  `comment` varchar(1000) DEFAULT NULL,
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  KEY `idx_work_task_log_task` (`task_id`,`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='临时任务流转记录';
/*!40101 SET character_set_client = @saved_cs_client */;

/*!40103 SET TIME_ZONE=@OLD_TIME_ZONE */;

/*!40101 SET SQL_MODE=@OLD_SQL_MODE */;
/*!40014 SET FOREIGN_KEY_CHECKS=@OLD_FOREIGN_KEY_CHECKS */;
/*!40014 SET UNIQUE_CHECKS=@OLD_UNIQUE_CHECKS */;
/*!40101 SET CHARACTER_SET_CLIENT=@OLD_CHARACTER_SET_CLIENT */;
/*!40101 SET CHARACTER_SET_RESULTS=@OLD_CHARACTER_SET_RESULTS */;
/*!40101 SET COLLATION_CONNECTION=@OLD_COLLATION_CONNECTION */;
/*!40111 SET SQL_NOTES=@OLD_SQL_NOTES */;

