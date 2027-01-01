package com.anland.directinput;

import android.Manifest;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.net.Uri;
import android.provider.Settings;
import android.view.Gravity;
import android.view.accessibility.AccessibilityManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Settings screen: choose target apps and engines (Root and/or LSPosed). */
public class MainActivity extends Activity {
    private static final Pattern PACKAGE_NAME =
            Pattern.compile("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$");

    private Prefs prefs;
    private boolean updating;
    private Switch masterSwitch;
    private Switch rootSwitch;
    private Switch lspSwitch;
    private Switch blockSwitch;
    private RadioGroup modeGroup;
    private RadioButton modeGamepad;
    private RadioButton modeKeyboard;
    private Switch overlaySwitch;
    private TextView statusView;
    private TextView stateView;
    private LinearLayout targetsContainer;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private AlertDialog disclaimerDialog;
    private Runnable disclaimerCountdown;

    private final BroadcastReceiver stateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            refreshState();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new Prefs(this);
        buildUi();
        requestNotificationPermissionIfNeeded();
        showDisclaimerIfNeeded();
    }

    private void showDisclaimerIfNeeded() {
        if (prefs.disclaimerAccepted())
            return;
        cancelDisclaimerCountdown();
        disclaimerDialog = new AlertDialog.Builder(this)
                .setTitle(R.string.disclaimer_title)
                .setMessage(R.string.disclaimer_text)
                .setCancelable(false)
                .setPositiveButton(R.string.disclaimer_accept, null)
                .setNegativeButton(R.string.disclaimer_decline, (dialog, which) -> {
                    finish();
                })
                .create();
        disclaimerDialog.setOnShowListener(dialog -> {
            Button accept = disclaimerDialog.getButton(AlertDialog.BUTTON_POSITIVE);
            accept.setEnabled(false);
            final int[] remaining = {10};
            accept.setText(getString(R.string.disclaimer_accept_countdown, remaining[0]));
            disclaimerCountdown = new Runnable() {
                @Override
                public void run() {
                    if (disclaimerDialog == null || !disclaimerDialog.isShowing())
                        return;
                    remaining[0]--;
                    if (remaining[0] <= 0) {
                        accept.setEnabled(true);
                        accept.setText(R.string.disclaimer_accept);
                    } else {
                        accept.setText(getString(R.string.disclaimer_accept_countdown,
                                remaining[0]));
                        mainHandler.postDelayed(this, 1000);
                    }
                }
            };
            mainHandler.postDelayed(disclaimerCountdown, 1000);
            accept.setOnClickListener(v -> {
                prefs.setDisclaimerAccepted(true);
                Prefs.publishAsync(getApplicationContext());
                cancelDisclaimerCountdown();
            });
        });
        disclaimerDialog.setOnDismissListener(dialog -> cancelDisclaimerCountdown());
        disclaimerDialog.show();
    }

    private void cancelDisclaimerCountdown() {
        if (disclaimerCountdown != null) {
            mainHandler.removeCallbacks(disclaimerCountdown);
            disclaimerCountdown = null;
        }
        if (disclaimerDialog != null && disclaimerDialog.isShowing()) {
            try {
                disclaimerDialog.dismiss();
            } catch (Exception ignored) {
            }
        }
        disclaimerDialog = null;
    }

    @Override
    protected void onDestroy() {
        cancelDisclaimerCountdown();
        super.onDestroy();
    }

    private void showDisclaimerDialog() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.disclaimer_title)
                .setMessage(R.string.disclaimer_text)
                .setPositiveButton(R.string.disclaimer_close, null)
                .show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Opening the settings UI means the user left the target app: stop any
        // active takeover and release the helper/overlay.
        DirectInputController.get(this).onForegroundPackage(getPackageName());
        bindPrefs();
        refreshTargets();
        refreshState();
        IntentFilter filter = new IntentFilter(DirectInputController.ACTION_STATE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            registerReceiver(stateReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        else
            registerReceiver(stateReceiver, filter);
        checkStatusAsync();
    }

    @Override
    protected void onPause() {
        try {
            unregisterReceiver(stateReceiver);
        } catch (IllegalArgumentException ignored) {
        }
        super.onPause();
    }

    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 7);
        }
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
        title.setText(R.string.title);
        title.setTextSize(26);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText(R.string.subtitle);
        subtitle.setTextSize(14);
        subtitle.setPadding(0, dp(4), 0, dp(12));
        root.addView(subtitle);

        statusView = new TextView(this);
        statusView.setTextSize(13);
        statusView.setPadding(dp(12), dp(10), dp(12), dp(10));
        statusView.setBackgroundColor(0xFFF2F4F7);
        root.addView(statusView);

        stateView = new TextView(this);
        stateView.setTextSize(14);
        stateView.setPadding(0, dp(10), 0, dp(4));
        root.addView(stateView);

        masterSwitch = addSwitch(root, R.string.master_switch, () -> prefs.setEnabled(masterSwitch.isChecked()));
        rootSwitch = addSwitch(root, R.string.root_switch, () -> prefs.setRootEnabled(rootSwitch.isChecked()));
        lspSwitch = addSwitch(root, R.string.lsp_switch, () -> prefs.setLspEnabled(lspSwitch.isChecked()));
        blockSwitch = addSwitch(root, R.string.block_switch, () -> prefs.setBlockSystemKeys(blockSwitch.isChecked()));

        TextView modeTitle = new TextView(this);
        modeTitle.setText(R.string.mode_title);
        modeTitle.setTextSize(15);
        modeTitle.setPadding(0, dp(8), 0, 0);
        root.addView(modeTitle);
        modeGroup = new RadioGroup(this);
        modeGroup.setOrientation(RadioGroup.HORIZONTAL);
        modeGamepad = new RadioButton(this);
        modeGamepad.setText(R.string.mode_gamepad);
        modeGamepad.setTextSize(15);
        modeKeyboard = new RadioButton(this);
        modeKeyboard.setText(R.string.mode_keyboard);
        modeKeyboard.setTextSize(15);
        modeGroup.addView(modeGamepad);
        modeGroup.addView(modeKeyboard);
        modeGroup.setOnCheckedChangeListener((group, checkedId) -> {
            if (updating)
                return;
            prefs.setGamepadMode(modeGamepad.isChecked());
            Prefs.publishAsync(getApplicationContext());
            DirectInputController.get(this).onConfigChanged();
        });
        root.addView(modeGroup);
        TextView modeHint = new TextView(this);
        modeHint.setText(R.string.mode_hint);
        modeHint.setTextSize(12);
        modeHint.setPadding(dp(6), 0, dp(6), dp(8));
        modeHint.setLineSpacing(dp(2), 1f);
        root.addView(modeHint);
        TextView gamepadHint = new TextView(this);
        gamepadHint.setText(R.string.gamepad_hint);
        gamepadHint.setTextSize(12);
        gamepadHint.setPadding(dp(6), 0, dp(6), dp(8));
        gamepadHint.setLineSpacing(dp(2), 1f);
        root.addView(gamepadHint);
        Button editMapping = new Button(this);
        editMapping.setText(R.string.mapping_edit);
        editMapping.setOnClickListener(v -> startActivity(
                new Intent(this, MappingActivity.class)));
        root.addView(editMapping, new LinearLayout.LayoutParams(-1, -2));
        Button editLayout = new Button(this);
        editLayout.setText(R.string.layout_edit_open);
        editLayout.setOnClickListener(v -> startActivity(
                new Intent(this, LayoutEditorActivity.class)));
        root.addView(editLayout, new LinearLayout.LayoutParams(-1, -2));
        overlaySwitch = addSwitch(root, R.string.overlay_switch,
                () -> prefs.setOverlayEnabled(overlaySwitch.isChecked()));
        TextView overlayHint = new TextView(this);
        overlayHint.setText(R.string.overlay_hint);
        overlayHint.setTextSize(12);
        overlayHint.setPadding(dp(6), 0, dp(6), dp(8));
        overlayHint.setLineSpacing(dp(2), 1f);
        root.addView(overlayHint);

        LinearLayout statusButtons = new LinearLayout(this);
        statusButtons.setOrientation(LinearLayout.HORIZONTAL);
        statusButtons.setPadding(0, dp(4), 0, dp(8));
        Button accessibility = new Button(this);
        accessibility.setText(R.string.open_accessibility);
        accessibility.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        statusButtons.addView(accessibility, new LinearLayout.LayoutParams(0, -2, 1f));
        Button checkRoot = new Button(this);
        checkRoot.setText(R.string.check_root);
        checkRoot.setOnClickListener(v -> checkStatusAsync());
        statusButtons.addView(checkRoot, new LinearLayout.LayoutParams(0, -2, 1f));
        root.addView(statusButtons);
        Button overlayPermission = new Button(this);
        overlayPermission.setText(R.string.open_overlay_permission);
        overlayPermission.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION));
            }
        });
        root.addView(overlayPermission, new LinearLayout.LayoutParams(-1, -2));

        TextView targetsTitle = new TextView(this);
        targetsTitle.setText(R.string.targets_title);
        targetsTitle.setTextSize(16);
        targetsTitle.setTypeface(Typeface.DEFAULT_BOLD);
        targetsTitle.setPadding(0, dp(12), 0, dp(4));
        root.addView(targetsTitle);

        LinearLayout addRow = new LinearLayout(this);
        addRow.setOrientation(LinearLayout.HORIZONTAL);
        Button addApp = new Button(this);
        addApp.setText(R.string.add_app);
        addApp.setOnClickListener(v -> showAppPicker());
        addRow.addView(addApp, new LinearLayout.LayoutParams(0, -2, 1f));
        Button addManual = new Button(this);
        addManual.setText(R.string.add_manual);
        addManual.setOnClickListener(v -> showManualDialog());
        addRow.addView(addManual, new LinearLayout.LayoutParams(0, -2, 1f));
        root.addView(addRow);

        targetsContainer = new LinearLayout(this);
        targetsContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(targetsContainer);

        Button publish = new Button(this);
        publish.setText(R.string.publish_config);
        publish.setOnClickListener(v -> {
            Prefs.publishAsync(getApplicationContext());
            Toast.makeText(this, "已重新发布配置", Toast.LENGTH_SHORT).show();
            DirectInputController.get(this).onConfigChanged();
        });
        LinearLayout.LayoutParams publishParams = new LinearLayout.LayoutParams(-1, -2);
        publishParams.topMargin = dp(8);
        root.addView(publish, publishParams);

        Button disclaimer = new Button(this);
        disclaimer.setText(R.string.disclaimer_open);
        disclaimer.setOnClickListener(v -> showDisclaimerDialog());
        root.addView(disclaimer, new LinearLayout.LayoutParams(-1, -2));

        Button about = new Button(this);
        about.setText(R.string.about_open);
        about.setOnClickListener(v -> startActivity(new Intent(this, AboutActivity.class)));
        root.addView(about, new LinearLayout.LayoutParams(-1, -2));

        TextView hint = new TextView(this);
        hint.setText(R.string.hint);
        hint.setTextSize(12);
        hint.setPadding(0, dp(12), 0, 0);
        hint.setLineSpacing(dp(2), 1f);
        root.addView(hint);
    }

    private interface SwitchSetter {
        void apply();
    }

    private Switch addSwitch(LinearLayout parent, int textRes, SwitchSetter setter) {
        Switch sw = new Switch(this);
        sw.setText(textRes);
        sw.setTextSize(15);
        sw.setPadding(0, dp(6), 0, dp(6));
        sw.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (updating)
                return;
            setter.apply();
            Prefs.publishAsync(getApplicationContext());
            DirectInputController.get(this).onConfigChanged();
        });
        parent.addView(sw);
        return sw;
    }

    private void bindPrefs() {
        updating = true;
        masterSwitch.setChecked(prefs.enabled());
        rootSwitch.setChecked(prefs.rootEnabled());
        lspSwitch.setChecked(prefs.lspEnabled());
        blockSwitch.setChecked(prefs.blockSystemKeys());
        if (prefs.gamepadMode())
            modeGamepad.setChecked(true);
        else
            modeKeyboard.setChecked(true);
        overlaySwitch.setChecked(prefs.overlayEnabled());
        updating = false;
    }

    private void refreshState() {
        if (stateView != null)
            stateView.setText(DirectInputController.get(this).stateText(this));
    }

    private void refreshTargets() {
        targetsContainer.removeAllViews();
        Set<String> packages = prefs.targets();
        if (packages.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(R.string.no_targets);
            empty.setGravity(Gravity.CENTER_VERTICAL);
            empty.setPadding(dp(4), dp(12), 0, dp(12));
            targetsContainer.addView(empty);
            return;
        }

        PackageManager pm = getPackageManager();
        Map<String, String> labels = new LinkedHashMap<>();
        for (String pkg : packages)
            labels.put(pkg, labelFor(pm, pkg));

        List<String> sorted = new ArrayList<>(packages);
        final Collator collator = Collator.getInstance();
        Collections.sort(sorted, (a, b) -> collator.compare(labels.get(a), labels.get(b)));

        for (String pkg : sorted) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(8), 0, dp(8));

            TextView label = new TextView(this);
            label.setText(labels.get(pkg) + "\n" + pkg + "\n"
                    + getString(R.string.layout_per_app) + "："
                    + LayoutStore.displayNameForPackage(this, pkg));
            label.setTextSize(14);
            label.setLineSpacing(0f, 0.9f);
            row.addView(label, new LinearLayout.LayoutParams(0, -2, 1f));

            Button layoutBtn = new Button(this);
            layoutBtn.setText(R.string.layout_per_app);
            layoutBtn.setOnClickListener(v -> showLayoutPickerFor(pkg));
            row.addView(layoutBtn);

            Button remove = new Button(this);
            remove.setText(R.string.remove);
            remove.setOnClickListener(v -> {
                prefs.removeTarget(pkg);
                Prefs.publishAsync(getApplicationContext());
                refreshTargets();
                DirectInputController.get(this).onConfigChanged();
            });
            row.addView(remove);
            targetsContainer.addView(row);
        }
    }

    private void showLayoutPickerFor(String pkg) {
        List<LayoutStore.Layout> layouts = LayoutStore.loadAll(this);
        String[] items = new String[layouts.size() + 1];
        items[0] = getString(R.string.layout_follow_default,
                LayoutStore.defaultName(this));
        for (int i = 0; i < layouts.size(); i++)
            items[i + 1] = layouts.get(i).name;
        new AlertDialog.Builder(this)
                .setTitle(getString(R.string.layout_pick_for_app, pkg))
                .setItems(items, (dialog, which) -> {
                    if (which == 0)
                        LayoutStore.assignLayout(this, pkg, "");
                    else
                        LayoutStore.assignLayout(this, pkg, layouts.get(which - 1).name);
                    refreshTargets();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private String labelFor(PackageManager pm, String pkg) {
        try {
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return pkg;
        }
    }

    private void showAppPicker() {
        PackageManager pm = getPackageManager();
        Intent launch = new Intent(Intent.ACTION_MAIN);
        launch.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> resolved = pm.queryIntentActivities(launch, 0);
        Map<String, String> byPackage = new LinkedHashMap<>();
        String self = getPackageName();
        for (ResolveInfo info : resolved) {
            if (info.activityInfo == null)
                continue;
            String pkg = info.activityInfo.packageName;
            if (pkg == null || pkg.equals(self))
                continue;
            if (!byPackage.containsKey(pkg)) {
                CharSequence label = info.loadLabel(pm);
                byPackage.put(pkg, label == null ? pkg : label.toString());
            }
        }
        if (byPackage.isEmpty()) {
            Toast.makeText(this, R.string.app_not_found, Toast.LENGTH_SHORT).show();
            return;
        }
        List<String> packages = new ArrayList<>(byPackage.keySet());
        final Collator collator = Collator.getInstance();
        Collections.sort(packages, (a, b) -> collator.compare(byPackage.get(a), byPackage.get(b)));
        String[] items = new String[packages.size()];
        for (int i = 0; i < packages.size(); i++)
            items[i] = byPackage.get(packages.get(i)) + "  (" + packages.get(i) + ")";
        new AlertDialog.Builder(this)
                .setTitle(R.string.pick_app)
                .setItems(items, (dialog, which) -> {
                    String pkg = packages.get(which);
                    prefs.addTarget(pkg);
                    Prefs.publishAsync(getApplicationContext());
                    refreshTargets();
                    DirectInputController.get(this).onConfigChanged();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void showManualDialog() {
        final EditText input = new EditText(this);
        input.setHint(R.string.dialog_manual_hint);
        input.setSingleLine(true);
        new AlertDialog.Builder(this)
                .setTitle(R.string.dialog_manual_title)
                .setView(input)
                .setPositiveButton(R.string.ok, (dialog, which) -> {
                    String pkg = input.getText().toString().trim();
                    if (!PACKAGE_NAME.matcher(pkg).matches()) {
                        Toast.makeText(this, R.string.invalid_package, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    prefs.addTarget(pkg);
                    Prefs.publishAsync(getApplicationContext());
                    refreshTargets();
                    DirectInputController.get(this).onConfigChanged();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private boolean isAccessibilityEnabled() {
        try {
            String enabled = Settings.Secure.getString(getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (enabled != null) {
                String full = new ComponentName(this, ForegroundAccessibilityService.class)
                        .flattenToString();
                String shortForm = getPackageName() + "/.ForegroundAccessibilityService";
                for (String part : enabled.split(":")) {
                    if (part.equalsIgnoreCase(full) || part.equalsIgnoreCase(shortForm))
                        return true;
                }
            }
            AccessibilityManager am = (AccessibilityManager) getSystemService(
                    Context.ACCESSIBILITY_SERVICE);
            if (am != null) {
                for (AccessibilityServiceInfo info :
                        am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)) {
                    if (info.getResolveInfo() != null && info.getResolveInfo().serviceInfo != null
                            && getPackageName().equals(info.getResolveInfo().serviceInfo.packageName)
                            && ForegroundAccessibilityService.class.getName()
                            .equals(info.getResolveInfo().serviceInfo.name))
                        return true;
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    private void checkStatusAsync() {
        if (statusView == null)
            return;
        String checking = getString(R.string.status_checking);
        String state = DirectInputController.get(this).stateText(this);
        statusView.setText(getString(R.string.status_template,
                checking, checking, checking, checking, state));
        final boolean acc = isAccessibilityEnabled();
        final boolean overlayOk = Settings.canDrawOverlays(this);
        new Thread(() -> {
            Su.Result root = Su.run("id -u", 3000);
            boolean rootOk = root.ok() && "0".equals(root.output.trim());
            Su.Result lsp = Su.run("cat /data/system/direct_input_lsp_alive 2>/dev/null", 2500);
            boolean lspAlive = lsp.ok() && !lsp.output.trim().isEmpty();
            final String rootText = getString(rootOk ? R.string.status_yes : R.string.status_no);
            final String accText = getString(acc ? R.string.status_yes : R.string.status_no);
            final String lspText = getString(lspAlive ? R.string.status_yes : R.string.status_no);
            final String overlayText = getString(overlayOk ? R.string.status_yes : R.string.status_no);
            runOnUiThread(() -> {
                if (!isFinishing() && statusView != null) {
                    String stateNow = DirectInputController.get(MainActivity.this).stateText(MainActivity.this);
                    statusView.setText(getString(R.string.status_template,
                            rootText, accText, lspText, overlayText, stateNow));
                }
            });
        }, "direct-input-status").start();
    }
}
