package com.anland.directinput.xposed;

import android.view.KeyEvent;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;

/**
 * LSPosed module: when one of the configured target packages owns the focused
 * window, let key events bypass Android's system key policy instead of being
 * consumed by Home / Recents / volume / media shortcuts.
 *
 * <p>The root-side helper (libinputdirect.so) has already taken the physical
 * keyboard/mouse away from Android and replays them through a clean virtual
 * device. This hook is the second half: it keeps PhoneWindowManager from
 * intercepting those keys on the way to the target app.
 *
 * <p>Every hook is wrapped so a ROM difference logs and degrades instead of
 * crashing system_server.
 */
public class DirectInputHook implements IXposedHookLoadPackage {
    private static final String TAG = "DirectInput";
    private static final String ALIVE_PATH = "/data/system/direct_input_lsp_alive";
    /** WindowManagerPolicy.ACTION_PASS_TO_USER. */
    private static final int ACTION_PASS_TO_USER = 1;
    private static final long ALIVE_INTERVAL_MS = 30_000L;

    private static volatile long lastAliveAt;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!"android".equals(lpparam.packageName))
            return;
        markAlive(true);
        try {
            Class<?> pwm = lpparam.classLoader.loadClass(
                    "com.android.server.policy.PhoneWindowManager");
            XposedBridge.hookAllMethods(pwm, "interceptKeyBeforeQueueing",
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            try {
                                if (!isDirectActive(param.thisObject))
                                    return;
                                KeyEvent event = findKeyEvent(param.args);
                                if (event == null)
                                    return;
                                // Power stays with Android so the screen can always
                                // be turned off / woken as a safety escape hatch.
                                if (event.getKeyCode() == KeyEvent.KEYCODE_POWER)
                                    return;
                                markAlive(false);
                                // Skip PhoneWindowManager's system key handling and
                                // pass the event straight to the focused app.
                                param.setResult(ACTION_PASS_TO_USER);
                            } catch (Throwable t) {
                                XposedBridge.log(TAG + ": queueing hook error: " + t);
                            }
                        }
                    });
            XposedBridge.hookAllMethods(pwm, "interceptKeyBeforeDispatching",
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            try {
                                if (!isDirectActive(param.thisObject))
                                    return;
                                KeyEvent event = findKeyEvent(param.args);
                                if (event == null)
                                    return;
                                if (event.getKeyCode() == KeyEvent.KEYCODE_POWER)
                                    return;
                                markAlive(false);
                                // 0 = allow the key to be dispatched to the app.
                                // (-1 would mean consumed/intercepted.)
                                param.setResult(zeroLikeReturnType(param.method));
                            } catch (Throwable t) {
                                XposedBridge.log(TAG + ": dispatching hook error: " + t);
                            }
                        }
                    });
            XposedBridge.log(TAG + ": hooks installed on PhoneWindowManager");
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": failed to hook PhoneWindowManager: " + t);
        }
    }

    private static boolean isDirectActive(Object phoneWindowManager) {
        HookConfig config = HookConfig.get();
        if (!config.enabled || !config.lsp || config.targets.isEmpty())
            return false;
        String pkg = ForegroundResolver.currentPackage(phoneWindowManager);
        return config.matches(pkg);
    }

    private static KeyEvent findKeyEvent(Object[] args) {
        if (args == null)
            return null;
        for (Object arg : args) {
            if (arg instanceof KeyEvent)
                return (KeyEvent) arg;
        }
        return null;
    }

    private static Object zeroLikeReturnType(Member member) {
        if (member instanceof Method) {
            Class<?> type = ((Method) member).getReturnType();
            if (type == long.class)
                return 0L;
            if (type == int.class)
                return 0;
            if (type == boolean.class)
                return false;
        }
        return 0L;
    }

    private static void markAlive(boolean force) {
        long now = System.currentTimeMillis();
        if (!force && now - lastAliveAt < ALIVE_INTERVAL_MS)
            return;
        lastAliveAt = now;
        try {
            File file = new File(ALIVE_PATH);
            try (FileOutputStream out = new FileOutputStream(file, false)) {
                out.write(Long.toString(now).getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable ignored) {
            // Marker is only diagnostics; interception still works without it.
        }
    }
}
