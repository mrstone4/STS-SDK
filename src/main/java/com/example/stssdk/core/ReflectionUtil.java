package com.example.stssdk.core;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 带缓存的反射工具类，用于读取/调用《杀戮尖塔》部分私有字段与方法。
 */
public final class ReflectionUtil {
    private static final Logger logger = LogManager.getLogger(ReflectionUtil.class);

    private static final Map<String, Field> FIELD_CACHE = new ConcurrentHashMap<>();
    private static final Map<String, Method> METHOD_CACHE = new ConcurrentHashMap<>();

    private ReflectionUtil() {
    }

    private static Field findField(Class<?> clazz, String fieldName) throws NoSuchFieldException {
        String key = clazz.getName() + "#" + fieldName;
        Field cached = FIELD_CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        Class<?> current = clazz;
        while (current != null) {
            try {
                Field f = current.getDeclaredField(fieldName);
                f.setAccessible(true);
                FIELD_CACHE.put(key, f);
                return f;
            } catch (NoSuchFieldException ignored) {
                current = current.getSuperclass();
            }
        }
        throw new NoSuchFieldException(key);
    }

    @SuppressWarnings("unchecked")
    public static <T> T getField(Object target, Class<?> ownerClass, String fieldName, T defaultValue) {
        try {
            Field f = findField(ownerClass, fieldName);
            Object val = f.get(target);
            return val == null ? defaultValue : (T) val;
        } catch (Exception e) {
            logger.warn("[STSSDK] Failed to read field {}#{}: {}", ownerClass.getSimpleName(), fieldName, e.getMessage());
            return defaultValue;
        }
    }

    public static <T> T getField(Object target, String fieldName, T defaultValue) {
        if (target == null) {
            return defaultValue;
        }
        return getField(target, target.getClass(), fieldName, defaultValue);
    }

    public static void setField(Object target, Class<?> ownerClass, String fieldName, Object value) {
        try {
            Field f = findField(ownerClass, fieldName);
            f.set(target, value);
        } catch (Exception e) {
            logger.warn("[STSSDK] Failed to set field {}#{}: {}", ownerClass.getSimpleName(), fieldName, e.getMessage());
        }
    }

    public static Object invokeMethod(Object target, Class<?> ownerClass, String methodName, Class<?>[] paramTypes, Object... args) throws Exception {
        StringBuilder keyBuilder = new StringBuilder(ownerClass.getName()).append("#").append(methodName).append("(");
        for (Class<?> pt : paramTypes) {
            keyBuilder.append(pt.getName()).append(",");
        }
        keyBuilder.append(")");
        String key = keyBuilder.toString();

        Method method = METHOD_CACHE.get(key);
        if (method == null) {
            Class<?> current = ownerClass;
            while (current != null) {
                try {
                    method = current.getDeclaredMethod(methodName, paramTypes);
                    method.setAccessible(true);
                    METHOD_CACHE.put(key, method);
                    break;
                } catch (NoSuchMethodException ignored) {
                    current = current.getSuperclass();
                }
            }
            if (method == null) {
                throw new NoSuchMethodException(key);
            }
        }
        return method.invoke(target, args);
    }
}
