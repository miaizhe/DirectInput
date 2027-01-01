package com.anland.directinput

import android.os.Bundle
import android.view.KeyEvent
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.extra.SuperArrow
import top.yukonga.miuix.kmp.extra.SuperDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Editor for keyboard/mouse -> virtual gamepad mappings. */
class MappingActivity : ComponentActivity() {
    private var captureHandler: ((KeyEvent) -> Boolean)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            DirectInputTheme {
                MappingScreen()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        DirectInputController.get(this).onForegroundPackage(packageName)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val handler = captureHandler
        if (handler != null && handler(event)) return true
        return super.dispatchKeyEvent(event)
    }

    private sealed interface DialogStage {
        data object ChooseAction : DialogStage
        data class ChooseSource(val action: Int) : DialogStage
        data class ChooseMouse(val action: Int) : DialogStage
        data class CaptureKey(val action: Int) : DialogStage
    }

    @Composable
    private fun MappingScreen() {
        val context = LocalContext.current
        val activity = this
        val controller = remember { DirectInputController.get(context) }
        val rules = remember {
            mutableStateListOf<MappingStore.Rule>().apply {
                addAll(MappingStore.load(context))
            }
        }
        var stage by remember { mutableStateOf<DialogStage?>(null) }

        fun toast(text: Int) {
            Toast.makeText(activity, text, Toast.LENGTH_SHORT).show()
        }

        fun saveAndApply() {
            MappingStore.save(context, rules.toList())
            Prefs.publishAsync(context.applicationContext)
            controller.onConfigChanged()
        }

        fun addRule(sourceType: Int, sourceCode: Int, sourceLabel: String, action: Int): Boolean {
            if (rules.any {
                    it.sourceType == sourceType
                        && it.sourceCode == sourceCode
                        && it.action == action
                }
            ) {
                toast(R.string.mapping_duplicate)
                return false
            }
            rules.add(MappingStore.Rule(sourceType, sourceCode, sourceLabel, action))
            saveAndApply()
            return true
        }

        val currentStage = stage
        DisposableEffect(currentStage) {
            if (currentStage is DialogStage.CaptureKey) {
                captureHandler = { event ->
                    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                        val scan = event.scanCode
                        if (scan <= 0) {
                            toast(R.string.mapping_no_scancode)
                        } else {
                            var name = KeyEvent.keyCodeToString(event.keyCode)
                            if (name.startsWith("KEYCODE_")) name = name.substring(8)
                            val label = "$name (scan $scan)"
                            addRule(MappingStore.SOURCE_KEY, scan, label, currentStage.action)
                            stage = null
                        }
                    }
                    true
                }
            }
            onDispose {
                captureHandler = null
            }
        }

