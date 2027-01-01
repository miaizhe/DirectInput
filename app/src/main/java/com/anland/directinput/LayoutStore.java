package com.anland.directinput;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Virtual gamepad button layout profiles.
 *
 * <p>A layout stores custom on-screen buttons (label, action and normalized
 * center position). Profiles can be selected as the default or assigned to a
 * specific target package; unassigned apps follow the default layout.
 */
final class LayoutStore {
    private static final String KEY_LAYOUTS = "button_layouts";
    private static final String KEY_DEFAULT = "default_layout";
    private static final String KEY_APP_LAYOUTS = "app_layouts";
    static final String DEFAULT_NAME = "默认布局";

    static final class ButtonSpec {
        final String label;
        final int action;
        final float x;
        final float y;

        ButtonSpec(String label, int action, float x, float y) {
            this.label = label == null || label.isEmpty()
                    ? MappingStore.actionLabel(action) : label;
            this.action = action;
            this.x = clamp01(x);
            this.y = clamp01(y);
        }
    }

    static final class Layout {
        String name;
        final List<ButtonSpec> buttons;

        Layout(String name, List<ButtonSpec> buttons) {
            this.name = name;
            this.buttons = new ArrayList<>(buttons);
        }

        Layout copy() {
            return new Layout(name, new ArrayList<>(buttons));
        }
    }

    private LayoutStore() {
    }

