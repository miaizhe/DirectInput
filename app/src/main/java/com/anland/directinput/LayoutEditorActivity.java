package com.anland.directinput;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/** Editor for on-screen virtual gamepad button layout profiles. */
public class LayoutEditorActivity extends Activity {
    private List<LayoutStore.Layout> layouts;
    private int currentIndex;
    private Button schemeButton;
    private LinearLayout buttonsContainer;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        layouts = new ArrayList<>(LayoutStore.loadAll(this));
        currentIndex = 0;
        String defaultName = LayoutStore.defaultName(this);
        for (int i = 0; i < layouts.size(); i++) {
            if (layouts.get(i).name.equals(defaultName)) {
                currentIndex = i;
                break;
            }
        }
        buildUi();
        refreshSchemeUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        DirectInputController.get(this).onForegroundPackage(getPackageName());
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private LayoutStore.Layout current() {
        if (currentIndex < 0 || currentIndex >= layouts.size())
            currentIndex = 0;
        return layouts.get(currentIndex);
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(24), dp(20), dp(32));
        scroll.addView(root);
        setContentView(scroll);

        TextView title = new TextView(this);
        title.setText(R.string.layout_title);
        title.setTextSize(24);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView hint = new TextView(this);
        hint.setText(R.string.layout_hint);
        hint.setTextSize(13);
        hint.setLineSpacing(dp(2), 1f);
        hint.setPadding(0, dp(8), 0, dp(12));
        root.addView(hint);

        schemeButton = new Button(this);
        schemeButton.setOnClickListener(v -> showSchemePicker());
        root.addView(schemeButton, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout schemeRow1 = new LinearLayout(this);
        Button newScheme = new Button(this);
        newScheme.setText(R.string.layout_new);
        newScheme.setOnClickListener(v -> promptNewScheme());
        schemeRow1.addView(newScheme, new LinearLayout.LayoutParams(0, -2, 1f));
        Button renameScheme = new Button(this);
        renameScheme.setText(R.string.layout_rename);
        renameScheme.setOnClickListener(v -> promptRenameScheme());
        schemeRow1.addView(renameScheme, new LinearLayout.LayoutParams(0, -2, 1f));
        root.addView(schemeRow1);

        LinearLayout schemeRow2 = new LinearLayout(this);
        Button deleteScheme = new Button(this);
        deleteScheme.setText(R.string.layout_delete);
        deleteScheme.setOnClickListener(v -> confirmDeleteScheme());
        schemeRow2.addView(deleteScheme, new LinearLayout.LayoutParams(0, -2, 1f));
        Button setDefault = new Button(this);
        setDefault.setText(R.string.layout_set_default);
        setDefault.setOnClickListener(v -> {
            LayoutStore.setDefaultName(this, current().name);
            refreshSchemeUi();
            Toast.makeText(this, getString(R.string.layout_default_set, current().name),
                    Toast.LENGTH_SHORT).show();
        });
        schemeRow2.addView(setDefault, new LinearLayout.LayoutParams(0, -2, 1f));
        root.addView(schemeRow2);

        LinearLayout addRow = new LinearLayout(this);
        Button add = new Button(this);
        add.setText(R.string.layout_add_button);
        add.setOnClickListener(v -> editButton(null));
        addRow.addView(add, new LinearLayout.LayoutParams(0, -2, 1f));
        Button save = new Button(this);
        save.setText(R.string.layout_save);
        save.setOnClickListener(v -> {
            LayoutStore.saveAll(this, layouts);
            Toast.makeText(this, getString(R.string.layout_saved, current().name),
                    Toast.LENGTH_SHORT).show();
        });
        addRow.addView(save, new LinearLayout.LayoutParams(0, -2, 1f));
        root.addView(addRow);

        buttonsContainer = new LinearLayout(this);
        buttonsContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(buttonsContainer);

        Button done = new Button(this);
        done.setText(R.string.mapping_done);
        done.setOnClickListener(v -> finish());
        LinearLayout.LayoutParams doneParams = new LinearLayout.LayoutParams(-1, -2);
        doneParams.topMargin = dp(12);
        root.addView(done, doneParams);
    }

