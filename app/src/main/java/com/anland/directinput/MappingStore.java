package com.anland.directinput;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Customizable keyboard/mouse -> virtual gamepad mapping.
 *
 * <p>Stored as JSON in SharedPreferences for the UI and published as a small
 * line-oriented mapping.conf for the root helper (root helper parses it in C):
 *
 * <pre>
 * version 1
 * key 17 17      # W -> left stick up
 * mouse 272 3    # mouse left -> X
 * </pre>
 *
 * Action IDs MUST stay in sync with enum gamepad_action in jni/input_direct.c.
 */
final class MappingStore {
    static final int SOURCE_KEY = 0;
    static final int SOURCE_MOUSE = 1;

    static final int ACTION_A = 1;
    static final int ACTION_B = 2;
    static final int ACTION_X = 3;
    static final int ACTION_Y = 4;
    static final int ACTION_LB = 5;
    static final int ACTION_RB = 6;
    static final int ACTION_LT = 7;
    static final int ACTION_RT = 8;
    static final int ACTION_START = 9;
    static final int ACTION_SELECT = 10;
    static final int ACTION_L3 = 11;
    static final int ACTION_R3 = 12;
    static final int ACTION_DPAD_UP = 13;
    static final int ACTION_DPAD_DOWN = 14;
    static final int ACTION_DPAD_LEFT = 15;
    static final int ACTION_DPAD_RIGHT = 16;
    static final int ACTION_LS_UP = 17;
    static final int ACTION_LS_DOWN = 18;
    static final int ACTION_LS_LEFT = 19;
    static final int ACTION_LS_RIGHT = 20;

    static final int[] ACTIONS = {
            ACTION_A, ACTION_B, ACTION_X, ACTION_Y,
            ACTION_LB, ACTION_RB, ACTION_LT, ACTION_RT,
            ACTION_START, ACTION_SELECT, ACTION_L3, ACTION_R3,
            ACTION_DPAD_UP, ACTION_DPAD_DOWN, ACTION_DPAD_LEFT, ACTION_DPAD_RIGHT,
            ACTION_LS_UP, ACTION_LS_DOWN, ACTION_LS_LEFT, ACTION_LS_RIGHT,
    };

    private static final String KEY_MAPPING = "gamepad_mapping";
    private static final int MAX_RULES = 128;

    static final class Rule {
        final int sourceType;
        final int sourceCode;
        final int action;
        final String sourceLabel;

        Rule(int sourceType, int sourceCode, String sourceLabel, int action) {
            this.sourceType = sourceType;
            this.sourceCode = sourceCode;
            this.sourceLabel = sourceLabel;
            this.action = action;
        }
    }

    private MappingStore() {
    }

    static String actionLabel(int action) {
        switch (action) {
            case ACTION_A: return "A（跳跃/确认）";
            case ACTION_B: return "B（冲刺/取消）";
            case ACTION_X: return "X（普通攻击）";
            case ACTION_Y: return "Y（互动）";
            case ACTION_LB: return "LB";
            case ACTION_RB: return "RB（元素战技）";
            case ACTION_LT: return "LT";
            case ACTION_RT: return "RT（元素爆发）";
            case ACTION_START: return "Start";
            case ACTION_SELECT: return "Select";
            case ACTION_L3: return "L3";
            case ACTION_R3: return "R3（元素视野）";
            case ACTION_DPAD_UP: return "十字键 上";
            case ACTION_DPAD_DOWN: return "十字键 下";
            case ACTION_DPAD_LEFT: return "十字键 左";
            case ACTION_DPAD_RIGHT: return "十字键 右";
            case ACTION_LS_UP: return "左摇杆 上";
            case ACTION_LS_DOWN: return "左摇杆 下";
            case ACTION_LS_LEFT: return "左摇杆 左";
            case ACTION_LS_RIGHT: return "左摇杆 右";
            default: return "未知动作 " + action;
        }
    }

