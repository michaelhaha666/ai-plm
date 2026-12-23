-- Part application, duplicate-check rules, document full-text search and the personal workbench.

CREATE TABLE `part_application` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `app_no` varchar(50) NOT NULL,
  `app_type` varchar(16) NOT NULL DEFAULT 'BASIC' COMMENT 'BASIC = standard part, ADVANCE = part needed before the design is finished',
  `title` varchar(200) NOT NULL,
  `reason` varchar(1000) DEFAULT NULL COMMENT 'Why the existing parts do not fit',
  `need_date` date DEFAULT NULL COMMENT 'Required for ADVANCE',
  `project_id` bigint unsigned DEFAULT NULL COMMENT 'project.id, optional',
  `state_code` varchar(16) NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT / SUBMITTED / APPROVED / REJECTED / CANCELLED',
  `submitted_at` datetime(3) DEFAULT NULL,
  `decided_by` bigint unsigned DEFAULT NULL,
  `decided_at` datetime(3) DEFAULT NULL,
  `decision_comment` varchar(1000) DEFAULT NULL,
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_part_application` (`tenant_id`,`app_no`,`deleted_at`),
  KEY `idx_part_application_state` (`tenant_id`,`state_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Request for new parts';

CREATE TABLE `part_application_item` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `application_id` bigint unsigned NOT NULL COMMENT 'part_application.id',
  `line_no` int NOT NULL,
  `name` varchar(200) NOT NULL,
  `type_id` bigint unsigned NOT NULL COMMENT 'md_type_definition.id',
  `classification_id` bigint unsigned DEFAULT NULL,
  `unit` varchar(30) DEFAULT NULL,
  `source_type` varchar(30) DEFAULT NULL,
  `description` varchar(1000) DEFAULT NULL,
  `attributes_json` json DEFAULT NULL COMMENT 'Attribute code to value, passed on when the part is created',
  `part_id` bigint unsigned DEFAULT NULL COMMENT 'Part created on approval',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  KEY `idx_part_application_item` (`application_id`,`line_no`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Requested part';

CREATE TABLE `md_dup_rule` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `name` varchar(100) NOT NULL,
  `classification_id` bigint unsigned DEFAULT NULL COMMENT 'Applies to this class and everything below; NULL = default rule',
  `key_fields` json NOT NULL COMMENT 'Fields that together identify a duplicate: NAME, TYPE, CLASS, UNIT, SOURCE, IBA:<code>',
  `action` varchar(8) NOT NULL DEFAULT 'WARN' COMMENT 'WARN = tell the user, BLOCK = refuse to create the part',
  `enabled` tinyint(1) NOT NULL DEFAULT '1',
  `remark` varchar(500) DEFAULT NULL,
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_dup_rule` (`tenant_id`,`name`,`deleted_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Duplicate-check rule per class';

INSERT INTO `md_dup_rule` (`id`, `tenant_id`, `name`, `classification_id`, `key_fields`, `action`, `remark`) VALUES
(15101, 1, '默认查重规则', NULL, '["NAME","TYPE"]', 'WARN', '名称（忽略全半角、大小写、空格与乘号写法）和类型都相同时提醒');

-- The pair index leaves out every pair that contains a stopword, and "a" and "i" are stopwords. Without this
-- setting words such as "oil" would never be found. It is read when the index is created.
SET SESSION innodb_ft_enable_stopword = 0;
CREATE TABLE `doc_text_index` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `doc_id` bigint unsigned NOT NULL,
  `file_id` bigint unsigned NOT NULL COMMENT 'Primary file of the latest iteration when it was indexed',
  `state` varchar(12) NOT NULL COMMENT 'INDEXED / NO_TEXT / UNSUPPORTED / FAILED',
  `content` mediumtext COMMENT 'Extracted text',
  `char_count` int NOT NULL DEFAULT '0',
  `note` varchar(500) DEFAULT NULL COMMENT 'Why there is no text, or how much was read',
  `indexed_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_doc_text_index` (`tenant_id`,`doc_id`),
  FULLTEXT KEY `ft_doc_text` (`content`) /*!50100 WITH PARSER `ngram` */
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Text of the current file of each document';
SET SESSION innodb_ft_enable_stopword = DEFAULT;

INSERT INTO `md_number_rule` (`id`, `tenant_id`, `rule_code`, `name`, `applicable_type`, `enabled`) VALUES
(9111, 1, 'PART_APPLICATION_NO', '物料申请单号（PA + yyyy + 6 位流水）', 'PART', 1);
INSERT INTO `md_number_segment` (`id`, `rule_id`, `sort_order`, `segment_type`, `fixed_value`, `date_format`, `serial_length`, `serial_start`, `current_value`, `reset_policy`, `reset_key`, `description`) VALUES
(9171, 9111, 10, 'CONST', 'PA-', NULL, NULL, 1, 0, 'NEVER', NULL, '固定前缀'),
(9172, 9111, 20, 'YEAR', NULL, 'yyyy', NULL, 1, 0, 'NEVER', NULL, '年份'),
(9173, 9111, 30, 'SERIAL', NULL, NULL, 6, 1, 0, 'YEARLY', NULL, '6 位流水，按年重置');

UPDATE `sys_capability` SET `maturity` = 'GA', `enabled` = 1, `blocked_by` = NULL,
       `description` = '物料申请单：基础 / 提前申请，审批通过后自动建物料'
 WHERE `cap_code` = 'MD_PART_APPLICATION' AND `deleted_at` = 0;
UPDATE `sys_capability` SET `maturity` = 'GA', `enabled` = 1, `blocked_by` = NULL,
       `description` = '按分类配置查重键；新建与导入时提醒或拦截，并给出合并候选'
 WHERE `cap_code` = 'MD_DUP_CHECK' AND `deleted_at` = 0;
UPDATE `sys_capability` SET `maturity` = 'GA', `enabled` = 1, `blocked_by` = NULL,
       `description` = '文件内容全文索引（PDF 文字层 / Word / Excel / 文本），与文档属性混合检索'
 WHERE `cap_code` = 'DOC_FULLTEXT' AND `deleted_at` = 0;
UPDATE `sys_capability` SET `maturity` = 'GA', `enabled` = 1, `blocked_by` = NULL,
       `description` = '我的待办 / 我的文档 / 消息 / 审批中心 / 任务中心'
 WHERE `cap_code` = 'WORKBENCH' AND `deleted_at` = 0;

-- A scheduled job only runs on one instance at a time when its lock is registered here
INSERT INTO `sys_cluster_lock` (`lock_name`, `note`) VALUES ('job:doc-text', '文档全文索引');
