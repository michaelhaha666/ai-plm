-- ============================================================================
--  AI_PLM 演示数据（demo seed）  ·  非迁移文件
-- ----------------------------------------------------------------------------
--  用途：让刚 clone 下来的环境**立刻有东西可看可改**，而不是满屏空白列表。
--        它刻意**不参与 Flyway 迁移链** —— 客户环境不该出现假数据。
--
--  用法：双击仓库根目录的 `seed-demo.cmd`，或见本目录 README.md
--
--  【幂等】固定 id 区间 900000~900999，先删后插，重复执行结果完全一致。
--          该区间远离雪花 ID（约 2.1e18）与既有种子（1001~14003），不会互撞。
--
--  【只造"真相层"】part / part_revision / part_iteration / bom_structure / bom_line。
--  刻意**不造** bom_closure 与 bom_snapshot —— 它们是派生数据，只在「发布」时
--  由后端重建（docs/12 决策 8）。在这里手工造一份，等于制造第二个真相来源：
--  一旦代码里的重建规则变了，这份数据不会跟着变，而且**不报错**，只会给出错的
--  反查结果。想体验闭包反查（where-used），在界面上把 DEMO-1000 发布一次即可。
--
--  【数据规模】13 个零件 · 5 棵 BOM 结构 · 11 行 BOM，覆盖三个演示场景：
--    · DEMO-1000 减速机总成  3 层结构，子件均已发布 —— 用来跑通展开、导出、发布
--    · DEMO-2000 泵组总成    未发布，引用了 DEMO-1220 轴承
--                            —— 演示「有人用但没发布」这种"没有"
--    · DEMO-3000 备件-联轴器 没人引用 —— 演示「真没人用」这种"没有"
--    轴承 DEMO-1220 同时被上面两棵树引用，是区分这两种"没有"的对照件。
--
--  【前置】V1_5（三个内置账号与容器级 ACL）已应用。登录用 admin / Abcd@1234。
-- ============================================================================

SET NAMES utf8mb4;

-- ★ 整份脚本放在一个事务里：mysql 客户端是"逐句自动提交"的，
--   中途撞唯一键（见下面第 0 段）会留下**删了一半、插了一半**的库 ——
--   看起来像"演示数据坏了"，实际是脚本没跑完。放事务里 ⇒ 要么全新，要么还是上一轮。
START TRANSACTION;

-- ----------------------------------------------------------------------------
-- 0. 清掉上一轮的 demo 数据（幂等）。先子后父；无物理外键，顺序只为可读。
--
--    ★ 2026-11-08：只按 id 区间删是不够的。客户/验收脚本只要在界面上给 DEMO-1000
--      升过一次版，新版本就是**雪花 id**（不在 900100~900199 里），它带着
--      `uk_pr_latest (latest_guard, view_code)` 占住 (DEMO-1000, DESIGN)，
--      重跑本脚本就撞 1062 Duplicate entry '900001-DESIGN' ——
--      而"先删后插、可重复执行"是本文件头的承诺（docs/20 坑 159）。
--      所以先按 **part_id 区间**把产品自己造出来的行（升版、迭代、结构、行、闭包、快照）
--      一并清掉，再走原来的 id 区间清理。
-- ----------------------------------------------------------------------------
DELETE c FROM bom_closure  c JOIN bom_structure s ON s.id = c.structure_id
  JOIN part_revision r ON r.id = s.parent_part_revision_id
  WHERE r.part_id BETWEEN 900000 AND 900099;
DELETE n FROM bom_snapshot n JOIN bom_structure s ON s.id = n.structure_id
  JOIN part_revision r ON r.id = s.parent_part_revision_id
  WHERE r.part_id BETWEEN 900000 AND 900099;
DELETE l FROM bom_line     l JOIN bom_structure s ON s.id = l.structure_id
  JOIN part_revision r ON r.id = s.parent_part_revision_id
  WHERE r.part_id BETWEEN 900000 AND 900099;
DELETE s FROM bom_structure s JOIN part_revision r ON r.id = s.parent_part_revision_id
  WHERE r.part_id BETWEEN 900000 AND 900099;
DELETE i FROM part_iteration i JOIN part_revision r ON r.id = i.part_revision_id
  WHERE r.part_id BETWEEN 900000 AND 900099;
