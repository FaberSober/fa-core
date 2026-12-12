package com.faber.core.config.redis.aspect;

import com.faber.core.config.redis.FaRedisCache;
import com.faber.core.config.redis.annotation.FaCacheEvict;
import com.faber.core.config.redis.annotation.FaCacheable;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.aop.support.AopUtils;
import org.springframework.cache.Cache;
import org.springframework.context.expression.MethodBasedEvaluationContext;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.expression.Expression;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.Assert;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Aspect
@Component
@RequiredArgsConstructor
public class FaCacheAspect {
    private final FaRedisCache caches;
    private final DefaultParameterNameDiscoverer names = new DefaultParameterNameDiscoverer();
    private final SpelExpressionParser parser = new SpelExpressionParser();
    private final ConcurrentHashMap<String, Expression> expressions = new ConcurrentHashMap<>();

    @Around("@annotation(rule)")
    public Object read(ProceedingJoinPoint point, FaCacheable rule) throws Throwable {
        // 写事务中的查询需要看到本事务的变更，也不能把未提交的数据发布到 Redis。
        if (TransactionSynchronizationManager.isActualTransactionActive()) return point.proceed();
        var context = context(point);
        if (!rule.condition().isBlank() && !Boolean.TRUE.equals(expression(rule.condition()).getValue(context, Boolean.class))) {
            return point.proceed();
        }
        String region = caches.region(rule.name(), rule.tenant());
        String key = key(rule.key(), context);
        Assert.isTrue(rule.expire() > 0, "缓存有效期必须为正数");
        Cache cache;
        try {
            cache = caches.cache(region, rule.expire());
            Cache.ValueWrapper cached = cache.get(key);
            if (cached != null) return cached.get();
        } catch (RuntimeException e) {
            log.warn("缓存读取失败，回源查询，区域 {}", region, e);
            return point.proceed();
        }

        if (!rule.coordinated()) return load(point, cache, region, key);
        try (var guard = caches.guard(region)) {
            boolean acquired;
            try {
                acquired = guard.beforeLoad(key);
                if (acquired) {
                    Cache.ValueWrapper cached = cache.get(key);
                    if (cached != null) return cached.get();
                }
            } catch (org.redisson.client.RedisException e) {
                log.warn("缓存加载协调失败，回源查询，区域 {}", region, e);
                acquired = false;
            }
            if (!acquired) return point.proceed();
            Object value = point.proceed();
            if (value != null && guard.canPublish()) put(cache, region, key, value);
            return value;
        }
    }

    private Object load(ProceedingJoinPoint point, Cache cache, String region, String key) throws Throwable {
        Object result = point.proceed();
        if (result != null) {
            put(cache, region, key, result);
        }
        return result;
    }

    private void put(Cache cache, String region, String key, Object result) {
        try {
            cache.put(key, result);
        } catch (RuntimeException e) {
            log.warn("缓存写入失败，区域 {}", region, e);
        }
    }

    @Around("@annotation(rule)")
    public Object evict(ProceedingJoinPoint point, FaCacheEvict rule) throws Throwable {
        Assert.isTrue(rule.allEntries() == rule.key().isBlank(), "必须且只能指定 key 或 allEntries");
        String region = caches.region(rule.name(), rule.tenant());
        String key = rule.allEntries() ? null : key(rule.key(), context(point));
        Object result = point.proceed();
        if (rule.allEntries()) caches.clear(region);
        else caches.evict(region, Set.of(key));
        return result;
    }

    private MethodBasedEvaluationContext context(ProceedingJoinPoint point) {
        var method = ((MethodSignature) point.getSignature()).getMethod();
        var target = point.getTarget();
        return new MethodBasedEvaluationContext(target, AopUtils.getMostSpecificMethod(method, target.getClass()),
                point.getArgs(), names);
    }

    private Expression expression(String value) {
        return expressions.computeIfAbsent(value, parser::parseExpression);
    }

    private String key(String value, MethodBasedEvaluationContext context) {
        Object key = expression(value).getValue(context);
        Assert.notNull(key, "缓存键不能为空");
        return key.toString();
    }
}
