package com.faber.core.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** 指定下拉选项的显示字段。一个实体只允许标记一个持久化字符串字段，搜索字段由 {@link SqlSearch} 声明。 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.FIELD)
public @interface FaOptionLabel {
}
