package com.xuanshi.mtk.guard;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/** Small reflection helper used only inside framework hook callbacks. */
final class Reflect {
    private Reflect() {}

    static Method findMethodExact(Class<?> clazz, String name, Class<?>... params) {
        for (Class<?> c = clazz; c != null; c = c.getSuperclass()) {
            try {
                Method m = c.getDeclaredMethod(name, params);
                m.setAccessible(true);
                return m;
            } catch (NoSuchMethodException ignored) {
            } catch (Throwable ignored) {
                return null;
            }
        }
        return null;
    }

    static Object callMethod(Object target, String name) throws Exception {
        if (target == null) throw new NullPointerException(name);
        Method m = findMethodExact(target.getClass(), name);
        if (m == null) throw new NoSuchMethodException(name);
        try {
            return m.invoke(target);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Exception) throw (Exception) cause;
            throw e;
        }
    }

    static Object callMethod(Object target, String name, Class<?>[] types, Object... args) throws Exception {
        if (target == null) throw new NullPointerException(name);
        Method m = findMethodExact(target.getClass(), name, types);
        if (m == null) throw new NoSuchMethodException(name);
        try {
            return m.invoke(target, args);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Exception) throw (Exception) cause;
            throw e;
        }
    }

    static Field findField(Class<?> clazz, String name) {
        for (Class<?> c = clazz; c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {
            } catch (Throwable ignored) {
                return null;
            }
        }
        return null;
    }

    static Object getObjectField(Object target, String name) {
        if (target == null) return null;
        Field f = findField(target.getClass(), name);
        if (f == null) return null;
        try {
            return f.get(target);
        } catch (Throwable ignored) {
            return null;
        }
    }

    static Object getStaticObjectField(Class<?> clazz, String name) {
        Field f = findField(clazz, name);
        if (f == null) return null;
        try {
            return f.get(null);
        } catch (Throwable ignored) {
            return null;
        }
    }

    static void setObjectField(Object target, String name, Object value) throws Exception {
        Field f = findField(target.getClass(), name);
        if (f == null) throw new NoSuchFieldException(name);
        f.set(target, value);
    }
}
