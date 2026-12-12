package com.faber.core.config.redis.interceptor;

import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.core.toolkit.Constants;
import com.faber.core.config.redis.FaRedisCache;
import com.faber.core.config.redis.annotation.FaCacheIgnore;
import com.faber.core.config.redis.annotation.FaCacheSource;
import lombok.RequiredArgsConstructor;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.springframework.util.ClassUtils;

import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Intercepts(@Signature(type = Executor.class, method = "update", args = {MappedStatement.class, Object.class}))
@RequiredArgsConstructor
public class CacheInvalidationInterceptor implements Interceptor {
    private final FaRedisCache caches;
    private final Map<String, Optional<FaCacheSource>> sources = new ConcurrentHashMap<>();

    @Override
    public Object intercept(Invocation invocation) throws Throwable {
        String id = ((MappedStatement) invocation.getArgs()[0]).getId();
        FaCacheSource source = sources.computeIfAbsent(id, this::source).orElse(null);
        if (source == null) return invocation.proceed();

        String region = caches.region(source.name(), source.tenant());
        if (source.coordinated()) {
            Set<String> affected = source.allEntries() ? Set.of()
                    : keys(id.substring(id.lastIndexOf('.') + 1), invocation.getArgs()[1]);
            try (var guard = caches.guard(region)) {
                guard.beforeWrite(affected);
                return invocation.proceed();
            }
        }
        Object count = invocation.proceed();
        if (Integer.valueOf(0).equals(count)) return count;

        Set<String> keys = source.allEntries() ? Set.of()
                : keys(id.substring(id.lastIndexOf('.') + 1), invocation.getArgs()[1]);
        if (keys.isEmpty()) caches.clear(region);
        else caches.evict(region, keys);
        return count;
    }

    private Optional<FaCacheSource> source(String id) {
        int split = id.lastIndexOf('.');
        if (split < 0) return Optional.empty();
        Class<?> mapper;
        try {
            mapper = ClassUtils.forName(id.substring(0, split), getClass().getClassLoader());
        } catch (ClassNotFoundException e) {
            // XML namespace 可以不对应 Java Mapper。
            return Optional.empty();
        }
        FaCacheSource source = mapper.getAnnotation(FaCacheSource.class);
        if (source == null) return Optional.empty();
        String method = id.substring(split + 1);
        boolean ignored = Arrays.stream(mapper.getMethods()).anyMatch(m ->
                m.getName().equals(method) && m.isAnnotationPresent(FaCacheIgnore.class));
        return ignored ? Optional.empty() : Optional.of(source);
    }

    // 只识别 MyBatis-Plus 的标准参数，未知写入范围按区域清理。
    private Set<String> keys(String method, Object parameter) {
        Object value = switch (method) {
            case "insert", "deleteById" -> parameter;
            case "updateById" -> argument(parameter, Constants.ENTITY);
            case "deleteByIds", "deleteBatchIds" -> argument(parameter, Constants.COLL);
            default -> null;
        };
        if (value == null) return Set.of();
        if (!(value instanceof Collection<?> items)) {
            String key = key(value);
            return key == null ? Set.of() : Set.of(key);
        }
        Set<String> keys = new HashSet<>();
        for (Object item : items) {
            String key = key(item);
            if (key == null) return Set.of();
            keys.add(key);
        }
        return keys;
    }

    private Object argument(Object parameter, String name) {
        if (!(parameter instanceof Map<?, ?> args)) return parameter;
        return args.containsKey(name) ? args.get(name) : null;
    }

    private String key(Object value) {
        if (value instanceof String || value instanceof Number) return value.toString();
        if (value == null || value instanceof Map) return null;
        var table = TableInfoHelper.getTableInfo(value.getClass());
        if (table == null || !table.havePK()) return null;
        Object id = table.getPropertyValue(value, table.getKeyProperty());
        return id == null ? null : id.toString();
    }
}
