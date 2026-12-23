-- Closes the open gaps of the released modules:
--   1. one counter per number sequence, so SEQ_OF_TYPE no longer mixes the sequences of several classes
--   2. the default BOM import template creates parts as RELEASED, because a BOM only accepts released parts
--   3. rate limit and daily quota for API keys
--   4. baselines referenced by a change
--   5. editable print layout for change notices

-- 1. Counters -----------------------------------------------------------------------------------------
CREATE TABLE `md_number_counter` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT,
  `segment_id` bigint unsigned NOT NULL COMMENT 'md_number_segment.id',
  `reset_key` varchar(128) NOT NULL COMMENT 'Period and scope of the sequence, e.g. 2026|CLS:12; empty period for NEVER',
  `current_value` bigint unsigned NOT NULL DEFAULT '0' COMMENT 'Last number handed out',
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_number_counter` (`segment_id`,`reset_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Counters of scoped number sequences, one row per period and scope';

-- Keep the position of the sequence that was active last. The other scopes were overwritten in the past, so
-- they start again; part creation skips numbers that are already in use.
INSERT INTO `md_number_counter` (`segment_id`, `reset_key`, `current_value`)
SELECT `id`, IF(`reset_key` LIKE 'null|%', SUBSTRING(`reset_key`, 5), `reset_key`), `current_value`
  FROM `md_number_segment`
 WHERE `segment_type` = 'SEQ_OF_TYPE' AND `reset_key` LIKE '%|CLS:%' AND `current_value` > 0;

-- 2. Import template ----------------------------------------------------------------------------------
-- Only templates without an explicit choice are changed.
UPDATE `sys_import_template`
   SET `defaults_json` = JSON_SET(`defaults_json`, '$.partStateOnCreate', 'RELEASED'),
       `description` = CONCAT(IFNULL(`description`, ''), ' 新建的物料直接为已发布状态（不经审批），如需先审批，请把默认值 partStateOnCreate 改为 INWORK。')
 WHERE `tpl_code` = 'DESIGN_BOM_STD'
   AND `deleted_at` = 0
   AND JSON_CONTAINS_PATH(`defaults_json`, 'one', '$.partStateOnCreate') = 0;

-- 3. API key limits -----------------------------------------------------------------------------------
ALTER TABLE `sys_api_key`
  ADD COLUMN `rate_per_minute` int DEFAULT NULL COMMENT 'Requests allowed per minute; NULL = no limit' AFTER `purpose`,
  ADD COLUMN `daily_quota` int DEFAULT NULL COMMENT 'Requests allowed per calendar day; NULL = no limit' AFTER `rate_per_minute`;

CREATE TABLE `sys_api_key_usage` (
  `id` bigint unsigned NOT NULL AUTO_INCREMENT,
  `tenant_id` bigint unsigned NOT NULL,
  `key_id` bigint unsigned NOT NULL COMMENT 'sys_api_key.id',
  `window_type` varchar(8) NOT NULL COMMENT 'MINUTE or DAY',
  `window_start` datetime NOT NULL COMMENT 'Start of the counted window',
  `call_count` int unsigned NOT NULL DEFAULT '0' COMMENT 'Accepted calls in the window',
  `rejected_count` int unsigned NOT NULL DEFAULT '0' COMMENT 'Calls refused because of a limit',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_api_key_usage` (`key_id`,`window_type`,`window_start`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Call counters behind the API key limits, shared by all application instances';

-- 4. Baselines referenced by a change -----------------------------------------------------------------
CREATE TABLE `change_baseline_ref` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `change_id` bigint unsigned NOT NULL COMMENT 'change_item.id',
  `baseline_id` bigint unsigned NOT NULL COMMENT 'bom_baseline.id',
  `ref_role` varchar(16) NOT NULL DEFAULT 'BEFORE' COMMENT 'BEFORE = configuration before the change, AFTER = result of the change, RELATED = other',
  `remark` varchar(500) DEFAULT NULL,
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_change_baseline` (`tenant_id`,`change_id`,`baseline_id`,`deleted_at`),
  KEY `idx_change_baseline_bl` (`baseline_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Baselines a change refers to';

-- 5. Print layouts ------------------------------------------------------------------------------------
CREATE TABLE `sys_print_template` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `biz_type` varchar(32) NOT NULL COMMENT 'CHANGE_NOTICE / PROCESS_CARD',
  `name` varchar(100) NOT NULL,
  `layout_json` json NOT NULL COMMENT 'Title, company, form number, paper, sections to print, signature columns, footer',
  `is_default` tinyint(1) NOT NULL DEFAULT '0',
  `enabled` tinyint(1) NOT NULL DEFAULT '1',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_print_template` (`tenant_id`,`biz_type`,`name`,`deleted_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Print layouts, edited in the application';

INSERT INTO `sys_print_template` (`id`, `tenant_id`, `biz_type`, `name`, `layout_json`, `is_default`) VALUES
(15001, 1, 'CHANGE_NOTICE', '标准变更通知单', '{"title":"变更通知单","company":"","formNo":"","paper":"A4","sections":["effectivity","content","attachments","recipients","signatures"],"signatures":["编制","审核","批准","生产接收"],"footer":"本通知单由 PLM 系统打印，以系统内记录为准。"}', 1);
