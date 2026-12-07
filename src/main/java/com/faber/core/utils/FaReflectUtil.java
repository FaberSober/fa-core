package com.faber.core.utils;

import cn.hutool.core.util.ReflectUtil;
import com.faber.core.annotation.FaPropIgnore;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.AnnotatedBeanDefinition;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.springframework.util.ClassUtils;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
public class FaReflectUtil {

    public static String[] getPropIgnoreFields(Class<?> beanClass) {
        Field[] fields = ReflectUtil.getFields(beanClass, field -> {
            FaPropIgnore anno = field.getAnnotation(FaPropIgnore.class);
            return anno != null;
        });
        List<String> ss = Arrays.stream(fields).map(Field::getName).collect(Collectors.toList());
        return ss.toArray(new String[fields.length]);
    }

    /**
     * 使用 Spring 原生类路径扫描指定包下某父类/接口的所有非接口实现类（兼容 Spring Boot 3 Fat JAR 的 NestedJarFile）
     */
    @SuppressWarnings("unchecked")
    public static <T> Set<Class<? extends T>> scanPackageBySuper(String basePackage, Class<T> superClass) {
        ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false) {
            @Override
            protected boolean isCandidateComponent(AnnotatedBeanDefinition beanDefinition) {
                return beanDefinition.getMetadata().isIndependent();
            }
        };
        scanner.addIncludeFilter(new AssignableTypeFilter(superClass));

        ClassLoader classLoader = ClassUtils.getDefaultClassLoader();
        Set<Class<? extends T>> result = new LinkedHashSet<>();
        for (BeanDefinition bd : scanner.findCandidateComponents(basePackage)) {
            String className = bd.getBeanClassName();
            if (className == null) continue;
            try {
                Class<?> clazz = Class.forName(className, false, classLoader);
                if (!clazz.isInterface() && superClass.isAssignableFrom(clazz)) {
                    result.add((Class<? extends T>) clazz);
                }
            } catch (ClassNotFoundException | LinkageError e) {
                log.warn("加载类失败，已跳过：{}", className, e);
            }
        }
        return result;
    }

}
