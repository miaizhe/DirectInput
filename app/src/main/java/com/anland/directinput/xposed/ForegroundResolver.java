package com.anland.directinput.xposed;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Best-effort foreground package lookup from system_server, without relying on
 * a particular Android version's WindowState API.
 *
 * <p>Uses the WindowManagerService reference held by PhoneWindowManager and
 * walks mCurrentFocus -> mAttrs.packageName, with mFocusedApp fallbacks.
 */
final class ForegroundResolver {
    private static volatile Class<?> cachedPwmClass;
    private static volatile Field cachedWmsField;

    private ForegroundResolver() {
    }

    static String currentPackage(Object phoneWindowManager) {
        if (phoneWindowManager == null)
            return null;
        try {
            Field wmsField = wmsField(phoneWindowManager.getClass());
            if (wmsField == null)
                return null;
            Object wms = wmsField.get(phoneWindowManager);
            if (wms == null)
                return null;

            Object focus = getField(wms, "mCurrentFocus");
            if (focus == null)
                focus = getField(wms, "mFocusedWindow");
            if (focus != null) {
                String pkg = packageFromWindow(focus);
                if (pkg != null)
                    return pkg;
            }
            Object focusedApp = getField(wms, "mFocusedApp");
            if (focusedApp != null)
                return packageFromObject(focusedApp, 2);
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Field wmsField(Class<?> pwmClass) {
        if (cachedPwmClass == pwmClass && cachedWmsField != null)
            return cachedWmsField;
        synchronized (ForegroundResolver.class) {
            if (cachedPwmClass == pwmClass && cachedWmsField != null)
                return cachedWmsField;
            Field found = null;
            for (Class<?> c = pwmClass; c != null && found == null; c = c.getSuperclass()) {
                try {
                    for (Field f : c.getDeclaredFields()) {
                        String type = f.getType().getName();
                        if (type.endsWith("WindowManagerService")
                                || f.getName().equals("mWindowManager")) {
                            f.setAccessible(true);
                            found = f;
                            break;
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
            cachedPwmClass = pwmClass;
            cachedWmsField = found;
            return found;
        }
    }

    private static String packageFromWindow(Object windowState) {
        Object attrs = getField(windowState, "mAttrs");
        if (attrs == null) {
            try {
                Method getAttrs = findNoArgMethod(windowState.getClass(), "getAttrs");
                if (getAttrs != null)
                    attrs = getAttrs.invoke(windowState);
            } catch (Throwable ignored) {
            }
        }
        if (attrs == null)
            return null;
        Object pkg = getField(attrs, "packageName");
        return pkg instanceof String ? (String) pkg : null;
    }

    private static String packageFromObject(Object obj, int depth) {
        if (obj == null || depth < 0)
            return null;
        Object direct = getField(obj, "packageName");
        if (direct instanceof String && !((String) direct).isEmpty())
            return (String) direct;
        if (depth == 0)
            return null;
        String[] children = {"mActivityRecord", "mAppToken", "mInfo", "info", "mAttrs",
                "mBounds", "mWindowToken"};
        for (String name : children) {
            Object child = getField(obj, name);
            if (child == null)
                continue;
            String found = packageFromObject(child, depth - 1);
            if (found != null)
                return found;
        }
        return null;
    }

    private static Object getField(Object target, String name) {
        if (target == null)
            return null;
        Field f = findField(target.getClass(), name);
        if (f == null)
            return null;
        try {
            return f.get(target);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Field findField(Class<?> cls, String name) {
        for (Class<?> c = cls; c != null; c = c.getSuperclass()) {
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

    private static Method findNoArgMethod(Class<?> cls, String name) {
        for (Class<?> c = cls; c != null; c = c.getSuperclass()) {
            try {
                Method m = c.getDeclaredMethod(name);
                m.setAccessible(true);
                return m;
            } catch (NoSuchMethodException ignored) {
            } catch (Throwable ignored) {
                return null;
            }
        }
        return null;
    }
}
