-- Process resources and cards, material quota formulas, and quality issues.

CREATE TABLE `process_resource` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `resource_code` varchar(64) NOT NULL,
  `name` varchar(200) NOT NULL,
  `resource_type` varchar(16) NOT NULL COMMENT 'EQUIPMENT / FIXTURE / CUTTER / GAUGE / MOLD',
  `spec` varchar(200) DEFAULT NULL,
  `work_center_code` varchar(64) DEFAULT NULL,
  `quantity` int NOT NULL DEFAULT '1' COMMENT 'Pieces on hand',
  `state_code` varchar(16) NOT NULL DEFAULT 'AVAILABLE' COMMENT 'AVAILABLE / MAINTENANCE / DISABLED',
  `calibration_due` date DEFAULT NULL COMMENT 'Gauges and equipment past this date are not available',
  `remark` varchar(500) DEFAULT NULL,
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_process_resource` (`tenant_id`,`resource_code`,`deleted_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Equipment, fixtures, tools and gauges';

CREATE TABLE `process_op_resource` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `route_id` bigint unsigned NOT NULL,
  `operation_id` bigint unsigned NOT NULL COMMENT 'process_operation.id',
  `resource_id` bigint unsigned NOT NULL COMMENT 'process_resource.id',
  `quantity` int NOT NULL DEFAULT '1',
  `remark` varchar(500) DEFAULT NULL,
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_op_resource` (`operation_id`,`resource_id`,`deleted_at`),
  KEY `idx_op_resource_res` (`resource_id`),
  KEY `idx_op_resource_route` (`route_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Resources needed by an operation';

CREATE TABLE `process_quota_formula` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `formula_code` varchar(64) NOT NULL,
  `name` varchar(100) NOT NULL,
  `params_json` json NOT NULL COMMENT '[{"code":"D","label":"直径","unit":"mm","default":50}]',
  `gross_expr` varchar(500) NOT NULL COMMENT 'Blank weight in kg',
  `net_expr` varchar(500) DEFAULT NULL COMMENT 'Finished weight in kg; optional, gives the utilisation',
  `remark` varchar(500) DEFAULT NULL,
  `enabled` tinyint(1) NOT NULL DEFAULT '1',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_quota_formula` (`tenant_id`,`formula_code`,`deleted_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Material quota formulas';

-- Dimensions in mm, density in g/cm3, result in kg.
INSERT INTO `process_quota_formula` (`id`, `tenant_id`, `formula_code`, `name`, `params_json`, `gross_expr`, `net_expr`, `remark`) VALUES
(15201, 1, 'ROUND_BAR', '圆棒料', '[{"code":"D","label":"毛坯直径","unit":"mm","default":50},{"code":"L","label":"毛坯长度","unit":"mm","default":100},{"code":"K","label":"锯口宽度","unit":"mm","default":3},{"code":"RHO","label":"密度","unit":"g/cm³","default":7.85},{"code":"NET","label":"零件净重","unit":"kg","default":0}]', 'PI*(D/2)^2*(L+K)*RHO/1000000', 'NET', '锯口按每件一刀计'),
(15202, 1, 'PLATE', '板料', '[{"code":"A","label":"长","unit":"mm","default":200},{"code":"B","label":"宽","unit":"mm","default":100},{"code":"T","label":"厚","unit":"mm","default":10},{"code":"RHO","label":"密度","unit":"g/cm³","default":7.85},{"code":"NET","label":"零件净重","unit":"kg","default":0}]', 'A*B*T*RHO/1000000', 'NET', NULL),
(15203, 1, 'TUBE', '管料', '[{"code":"D","label":"外径","unit":"mm","default":60},{"code":"T","label":"壁厚","unit":"mm","default":5},{"code":"L","label":"长度","unit":"mm","default":1000},{"code":"K","label":"锯口宽度","unit":"mm","default":3},{"code":"RHO","label":"密度","unit":"g/cm³","default":7.85},{"code":"NET","label":"零件净重","unit":"kg","default":0}]', 'PI*(D-T)*T*(L+K)*RHO/1000000', 'NET', NULL);

