package com.faber.core.config.redis;

import com.faber.core.context.BaseContextHandler;
import com.faber.core.context.TenantContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.redisson.Redisson;
import org.redisson.config.Config;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "FA_TEST_REDIS_URL", matches = ".+")
class FaRedisCacheTest {
    @Test
    void expiresAndInvalidatesOnlyAfterSuccessfulCompletion() {
        Config config = new Config();
        config.useSingleServer().setAddress(System.getenv("FA_TEST_REDIS_URL"))
                .setPassword(System.getenv("FA_TEST_REDIS_PASSWORD")).setConnectionMinimumIdleSize(1);
        var client = Redisson.create(config);
        var caches = new FaRedisCache(client, "fa-test:" + UUID.randomUUID());
        TenantContext.setTenantId("one");
        String region = caches.region("items", true);
        try {
            var queries = FaCacheAspectTest.proxy(caches);
            assertEquals(1, queries.read(1, "a"));
            assertEquals(1, queries.read(1, "a"));
            queries.remove(1);
            assertEquals(2, queries.read(1, "a"));
            assertThrows(IllegalArgumentException.class, () -> queries.remove(-1));
            TransactionSynchronizationManager.initSynchronization();
            queries.remove(1);
            queries.remove(1);
            assertThat(TransactionSynchronizationManager.getSynchronizations()).hasSize(1);
            assertEquals(2, queries.read(1, "a"));
            TransactionSynchronizationManager.clearSynchronization();
            assertEquals(2, queries.read(1, "a"));

            TransactionSynchronizationManager.initSynchronization();
            queries.clear();
            assertEquals(2, queries.read(1, "a"));
            TransactionSynchronizationManager.getSynchronizations().forEach(sync -> sync.afterCommit());
            TransactionSynchronizationManager.clearSynchronization();
            assertEquals(3, queries.read(1, "a"));
            var cache = caches.cache(region, 1);
            cache.put("ttl", "test");
            assertNotNull(cache.get("ttl"));
            await().atMost(Duration.ofSeconds(5)).until(() -> cache.get("ttl") == null);
        } finally {
            TransactionSynchronizationManager.clear();
            BaseContextHandler.remove();
            client.getMapCache(region).delete();
            client.shutdown();
        }
    }
}
