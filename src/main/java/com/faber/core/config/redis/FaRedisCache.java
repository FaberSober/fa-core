package com.faber.core.config.redis;

import com.faber.core.context.TenantContext;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RedissonClient;
import org.redisson.spring.cache.CacheConfig;
import org.redisson.spring.cache.RedissonCache;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.Cache;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.Assert;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

@Slf4j
@Component
public class FaRedisCache {
    private final RedissonClient redisson;
    private final String prefix;

    public FaRedisCache(RedissonClient redisson, @Value("${spring.data.redis.prefix}") String prefix) {
        this.redisson = redisson;
        this.prefix = prefix + ":cache:";
    }

    public String region(String name, boolean tenant) {
        Assert.hasText(name, "缓存区域名称不能为空");
        if (!tenant) return prefix + "global:" + name;
        String tenantId = TenantContext.requireTenantId();
        return prefix + "tenant:" + tenantId.length() + ":" + tenantId + ":" + name;
    }

    public Cache cache(String region, int seconds) {
        return new RedissonCache(redisson.getMapCache(region), new CacheConfig(seconds * 1000L, 0), false);
    }

    public CacheGuard guard(String region) {
        return new CacheGuard(redisson, region);
    }

    public void evict(String region, Set<String> keys) {
        if (keys.isEmpty()) return;
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            invalidate(region, keys);
            return;
        }
        pending().keys.computeIfAbsent(region, k -> new HashSet<>()).addAll(keys);
    }

    public void clear(String region) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            invalidate(region, Set.of());
            return;
        }
        pending().regions.add(region);
    }

    private Pending pending() {
        for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
            if (sync instanceof Pending pending) return pending;
        }
        Pending pending = new Pending();
        TransactionSynchronizationManager.registerSynchronization(pending);
        return pending;
    }

    private class Pending implements TransactionSynchronization {
        private final Map<String, Set<String>> keys = new HashMap<>();
        private final Set<String> regions = new HashSet<>();

        @Override
        public void afterCommit() {
            regions.forEach(region -> invalidate(region, Set.of()));
            keys.forEach((region, ids) -> {
                if (!regions.contains(region)) invalidate(region, ids);
            });
        }
    }

    private void invalidate(String region, Set<String> keys) {
        try {
            var map = redisson.getMapCache(region);
            if (keys.isEmpty()) map.clear();
            else map.fastRemove(keys.toArray());
        } catch (RuntimeException e) {
            log.error("缓存失效失败，区域 {}", region, e);
        }
    }
}