    private static float clamp01(float value) {
        if (!(value > 0f))
            return 0f;
        return Math.min(value, 1f);
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE);
    }

    static List<Layout> defaultLayouts() {
        List<ButtonSpec> buttons = new ArrayList<>();
        // D-pad
        buttons.add(new ButtonSpec("↑", MappingStore.ACTION_DPAD_UP, 0.375f, 0.67f));
        buttons.add(new ButtonSpec("↓", MappingStore.ACTION_DPAD_DOWN, 0.375f, 0.89f));
        buttons.add(new ButtonSpec("←", MappingStore.ACTION_DPAD_LEFT, 0.32f, 0.78f));
        buttons.add(new ButtonSpec("→", MappingStore.ACTION_DPAD_RIGHT, 0.43f, 0.78f));
        // Face buttons
        buttons.add(new ButtonSpec("A\n跳", MappingStore.ACTION_A, 0.88f, 0.845f));
        buttons.add(new ButtonSpec("B\n冲", MappingStore.ACTION_B, 0.9325f, 0.74f));
        buttons.add(new ButtonSpec("X\n攻", MappingStore.ACTION_X, 0.8275f, 0.74f));
        buttons.add(new ButtonSpec("Y\n互", MappingStore.ACTION_Y, 0.88f, 0.635f));
        // Shoulders / triggers
        buttons.add(new ButtonSpec("LT", MappingStore.ACTION_LT, 0.52625f, 0.1025f));
        buttons.add(new ButtonSpec("RT", MappingStore.ACTION_RT, 0.60625f, 0.1025f));
        buttons.add(new ButtonSpec("LB", MappingStore.ACTION_LB, 0.68625f, 0.1025f));
        buttons.add(new ButtonSpec("RB", MappingStore.ACTION_RB, 0.76625f, 0.1025f));
        // Start / Select / R3
        buttons.add(new ButtonSpec("Select", MappingStore.ACTION_SELECT, 0.05125f, 0.1025f));
        buttons.add(new ButtonSpec("Start", MappingStore.ACTION_START, 0.12625f, 0.1025f));
        buttons.add(new ButtonSpec("R3", MappingStore.ACTION_R3, 0.7675f, 0.425f));
        List<Layout> list = new ArrayList<>();
        list.add(new Layout(DEFAULT_NAME, buttons));
        return list;
    }

    static List<Layout> loadAll(Context context) {
        String raw = prefs(context).getString(KEY_LAYOUTS, null);
        if (raw == null)
            return defaultLayouts();
        try {
            JSONArray array = new JSONArray(raw);
            List<Layout> layouts = new ArrayList<>();
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj = array.optJSONObject(i);
                if (obj == null)
                    continue;
                String name = obj.optString("name", "").trim();
                if (name.isEmpty())
                    continue;
                List<ButtonSpec> buttons = new ArrayList<>();
                JSONArray arr = obj.optJSONArray("buttons");
                if (arr != null) {
                    for (int j = 0; j < arr.length(); j++) {
                        JSONObject b = arr.optJSONObject(j);
                        if (b == null)
                            continue;
                        int action = b.optInt("action", -1);
                        if (action < 1 || action > MappingStore.ACTION_LS_RIGHT)
                            continue;
                        String label = b.optString("label", "");
                        float x = (float) b.optDouble("x", 0.5);
                        float y = (float) b.optDouble("y", 0.5);
                        buttons.add(new ButtonSpec(label, action, x, y));
                    }
                }
                layouts.add(new Layout(name, buttons));
            }
            return layouts.isEmpty() ? defaultLayouts() : layouts;
        } catch (Exception e) {
            return defaultLayouts();
        }
    }

    static void saveAll(Context context, List<Layout> layouts) {
        JSONArray array = new JSONArray();
        for (Layout layout : layouts) {
            try {
                JSONObject obj = new JSONObject();
                obj.put("name", layout.name);
                JSONArray buttons = new JSONArray();
                for (ButtonSpec spec : layout.buttons) {
                    JSONObject b = new JSONObject();
                    b.put("label", spec.label);
                    b.put("action", spec.action);
                    b.put("x", spec.x);
                    b.put("y", spec.y);
                    buttons.put(b);
                }
                obj.put("buttons", buttons);
                array.put(obj);
            } catch (Exception ignored) {
            }
        }
        prefs(context).edit().putString(KEY_LAYOUTS, array.toString()).apply();
    }

    static String defaultName(Context context) {
        String stored = prefs(context).getString(KEY_DEFAULT, null);
        List<Layout> layouts = loadAll(context);
        if (stored != null) {
            for (Layout layout : layouts) {
                if (layout.name.equals(stored))
                    return stored;
            }
        }
        return layouts.get(0).name;
    }

    static void setDefaultName(Context context, String name) {
        prefs(context).edit().putString(KEY_DEFAULT, name).apply();
    }

    static Layout findByName(List<Layout> layouts, String name) {
        if (name != null) {
            for (Layout layout : layouts) {
                if (layout.name.equals(name))
                    return layout;
            }
        }
        return layouts.isEmpty() ? defaultLayouts().get(0) : layouts.get(0);
    }

    static Layout defaultLayout(Context context) {
        return findByName(loadAll(context), defaultName(context));
    }

    static Map<String, String> appAssignments(Context context) {
        Map<String, String> map = new LinkedHashMap<>();
        String raw = prefs(context).getString(KEY_APP_LAYOUTS, null);
        if (raw == null)
            return map;
        try {
            JSONObject obj = new JSONObject(raw);
            JSONArray names = obj.names();
            if (names == null)
                return map;
            for (int i = 0; i < names.length(); i++) {
                String pkg = names.optString(i);
                String layout = obj.optString(pkg, "");
                if (!pkg.isEmpty() && !layout.isEmpty())
                    map.put(pkg, layout);
            }
        } catch (Exception ignored) {
        }
        return map;
    }

    static void assignLayout(Context context, String pkg, String layoutName) {
        Map<String, String> map = appAssignments(context);
        if (layoutName == null || layoutName.isEmpty())
            map.remove(pkg);
        else
            map.put(pkg, layoutName);
        JSONObject obj = new JSONObject();
        for (Map.Entry<String, String> e : map.entrySet()) {
            try {
                obj.put(e.getKey(), e.getValue());
            } catch (Exception ignored) {
            }
        }
        prefs(context).edit().putString(KEY_APP_LAYOUTS, obj.toString()).apply();
    }

    static String assignedName(Context context, String pkg) {
        if (pkg == null)
            return null;
        return appAssignments(context).get(pkg);
    }

    /** Layout used for a target package: its assignment if valid, else default. */
    static Layout forPackage(Context context, String pkg) {
        List<Layout> layouts = loadAll(context);
        String assigned = assignedName(context, pkg);
        if (assigned != null)
            return findByName(layouts, assigned);
        return findByName(layouts, defaultName(context));
    }

    static String displayNameForPackage(Context context, String pkg) {
        List<Layout> layouts = loadAll(context);
        String assigned = assignedName(context, pkg);
        if (assigned != null) {
            for (Layout l : layouts) {
                if (l.name.equals(assigned))
                    return l.name;
            }
        }
        return defaultName(context);
    }

    static void renameLayoutReferences(Context context, String oldName, String newName) {
        if (oldName == null || newName == null)
            return;
        if (oldName.equals(defaultName(context)))
            setDefaultName(context, newName);
        Map<String, String> map = appAssignments(context);
        boolean changed = false;
        for (Map.Entry<String, String> e : map.entrySet()) {
            if (oldName.equals(e.getValue())) {
                e.setValue(newName);
                changed = true;
            }
        }
        if (changed) {
            JSONObject obj = new JSONObject();
            for (Map.Entry<String, String> e : map.entrySet()) {
                try {
                    obj.put(e.getKey(), e.getValue());
                } catch (Exception ignored) {
                }
            }
            prefs(context).edit().putString(KEY_APP_LAYOUTS, obj.toString()).apply();
        }
    }

    static void clearLayoutReferences(Context context, String removedName) {
        if (removedName == null)
            return;
        if (removedName.equals(defaultName(context))) {
            prefs(context).edit().remove(KEY_DEFAULT).apply();
        }
        Map<String, String> map = appAssignments(context);
        boolean changed = false;
        List<String> removeKeys = new ArrayList<>();
        for (Map.Entry<String, String> e : map.entrySet()) {
            if (removedName.equals(e.getValue())) {
                removeKeys.add(e.getKey());
                changed = true;
            }
        }
        for (String k : removeKeys)
            map.remove(k);
        if (changed) {
            JSONObject obj = new JSONObject();
            for (Map.Entry<String, String> e : map.entrySet()) {
                try {
                    obj.put(e.getKey(), e.getValue());
                } catch (Exception ignored) {
                }
            }
            prefs(context).edit().putString(KEY_APP_LAYOUTS, obj.toString()).apply();
        }
    }
}