CREATE TABLE `process_card_template` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `tpl_code` varchar(64) NOT NULL,
  `name` varchar(100) NOT NULL,
  `card_type` varchar(16) NOT NULL DEFAULT 'ROUTE' COMMENT 'ROUTE = one card per route, OPERATION = one card per operation',
  `layout_json` json NOT NULL COMMENT 'Title, company, form number, columns to print, signature columns',
  `enabled` tinyint(1) NOT NULL DEFAULT '1',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_card_template` (`tenant_id`,`tpl_code`,`deleted_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Process card layouts';

INSERT INTO `process_card_template` (`id`, `tenant_id`, `tpl_code`, `name`, `card_type`, `layout_json`) VALUES
(15301, 1, 'ROUTE_STD', '工艺过程卡', 'ROUTE', '{"title":"工艺过程卡","company":"","formNo":"","columns":["opNo","opName","content","workCenter","resources","setup","run","marks"],"signatures":["编制","校对","审核","批准"]}'),
(15302, 1, 'OPERATION_STD', '工序卡', 'OPERATION', '{"title":"工序卡","company":"","formNo":"","columns":["stepNo","stepText","params","tool","gauge"],"signatures":["编制","校对","审核","批准"]}');

CREATE TABLE `process_card` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `card_no` varchar(64) NOT NULL,
  `template_id` bigint unsigned NOT NULL COMMENT 'process_card_template.id',
  `card_type` varchar(16) NOT NULL,
  `route_id` bigint unsigned NOT NULL COMMENT 'process_route.id',
  `operation_id` bigint unsigned DEFAULT NULL COMMENT 'Set on operation cards',
  `title` varchar(200) NOT NULL,
  `revision_no` int NOT NULL DEFAULT '1' COMMENT 'Counts the cards made for the same route, operation and template',
  `state_code` varchar(16) NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT / REVIEWING / RELEASED / OBSOLETE',
  `content_json` json NOT NULL COMMENT 'Copy of the route when the card was made; a card never changes with the route',
  `route_hash` varchar(64) DEFAULT NULL COMMENT 'Digest of the copied content, shows whether the route has moved on',
  `submitted_by` bigint unsigned DEFAULT NULL,
  `submitted_at` datetime(3) DEFAULT NULL,
  `approved_by` bigint unsigned DEFAULT NULL,
  `approved_at` datetime(3) DEFAULT NULL,
  `review_comment` varchar(1000) DEFAULT NULL,
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_process_card` (`tenant_id`,`card_no`,`deleted_at`),
  KEY `idx_process_card_route` (`route_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Process card with its frozen content';