    /** Default mapping matching install_default_gamepad_mapping() in input_direct.c. */
    static List<Rule> defaults() {
        List<Rule> rules = new ArrayList<>();
        rules.add(new Rule(SOURCE_KEY, 17, "W", ACTION_LS_UP));
        rules.add(new Rule(SOURCE_KEY, 31, "S", ACTION_LS_DOWN));
        rules.add(new Rule(SOURCE_KEY, 30, "A", ACTION_LS_LEFT));
        rules.add(new Rule(SOURCE_KEY, 32, "D", ACTION_LS_RIGHT));
        rules.add(new Rule(SOURCE_KEY, 57, "Space", ACTION_A));
        rules.add(new Rule(SOURCE_KEY, 36, "J", ACTION_X));
        rules.add(new Rule(SOURCE_MOUSE, 272, "鼠标左键", ACTION_X));
        rules.add(new Rule(SOURCE_KEY, 42, "Left Shift", ACTION_B));
        rules.add(new Rule(SOURCE_KEY, 54, "Right Shift", ACTION_B));
        rules.add(new Rule(SOURCE_MOUSE, 273, "鼠标右键", ACTION_B));
        rules.add(new Rule(SOURCE_KEY, 33, "F", ACTION_Y));
        rules.add(new Rule(SOURCE_KEY, 18, "E", ACTION_RB));
        rules.add(new Rule(SOURCE_KEY, 16, "Q", ACTION_RT));
        rules.add(new Rule(SOURCE_KEY, 2, "1", ACTION_DPAD_UP));
        rules.add(new Rule(SOURCE_KEY, 3, "2", ACTION_DPAD_RIGHT));
        rules.add(new Rule(SOURCE_KEY, 4, "3", ACTION_DPAD_DOWN));
        rules.add(new Rule(SOURCE_KEY, 5, "4", ACTION_DPAD_LEFT));
        rules.add(new Rule(SOURCE_KEY, 1, "Esc", ACTION_START));
        rules.add(new Rule(SOURCE_KEY, 15, "Tab", ACTION_SELECT));
        rules.add(new Rule(SOURCE_MOUSE, 274, "鼠标中键", ACTION_R3));
        return rules;
    }

    static List<Rule> load(Context context) {
        SharedPreferences sp = context.getApplicationContext()
                .getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE);
        String raw = sp.getString(KEY_MAPPING, null);
        if (raw == null)
            return defaults();
        try {
            JSONArray array = new JSONArray(raw);
            List<Rule> rules = new ArrayList<>();
            for (int i = 0; i < array.length() && rules.size() < MAX_RULES; i++) {
                JSONObject obj = array.optJSONObject(i);
                if (obj == null)
                    continue;
                int type = obj.optInt("t", SOURCE_KEY);
                int code = obj.optInt("c", -1);
                int action = obj.optInt("a", -1);
                String label = obj.optString("l", defaultSourceLabel(type, code));
                if ((type != SOURCE_KEY && type != SOURCE_MOUSE) || code < 0
                        || action <= 0 || action > 20)
                    continue;
                rules.add(new Rule(type, code, label, action));
            }
            return rules;
        } catch (Exception e) {
            return defaults();
        }
    }

    static void save(Context context, List<Rule> rules) {
        JSONArray array = new JSONArray();
        for (int i = 0; i < rules.size() && i < MAX_RULES; i++) {
            Rule rule = rules.get(i);
            try {
                JSONObject obj = new JSONObject();
                obj.put("t", rule.sourceType);
                obj.put("c", rule.sourceCode);
                obj.put("a", rule.action);
                obj.put("l", rule.sourceLabel);
                array.put(obj);
            } catch (Exception ignored) {
            }
        }
        context.getApplicationContext()
                .getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)
                .edit().putString(KEY_MAPPING, array.toString()).apply();
    }

    static String defaultSourceLabel(int type, int code) {
        if (type == SOURCE_MOUSE) {
            switch (code) {
                case 272: return "鼠标左键";
                case 273: return "鼠标右键";
                case 274: return "鼠标中键";
                case 275: return "鼠标侧键1";
                case 276: return "鼠标侧键2";
                default: return "鼠标按键 " + code;
            }
        }
        return "按键 " + code;
    }

    /** Line format consumed by load_gamepad_mapping() in input_direct.c. */
    static String helperText(List<Rule> rules) {
        StringBuilder sb = new StringBuilder("version 1\n");
        for (Rule rule : rules) {
            if (rule.sourceCode < 0 || rule.action <= 0 || rule.action > 20)
                continue;
            sb.append(rule.sourceType == SOURCE_MOUSE ? "mouse " : "key ")
                    .append(rule.sourceCode).append(' ')
                    .append(rule.action).append('\n');
        }
        return sb.toString();
    }
}