-- 关键一步：**按 part_id** 删版本本身。漏了这一句，产品升版造出来的 B/C 版（雪花 id）
-- 就会带着 uk_pr_latest 留在库里，重跑必然 1062。
DELETE FROM part_revision WHERE part_id BETWEEN 900000 AND 900099;

DELETE FROM bom_closure    WHERE structure_id BETWEEN 900300 AND 900399;
DELETE FROM bom_snapshot   WHERE structure_id BETWEEN 900300 AND 900399;
DELETE FROM bom_line       WHERE structure_id BETWEEN 900300 AND 900399;
DELETE FROM bom_structure  WHERE id           BETWEEN 900300 AND 900399;
DELETE FROM part_iteration WHERE id           BETWEEN 900200 AND 900299;
DELETE FROM part_revision  WHERE id           BETWEEN 900100 AND 900199;
DELETE FROM part           WHERE id           BETWEEN 900000 AND 900099;

-- ----------------------------------------------------------------------------
-- 1. 零件（三层版本的「第一层」：物料主对象）
--    type_id 取自 md_type_definition：2001 PART · 2011 机械件 · 2013 标准件 · 2014 原材料
-- ----------------------------------------------------------------------------
INSERT INTO part (id, tenant_id, part_number, name, type_id, part_category, source_type, unit,
                  description, created_by)
VALUES
    (900001, 1, 'DEMO-1000', '减速机总成',        2001, 'PRODUCT',      'MAKE', 'PCS', '演示用三层产品结构，已发布的根件', 12001),
    (900002, 1, 'DEMO-1100', '箱体总成',          2011, 'ASSEMBLY',     'MAKE', 'PCS', NULL, 12001),
    (900003, 1, 'DEMO-1110', '箱体',              2011, 'PART',         'MAKE', 'PCS', NULL, 12001),
    (900004, 1, 'DEMO-1111', '箱体毛坯',          2014, 'RAW_MATERIAL', 'BUY',  'KG',  '最底层，无下级 BOM', 12001),
    (900005, 1, 'DEMO-1112', '密封垫',            2013, 'PART',         'BUY',  'PCS', NULL, 12001),
    (900006, 1, 'DEMO-1120', '端盖',              2011, 'PART',         'MAKE', 'PCS', NULL, 12001),
    (900007, 1, 'DEMO-1200', '传动组件',          2011, 'ASSEMBLY',     'MAKE', 'PCS', NULL, 12001),
    (900008, 1, 'DEMO-1210', '齿轮轴',            2011, 'PART',         'MAKE', 'PCS', NULL, 12001),
    (900009, 1, 'DEMO-1220', '深沟球轴承 6206',   2013, 'PART',         'BUY',  'PCS', '被 DEMO-1000 与 DEMO-2000 同时引用，用于演示两种"没有"', 12001),
    (900010, 1, 'DEMO-1300', '六角螺栓 M12x40',   2013, 'PART',         'BUY',  'PCS', NULL, 12001),
    (900011, 1, 'DEMO-2000', '泵组总成',          2001, 'PRODUCT',      'MAKE', 'PCS', '演示用未发布 BOM，引用了 DEMO-1220', 12001),
    (900012, 1, 'DEMO-2100', '泵体',              2011, 'COMPONENT',    'MAKE', 'PCS', NULL, 12001),
    (900013, 1, 'DEMO-3000', '备件-联轴器',       2011, 'PART',         'BUY',  'PCS', '演示用孤立件：没有任何 BOM 引用它', 12001);

-- ----------------------------------------------------------------------------
-- 2. 大版本（第二层）。每个件一个 A 版，原生视图 DESIGN。
--    减速机那棵树的件全部 RELEASED（发布时不会出现"子件未发布"提示）；
--    泵组那棵树的件是 INWORK，用来演示两棵树的状态差异。
-- ----------------------------------------------------------------------------
INSERT INTO part_revision (id, tenant_id, part_id, revision, view_code, lifecycle_template_id,
                           state_code, latest, released_at, released_by, description, created_by)
