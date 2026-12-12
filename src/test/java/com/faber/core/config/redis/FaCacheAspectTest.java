package com.faber.core.config.redis;

import com.faber.core.config.redis.annotation.FaCacheEvict;
import com.faber.core.config.redis.annotation.FaCacheable;
import com.faber.core.config.redis.aspect.FaCacheAspect;
import com.faber.core.context.BaseContextHandler;
import com.faber.core.context.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.cache.Cache;
import org.springframework.cache.concurrent.ConcurrentMapCache;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class FaCacheAspectTest {
    static class Queries {
        int calls;

        @FaCacheable(name = "items", key = "#id + ':' + #code", expire = 60, condition = "#id > 0")
        public int read(int id, String code) {
            return ++calls;
        }

        @FaCacheEvict(name = "items", key = "#p0 + ':a'")
        public void remove(int id) {
            if (id < 0) throw new IllegalArgumentException();
        }

        @FaCacheEvict(name = "items", allEntries = true)
        public void clear() {
        }
    }

    static Queries proxy(FaRedisCache caches) {
        var proxy = new AspectJProxyFactory(new Queries());
        proxy.addAspect(new FaCacheAspect(caches));
        return proxy.getProxy();
    }

    @AfterEach
    void reset() {
        BaseContextHandler.remove();
        TransactionSynchronizationManager.clear();
    }

    @Test
    void isolatesTenantsAndBypassesTransactionsAndFailedReads() {
        Map<String, Cache> stores = new HashMap<>();
        Queries queries = proxy(new FaRedisCache(mock(RedissonClient.class), "test") {
            @Override
            public Cache cache(String region, int seconds) {
                if (region.contains(":offline:")) throw new IllegalStateException("offline");
                return stores.computeIfAbsent(region, ConcurrentMapCache::new);
            }
        });
        assertThrows(RuntimeException.class, () -> queries.read(1, "a"));
        TenantContext.setTenantId("one");
        assertEquals(1, queries.read(1, "a"));
        assertEquals(1, queries.read(1, "a"));
        assertEquals(2, queries.read(1, "b"));
        assertEquals(3, queries.read(0, "a"));
        assertEquals(4, queries.read(0, "a"));
        TransactionSynchronizationManager.setActualTransactionActive(true);
        assertEquals(5, queries.read(1, "a"));
        TransactionSynchronizationManager.setActualTransactionActive(false);
        TenantContext.setTenantId("two");
        assertEquals(6, queries.read(1, "a"));
        TenantContext.setTenantId("offline");
        assertEquals(7, queries.read(1, "a"));
    }
}
