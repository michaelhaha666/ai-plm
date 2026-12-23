-- Projects: work breakdown, dependencies, deliverables and time sheets.

CREATE TABLE `project` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `project_no` varchar(50) NOT NULL,
  `name` varchar(200) NOT NULL,
  `category` varchar(32) NOT NULL DEFAULT 'NEW_PRODUCT' COMMENT 'Dictionary PROJECT_CATEGORY',
  `state_code` varchar(16) NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT / ACTIVE / ON_HOLD / CLOSED / CANCELLED',
  `manager_id` bigint unsigned NOT NULL,
  `root_part_id` bigint unsigned DEFAULT NULL COMMENT 'Top part the project develops',
  `plan_start` date DEFAULT NULL,
  `plan_end` date DEFAULT NULL,
  `actual_start` date DEFAULT NULL,
  `actual_end` date DEFAULT NULL,
  `description` text,
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_project` (`tenant_id`,`project_no`,`deleted_at`),
  KEY `idx_project_state` (`tenant_id`,`state_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Project';

CREATE TABLE `project_member` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `project_id` bigint unsigned NOT NULL,
  `user_id` bigint unsigned NOT NULL,
  `member_role` varchar(50) DEFAULT NULL COMMENT 'Free text, e.g. mechanical design',
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_project_member` (`project_id`,`user_id`,`deleted_at`),
  KEY `idx_project_member_user` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Project team';

CREATE TABLE `project_task` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `project_id` bigint unsigned NOT NULL,
  `parent_id` bigint unsigned DEFAULT NULL COMMENT 'NULL = top level of the breakdown',
  `name` varchar(200) NOT NULL,
  `task_type` varchar(12) NOT NULL DEFAULT 'TASK' COMMENT 'PHASE / TASK / MILESTONE',
  `state_code` varchar(16) NOT NULL DEFAULT 'TODO' COMMENT 'TODO / DOING / DONE / CANCELLED; phases follow their children',
  `assignee_id` bigint unsigned DEFAULT NULL,
  `plan_start` date DEFAULT NULL,
  `plan_end` date DEFAULT NULL COMMENT 'Last working day, inclusive',
  `actual_start` date DEFAULT NULL,
  `actual_end` date DEFAULT NULL,
  `plan_hours` decimal(10,2) NOT NULL DEFAULT '0.00',
  `progress` int NOT NULL DEFAULT '0' COMMENT 'Percent, 0 to 100',
  `sort_order` int NOT NULL DEFAULT '0',
  `description` varchar(2000) DEFAULT NULL,
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  KEY `idx_project_task` (`project_id`,`parent_id`,`sort_order`),
  KEY `idx_project_task_user` (`assignee_id`,`state_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Work breakdown of a project';

CREATE TABLE `project_task_dep` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `project_id` bigint unsigned NOT NULL,
  `predecessor_id` bigint unsigned NOT NULL COMMENT 'Has to be finished first',
  `successor_id` bigint unsigned NOT NULL,
  `lag_days` int NOT NULL DEFAULT '0' COMMENT 'Days between the end of the first and the start of the second',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_project_task_dep` (`predecessor_id`,`successor_id`),
  KEY `idx_project_task_dep` (`project_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Finish-to-start dependency between tasks';

CREATE TABLE `project_deliverable` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `project_id` bigint unsigned NOT NULL,
  `task_id` bigint unsigned DEFAULT NULL COMMENT 'Task that has to deliver it',
  `name` varchar(200) NOT NULL,
  `required` tinyint(1) NOT NULL DEFAULT '1' COMMENT 'The task or project cannot be closed without it',
  `target_type` varchar(8) DEFAULT NULL COMMENT 'DOC or PART',
  `target_id` bigint unsigned DEFAULT NULL,
  `state_code` varchar(16) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING / SUBMITTED / APPROVED / REJECTED',
  `submitted_by` bigint unsigned DEFAULT NULL,
  `submitted_at` datetime(3) DEFAULT NULL,
  `reviewed_by` bigint unsigned DEFAULT NULL,
  `reviewed_at` datetime(3) DEFAULT NULL,
  `review_comment` varchar(1000) DEFAULT NULL,
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  KEY `idx_project_deliverable` (`project_id`,`task_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Deliverable of a project and its review';

CREATE TABLE `project_timesheet` (
  `id` bigint unsigned NOT NULL,
  `tenant_id` bigint unsigned NOT NULL,
  `project_id` bigint unsigned NOT NULL,
  `task_id` bigint unsigned NOT NULL,
  `user_id` bigint unsigned NOT NULL COMMENT 'Who did the work',
  `work_date` date NOT NULL,
  `hours` decimal(5,2) NOT NULL,
  `note` varchar(500) DEFAULT NULL,
  `state_code` varchar(16) NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT / SUBMITTED / APPROVED / REJECTED',
  `reviewed_by` bigint unsigned DEFAULT NULL,
  `reviewed_at` datetime(3) DEFAULT NULL,
  `review_comment` varchar(500) DEFAULT NULL,
  `deleted_at` bigint unsigned NOT NULL DEFAULT '0',
  `created_by` bigint unsigned DEFAULT NULL,
  `created_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_by` bigint unsigned DEFAULT NULL,
  `updated_at` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_timesheet` (`task_id`,`user_id`,`work_date`,`deleted_at`),
  KEY `idx_timesheet_user` (`user_id`,`work_date`),
  KEY `idx_timesheet_project` (`project_id`,`state_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Hours booked on a project task';

INSERT INTO `md_dict` (`id`, `tenant_id`, `dict_type`, `dict_code`, `dict_label`, `sort_order`, `enabled`, `is_system`) VALUES
(15401, 1, 'PROJECT_CATEGORY', 'NEW_PRODUCT', '新产品开发', 10, 1, 0),
(15402, 1, 'PROJECT_CATEGORY', 'IMPROVEMENT', '产品改进', 20, 1, 0),
(15403, 1, 'PROJECT_CATEGORY', 'CUSTOM_ORDER', '按单设计', 30, 1, 0),
(15404, 1, 'PROJECT_CATEGORY', 'RESEARCH', '预研', 40, 1, 0);

INSERT INTO `md_number_rule` (`id`, `tenant_id`, `rule_code`, `name`, `applicable_type`, `enabled`) VALUES
(9114, 1, 'PROJECT_NO', '项目编号（PRJ + yyyy + 4 位流水）', 'PROJECT', 1);
INSERT INTO `md_number_segment` (`id`, `rule_id`, `sort_order`, `segment_type`, `fixed_value`, `date_format`, `serial_length`, `serial_start`, `current_value`, `reset_policy`, `reset_key`, `description`) VALUES
(9180, 9114, 10, 'CONST', 'PRJ-', NULL, NULL, 1, 0, 'NEVER', NULL, '固定前缀'),
(9181, 9114, 20, 'YEAR', NULL, 'yyyy', NULL, 1, 0, 'NEVER', NULL, '年份'),
(9182, 9114, 30, 'SERIAL', NULL, NULL, 4, 1, 0, 'YEARLY', NULL, '4 位流水，按年重置');

UPDATE `sys_capability` SET `maturity` = 'GA', `enabled` = 1, `blocked_by` = NULL, `name` = '项目管理',
       `description` = '项目立项、工作分解、计划与依赖、输出物评审、工时填报与审批'
 WHERE `cap_code` = 'PROJECT_REF' AND `deleted_at` = 0;