VALUES
    (900101, 1, 900001, 'A', 'DESIGN', 3001, 'RELEASED', 1, '2026-10-01 09:00:00.000', 12001, '首版', 12001),
    (900102, 1, 900002, 'A', 'DESIGN', 3001, 'RELEASED', 1, '2026-10-01 09:00:00.000', 12001, '首版', 12001),
    (900103, 1, 900003, 'A', 'DESIGN', 3001, 'RELEASED', 1, '2026-10-01 09:00:00.000', 12001, '首版', 12001),
    (900104, 1, 900004, 'A', 'DESIGN', 3001, 'RELEASED', 1, '2026-10-01 09:00:00.000', 12001, '首版', 12001),
    (900105, 1, 900005, 'A', 'DESIGN', 3001, 'RELEASED', 1, '2026-10-01 09:00:00.000', 12001, '首版', 12001),
    (900106, 1, 900006, 'A', 'DESIGN', 3001, 'RELEASED', 1, '2026-10-01 09:00:00.000', 12001, '首版', 12001),
    (900107, 1, 900007, 'A', 'DESIGN', 3001, 'RELEASED', 1, '2026-10-01 09:00:00.000', 12001, '首版', 12001),
    (900108, 1, 900008, 'A', 'DESIGN', 3001, 'RELEASED', 1, '2026-10-01 09:00:00.000', 12001, '首版', 12001),
    (900109, 1, 900009, 'A', 'DESIGN', 3001, 'RELEASED', 1, '2026-10-01 09:00:00.000', 12001, '首版', 12001),
    (900110, 1, 900010, 'A', 'DESIGN', 3001, 'RELEASED', 1, '2026-10-01 09:00:00.000', 12001, '首版', 12001),
    (900111, 1, 900011, 'A', 'DESIGN', 3001, 'INWORK',   1, NULL,                      NULL, '草稿', 12001),
    (900112, 1, 900012, 'A', 'DESIGN', 3001, 'INWORK',   1, NULL,                      NULL, '草稿', 12001),
    (900113, 1, 900013, 'A', 'DESIGN', 3001, 'INWORK',   1, NULL,                      NULL, '草稿', 12001);

-- ----------------------------------------------------------------------------
-- 3. 小版本（第三层）。每个大版本一个 A.1。
-- ----------------------------------------------------------------------------
INSERT INTO part_iteration (id, tenant_id, part_revision_id, iteration, display_version, latest, created_by)
VALUES
    (900201, 1, 900101, 1, 'A.1', 1, 12001),
    (900202, 1, 900102, 1, 'A.1', 1, 12001),
    (900203, 1, 900103, 1, 'A.1', 1, 12001),
    (900204, 1, 900104, 1, 'A.1', 1, 12001),
    (900205, 1, 900105, 1, 'A.1', 1, 12001),
    (900206, 1, 900106, 1, 'A.1', 1, 12001),
    (900207, 1, 900107, 1, 'A.1', 1, 12001),
    (900208, 1, 900108, 1, 'A.1', 1, 12001),
    (900209, 1, 900109, 1, 'A.1', 1, 12001),
    (900210, 1, 900110, 1, 'A.1', 1, 12001),
    (900211, 1, 900111, 1, 'A.1', 1, 12001),
    (900212, 1, 900112, 1, 'A.1', 1, 12001),
    (900213, 1, 900113, 1, 'A.1', 1, 12001);

-- ----------------------------------------------------------------------------
-- 4. BOM 结构头。**每层都要有自己的结构头** ——
--    展开时后端靠 (父件大版本, 视图) 跳到下一层（BomWalkSupport.findStructureIds），
--    所以「箱体总成」自己也得有一条 bom_structure，否则箱体下面那两层看不见。
--
--    node_count / max_depth 是展示用的计数（树的真值靠实时 walk，不读这里）；
--    发布时会由后端重算覆盖。这里先填上正确的值，好让列表页不是"0 节点 / 0 层"。
-- ----------------------------------------------------------------------------
INSERT INTO bom_structure (id, tenant_id, parent_part_revision_id, view_code, state_code, source,
                           node_count, max_depth, created_by)
