package com.anland.directinput;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Settings shared by the app process and the LSPosed module.
 *
 * <p>The app owns the UI preferences; a sanitized JSON copy is written to
 * /data/adb/direct_input/config.json through root so the system_server hook can
 * read the same target list without touching the app's private data directory.
 */
final class Prefs {
    static final String NAME = "direct_input";
    static final String KEY_ENABLED = "enabled";
    static final String KEY_ROOT = "root_enabled";
    static final String KEY_LSP = "lsp_enabled";
    static final String KEY_BLOCK_SYSTEM = "block_system_keys";
    static final String KEY_GAMEPAD = "gamepad_mode";
    static final String KEY_OVERLAY = "overlay_enabled";
    static final String KEY_DISCLAIMER = "disclaimer_accepted";
    static final String KEY_TARGETS = "targets";

    static final String CONFIG_DIR = "/data/adb/direct_input";
    static final String CONFIG_PATH = CONFIG_DIR + "/config.json";
    static final String CONFIG_FALLBACK = "/data/local/tmp/direct_input/config.json";
    static final String MAPPING_PATH = CONFIG_DIR + "/mapping.conf";
    static final String MAPPING_FALLBACK = "/data/local/tmp/direct_input/mapping.conf";

    /** Android-free singleton executor: publishes coalesce onto one thread. */
    private static final ExecutorService PUBLISHER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "direct-input-publish");
        t.setDaemon(true);
        return t;
    });

    private final SharedPreferences sp;

    Prefs(Context context) {
        this.sp = context.getApplicationContext()
                .getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    boolean enabled() {
        return sp.getBoolean(KEY_ENABLED, false);
    }

    void setEnabled(boolean value) {
        sp.edit().putBoolean(KEY_ENABLED, value).apply();
    }

    boolean rootEnabled() {
        return sp.getBoolean(KEY_ROOT, true);
    }

    void setRootEnabled(boolean value) {
        sp.edit().putBoolean(KEY_ROOT, value).apply();
    }

    boolean lspEnabled() {
        return sp.getBoolean(KEY_LSP, true);
    }

    void setLspEnabled(boolean value) {
        sp.edit().putBoolean(KEY_LSP, value).apply();
    }

    boolean blockSystemKeys() {
        return sp.getBoolean(KEY_BLOCK_SYSTEM, true);
    }

    void setBlockSystemKeys(boolean value) {
        sp.edit().putBoolean(KEY_BLOCK_SYSTEM, value).apply();
    }

    /** Map physical keyboard/mouse to a uinput virtual gamepad. */
    boolean gamepadMode() {
        return sp.getBoolean(KEY_GAMEPAD, false);
    }

    void setGamepadMode(boolean value) {
        sp.edit().putBoolean(KEY_GAMEPAD, value).apply();
    }

    /** Show the on-screen virtual gamepad when no physical keyboard is present. */
    boolean overlayEnabled() {
        return sp.getBoolean(KEY_OVERLAY, true);
    }

    void setOverlayEnabled(boolean value) {
        sp.edit().putBoolean(KEY_OVERLAY, value).apply();
    }

    /** User must explicitly accept the anti-cheat / game usage disclaimer once. */
    boolean disclaimerAccepted() {
        return sp.getBoolean(KEY_DISCLAIMER, false);
    }

    void setDisclaimerAccepted(boolean value) {
        sp.edit().putBoolean(KEY_DISCLAIMER, value).apply();
    }

    Set<String> targets() {
        Set<String> stored = sp.getStringSet(KEY_TARGETS, null);
        if (stored == null)
            return new LinkedHashSet<>();
        return new LinkedHashSet<>(stored);
    }

    void addTarget(String pkg) {
        Set<String> next = targets();
        if (!next.add(pkg))
            return;
        saveTargets(next);
    }

    void removeTarget(String pkg) {
        Set<String> next = targets();
        if (!next.remove(pkg))
            return;
        saveTargets(next);
    }

    private void saveTargets(Set<String> targets) {
        sp.edit().putStringSet(KEY_TARGETS, new LinkedHashSet<>(targets)).apply();
    }

    /** Current state as the JSON consumed by the LSPosed module. */
    String configJson() {
        try {
            JSONObject root = new JSONObject();
            root.put("version", 1);
            root.put("enabled", enabled());
            root.put("root", rootEnabled());
            root.put("lsp", lspEnabled());
            root.put("blockSystemKeys", blockSystemKeys());
            root.put("gamepad", gamepadMode());
            root.put("overlay", overlayEnabled());
            ArrayList<String> sorted = new ArrayList<>(targets());
            Collections.sort(sorted);
            JSONArray array = new JSONArray();
            for (String pkg : sorted)
                array.put(pkg);
            root.put("targets", array);
            return root.toString();
        } catch (Exception e) {
            // JSONObject only throws on impossible states for these value types.
            return "{\"version\":1,\"enabled\":false,\"lsp\":false,\"targets\":[]}";
        }
    }

    /** Fire-and-forget publish used by every preference change. */
    static void publishAsync(Context context) {
        final Context app = context.getApplicationContext();
        PUBLISHER.execute(() -> {
            Prefs prefs = new Prefs(app);
            writeConfig(prefs.configJson());
            writeMapping(MappingStore.helperText(MappingStore.load(app)));
        });
    }

    /** Blocking publish for the explicit "re-publish" button and tests. */
    static boolean publishSync(Context context) {
        Prefs prefs = new Prefs(context);
        boolean configOk = writeConfig(prefs.configJson());
        boolean mapOk = writeMapping(MappingStore.helperText(MappingStore.load(context)));
        return configOk && mapOk;
    }

    static boolean writeConfig(String json) {
        // Use stdin for the JSON so no quoting/escaping ever reaches a shell.
        String command = "mkdir -p " + CONFIG_DIR + " /data/local/tmp/direct_input"
                + " && cat > " + CONFIG_PATH + ".tmp"
                + " && chmod 644 " + CONFIG_PATH + ".tmp"
                + " && mv " + CONFIG_PATH + ".tmp " + CONFIG_PATH
                + " && cp " + CONFIG_PATH + " " + CONFIG_FALLBACK;
        Su.Result result = Su.runWithStdin(command,
                (json + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8), 5000);
        return !result.timedOut && result.exitCode == 0;
    }

    static boolean writeMapping(String text) {
        String command = "mkdir -p " + CONFIG_DIR + " /data/local/tmp/direct_input"
                + " && cat > " + MAPPING_PATH + ".tmp"
                + " && chmod 644 " + MAPPING_PATH + ".tmp"
                + " && mv " + MAPPING_PATH + ".tmp " + MAPPING_PATH
                + " && cp " + MAPPING_PATH + " " + MAPPING_FALLBACK;
        Su.Result result = Su.runWithStdin(command,
                text.getBytes(java.nio.charset.StandardCharsets.UTF_8), 5000);
        return !result.timedOut && result.exitCode == 0;
    }
}