    private void refreshSchemeUi() {
        LayoutStore.Layout layout = current();
        boolean isDefault = layout.name.equals(LayoutStore.defaultName(this));
        schemeButton.setText(getString(R.string.layout_current_scheme,
                layout.name + (isDefault ? getString(R.string.layout_default_suffix) : "")));
        buttonsContainer.removeAllViews();
        if (layout.buttons.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(R.string.layout_empty_buttons);
            empty.setPadding(dp(4), dp(16), 0, dp(16));
            buttonsContainer.addView(empty);
            return;
        }
        for (int i = 0; i < layout.buttons.size(); i++) {
            final int index = i;
            LayoutStore.ButtonSpec spec = layout.buttons.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(6), 0, dp(6));

            TextView text = new TextView(this);
            text.setText(spec.label.replace("\n", " / ") + "\n"
                    + MappingStore.actionLabel(spec.action)
                    + String.format("  @ %d%%, %d%%",
                    Math.round(spec.x * 100f), Math.round(spec.y * 100f)));
            text.setTextSize(13);
            row.addView(text, new LinearLayout.LayoutParams(0, -2, 1f));

            Button edit = new Button(this);
            edit.setText(R.string.layout_edit_button);
            edit.setOnClickListener(v -> editButton(index));
            row.addView(edit);

            Button remove = new Button(this);
            remove.setText(R.string.remove);
            remove.setOnClickListener(v -> {
                if (index >= 0 && index < current().buttons.size()) {
                    current().buttons.remove(index);
                    persist();
                    refreshSchemeUi();
                }
            });
            row.addView(remove);
            buttonsContainer.addView(row);
        }
    }

    private void persist() {
        LayoutStore.saveAll(this, layouts);
    }

    private void showSchemePicker() {
        String[] names = new String[layouts.size()];
        for (int i = 0; i < layouts.size(); i++)
            names[i] = layouts.get(i).name;
        new AlertDialog.Builder(this)
                .setTitle(R.string.layout_choose_scheme)
                .setItems(names, (dialog, which) -> {
                    currentIndex = which;
                    refreshSchemeUi();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void promptNewScheme() {
        EditText input = new EditText(this);
        input.setHint(R.string.layout_name_hint);
        input.setSingleLine(true);
        new AlertDialog.Builder(this)
                .setTitle(R.string.layout_new)
                .setView(input)
                .setPositiveButton(R.string.ok, (dialog, which) -> {
                    String name = input.getText().toString().trim();
                    if (!validNewName(name, null))
                        return;
                    LayoutStore.Layout copy = current().copy();
                    copy.name = name;
                    layouts.add(copy);
                    currentIndex = layouts.size() - 1;
                    persist();
                    refreshSchemeUi();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void promptRenameScheme() {
        LayoutStore.Layout layout = current();
        EditText input = new EditText(this);
        input.setText(layout.name);
        input.setSingleLine(true);
        new AlertDialog.Builder(this)
                .setTitle(R.string.layout_rename)
                .setView(input)
                .setPositiveButton(R.string.ok, (dialog, which) -> {
                    String name = input.getText().toString().trim();
                    if (!validNewName(name, layout.name))
                        return;
                    String old = layout.name;
                    layout.name = name;
                    LayoutStore.renameLayoutReferences(this, old, name);
                    persist();
                    refreshSchemeUi();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private boolean validNewName(String name, String ignoreExisting) {
        if (name.isEmpty()) {
            Toast.makeText(this, R.string.layout_name_empty, Toast.LENGTH_SHORT).show();
            return false;
        }
        for (LayoutStore.Layout layout : layouts) {
            if (layout.name.equals(name) && !layout.name.equals(ignoreExisting)) {
                Toast.makeText(this, R.string.layout_name_duplicate, Toast.LENGTH_SHORT).show();
                return false;
            }
        }
        return true;
    }

    private void confirmDeleteScheme() {
        LayoutStore.Layout layout = current();
        if (layouts.size() <= 1) {
            Toast.makeText(this, R.string.layout_cannot_delete_last, Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.layout_delete)
                .setMessage(getString(R.string.layout_delete_confirm, layout.name))
                .setPositiveButton(R.string.ok, (dialog, which) -> {
                    String removed = layout.name;
                    layouts.remove(currentIndex);
                    currentIndex = 0;
                    LayoutStore.saveAll(this, layouts);
                    LayoutStore.clearLayoutReferences(this, removed);
                    refreshSchemeUi();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void editButton(Integer index) {
        LayoutStore.Layout layout = current();
        final int actionInit;
        final String labelInit;
        final float xInit;
        final float yInit;
        if (index != null && index >= 0 && index < layout.buttons.size()) {
            LayoutStore.ButtonSpec spec = layout.buttons.get(index);
            actionInit = spec.action;
            labelInit = spec.label;
            xInit = spec.x;
            yInit = spec.y;
        } else {
            actionInit = MappingStore.ACTION_A;
            labelInit = MappingStore.actionLabel(MappingStore.ACTION_A);
            xInit = 0.5f;
            yInit = 0.5f;
        }

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(20), dp(12), dp(20), dp(4));

        EditText labelInput = new EditText(this);
        labelInput.setHint(R.string.layout_label_hint);
        labelInput.setSingleLine(false);
        labelInput.setMaxLines(2);
        labelInput.setImeOptions(EditorInfo.IME_ACTION_DONE);
        labelInput.setText(labelInit);
        panel.addView(labelInput);

        final int[] selectedAction = {actionInit};
        Button actionButton = new Button(this);
        actionButton.setText(getString(R.string.layout_function_prefix,
                MappingStore.actionLabel(selectedAction[0])));
        actionButton.setOnClickListener(v -> {
            String[] labels = new String[MappingStore.ACTIONS.length];
            for (int i = 0; i < labels.length; i++)
                labels[i] = MappingStore.actionLabel(MappingStore.ACTIONS[i]);
            new AlertDialog.Builder(this)
                    .setTitle(R.string.mapping_choose_action)
                    .setItems(labels, (dialog, which) -> {
                        selectedAction[0] = MappingStore.ACTIONS[which];
                        actionButton.setText(getString(R.string.layout_function_prefix,
                                MappingStore.actionLabel(selectedAction[0])));
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .show();
        });
        panel.addView(actionButton);

        TextView xLabel = new TextView(this);
        SeekBar xSeek = new SeekBar(this);
        xSeek.setMax(1000);
        xSeek.setProgress(Math.round(xInit * 1000f));
        xLabel.setText(getString(R.string.layout_position_x,
                Math.round(xInit * 100f)));
        xSeek.setOnSeekBarChangeListener(new SimpleSeekListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                xLabel.setText(getString(R.string.layout_position_x,
                        Math.round(progress / 10f)));
            }
        });
        panel.addView(xLabel);
        panel.addView(xSeek);

        TextView yLabel = new TextView(this);
        SeekBar ySeek = new SeekBar(this);
        ySeek.setMax(1000);
        ySeek.setProgress(Math.round(yInit * 1000f));
        yLabel.setText(getString(R.string.layout_position_y,
                Math.round(yInit * 100f)));
        ySeek.setOnSeekBarChangeListener(new SimpleSeekListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                yLabel.setText(getString(R.string.layout_position_y,
                        Math.round(progress / 10f)));
            }
        });
        panel.addView(yLabel);
        panel.addView(ySeek);

        new AlertDialog.Builder(this)
                .setTitle(index == null ? R.string.layout_add_button : R.string.layout_edit_button)
                .setView(panel)
                .setPositiveButton(R.string.ok, (dialog, which) -> {
                    String label = labelInput.getText().toString();
                    if (label.trim().isEmpty())
                        label = MappingStore.actionLabel(selectedAction[0]);
                    LayoutStore.ButtonSpec spec = new LayoutStore.ButtonSpec(label,
                            selectedAction[0], xSeek.getProgress() / 1000f,
                            ySeek.getProgress() / 1000f);
                    if (index == null)
                        layout.buttons.add(spec);
                    else
                        layout.buttons.set(index, spec);
                    persist();
                    refreshSchemeUi();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private abstract static class SimpleSeekListener implements SeekBar.OnSeekBarChangeListener {
        @Override
        public void onStartTrackingTouch(SeekBar seekBar) {
        }

        @Override
        public void onStopTrackingTouch(SeekBar seekBar) {
        }
    }
}
