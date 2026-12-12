package com.faber.core.config.redis.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface FaCacheable {
    String name();
    String key();
    /** 固定有效期，单位秒。 */
    int expire();
    String condition() default "";
    boolean tenant() default true;
    /** 与同区域的 coordinated 写入互斥，仅在未命中时加锁。 */
    boolean coordinated() default false;
}
