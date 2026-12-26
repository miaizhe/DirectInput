package com.anland.directinput.xposed;

import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

/**
 * Configuration shared from the app to the system_server hook.
 *
 * <p>The app publishes /data/adb/direct_input/config.json via root. We poll its
 * mtime at most once a second; a missing or corrupt file never clears the last
 * good configuration, so a half-written update cannot turn interception off or
 * on unexpectedly.
 */
final class HookConfig {
    private static final String[] PATHS = {
            "/data/adb/direct_input/config.json",
            "/data/local/tmp/direct_input/config.json",
    };
    private static final long RELOAD_INTERVAL_MS = 1000L;

    private static final Object LOCK = new Object();
    private static volatile HookConfig current = new HookConfig();
    private static long lastCheckAt;
    private static long lastMtime = Long.MIN_VALUE;
    private static long lastLength = -1;

    final boolean enabled;
    final boolean lsp;
    final boolean blockSystemKeys;
    final Set<String> targets;

    private HookConfig() {
        this.enabled = false;
        this.lsp = false;
        this.blockSystemKeys = true;
        this.targets = new HashSet<>();
    }

    private HookConfig(boolean enabled, boolean lsp, boolean blockSystemKeys,
                       Set<String> targets) {
        this.enabled = enabled;
        this.lsp = lsp;
        this.blockSystemKeys = blockSystemKeys;
        this.targets = targets;
    }

    boolean matches(String pkg) {
        return enabled && lsp && pkg != null && targets.contains(pkg);
    }

    static HookConfig get() {
        long now = SystemClock.elapsedRealtime();
        if (now - lastCheckAt < RELOAD_INTERVAL_MS)
            return current;
        synchronized (LOCK) {
            now = SystemClock.elapsedRealtime();
            if (now - lastCheckAt < RELOAD_INTERVAL_MS)
                return current;
            lastCheckAt = now;
            reloadLocked();
            return current;
        }
    }

    private static void reloadLocked() {
        File best = null;
        for (String path : PATHS) {
            File f = new File(path);
            if (f.isFile() && f.canRead()) {
                best = f;
                break;
            }
        }
        if (best == null)
            return;
        long mtime = best.lastModified();
        long length = best.length();
        if (mtime == lastMtime && length == lastLength)
            return;
        try {
            byte[] bytes = new byte[(int) Math.min(length, 64 * 1024)];
            int total = 0;
            try (FileInputStream in = new FileInputStream(best)) {
                int n;
                while (total < bytes.length
                        && (n = in.read(bytes, total, bytes.length - total)) > 0)
                    total += n;
            }
            String text = new String(bytes, 0, total, StandardCharsets.UTF_8);
            JSONObject root = new JSONObject(text);
            boolean enabled = root.optBoolean("enabled", false);
            boolean lsp = root.optBoolean("lsp", true);
            boolean blockSystemKeys = root.optBoolean("blockSystemKeys", true);
            Set<String> targets = new HashSet<>();
            JSONArray array = root.optJSONArray("targets");
            if (array != null) {
                for (int i = 0; i < array.length(); i++) {
                    String pkg = array.optString(i, "");
                    if (!pkg.isEmpty())
                        targets.add(pkg);
                }
            }
            current = new HookConfig(enabled, lsp, blockSystemKeys, targets);
            lastMtime = mtime;
            lastLength = length;
        } catch (Throwable ignored) {
            // Keep the previous good snapshot on a partial write / malformed file.
        }
    }
}
