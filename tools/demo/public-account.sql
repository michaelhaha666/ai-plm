-- 仅供独立 ai_plm_public_demo 库首次初始化。
-- 调用方先在同一连接将 @demo_password_hash 设置为该账号的 BCrypt 散列。
SET NAMES utf8mb4;
USE ai_plm_public_demo;
START TRANSACTION;

INSERT INTO sys_role (id, tenant_id, role_code, name)
VALUES (18101, 1, 'PUBLIC_DEMO', '共享演示用户');

INSERT INTO sys_user (id, tenant_id, username, password, display_name, org_id, clearance_level)
VALUES (18102, 1, 'aiplm-demo',
        CASE WHEN LEFT(@demo_password_hash, 4) IN ('$2a$', '$2b$', '$2y$')
                   AND CHAR_LENGTH(@demo_password_hash) = 60
             THEN @demo_password_hash ELSE NULL END,
        '共享演示用户', 11001, 'INTERNAL');

INSERT INTO sys_user_role (id, tenant_id, user_id, role_id)
VALUES (18103, 1, 18102, 18101);

-- READ + UPDATE + CHECKOUT + CHANGE_STATE + CREATE_REVISION + CREATE
INSERT INTO sys_acl_entry (id, tenant_id, target_type, target_id, grantee_type, grantee_id, perm_bits)
VALUES (18104, 1, 'CONTAINER', 0, 'ROLE', 18101, 219);

UPDATE sys_user SET enabled = 0
WHERE tenant_id = 1 AND id IN (12001, 12002, 12003)
  AND username IN ('admin', 'engineer', 'viewer');

COMMIT;
