package com.faber.core.config.redis.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface FaCacheSource {
    /** 默认按实体主键失效，聚合查询和非主键查询需设置 allEntries。 */
    String name();
    boolean allEntries() default false;
    boolean tenant() default true;
    /** 写入前清理缓存并阻止回填，无法建立保护时拒绝写入。 */
    boolean coordinated() default false;
}
