package com.anland.directinput;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.provider.Settings;
import android.view.accessibility.AccessibilityEvent;

/**
 * Watches foreground app changes so the root helper starts when a configured
 * target becomes visible and stops as soon as the user leaves it.
 *
 * <p>Only the window-state-change event is consumed; no screen content is read.
 */
public class ForegroundAccessibilityService extends AccessibilityService {
    private String defaultIme;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        DirectInputController.get(this).onAccessibilityConnected();
        refreshDefaultIme();
    }

    private void refreshDefaultIme() {
        try {
            defaultIme = Settings.Secure.getString(getContentResolver(),
                    Settings.Secure.DEFAULT_INPUT_METHOD);
        } catch (Exception ignored) {
            defaultIme = null;
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null || event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
            return;
        CharSequence pkgSeq = event.getPackageName();
        if (pkgSeq == null)
            return;
        String pkg = pkgSeq.toString();
        if (pkg.isEmpty())
            return;
        // Ignore the status bar and the soft keyboard: they appear above a
        // target app without meaning the user left it. Our own settings UI is
        // NOT ignored: opening DirectInput must stop taking input away from
        // the previous target.
        if ("com.android.systemui".equals(pkg))
            return;
        refreshDefaultIme();
        if (defaultIme != null && defaultIme.startsWith(pkg + "/"))
            return;
        DirectInputController.get(this).onForegroundPackage(pkg);
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onDestroy() {
        DirectInputController.get(this).onAccessibilityDestroyed();
        super.onDestroy();
    }
}
