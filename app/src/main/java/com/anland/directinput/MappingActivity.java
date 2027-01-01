package com.anland.directinput;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/** Editor for keyboard/mouse -> virtual gamepad mappings. */
public class MappingActivity extends Activity {
    private static final int[] MOUSE_CODES = {272, 273, 274, 275, 276};

    private List<MappingStore.Rule> rules;
    private LinearLayout listContainer;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        rules = new ArrayList<>(MappingStore.load(this));
        buildUi();
        rebuildList();
    }

    @Override
    protected void onResume() {
        super.onResume();
        DirectInputController.get(this).onForegroundPackage(getPackageName());
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(24), dp(20), dp(32));
        scroll.addView(root);
        setContentView(scroll);

        TextView title = new TextView(this);
        title.setText(R.string.mapping_title);
        title.setTextSize(24);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView hint = new TextView(this);
        hint.setText(R.string.mapping_hint);
        hint.setTextSize(13);
        hint.setLineSpacing(dp(2), 1f);
        hint.setPadding(0, dp(8), 0, dp(12));
        root.addView(hint);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        Button add = new Button(this);
        add.setText(R.string.mapping_add);
        add.setOnClickListener(v -> showActionPicker());
        buttons.addView(add, new LinearLayout.LayoutParams(0, -2, 1f));

        Button reset = new Button(this);
        reset.setText(R.string.mapping_reset);
        reset.setOnClickListener(v -> {
            rules = new ArrayList<>(MappingStore.defaults());
            saveAndApply();
            rebuildList();
            Toast.makeText(this, R.string.mapping_reset_done, Toast.LENGTH_SHORT).show();
        });
        buttons.addView(reset, new LinearLayout.LayoutParams(0, -2, 1f));
        root.addView(buttons);

        Button clear = new Button(this);
        clear.setText(R.string.mapping_clear);
        clear.setOnClickListener(v -> {
            rules.clear();
            saveAndApply();
            rebuildList();
        });
        root.addView(clear, new LinearLayout.LayoutParams(-1, -2));

        listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(listContainer);

        Button done = new Button(this);
        done.setText(R.string.mapping_done);
        done.setOnClickListener(v -> finish());
        LinearLayout.LayoutParams doneParams = new LinearLayout.LayoutParams(-1, -2);
        doneParams.topMargin = dp(12);
        root.addView(done, doneParams);
    }

    private void rebuildList() {
        listContainer.removeAllViews();
        if (rules.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(R.string.mapping_empty);
            empty.setPadding(dp(4), dp(16), 0, dp(16));
            listContainer.addView(empty);
            return;
        }
        for (int i = 0; i < rules.size(); i++) {
            final int index = i;
            MappingStore.Rule rule = rules.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(6), 0, dp(6));

            TextView text = new TextView(this);
            text.setText(rule.sourceLabel + "  →  " + MappingStore.actionLabel(rule.action));
            text.setTextSize(14);
            row.addView(text, new LinearLayout.LayoutParams(0, -2, 1f));

            Button remove = new Button(this);
            remove.setText(R.string.remove);
            remove.setOnClickListener(v -> {
                if (index >= 0 && index < rules.size()) {
                    rules.remove(index);
                    saveAndApply();
                    rebuildList();
                }
            });
            row.addView(remove);
            listContainer.addView(row);
        }
    }

    private void saveAndApply() {
        MappingStore.save(this, rules);
        Prefs.publishAsync(getApplicationContext());
        DirectInputController.get(this).onConfigChanged();
    }

    private void showActionPicker() {
        String[] labels = new String[MappingStore.ACTIONS.length];
        for (int i = 0; i < labels.length; i++)
            labels[i] = MappingStore.actionLabel(MappingStore.ACTIONS[i]);
        new AlertDialog.Builder(this)
                .setTitle(R.string.mapping_choose_action)
                .setItems(labels, (dialog, which) -> showSourcePicker(MappingStore.ACTIONS[which]))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void showSourcePicker(int action) {
        String[] items = {
                getString(R.string.mapping_capture_key),
                getString(R.string.mapping_mouse_button),
        };
        new AlertDialog.Builder(this)
                .setTitle(R.string.mapping_choose_source)
                .setItems(items, (dialog, which) -> {
                    if (which == 0)
                        captureKey(action);
                    else
                        showMouseButtonPicker(action);
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void showMouseButtonPicker(int action) {
        final String[] labels = new String[MOUSE_CODES.length];
        for (int i = 0; i < MOUSE_CODES.length; i++)
            labels[i] = MappingStore.defaultSourceLabel(MappingStore.SOURCE_MOUSE, MOUSE_CODES[i]);
        new AlertDialog.Builder(this)
                .setTitle(R.string.mapping_mouse_button)
                .setItems(labels, (dialog, which) -> addRule(MappingStore.SOURCE_MOUSE,
                        MOUSE_CODES[which], labels[which], action))
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void captureKey(int action) {
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.mapping_capture_hint)
                .setMessage(R.string.mapping_capture_message)
                .setNegativeButton(R.string.cancel, null)
                .create();
        dialog.setOnKeyListener((d, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN || event.getRepeatCount() > 0)
                return true;
            int scan = event.getScanCode();
            if (scan <= 0) {
                Toast.makeText(this, R.string.mapping_no_scancode, Toast.LENGTH_SHORT).show();
                return true;
            }
            String name = KeyEvent.keyCodeToString(event.getKeyCode());
            if (name.startsWith("KEYCODE_"))
                name = name.substring("KEYCODE_".length());
            String label = name + " (scan " + scan + ")";
            addRule(MappingStore.SOURCE_KEY, scan, label, action);
            d.dismiss();
            return true;
        });
        dialog.show();
    }

    private void addRule(int sourceType, int sourceCode, String sourceLabel, int action) {
        for (MappingStore.Rule existing : rules) {
            if (existing.sourceType == sourceType && existing.sourceCode == sourceCode
                    && existing.action == action) {
                Toast.makeText(this, R.string.mapping_duplicate, Toast.LENGTH_SHORT).show();
                return;
            }
        }
        rules.add(new MappingStore.Rule(sourceType, sourceCode, sourceLabel, action));
        saveAndApply();
        rebuildList();
    }
}
