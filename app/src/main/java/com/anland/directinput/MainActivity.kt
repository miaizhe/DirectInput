package com.anland.directinput

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.extra.SuperArrow
import top.yukonga.miuix.kmp.extra.SuperDialog
import top.yukonga.miuix.kmp.extra.SuperRadioButton
import top.yukonga.miuix.kmp.extra.SuperSwitch
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.text.Collator
import java.util.regex.Pattern

/** Settings screen: choose target apps, input mode and engines (Root and/or LSPosed). */
class MainActivity : ComponentActivity() {
    private var resumeTick by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestNotificationPermissionIfNeeded()
        setContent {
            DirectInputTheme {
                MainScreen()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Opening the settings UI means the user left the target app: stop any
        // active takeover and release the helper/overlay.
        DirectInputController.get(this).onForegroundPackage(packageName)
        resumeTick++
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
            && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7)
        }
    }

    private data class AppEntry(val pkg: String, val label: String)

    private fun loadLaunchableApps(): List<AppEntry> {
        val pm = packageManager
        val launch = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved: List<ResolveInfo> = pm.queryIntentActivities(launch, 0)
        val byPackage = LinkedHashMap<String, String>()
        val self = packageName
        for (info in resolved) {
            val activityInfo = info.activityInfo ?: continue
            val pkg = activityInfo.packageName ?: continue
            if (pkg == self || byPackage.containsKey(pkg)) continue
            val label = info.loadLabel(pm).toString()
            byPackage[pkg] = label
        }
        val collator = Collator.getInstance()
        return byPackage.entries
            .map { AppEntry(it.key, it.value) }
            .sortedWith { a, b -> collator.compare(a.label, b.label) }
    }

    private fun labelFor(pm: PackageManager, pkg: String): String {
        return try {
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (e: PackageManager.NameNotFoundException) {
            pkg
        }
    }

    private fun isAccessibilityEnabled(): Boolean {
        try {
            val enabled = Settings.Secure.getString(
                contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            )
            if (enabled != null) {
                val full = ComponentName(this, ForegroundAccessibilityService::class.java)
                    .flattenToString()
                val shortForm = "$packageName/.ForegroundAccessibilityService"
                for (part in enabled.split(":")) {
                    if (part.equals(full, ignoreCase = true) || part.equals(shortForm, ignoreCase = true))
                        return true
                }
            }
            val am = getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
            if (am != null) {
                for (info in am.getEnabledAccessibilityServiceList(
                    AccessibilityServiceInfo.FEEDBACK_ALL_MASK,
                )) {
                    val serviceInfo = info.resolveInfo?.serviceInfo ?: continue
                    if (packageName == serviceInfo.packageName
                        && ForegroundAccessibilityService::class.java.name == serviceInfo.name
                    ) return true
                }
            }
        } catch (_: Exception) {
        }
        return false
    }

    @Composable
    private fun MainScreen() {
        val context = LocalContext.current
        val activity = this
        val prefs = remember { Prefs(context.applicationContext) }
        val controller = remember { DirectInputController.get(context) }
        val packageManager = remember { context.packageManager }

        val checkingText = stringResource(R.string.status_checking)
        val yesText = stringResource(R.string.status_yes)
        val noText = stringResource(R.string.status_no)

        var enabled by remember { mutableStateOf(prefs.enabled()) }
        var rootEnabled by remember { mutableStateOf(prefs.rootEnabled()) }
        var lspEnabled by remember { mutableStateOf(prefs.lspEnabled()) }
        var blockSystemKeys by remember { mutableStateOf(prefs.blockSystemKeys()) }
        var gamepadMode by remember { mutableStateOf(prefs.gamepadMode()) }
        var overlayEnabled by remember { mutableStateOf(prefs.overlayEnabled()) }
        var targets by remember { mutableStateOf<List<String>>(emptyList()) }
        var layoutRevision by remember { mutableIntStateOf(0) }

        var rootStatus by remember { mutableStateOf(checkingText) }
        var accessibilityStatus by remember { mutableStateOf(checkingText) }
        var lspStatus by remember { mutableStateOf(checkingText) }
        var overlayStatus by remember { mutableStateOf(checkingText) }
        var currentState by remember { mutableStateOf(controller.stateText(context)) }

        var showFirstDisclaimer by remember { mutableStateOf(!prefs.disclaimerAccepted()) }
        var showDisclaimerViewer by remember { mutableStateOf(false) }
        var showManualDialog by remember { mutableStateOf(false) }
        var showAppPicker by remember { mutableStateOf(false) }
        var appQuery by remember { mutableStateOf("") }
        var appEntries by remember { mutableStateOf<List<AppEntry>?>(null) }
        var layoutPickerTarget by remember { mutableStateOf<String?>(null) }

        fun toast(text: CharSequence) {
            Toast.makeText(activity, text, Toast.LENGTH_SHORT).show()
        }

        fun applyConfig() {
            Prefs.publishAsync(context.applicationContext)
            controller.onConfigChanged()
        }

        fun reloadPrefs() {
            enabled = prefs.enabled()
            rootEnabled = prefs.rootEnabled()
            lspEnabled = prefs.lspEnabled()
            blockSystemKeys = prefs.blockSystemKeys()
            gamepadMode = prefs.gamepadMode()
            overlayEnabled = prefs.overlayEnabled()
            targets = prefs.targets().toList()
            layoutRevision++
        }

        fun checkStatus() {
            rootStatus = checkingText
            accessibilityStatus = checkingText
            lspStatus = checkingText
            overlayStatus = checkingText
            currentState = controller.stateText(context)
            val acc = isAccessibilityEnabled()
            val overlayOk = Settings.canDrawOverlays(context)
            Thread({
                val root = Su.run("id -u", 3000)
                val rootOk = root.ok() && root.output.trim() == "0"
                val lsp = Su.run("cat /data/system/direct_input_lsp_alive 2>/dev/null", 2500)
                val lspAlive = lsp.ok() && lsp.output.trim().isNotEmpty()
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    rootStatus = if (rootOk) yesText else noText
                    accessibilityStatus = if (acc) yesText else noText
                    lspStatus = if (lspAlive) yesText else noText
                    overlayStatus = if (overlayOk) yesText else noText
                    currentState = controller.stateText(context)
                }
            }, "direct-input-status").start()
        }

        fun addTarget(pkg: String) {
            prefs.addTarget(pkg)
            Prefs.publishAsync(context.applicationContext)
            targets = prefs.targets().toList()
            controller.onConfigChanged()
        }

        fun removeTarget(pkg: String) {
            prefs.removeTarget(pkg)
            Prefs.publishAsync(context.applicationContext)
            targets = prefs.targets().toList()
            controller.onConfigChanged()
        }

        val resume = resumeTick
        LaunchedEffect(resume) {
            reloadPrefs()
            showFirstDisclaimer = !prefs.disclaimerAccepted()
            checkStatus()
        }

        val receiver = remember {
            object : BroadcastReceiver() {
                override fun onReceive(ctx: Context?, intent: Intent?) {
                    currentState = controller.stateText(context)
                }
            }
        }
        DisposableEffect(Unit) {
            val filter = IntentFilter(DirectInputController.ACTION_STATE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                context.registerReceiver(receiver, filter)
            }
            onDispose {
                try {
                    context.unregisterReceiver(receiver)
                } catch (_: Exception) {
                }
            }
        }

        val statusSummary = stringResource(
            R.string.status_template,
            rootStatus,
            accessibilityStatus,
            lspStatus,
            overlayStatus,
            currentState,
        )

        // Target rows are sorted by localized app label and re-read layout
        // assignments whenever the screen resumes or a layout is selected.
        val targetRows = remember(targets, layoutRevision, resume) {
            val labels = targets.associateWith { labelFor(packageManager, it) }
            val collator = Collator.getInstance()
            val sorted = targets.sortedWith { a, b ->
                collator.compare(labels[a] ?: a, labels[b] ?: b)
            }
            sorted.map { pkg ->
                Triple(
                    pkg,
                    labels[pkg] ?: pkg,
                    LayoutStore.displayNameForPackage(context, pkg),
                )
            }
        }

        Scaffold(
            topBar = {
                SmallTopAppBar(title = stringResource(R.string.title))
            },
        ) { innerPadding ->
            Box(Modifier.fillMaxSize()) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 12.dp,
                        end = 12.dp,
                        top = innerPadding.calculateTopPadding() + 4.dp,
                        bottom = innerPadding.calculateBottomPadding() + 28.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    item(key = "subtitle") {
                        Text(
                            text = stringResource(R.string.subtitle),
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.onSurfaceSecondary,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                        )
                    }

                    item(key = "status_title") {
                        SmallTitle(text = stringResource(R.string.section_status))
                    }
                    item(key = "status") {
                        Card(Modifier.fillMaxWidth()) {
                            Text(
                                text = statusSummary,
                                style = MiuixTheme.textStyles.body2,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                    item(key = "status_actions") {
                        Card(Modifier.fillMaxWidth()) {
                            SuperArrow(
                                title = stringResource(R.string.open_accessibility),
                                onClick = {
                                    activity.startActivity(
                                        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
                                    )
                                },
                            )
                            SuperArrow(
                                title = stringResource(R.string.check_root),
                                onClick = { checkStatus() },
                            )
                            SuperArrow(
                                title = stringResource(R.string.open_overlay_permission),
                                onClick = {
                                    try {
                                        activity.startActivity(
                                            Intent(
                                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                                Uri.parse("package:${activity.packageName}"),
                                            ),
                                        )
                                    } catch (_: Exception) {
                                        activity.startActivity(
                                            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION),
                                        )
                                    }
                                },
                            )
                        }
                    }

                    item(key = "basic_title") {
                        SmallTitle(text = stringResource(R.string.section_basic))
                    }
                    item(key = "basic") {
                        Card(Modifier.fillMaxWidth()) {
                            SuperSwitch(
                                title = stringResource(R.string.master_switch),
                                checked = enabled,
                                onCheckedChange = {
                                    enabled = it
                                    prefs.setEnabled(it)
                                    applyConfig()
                                },
                            )
                            SuperSwitch(
                                title = stringResource(R.string.root_switch),
                                checked = rootEnabled,
                                onCheckedChange = {
                                    rootEnabled = it
                                    prefs.setRootEnabled(it)
                                    applyConfig()
                                },
                            )
                            SuperSwitch(
                                title = stringResource(R.string.lsp_switch),
                                checked = lspEnabled,
                                onCheckedChange = {
                                    lspEnabled = it
                                    prefs.setLspEnabled(it)
                                    applyConfig()
                                },
                            )
                            SuperSwitch(
                                title = stringResource(R.string.block_switch),
                                checked = blockSystemKeys,
                                onCheckedChange = {
                                    blockSystemKeys = it
                                    prefs.setBlockSystemKeys(it)
                                    applyConfig()
                                },
                            )
                        }
                    }

                    item(key = "mode_title") {
                        SmallTitle(text = stringResource(R.string.mode_title))
                    }
                    item(key = "mode") {
                        Card(Modifier.fillMaxWidth()) {
                            SuperRadioButton(
                                title = stringResource(R.string.mode_gamepad),
                                selected = gamepadMode,
                                onClick = {
                                    if (!gamepadMode) {
                                        gamepadMode = true
                                        prefs.setGamepadMode(true)
                                        applyConfig()
                                    }
                                },
                            )
                            SuperRadioButton(
                                title = stringResource(R.string.mode_keyboard),
                                selected = !gamepadMode,
                                onClick = {
                                    if (gamepadMode) {
                                        gamepadMode = false
                                        prefs.setGamepadMode(false)
                                        applyConfig()
                                    }
                                },
                            )
                        }
                    }
                    item(key = "mode_hint") {
                        Text(
                            text = stringResource(R.string.mode_hint),
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceSecondary,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }
                    item(key = "gamepad_hint") {
                        Text(
                            text = stringResource(R.string.gamepad_hint),
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceSecondary,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }
                    item(key = "editors") {
                        Card(Modifier.fillMaxWidth()) {
                            SuperArrow(
                                title = stringResource(R.string.mapping_edit),
                                onClick = {
                                    activity.startActivity(
                                        Intent(activity, MappingActivity::class.java),
                                    )
                                },
                            )
                            SuperArrow(
                                title = stringResource(R.string.layout_edit_open),
                                onClick = {
                                    activity.startActivity(
                                        Intent(activity, LayoutEditorActivity::class.java),
                                    )
                                },
                            )
                        }
                    }

                    item(key = "overlay_title") {
                        SmallTitle(text = stringResource(R.string.section_overlay))
                    }
                    item(key = "overlay") {
                        Card(Modifier.fillMaxWidth()) {
                            SuperSwitch(
                                title = stringResource(R.string.overlay_switch),
                                checked = overlayEnabled,
                                onCheckedChange = {
                                    overlayEnabled = it
                                    prefs.setOverlayEnabled(it)
                                    applyConfig()
                                },
                            )
                        }
                    }
                    item(key = "overlay_hint") {
                        Text(
                            text = stringResource(R.string.overlay_hint),
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceSecondary,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }

                    item(key = "targets_title") {
                        SmallTitle(text = stringResource(R.string.targets_title))
                    }
                    item(key = "targets_actions") {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            TextButton(
                                text = stringResource(R.string.add_app),
                                onClick = {
                                    val loaded = appEntries ?: loadLaunchableApps().also {
                                        appEntries = it
                                    }
                                    if (loaded.isEmpty()) {
                                        toast(activity.getString(R.string.app_not_found))
                                    } else {
                                        appQuery = ""
                                        showAppPicker = true
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.textButtonColorsPrimary(),
                            )
                            TextButton(
                                text = stringResource(R.string.add_manual),
                                onClick = { showManualDialog = true },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    if (targetRows.isEmpty()) {
                        item(key = "no_targets") {
                            Text(
                                text = stringResource(R.string.no_targets),
                                style = MiuixTheme.textStyles.body2,
                                color = MiuixTheme.colorScheme.onSurfaceSecondary,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                            )
                        }
                    } else {
                        items(targetRows, key = { it.first }) { (pkg, label, layoutName) ->
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 3.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            text = label,
                                            style = MiuixTheme.textStyles.body1,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = pkg,
                                            style = MiuixTheme.textStyles.footnote2,
                                            color = MiuixTheme.colorScheme.onSurfaceSecondary,
                                        )
                                        Text(
                                            text = activity.getString(
                                                R.string.layout_per_app,
                                            ) + "：" + layoutName,
                                            style = MiuixTheme.textStyles.footnote1,
                                            color = MiuixTheme.colorScheme.primary,
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(
                                        start = 8.dp,
                                        end = 8.dp,
                                        bottom = 8.dp,
                                    ),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    TextButton(
                                        text = stringResource(R.string.layout_per_app),
                                        onClick = { layoutPickerTarget = pkg },
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(
                                        text = stringResource(R.string.remove),
                                        onClick = { removeTarget(pkg) },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }

                    item(key = "other_title") {
                        SmallTitle(text = stringResource(R.string.section_other))
                    }
                    item(key = "other_actions") {
                        Card(Modifier.fillMaxWidth()) {
                            SuperArrow(
                                title = stringResource(R.string.publish_config),
                                onClick = {
                                    Prefs.publishAsync(context.applicationContext)
                                    toast("已重新发布配置")
                                    controller.onConfigChanged()
                                },
                            )
                            SuperArrow(
                                title = stringResource(R.string.disclaimer_open),
                                onClick = { showDisclaimerViewer = true },
                            )
                            SuperArrow(
                                title = stringResource(R.string.about_open),
                                onClick = {
                                    activity.startActivity(
                                        Intent(activity, AboutActivity::class.java),
                                    )
                                },
                            )
                        }
                    }
                    item(key = "hint") {
                        Text(
                            text = stringResource(R.string.hint),
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceSecondary,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }

                // ----- Dialogs (must stay inside Scaffold's popup host) -----

                if (showFirstDisclaimer) {
                    SuperDialog(
                        show = showFirstDisclaimer,
                        title = stringResource(R.string.disclaimer_title),
                        onDismissRequest = {},
                    ) {
                        var remaining by remember { mutableIntStateOf(10) }
                        LaunchedEffect(Unit) {
                            remaining = 10
                            while (remaining > 0) {
                                delay(1000)
                                remaining--
                            }
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 330.dp)
                                .verticalScroll(rememberScrollState()),
                        ) {
                            Text(
                                text = stringResource(R.string.disclaimer_text),
                                style = MiuixTheme.textStyles.body2,
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            TextButton(
                                text = stringResource(R.string.disclaimer_decline),
                                onClick = { activity.finish() },
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                text = if (remaining > 0) {
                                    stringResource(
                                        R.string.disclaimer_accept_countdown,
                                        remaining,
                                    )
                                } else {
                                    stringResource(R.string.disclaimer_accept)
                                },
                                onClick = {
                                    prefs.setDisclaimerAccepted(true)
                                    Prefs.publishAsync(context.applicationContext)
                                    showFirstDisclaimer = false
                                },
                                modifier = Modifier.weight(1f),
                                enabled = remaining <= 0,
                                colors = ButtonDefaults.textButtonColorsPrimary(),
                            )
                        }
                    }
                }

                if (showDisclaimerViewer) {
                    SuperDialog(
                        show = showDisclaimerViewer,
                        title = stringResource(R.string.disclaimer_title),
                        onDismissRequest = { showDisclaimerViewer = false },
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 400.dp)
                                .verticalScroll(rememberScrollState()),
                        ) {
                            Text(
                                text = stringResource(R.string.disclaimer_text),
                                style = MiuixTheme.textStyles.body2,
                            )
                        }
                        TextButton(
                            text = stringResource(R.string.disclaimer_close),
                            onClick = { showDisclaimerViewer = false },
                            modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                        )
                    }
                }

                if (showAppPicker) {
                    SuperDialog(
                        show = showAppPicker,
                        title = stringResource(R.string.pick_app),
                        onDismissRequest = { showAppPicker = false },
                    ) {
                        TextField(
                            value = appQuery,
                            onValueChange = { appQuery = it },
                            label = stringResource(R.string.search_apps_hint),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                        )
                        val all = appEntries.orEmpty()
                        val filtered = remember(appQuery, all) {
                            if (appQuery.isBlank()) all
                            else all.filter {
                                it.label.contains(appQuery.trim(), ignoreCase = true)
                                    || it.pkg.contains(appQuery.trim(), ignoreCase = true)
                            }
                        }
                        if (filtered.isEmpty()) {
                            Text(
                                text = stringResource(R.string.no_matching_apps),
                                style = MiuixTheme.textStyles.body2,
                                color = MiuixTheme.colorScheme.onSurfaceSecondary,
                                modifier = Modifier.padding(vertical = 12.dp),
                            )
                        } else {
                            Card(Modifier.fillMaxWidth()) {
                                LazyColumn(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 360.dp),
                                ) {
                                    items(filtered, key = { it.pkg }) { entry ->
                                        SuperArrow(
                                            title = entry.label,
                                            summary = entry.pkg,
                                            onClick = {
                                                addTarget(entry.pkg)
                                                showAppPicker = false
                                            },
                                        )
                                    }
                                }
                            }
                        }
                        TextButton(
                            text = stringResource(R.string.cancel),
                            onClick = { showAppPicker = false },
                            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                        )
                    }
                }

                if (showManualDialog) {
                    SuperDialog(
                        show = showManualDialog,
                        title = stringResource(R.string.dialog_manual_title),
                        onDismissRequest = { showManualDialog = false },
                    ) {
                        var manualPkg by remember { mutableStateOf("") }
                        TextField(
                            value = manualPkg,
                            onValueChange = { manualPkg = it },
                            label = stringResource(R.string.dialog_manual_hint),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            TextButton(
                                text = stringResource(R.string.cancel),
                                onClick = { showManualDialog = false },
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                text = stringResource(R.string.ok),
                                onClick = {
                                    val pkg = manualPkg.trim()
                                    if (!PACKAGE_NAME.matcher(pkg).matches()) {
                                        toast(activity.getString(R.string.invalid_package))
                                    } else {
                                        addTarget(pkg)
                                        showManualDialog = false
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.textButtonColorsPrimary(),
                            )
                        }
                    }
                }

                val pickTarget = layoutPickerTarget
                if (pickTarget != null) {
                    SuperDialog(
                        show = true,
                        title = activity.getString(R.string.layout_pick_for_app, pickTarget),
                        onDismissRequest = { layoutPickerTarget = null },
                    ) {
                        val layouts = remember(pickTarget) { LayoutStore.loadAll(context) }
                        val defaultName = remember(layouts) { LayoutStore.defaultName(context) }
                        val assigned = remember(pickTarget, layoutRevision) {
                            LayoutStore.assignedName(context, pickTarget)
                        }
                        Card(Modifier.fillMaxWidth()) {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 360.dp),
                            ) {
                                item(key = "default") {
                                    SuperArrow(
                                        title = activity.getString(
                                            R.string.layout_follow_default,
                                            defaultName,
                                        ),
                                        summary = if (assigned == null) {
                                            activity.getString(R.string.layout_default_marked)
                                        } else null,
                                        onClick = {
                                            LayoutStore.assignLayout(context, pickTarget, "")
                                            layoutRevision++
                                            layoutPickerTarget = null
                                            controller.onConfigChanged()
                                        },
                                    )
                                }
                                items(layouts, key = { it.name }) { layout ->
                                    SuperArrow(
                                        title = layout.name,
                                        summary = when {
                                            assigned == layout.name ->
                                                activity.getString(R.string.layout_app_assigned)
                                            layout.name == defaultName ->
                                                activity.getString(R.string.layout_default_marked)
                                            else -> null
                                        },
                                        onClick = {
                                            LayoutStore.assignLayout(
                                                context,
                                                pickTarget,
                                                layout.name,
                                            )
                                            layoutRevision++
                                            layoutPickerTarget = null
                                            controller.onConfigChanged()
                                        },
                                    )
                                }
                            }
                        }
                        TextButton(
                            text = stringResource(R.string.cancel),
                            onClick = { layoutPickerTarget = null },
                            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                        )
                    }
                }
            }
        }
    }

    companion object {
        private val PACKAGE_NAME =
            Pattern.compile("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")
    }
}