VALUES
    (900301, 1, 900101, 'DESIGN', 'INWORK', 'MANUAL', 9, 3, 12001),  -- 减速机总成：3 层 9 节点
    (900302, 1, 900102, 'DESIGN', 'INWORK', 'MANUAL', 4, 2, 12001),  -- 箱体总成：2 层 4 节点
    (900303, 1, 900103, 'DESIGN', 'INWORK', 'MANUAL', 2, 1, 12001),  -- 箱体：1 层 2 节点
    (900304, 1, 900107, 'DESIGN', 'INWORK', 'MANUAL', 2, 1, 12001),  -- 传动组件：1 层 2 节点
    (900305, 1, 900111, 'DESIGN', 'INWORK', 'MANUAL', 2, 1, 12001);  -- 泵组总成：1 层 2 节点

-- ----------------------------------------------------------------------------
-- 5. BOM 行。child_revision_id 显式锁定到 A 版 —— 不写的话后端会按
--    "原生视图下 latest=1 的大版本"解析（BomWalkSupport.resolveLatestRevisionIds），
--    对 demo 来说显式更可控。
--
--    行号规则：每层从 10 起、步长 10，是为了将来插行不用重排。
-- ----------------------------------------------------------------------------
INSERT INTO bom_line (id, tenant_id, structure_id, line_number, child_part_id, child_revision_id,
                      quantity, unit, sort_order, optional, phantom, created_by)
VALUES
    -- 减速机总成 DEMO-1000：3 个直接子件
    (900401, 1, 900301, '10', 900002, 900102, 1.000000, 'PCS', 10, 0, 0, 12001),  -- 箱体总成
    (900402, 1, 900301, '20', 900007, 900107, 1.000000, 'PCS', 20, 0, 0, 12001),  -- 传动组件
    (900403, 1, 900301, '30', 900010, 900110, 8.000000, 'PCS', 30, 0, 0, 12001),  -- 六角螺栓
    -- 箱体总成 DEMO-1100：2 个直接子件
    (900404, 1, 900302, '10', 900003, 900103, 1.000000, 'PCS', 10, 0, 0, 12001),  -- 箱体
    (900405, 1, 900302, '20', 900006, 900106, 2.000000, 'PCS', 20, 0, 0, 12001),  -- 端盖
    -- 箱体 DEMO-1110：2 个直接子件（第 3 层）
    (900406, 1, 900303, '10', 900004, 900104, 3.500000, 'KG',  10, 0, 0, 12001),  -- 箱体毛坯
    (900407, 1, 900303, '20', 900005, 900105, 1.000000, 'PCS', 20, 0, 0, 12001),  -- 密封垫
    -- 传动组件 DEMO-1200：2 个直接子件
    (900408, 1, 900304, '10', 900008, 900108, 1.000000, 'PCS', 10, 0, 0, 12001),  -- 齿轮轴
    (900409, 1, 900304, '20', 900009, 900109, 2.000000, 'PCS', 20, 0, 0, 12001),  -- 深沟球轴承
    -- 泵组总成 DEMO-2000：2 个直接子件（其中轴承与上面那棵共用）
    (900410, 1, 900305, '10', 900009, 900109, 2.000000, 'PCS', 10, 0, 0, 12001),  -- 深沟球轴承（复用）
    (900411, 1, 900305, '20', 900012, 900112, 1.000000, 'PCS', 20, 0, 0, 12001);  -- 泵体

-- ============================================================================
-- 注入结果自检（跑完直接看这几行对不对）
--   零件 13 · 大版本 13 · 小版本 13 · 结构 5 · BOM 行 11
--   树 DEMO-1000 实时展开应为 9 节点 / 3 层
-- ============================================================================
COMMIT;
SELECT 'part' AS tbl, COUNT(*) AS rows_written FROM part          WHERE id BETWEEN 900000 AND 900099
UNION ALL SELECT 'part_revision', COUNT(*) FROM part_revision     WHERE id BETWEEN 900100 AND 900199
UNION ALL SELECT 'part_iteration',COUNT(*) FROM part_iteration    WHERE id BETWEEN 900200 AND 900299
UNION ALL SELECT 'bom_structure', COUNT(*) FROM bom_structure     WHERE id BETWEEN 900300 AND 900399
UNION ALL SELECT 'bom_line',      COUNT(*) FROM bom_line          WHERE id BETWEEN 900400 AND 900499
UNION ALL SELECT 'bom_closure',   COUNT(*) FROM bom_closure       WHERE structure_id BETWEEN 900300 AND 900399;
