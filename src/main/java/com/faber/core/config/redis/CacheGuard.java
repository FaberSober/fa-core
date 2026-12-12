package com.faber.core.config.redis;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Set;
import java.util.concurrent.TimeUnit;

/** 同区域不同主键可以并行加载。条件更新可能影响任意主键，写锁覆盖整个区域。 */
@Slf4j
@RequiredArgsConstructor
public final class CacheGuard implements AutoCloseable, TransactionSynchronization {
    private final RedissonClient redis;
    private final String region;
    private RLock held;
    private RLock loader;
    private boolean deferred;
    private boolean cleared;

    public boolean beforeLoad(String key) {
        RLock read = redis.getReadWriteLock(region + ":gate").readLock();
        if (!read.tryLock()) return false;
        held = read;
        RLock lock = redis.getLock(region + ":load:" + key);
        if (!acquire(lock)) return false;
        loader = lock;
        return true;
    }

    public boolean canPublish() {
        try {
            return held.isHeldByCurrentThread() && loader.isHeldByCurrentThread();
        } catch (RuntimeException e) {
            log.warn("缓存锁状态不可用，跳过回填 {}", region, e);
            return false;
        }
    }

    public void beforeWrite(Set<String> keys) {
        boolean transactional = TransactionSynchronizationManager.isActualTransactionActive();
        if (transactional) {
            if (!TransactionSynchronizationManager.isSynchronizationActive()) {
                throw new IllegalStateException("缓存写入保护需要事务同步");
            }
            // 导入和批量更新在同一事务中只持有一把区域写锁。
            for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
                if (sync instanceof CacheGuard guard && region.equals(guard.region)) {
                    guard.invalidate(keys);
                    return;
                }
            }
        }
        RLock write = redis.getReadWriteLock(region + ":gate").writeLock();
        if (!acquire(write)) throw new IllegalStateException("等待缓存写入锁超时");
        held = write;
        if (transactional) {
            TransactionSynchronizationManager.registerSynchronization(this);
            deferred = true;
        }
        invalidate(keys);
    }

    private void invalidate(Set<String> keys) {
        if (cleared) return;
        var map = redis.getMapCache(region);
        if (keys.isEmpty()) {
            map.clear();
            cleared = true;
        } else {
            map.fastRemove(keys.toArray());
        }
    }

    @Override
    public void beforeCommit(boolean readOnly) {
        if (!held.isHeldByCurrentThread()) throw new IllegalStateException("缓存写入锁已失效");
    }

    @Override
    public void afterCompletion(int status) {
        release(held);
    }

    private boolean acquire(RLock lock) {
        try {
            return lock.tryLock(3, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("等待缓存锁被中断", e);
        }
    }

    @Override
    public void close() {
        if (loader != null) release(loader);
        if (held != null && !deferred) release(held);
    }

    private void release(RLock lock) {
        try {
            lock.unlock();
        } catch (RuntimeException e) {
            log.error("释放缓存锁失败 {}", region, e);
        }
    }
}
