package com.anland.directinput

import android.os.Bundle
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.extra.SuperArrow
import top.yukonga.miuix.kmp.extra.SuperDialog
import top.yukonga.miuix.kmp.extra.SuperDropdown
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.roundToInt

/** Editor for on-screen virtual gamepad button layout profiles. */
class LayoutEditorActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            DirectInputTheme {
                LayoutEditorScreen()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        DirectInputController.get(this).onForegroundPackage(packageName)
    }

    private sealed interface DialogState {
        data object NewScheme : DialogState
        data object RenameScheme : DialogState
        data object DeleteScheme : DialogState
        data class EditButton(
            val index: Int?,
            val label: String,
            val action: Int,
            val x: Float,
            val y: Float,
        ) : DialogState
    }

    @Composable
    private fun LayoutEditorScreen() {
        val context = LocalContext.current
        val activity = this
        val controller = remember { DirectInputController.get(context) }
        var layouts by remember { mutableStateOf(LayoutStore.loadAll(context)) }
        var defaultName by remember { mutableStateOf(LayoutStore.defaultName(context)) }
        var selectedIndex by remember {
            val idx = layouts.indexOfFirst { it.name == defaultName }
            mutableIntStateOf(if (idx >= 0) idx else 0)
        }
        var dialog by remember { mutableStateOf<DialogState?>(null) }

        val currentLayout = layouts.getOrElse(selectedIndex) { layouts.first() }
        val actionLabels = remember {
            MappingStore.ACTIONS.map { MappingStore.actionLabel(it) }
        }
        val defaultSuffix = stringResource(R.string.layout_default_suffix)
        val schemeItems = layouts.map {
            it.name + if (it.name == defaultName) defaultSuffix else ""
        }

        fun toast(resId: Int) {
            Toast.makeText(activity, resId, Toast.LENGTH_SHORT).show()
        }

        fun persist(newLayouts: List<LayoutStore.Layout>) {
            layouts = newLayouts
            LayoutStore.saveAll(context, layouts)
        }

        fun validNewName(name: String, ignoreExisting: String?): Boolean {
            if (name.isEmpty()) {
                toast(R.string.layout_name_empty)
                return false
            }
            if (layouts.any { it.name == name && it.name != ignoreExisting }) {
                toast(R.string.layout_name_duplicate)
                return false
            }
            return true
        }

        Scaffold(
            topBar = {
                BackTopBar(
                    title = stringResource(R.string.layout_title),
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
                            text = stringResource(R.string.layout_hint),
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceSecondary,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                    item(key = "scheme") {
                        Card(Modifier.fillMaxWidth()) {
                            SuperDropdown(
                                title = stringResource(R.string.layout_scheme_title),
                                items = schemeItems,
                                selectedIndex = selectedIndex.coerceIn(0, schemeItems.lastIndex),
                                summary = if (currentLayout.name == defaultName) {
                                    stringResource(R.string.layout_default_marked)
                                } else null,
                                onSelectedIndexChange = { index ->
                                    selectedIndex = index
                                },
                            )
                        }
                    }
                    item(key = "scheme_actions") {
                        Card(Modifier.fillMaxWidth()) {
                            SuperArrow(
                                title = stringResource(R.string.layout_new),
                                onClick = { dialog = DialogState.NewScheme },
                            )
                            SuperArrow(
                                title = stringResource(R.string.layout_rename),
                                onClick = { dialog = DialogState.RenameScheme },
                            )
                            SuperArrow(
                                title = stringResource(R.string.layout_delete),
                                onClick = {
                                    if (layouts.size <= 1) {
                                        toast(R.string.layout_cannot_delete_last)
                                    } else {
                                        dialog = DialogState.DeleteScheme
                                    }
                                },
                            )
                            SuperArrow(
                                title = stringResource(R.string.layout_set_default),
                                enabled = currentLayout.name != defaultName,
                                onClick = {
                                    LayoutStore.setDefaultName(context, currentLayout.name)
                                    defaultName = currentLayout.name
                                    Toast.makeText(
                                        activity,
                                        activity.getString(
                                            R.string.layout_default_set,
                                            currentLayout.name,
                                        ),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                },
                            )
                        }
                    }
                    item(key = "add_save") {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            TextButton(
                                text = stringResource(R.string.layout_add_button),
                                onClick = {
                                    dialog = DialogState.EditButton(
                                        index = null,
                                        label = MappingStore.actionLabel(MappingStore.ACTION_A),
                                        action = MappingStore.ACTION_A,
                                        x = 0.5f,
                                        y = 0.5f,
                                    )
                                },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.textButtonColorsPrimary(),
                            )
                            TextButton(
                                text = stringResource(R.string.layout_save),
                                onClick = {
                                    LayoutStore.saveAll(context, layouts)
                                    Toast.makeText(
                                        activity,
                                        activity.getString(
                                            R.string.layout_saved,
                                            currentLayout.name,
                                        ),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    if (currentLayout.buttons.isEmpty()) {
                        item(key = "empty") {
                            Text(
                                text = stringResource(R.string.layout_empty_buttons),
                                style = MiuixTheme.textStyles.body2,
                                color = MiuixTheme.colorScheme.onSurfaceSecondary,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
                            )
                        }
                    } else {
                        itemsIndexed(currentLayout.buttons) { index, spec ->
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 3.dp),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            text = spec.label.replace("\n", " / "),
                                            style = MiuixTheme.textStyles.body1,
                                        )
                                        Text(
                                            text = MappingStore.actionLabel(spec.action) +
                                                "  @ " +
                                                "${(spec.x * 100).roundToInt()}%, " +
                                                "${(spec.y * 100).roundToInt()}%",
                                            style = MiuixTheme.textStyles.footnote1,
                                            color = MiuixTheme.colorScheme.onSurfaceSecondary,
                                        )
                                    }
                                    TextButton(
                                        text = stringResource(R.string.layout_edit_button),
                                        onClick = {
                                            dialog = DialogState.EditButton(
                                                index = index,
                                                label = spec.label,
                                                action = spec.action,
                                                x = spec.x,
                                                y = spec.y,
                                            )
                                        },
                                    )
                                    TextButton(
                                        text = stringResource(R.string.remove),
                                        onClick = {
                                            val buttons = currentLayout.buttons.toMutableList()
                                            if (index in buttons.indices) {
                                                buttons.removeAt(index)
                                                val updated = LayoutStore.Layout(
                                                    currentLayout.name,
                                                    buttons,
                                                )
                                                val next = layouts.toMutableList()
                                                next[selectedIndex] = updated
                                                persist(next)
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

                val shownDialog = dialog
                SuperDialog(
                    show = shownDialog != null,
                    title = when (shownDialog) {
                        DialogState.NewScheme -> stringResource(R.string.layout_new)
                        DialogState.RenameScheme -> stringResource(R.string.layout_rename)
                        DialogState.DeleteScheme -> stringResource(R.string.layout_delete)
                        is DialogState.EditButton ->
                            if (shownDialog.index == null) {
                                stringResource(R.string.layout_add_button)
                            } else {
                                stringResource(R.string.layout_edit_button)
                            }
                        null -> null
                    },
                    onDismissRequest = { dialog = null },
                ) {
                    when (shownDialog) {
                        DialogState.NewScheme -> {
                            var name by remember { mutableStateOf("") }
                            TextField(
                                value = name,
                                onValueChange = { name = it },
                                label = stringResource(R.string.layout_name_hint),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                TextButton(
                                    text = stringResource(R.string.cancel),
                                    onClick = { dialog = null },
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(
                                    text = stringResource(R.string.ok),
                                    onClick = {
                                        val trimmed = name.trim()
                                        if (validNewName(trimmed, null)) {
                                            val copy = LayoutStore.Layout(
                                                trimmed,
                                                currentLayout.buttons,
                                            )
                                            val next = layouts + copy
                                            persist(next)
                                            selectedIndex = next.lastIndex
                                            dialog = null
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.textButtonColorsPrimary(),
                                )
                            }
                        }

                        DialogState.RenameScheme -> {
                            var name by remember { mutableStateOf(currentLayout.name) }
                            TextField(
                                value = name,
                                onValueChange = { name = it },
                                label = stringResource(R.string.layout_name_hint),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                TextButton(
                                    text = stringResource(R.string.cancel),
                                    onClick = { dialog = null },
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(
                                    text = stringResource(R.string.ok),
                                    onClick = {
                                        val trimmed = name.trim()
                                        val oldName = currentLayout.name
                                        if (validNewName(trimmed, oldName)) {
                                            if (trimmed != oldName) {
                                                LayoutStore.renameLayoutReferences(
                                                    context,
                                                    oldName,
                                                    trimmed,
                                                )
                                                val renamed = LayoutStore.Layout(
                                                    trimmed,
                                                    currentLayout.buttons,
                                                )
                                                val next = layouts.toMutableList()
                                                next[selectedIndex] = renamed
                                                persist(next)
                                            }
                                            defaultName = LayoutStore.defaultName(context)
                                            dialog = null
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.textButtonColorsPrimary(),
                                )
                            }
                        }

                        DialogState.DeleteScheme -> {
                            Text(
                                text = activity.getString(
                                    R.string.layout_delete_confirm,
                                    currentLayout.name,
                                ),
                                style = MiuixTheme.textStyles.body2,
                                modifier = Modifier.padding(bottom = 16.dp),
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                TextButton(
                                    text = stringResource(R.string.cancel),
                                    onClick = { dialog = null },
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(
                                    text = stringResource(R.string.ok),
                                    onClick = {
                                        if (layouts.size <= 1) {
                                            toast(R.string.layout_cannot_delete_last)
                                        } else {
                                            val removed = currentLayout.name
                                            val next = layouts.toMutableList()
                                            next.removeAt(selectedIndex)
                                            layouts = next
                                            LayoutStore.saveAll(context, layouts)
                                            LayoutStore.clearLayoutReferences(
                                                context,
                                                removed,
                                            )
                                            defaultName = LayoutStore.defaultName(context)
                                            selectedIndex = 0
                                            dialog = null
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.textButtonColorsPrimary(),
                                )
                            }
                        }

                        is DialogState.EditButton -> {
                            var label by remember(shownDialog) {
                                mutableStateOf(shownDialog.label)
                            }
                            var action by remember(shownDialog) {
                                mutableIntStateOf(shownDialog.action)
                            }
                            var x by remember(shownDialog) { mutableStateOf(shownDialog.x) }
                            var y by remember(shownDialog) { mutableStateOf(shownDialog.y) }

                            TextField(
                                value = label,
                                onValueChange = { label = it },
                                label = stringResource(R.string.layout_label_title),
                                maxLines = 2,
                                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                            )

                            val actionIndex = MappingStore.ACTIONS
                                .indexOf(action)
                                .coerceAtLeast(0)
                            Card(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                                SuperDropdown(
                                    title = stringResource(R.string.layout_function_title),
                                    items = actionLabels,
                                    selectedIndex = actionIndex,
                                    onSelectedIndexChange = { index ->
                                        action = MappingStore.ACTIONS[index]
                                    },
                                )
                            }

                            Text(
                                text = stringResource(
                                    R.string.layout_position_x,
                                    (x * 100).roundToInt(),
                                ),
                                style = MiuixTheme.textStyles.footnote1,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                            Slider(
                                value = x.coerceIn(0f, 1f),
                                onValueChange = { x = it },
                                valueRange = 0f..1f,
                            )
                            Text(
                                text = stringResource(
                                    R.string.layout_position_y,
                                    (y * 100).roundToInt(),
                                ),
                                style = MiuixTheme.textStyles.footnote1,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                            Slider(
                                value = y.coerceIn(0f, 1f),
                                onValueChange = { y = it },
                                valueRange = 0f..1f,
                                modifier = Modifier.padding(bottom = 12.dp),
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                TextButton(
                                    text = stringResource(R.string.cancel),
                                    onClick = { dialog = null },
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(
                                    text = stringResource(R.string.ok),
                                    onClick = {
                                        val finalLabel = label.ifBlank {
                                            MappingStore.actionLabel(action)
                                        }
                                        val spec = LayoutStore.ButtonSpec(
                                            finalLabel,
                                            action,
                                            x.coerceIn(0f, 1f),
                                            y.coerceIn(0f, 1f),
                                        )
                                        val buttons = currentLayout.buttons.toMutableList()
                                        if (shownDialog.index == null) {
                                            buttons.add(spec)
                                        } else if (shownDialog.index in buttons.indices) {
                                            buttons[shownDialog.index] = spec
                                        }
                                        val updated = LayoutStore.Layout(
                                            currentLayout.name,
                                            buttons,
                                        )
                                        val next = layouts.toMutableList()
                                        next[selectedIndex] = updated
                                        persist(next)
                                        dialog = null
                                    },
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.textButtonColorsPrimary(),
                                )
                            }
                        }

                        null -> Unit
                    }
                }
            }
        }
    }
}
