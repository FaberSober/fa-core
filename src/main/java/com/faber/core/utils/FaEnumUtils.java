package com.faber.core.utils;

import cn.hutool.core.util.ReflectUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.annotation.IEnum;
import com.faber.core.exception.BuzzException;
import com.faber.core.exception.NoDataException;
import com.faber.core.vo.utils.DictOption;

import java.io.Serializable;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 枚举帮助类
 * @author xu.pengfei
 * @date 2022/11/28 14:29
 */
public class FaEnumUtils {

    private static volatile Map<String, List<Class<?>>> enumClassCache;

    public static <T extends Serializable> List<DictOption<T>> toOptions(Class<? extends IEnum<T>> clazz) {
        return Arrays.stream(clazz.getEnumConstants())
                .map(i -> {
                    T value = i.getValue();
                    String text = (String) ReflectUtil.getFieldValue(i, "desc");
                    return new DictOption<T>(value, text);
                })
                .collect(Collectors.toList());
    }

    /**
     * 按简单类名查找 com.faber 包下的 IEnum 枚举类（线程安全懒加载缓存）
     */
    @SuppressWarnings("unchecked")
    public static <T extends Serializable> Class<? extends IEnum<T>> findEnumClass(String enumName) {
        if (StrUtil.isBlank(enumName)) throw new NoDataException();
        List<Class<?>> classes = getEnumClassCache().get(enumName);
        if (classes == null || classes.isEmpty()) throw new NoDataException();
        if (classes.size() > 1) throw new BuzzException("找到多个同名的枚举【" + enumName + "】，请联系管理员");
        return (Class<? extends IEnum<T>>) classes.get(0);
    }

    private static Map<String, List<Class<?>>> getEnumClassCache() {
        Map<String, List<Class<?>>> cache = enumClassCache;
        if (cache != null) return cache;
        synchronized (FaEnumUtils.class) {
            if (enumClassCache != null) return enumClassCache;
            Map<String, List<Class<?>>> grouped = new HashMap<>();
            for (Class<?> clazz : FaReflectUtil.scanPackageBySuper("com.faber", IEnum.class)) {
                grouped.computeIfAbsent(clazz.getSimpleName(), k -> new ArrayList<>()).add(clazz);
            }
            Map<String, List<Class<?>>> unmodifiable = new HashMap<>(grouped.size());
            grouped.forEach((k, v) -> unmodifiable.put(k, List.copyOf(v)));
            enumClassCache = Collections.unmodifiableMap(unmodifiable);
            return enumClassCache;
        }
    }

    /**
     * 给定value查找对于enum
     * @param clazz
     * @param value
     * @return
     * @param <T>
     * @param <E>
     */
    public static <T extends Serializable, E extends IEnum<T>> E transValueToEnum(Class<E> clazz, T value) {
        for (E enums : clazz.getEnumConstants()) {
            if (Objects.equals(enums.getValue(), value)) {
                return enums;
            }
        }
        return null;
    }

}
