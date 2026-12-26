-- Variant configuration: variables, line conditions, constraints and the instance BOMs made from them.
-- config_item exists since the baseline; root_part_id is the part whose BOM contains every variant.

CREATE TABLE `config_variable` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `config_item_id` bigint unsigned NOT NULL COMMENT 'config_item.id',
  `var_code` varchar(50) NOT NULL COMMENT 'Name used in conditions, e.g. VOLTAGE',
  `name` varchar(100) NOT NULL,
  `value_type` varchar(8) NOT NULL DEFAULT 'ENUM' COMMENT 'ENUM / NUMBER / BOOL',
  `options_json` json DEFAULT NULL COMMENT 'ENUM: [{"value":"380","label":"380 V"}]; NUMBER: {"min":0,"max":10}',
  `default_value` varchar(100) DEFAULT NULL,
  `required` tinyint(1) NOT NULL DEFAULT '1',
  `sort_order` int NOT NULL DEFAULT '0',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_config_variable` (`config_item_id`,`var_code`,`deleted_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Variable of a configurable product';

CREATE TABLE `config_rule` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `config_item_id` bigint unsigned NOT NULL,
  `rule_type` varchar(12) NOT NULL COMMENT 'LINE = when a BOM line is used, QUANTITY = how many, CONSTRAINT = what a selection has to satisfy',
  `parent_part_id` bigint unsigned DEFAULT NULL COMMENT 'LINE and QUANTITY: the line is found by parent, child and number, because a new BOM revision has new line ids',
  `child_part_id` bigint unsigned DEFAULT NULL,
  `line_number` varchar(20) DEFAULT NULL,
  `expression` varchar(1000) NOT NULL COMMENT 'e.g. VOLTAGE == "380" && POWER >= 5',
  `message` varchar(300) DEFAULT NULL COMMENT 'Shown when a constraint is violated',
  `sort_order` int NOT NULL DEFAULT '0',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  KEY `idx_config_rule` (`config_item_id`,`rule_type`),
  KEY `idx_config_rule_line` (`parent_part_id`,`child_part_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Condition on a BOM line, or constraint on a selection';

CREATE TABLE `config_instance` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `config_item_id` bigint unsigned NOT NULL,
  `instance_no` varchar(50) NOT NULL,
  `name` varchar(200) DEFAULT NULL COMMENT 'Order or customer the configuration is for',
  `selection_json` json NOT NULL COMMENT 'Chosen value of each variable',
  `structure_id` bigint unsigned NOT NULL COMMENT 'BOM the instance was made from',
  `tree_json` json NOT NULL COMMENT 'Resulting BOM, frozen when the instance was made',
  `node_count` int NOT NULL DEFAULT '0',
  `effective_date` date DEFAULT NULL,
  `serial_no` varchar(50) DEFAULT NULL,
  `remark` varchar(500) DEFAULT NULL,
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_config_instance` (`tenant_id`,`instance_no`,`deleted_at`),
  KEY `idx_config_instance_item` (`config_item_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Configured product with its BOM';

INSERT INTO `md_number_rule` (`id`, `tenant_id`, `rule_code`, `name`, `applicable_type`, `enabled`) VALUES
(9115, 1, 'CONFIG_INSTANCE_NO', '选配实例编号（CFG + yyyy + 6 位流水）', 'BOM', 1);
INSERT INTO `md_number_segment` (`id`, `rule_id`, `sort_order`, `segment_type`, `fixed_value`, `date_format`, `serial_length`, `serial_start`, `current_value`, `reset_policy`, `reset_key`, `description`) VALUES
(9183, 9115, 10, 'CONST', 'CFG-', NULL, NULL, 1, 0, 'NEVER', NULL, '固定前缀'),
(9184, 9115, 20, 'YEAR', NULL, 'yyyy', NULL, 1, 0, 'NEVER', NULL, '年份'),
(9185, 9115, 30, 'SERIAL', NULL, NULL, 6, 1, 0, 'YEARLY', NULL, '6 位流水，按年重置');

UPDATE `sys_capability` SET `maturity` = 'GA', `enabled` = 1, `blocked_by` = NULL,
       `description` = '变量与取值、BOM 行条件与数量规则、约束校验、选配生成实例 BOM'
 WHERE `cap_code` = 'BOM_CONFIGURATOR' AND `deleted_at` = 0;
