package com.aiplm.plm.core.storage;

import com.aiplm.plm.common.exception.BizException;
import com.aiplm.plm.common.exception.ErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 存储实现的注册表：按 {@code vault_file.storage_type} 路由到对应介质。
 *
 * <p><b>为什么必须有这一层</b>：{@link StorageService} 的注释一直写着
 * "历史行继续指向历史介质，新行指向新介质，可以共存"。但在本类出现之前，
 * {@code VaultFileServiceImpl} 注入的是<b>单个</b> {@code StorageService} bean，
 * 而两个实现都带 {@code @ConditionalOnProperty} —— 同一时刻只有一个能注册。
 * 于是"共存"只是一句注释：从 local 切到 s3 之后，所有历史附件立刻变成
 * "文件内容缺失（元数据存在但存储路径下找不到）"，
 * 而库里 {@code storage_type} 明明是 LOCAL、文件也明明还在旧盘上。
 *
 * <p><b>路由规则</b>：
 * <ul>
 *   <li>写入 → {@link #primary()}（配置项 {@code plm.storage.type} 指向的实现）</li>
 *   <li>读取 → {@link #byType(String)}（行上的 {@code storage_type}；为空/未知才回落 primary）</li>
 * </ul>
 * 读取<b>不能</b>直接用 primary：那正是"迁移期间一半附件打不开"的成因。
 *
 * <p><b>新增存储实现的要求</b>：实现 {@link StorageService} + 注册为 bean，
 * 不要带 {@code @ConditionalOnProperty} —— 条件化会让历史介质随之消失。
 * 是否需要本地可写、是否有凭据，由实现自己在初始化时判断。
 */
@Slf4j
@Component
public class StorageRegistry {

    private final Map<String, StorageService> byType;
    private final StorageService primary;

    public StorageRegistry(List<StorageService> implementations,
                           @Value("${plm.storage.type:local}") String configuredType) {
        Map<String, StorageService> map = new LinkedHashMap<>();
        for (StorageService s : implementations) {
            StorageService prev = map.put(s.type().toUpperCase(Locale.ROOT), s);
            if (prev != null) {
                // 两个实现声明同一个 type() 是配置错误，不是"后覆盖前"。
                // 放过它会导致"线上写入介质和我们以为的不是同一个"。
                throw new IllegalStateException("存在两个 storage_type 相同的存储实现："
                        + s.type() + " → " + prev.getClass().getName() + " / " + s.getClass().getName());
            }
        }
        this.byType = Collections.unmodifiableMap(map);

        String want = (configuredType == null || configuredType.isBlank())
                ? "LOCAL" : configuredType.trim().toUpperCase(Locale.ROOT);
        StorageService p = map.get(want);
        if (p == null) {
            throw new IllegalStateException("plm.storage.type=" + configuredType
                    + " 没有对应的 StorageService 实现。已注册的介质：" + map.keySet()
                    + "。检查依赖是否引入、类是否被条件注解排除。");
        }
        this.primary = p;
        log.info("[storage] 注册表就绪：写入介质={}（{}），可用于读取历史文件的介质={}",
                p.type(), p.describeRoot(), map.keySet());
    }

    /** 写入介质（新文件都写到这里） */
    public StorageService primary() {
        return primary;
    }

    /**
     * 按行上的 {@code storage_type} 取实现。
     *
     * <p>为空时回落 primary：V1_10 之前的行可能没有写这一列（历史数据），
     * 那些文件肯定在本地盘上 —— 而 primary 在单机部署下就是 LOCAL，语义一致。
     */
    public StorageService byType(String storageType) {
        if (storageType == null || storageType.isBlank()) {
            return primary;
        }
        StorageService s = byType.get(storageType.trim().toUpperCase(Locale.ROOT));
        if (s == null) {
            throw BizException.of(ErrorCode.PARAM_INVALID,
                    "文件所在的存储介质「" + storageType + "」当前未启用，无法读取。"
                            + "已启用的介质：" + byType.keySet()
                            + "。请把对应实现加入部署包，或先把文件迁移到当前介质。");
        }
        return s;
    }

    public Set<String> types() {
        return byType.keySet();
    }
}
