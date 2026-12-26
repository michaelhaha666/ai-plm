package com.aiplm.plm.core.service;

import com.aiplm.plm.common.constant.TenantContext;
import com.aiplm.plm.common.constant.UserContext;
import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import com.aiplm.plm.common.model.BaseAuditEntity;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.TableFieldInfo;
import com.baomidou.mybatisplus.core.metadata.TableInfo;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.util.StringUtils;

import java.util.Set;

/** What every table with tenant, soft deletion and audit columns has in common. */
final class Records {

    /** Columns that an edit never changes */
    private static final Set<String> FIXED = Set.of("tenant_id", "deleted_at", "created_by", "created_at", "updated_at");

    private Records() {
    }

    /** The row, if it belongs to the tenant and is not deleted. */
    static <T extends BaseAuditEntity> T require(BaseMapper<T> mapper, Long id, String what) {
        T row = id == null ? null : mapper.selectOne(new QueryWrapper<T>().eq("id", id)
                .eq("tenant_id", TenantContext.get()).eq("deleted_at", 0));
        if (row == null) {
            throw BizException.of(ErrorCode.NOT_FOUND, what + "不存在或已删除：" + id);
        }
        return row;
    }

    /** @param duplicate message when a unique key is violated */
    static <T extends BaseAuditEntity> void insert(BaseMapper<T> mapper, T row, String duplicate) {
        row.setTenantId(TenantContext.get());
        row.setDeletedAt(0L);
        row.setCreatedBy(UserContext.get());
        row.setUpdatedBy(UserContext.get());
        try {
            mapper.insert(row);
        } catch (DuplicateKeyException e) {
            throw BizException.of(ErrorCode.CONFLICT, duplicate);
        }
    }

    /**
     * Writes all fields of the row, including the empty ones. {@code updateById} leaves out nulls, so a
     * field that was cleared in a form would keep its old value.
     */
    static <T extends BaseAuditEntity> void update(BaseMapper<T> mapper, T row, String duplicate) {
        row.setUpdatedBy(UserContext.get());
        TableInfo table = TableInfoHelper.getTableInfo(row.getClass());
        UpdateWrapper<T> w = new UpdateWrapper<>();
        for (TableFieldInfo f : table.getFieldList()) {
            if (!FIXED.contains(f.getColumn())) {
                w.set(f.getColumn(), table.getPropertyValue(row, f.getProperty()));
            }
        }
        try {
            mapper.update(null, w.eq("id", row.getId()).eq("deleted_at", 0));
        } catch (DuplicateKeyException e) {
            throw BizException.of(ErrorCode.CONFLICT, duplicate);
        }
    }

    static <T extends BaseAuditEntity> void delete(BaseMapper<T> mapper, Long id) {
        mapper.update(null, new UpdateWrapper<T>().set("deleted_at", System.currentTimeMillis())
                .set("updated_by", UserContext.get()).eq("id", id).eq("deleted_at", 0));
    }

    static String text(String value, String label, int max, boolean required) {
        String s = StringUtils.hasText(value) ? value.trim() : null;
        if (s == null && required) {
            throw bad(label + "必填");
        }
        if (s != null && s.length() > max) {
            throw bad(label + "最多 " + max + " 字");
        }
        return s;
    }

    static String oneOf(String value, Set<String> allowed, String label) {
        if (value == null || !allowed.contains(value)) {
            throw bad(label + "不合法：" + value);
        }
        return value;
    }

    /** For links that people will click: only web addresses, so that no script can hide in them. */
    static String url(String value, String label) {
        String s = text(value, label, 1000, false);
        if (s != null && !s.matches("(?i)https?://.+")) {
            throw bad(label + "必须以 http:// 或 https:// 开头");
        }
        return s;
    }

    static BizException bad(String message) {
        return BizException.of(ErrorCode.PARAM_INVALID, message);
    }

    /** After a conditional state change: no row means that someone else was faster. */
    static void changed(int affectedRows) {
        if (affectedRows == 0) {
            throw BizException.of(ErrorCode.CONFLICT, "状态刚被别人改过，请刷新后再试");
        }
    }
}
