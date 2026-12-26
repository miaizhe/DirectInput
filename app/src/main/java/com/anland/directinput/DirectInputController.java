package com.anland.directinput;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

/**
 * Process-wide coordinator: turns foreground package changes into a root
 * helper session and shares the state with MainActivity / notification.
 */
final class DirectInputController {
    private static final String TAG = "DirectInput";
    static final String ACTION_STATE = "com.anland.directinput.STATE";

    private static DirectInputController instance;

    private final Context ctx;
    private final Handler main = new Handler(Looper.getMainLooper());

    private String foregroundPkg;
    private String activeTarget;
    private String state = "idle";
    private String detail = "";
    private boolean accessibilityConnected;

    private DirectInputController(Context context) {
        this.ctx = context.getApplicationContext();
    }

    static synchronized DirectInputController get(Context context) {
        if (instance == null)
            instance = new DirectInputController(context);
        return instance;
    }

    synchronized String stateText(Context context) {
        if ("active".equals(state) && activeTarget != null)
            return context.getString(R.string.state_active, activeTarget);
        if ("starting".equals(state))
            return context.getString(R.string.state_starting);
        if ("error".equals(state))
            return context.getString(R.string.state_root_denied);
        return context.getString(R.string.state_idle);
    }

    synchronized boolean isAccessibilityConnected() {
        return accessibilityConnected;
    }

    void onAccessibilityConnected() {
        accessibilityConnected = true;
    }

    void onAccessibilityDestroyed() {
        accessibilityConnected = false;
        stopActive("accessibility_off");
    }

    /** Called on the main thread by the AccessibilityService. */
    void onForegroundPackage(String pkg) {
        Prefs prefs = new Prefs(ctx);
        synchronized (this) {
            foregroundPkg = pkg;
            if (!prefs.enabled()) {
                if (activeTarget != null)
                    stopActiveLocked("disabled");
                return;
            }
            if (!prefs.targets().contains(pkg)) {
                if (activeTarget != null)
                    stopActiveLocked("left_target");
                return;
            }
            if (pkg.equals(activeTarget))
                return;
            if (activeTarget != null)
                stopActiveLocked("switch_target");
            startTargetLocked(pkg);
        }
    }

    /** Called after any preference change from MainActivity. */
    void onConfigChanged() {
        Prefs prefs = new Prefs(ctx);
        synchronized (this) {
            if (!prefs.enabled()) {
                if (activeTarget != null)
                    stopActiveLocked("disabled");
                return;
            }
            if (activeTarget != null) {
                // Session was started with old settings; recycle it if needed.
                String target = activeTarget;
                stopActiveLocked("config_changed");
                if (prefs.targets().contains(target)
                        && (prefs.rootEnabled() || prefs.lspEnabled()))
                    startTargetLocked(target);
                return;
            }
            if (foregroundPkg != null && prefs.targets().contains(foregroundPkg))
                startTargetLocked(foregroundPkg);
        }
    }

    void onScreenOff() {
        stopActive("screen_off");
    }

    /** Service reports helper lifecycle back to the coordinator. */
    void onServiceEvent(String target, String newState, String newDetail) {
        main.post(() -> {
            synchronized (DirectInputController.this) {
                if ("idle".equals(newState) || "error".equals(newState)) {
                    if (target != null && target.equals(activeTarget))
                        activeTarget = null;
                    if ("error".equals(newState)
                            || (activeTarget == null && !"error".equals(state))) {
                        state = newState;
                        detail = newDetail == null ? "" : newDetail;
                    }
                } else if (target != null && target.equals(activeTarget)) {
                    state = newState;
                    detail = newDetail == null ? "" : newDetail;
                }
                broadcastLocked();
            }
        });
    }

    private void startTargetLocked(String pkg) {
        Prefs prefs = new Prefs(ctx);
        if (!prefs.rootEnabled() && !prefs.lspEnabled()) {
            state = "idle";
            detail = "no_engine";
            broadcastLocked();
            return;
        }
        activeTarget = pkg;
        state = "starting";
        detail = "";
        broadcastLocked();
        Intent intent = new Intent(ctx, DirectInputService.class)
                .setAction(DirectInputService.ACTION_START)
                .putExtra(DirectInputService.EXTRA_TARGET, pkg);
        try {
            ctx.startForegroundService(intent);
        } catch (Exception e) {
            Log.e(TAG, "cannot start direct input service", e);
            activeTarget = null;
            state = "error";
            detail = "start_failed:" + e.getClass().getSimpleName();
            broadcastLocked();
        }
    }

    private void stopActive(String reason) {
        synchronized (this) {
            stopActiveLocked(reason);
        }
    }

    private void stopActiveLocked(String reason) {
        String target = activeTarget;
        activeTarget = null;
        state = "idle";
        detail = reason;
        broadcastLocked();
        if (target != null) {
            Intent intent = new Intent(ctx, DirectInputService.class)
                    .setAction(DirectInputService.ACTION_STOP);
            try {
                ctx.startService(intent);
            } catch (Exception e) {
                // Background service start can be blocked; closing the helper
                // is still covered by the service screen-off path and process
                // death / heartbeat timeout, but try a direct stop too.
                Log.w(TAG, "cannot send service stop intent: " + e);
            }
        }
    }

    private void broadcastLocked() {
        try {
            ctx.sendBroadcast(new Intent(ACTION_STATE).setPackage(ctx.getPackageName()));
        } catch (Exception ignored) {
        }
    }
}