        Scaffold(
            topBar = {
                BackTopBar(
                    title = stringResource(R.string.mapping_title),
                    onBack = { activity.finish() },
                )
            },
        ) { innerPadding ->
            Box(Modifier.fillMaxSize()) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 12.dp,
                        end = 12.dp,
                        top = innerPadding.calculateTopPadding() + 4.dp,
                        bottom = innerPadding.calculateBottomPadding() + 24.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    item(key = "hint") {
                        Text(
                            text = stringResource(R.string.mapping_hint),
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceSecondary,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                    item(key = "actions") {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            TextButton(
                                text = stringResource(R.string.mapping_add),
                                onClick = { stage = DialogStage.ChooseAction },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.textButtonColorsPrimary(),
                            )
                            TextButton(
                                text = stringResource(R.string.mapping_reset),
                                onClick = {
                                    rules.clear()
                                    rules.addAll(MappingStore.defaults())
                                    saveAndApply()
                                    toast(R.string.mapping_reset_done)
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    item(key = "clear") {
                        TextButton(
                            text = stringResource(R.string.mapping_clear),
                            onClick = {
                                rules.clear()
                                saveAndApply()
                            },
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp),
                        )
                    }
                    if (rules.isEmpty()) {
                        item(key = "empty") {
                            Text(
                                text = stringResource(R.string.mapping_empty),
                                style = MiuixTheme.textStyles.body2,
                                color = MiuixTheme.colorScheme.onSurfaceSecondary,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
                            )
                        }
                    } else {
                        itemsIndexed(
                            items = rules,
                            key = { _, rule ->
                                "${rule.sourceType}:${rule.sourceCode}:${rule.action}"
                            },
                        ) { index, rule ->
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 3.dp),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            text = rule.sourceLabel,
                                            style = MiuixTheme.textStyles.body1,
                                        )
                                        Text(
                                            text = "→ " + MappingStore.actionLabel(rule.action),
                                            style = MiuixTheme.textStyles.footnote1,
                                            color = MiuixTheme.colorScheme.onSurfaceSecondary,
                                        )
                                    }
                                    TextButton(
                                        text = stringResource(R.string.remove),
                                        onClick = {
                                            if (index in 0 until rules.size) {
                                                rules.removeAt(index)
                                                saveAndApply()
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                    item(key = "done") {
                        TextButton(
                            text = stringResource(R.string.mapping_done),
                            onClick = { activity.finish() },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 12.dp),
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                        )
                    }
                }

                val shownStage = stage
                SuperDialog(
                    show = shownStage != null,
                    title = when (shownStage) {
                        DialogStage.ChooseAction -> stringResource(R.string.mapping_choose_action)
                        is DialogStage.ChooseSource -> stringResource(R.string.mapping_choose_source)
                        is DialogStage.ChooseMouse -> stringResource(R.string.mapping_mouse_button)
                        is DialogStage.CaptureKey -> stringResource(R.string.mapping_capture_hint)
                        null -> null
                    },
                    onDismissRequest = { stage = null },
                ) {
                    when (shownStage) {
                        DialogStage.ChooseAction -> {
                            Card(Modifier.fillMaxWidth()) {
                                LazyColumn(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 420.dp),
                                ) {
                                    items(MappingStore.ACTIONS.toList(), key = { it }) { action ->
                                        SuperArrow(
                                            title = MappingStore.actionLabel(action),
                                            onClick = {
                                                stage = DialogStage.ChooseSource(action)
                                            },
                                        )
                                    }
                                }
                            }
                        }

                        is DialogStage.ChooseSource -> {
                            Card(Modifier.fillMaxWidth()) {
                                SuperArrow(
                                    title = stringResource(R.string.mapping_capture_key),
                                    onClick = {
                                        stage = DialogStage.CaptureKey(shownStage.action)
                                    },
                                )
                                SuperArrow(
                                    title = stringResource(R.string.mapping_mouse_button),
                                    onClick = {
                                        stage = DialogStage.ChooseMouse(shownStage.action)
                                    },
                                )
                            }
                        }

                        is DialogStage.ChooseMouse -> {
                            Card(Modifier.fillMaxWidth()) {
                                LazyColumn(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 420.dp),
                                ) {
                                    items(MOUSE_CODES.toList(), key = { it }) { code ->
                                        val label = MappingStore.defaultSourceLabel(
                                            MappingStore.SOURCE_MOUSE,
                                            code,
                                        )
                                        SuperArrow(
                                            title = label,
                                            onClick = {
                                                addRule(
                                                    MappingStore.SOURCE_MOUSE,
                                                    code,
                                                    label,
                                                    shownStage.action,
                                                )
                                                stage = null
                                            },
                                        )
                                    }
                                }
                            }
                        }

                        is DialogStage.CaptureKey -> {
                            Text(
                                text = stringResource(R.string.mapping_capture_message),
                                style = MiuixTheme.textStyles.body2,
                            )
                            TextButton(
                                text = stringResource(R.string.cancel),
                                onClick = { stage = null },
                                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                            )
                        }

                        null -> Unit
                    }
                }
            }
        }
    }

    companion object {
        private val MOUSE_CODES = intArrayOf(272, 273, 274, 275, 276)
    }
}