CREATE TABLE `process_card_issue` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `card_id` bigint unsigned NOT NULL COMMENT 'process_card.id',
  `station` varchar(100) NOT NULL COMMENT 'Workshop, line or station that receives the card',
  `receiver_id` bigint unsigned NOT NULL COMMENT 'sys_user.id that has to confirm the card',
  `state_code` varchar(16) NOT NULL DEFAULT 'ISSUED' COMMENT 'ISSUED / ACKED / RECALLED',
  `acked_at` datetime(3) DEFAULT NULL,
  `recalled_at` datetime(3) DEFAULT NULL,
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  KEY `idx_card_issue_card` (`card_id`),
  KEY `idx_card_issue_receiver` (`receiver_id`,`state_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Card handed out to the shop floor';

CREATE TABLE `quality_issue` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `issue_no` varchar(50) NOT NULL,
  `title` varchar(200) NOT NULL,
  `source_type` varchar(16) NOT NULL DEFAULT 'INTERNAL' COMMENT 'CUSTOMER / SUPPLIER / INCOMING / PROCESS / INTERNAL',
  `severity` varchar(16) NOT NULL DEFAULT 'MEDIUM' COMMENT 'LOW / MEDIUM / HIGH / CRITICAL',
  `state_code` varchar(16) NOT NULL DEFAULT 'OPEN' COMMENT 'OPEN / ANALYZING / ACTION / VERIFYING / CLOSED / CANCELLED',
  `description` text,
  `part_id` bigint unsigned DEFAULT NULL,
  `part_revision_id` bigint unsigned DEFAULT NULL COMMENT 'Revision that was current when the issue was found',
  `batch_no` varchar(100) DEFAULT NULL COMMENT 'Lot or serial numbers concerned',
  `defect_qty` decimal(18,3) DEFAULT NULL,
  `found_date` date NOT NULL,
  `assignee_id` bigint unsigned DEFAULT NULL,
  `due_date` date DEFAULT NULL,
  `cause` text COMMENT 'Root cause',
  `action` text COMMENT 'Corrective action',
  `verification` text COMMENT 'How the action was checked',
  `project_id` bigint unsigned DEFAULT NULL,
  `change_issue_id` bigint unsigned DEFAULT NULL COMMENT 'change_issue.id when a design change was requested',
  `external_ref` varchar(200) DEFAULT NULL COMMENT 'Number in the external quality system',
  `external_url` varchar(1000) DEFAULT NULL,
  `closed_at` datetime(3) DEFAULT NULL,
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_quality_issue` (`tenant_id`,`issue_no`,`deleted_at`),
  KEY `idx_quality_issue_part` (`part_id`),
  KEY `idx_quality_issue_state` (`tenant_id`,`state_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Quality issue of a part';

CREATE TABLE `quality_inspection` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `inspection_no` varchar(100) NOT NULL COMMENT 'Number of the inspection report, often from an external system',
  `inspection_type` varchar(16) NOT NULL DEFAULT 'PROCESS' COMMENT 'INCOMING / PROCESS / FINAL / FIRST_ARTICLE',
  `part_id` bigint unsigned NOT NULL,
  `part_revision_id` bigint unsigned DEFAULT NULL,
  `issue_id` bigint unsigned DEFAULT NULL COMMENT 'quality_issue.id',
  `batch_no` varchar(100) DEFAULT NULL,
  `result` varchar(12) NOT NULL COMMENT 'PASS / FAIL / CONCESSION',
  `inspected_qty` decimal(18,3) DEFAULT NULL,
  `defect_qty` decimal(18,3) DEFAULT NULL,
  `inspected_on` date NOT NULL,
  `external_url` varchar(1000) DEFAULT NULL,
  `remark` varchar(1000) DEFAULT NULL,
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_quality_inspection` (`tenant_id`,`inspection_no`,`deleted_at`),
  KEY `idx_quality_inspection_part` (`part_id`),
  KEY `idx_quality_inspection_issue` (`issue_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Inspection result referenced from the PLM';

INSERT INTO `md_number_rule` (`id`, `tenant_id`, `rule_code`, `name`, `applicable_type`, `enabled`) VALUES
(9112, 1, 'PROCESS_CARD_NO', '工艺卡片编号（GK + 年月 + 4 位流水）', 'PROCESS_ROUTE', 1),
(9113, 1, 'QUALITY_ISSUE_NO', '质量问题单号（QI + yyyy + 6 位流水）', 'QUALITY', 1);
INSERT INTO `md_number_segment` (`id`, `rule_id`, `sort_order`, `segment_type`, `fixed_value`, `date_format`, `serial_length`, `serial_start`, `current_value`, `reset_policy`, `reset_key`, `description`) VALUES
(9174, 9112, 10, 'CONST', 'GK', NULL, NULL, 1, 0, 'NEVER', NULL, '固定前缀'),
(9175, 9112, 20, 'MONTH', NULL, 'yyyyMM', NULL, 1, 0, 'NEVER', NULL, '年月'),
(9176, 9112, 30, 'SERIAL', NULL, NULL, 4, 1, 0, 'MONTHLY', NULL, '4 位流水，每月从 1 起'),
(9177, 9113, 10, 'CONST', 'QI-', NULL, NULL, 1, 0, 'NEVER', NULL, '固定前缀'),
(9178, 9113, 20, 'YEAR', NULL, 'yyyy', NULL, 1, 0, 'NEVER', NULL, '年份'),
(9179, 9113, 30, 'SERIAL', NULL, NULL, 6, 1, 0, 'YEARLY', NULL, '6 位流水，按年重置');

UPDATE `sys_capability` SET `maturity` = 'GA', `enabled` = 1, `blocked_by` = NULL, `name` = '工艺管理',
       `description` = '工艺路线、工艺卡片、工艺资源与材料定额'
 WHERE `cap_code` = 'PROCESS_REF' AND `deleted_at` = 0;
UPDATE `sys_capability` SET `maturity` = 'GA', `enabled` = 1, `blocked_by` = NULL, `name` = '质量问题',
       `description` = '质量问题单、检验结果引用、问题与物料追溯'
 WHERE `cap_code` = 'QMS_REF' AND `deleted_at` = 0;
