package com.anland.directinput

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.extra.SuperArrow
import top.yukonga.miuix.kmp.extra.SuperDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.security.MessageDigest

/** About screen: version, signature fingerprint, repository and license. */
class AboutActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            DirectInputTheme {
                AboutScreen(onClose = { finish() })
            }
        }
    }

    private fun signingSha256(): String {
        return try {
            val info = packageManager.getPackageInfo(
                packageName,
                PackageManager.GET_SIGNING_CERTIFICATES,
            )
            val signatures = info.signingInfo?.apkContentsSigners
            if (signatures == null || signatures.isEmpty()) {
                "未知"
            } else {
                val hash = MessageDigest.getInstance("SHA-256")
                    .digest(signatures[0].toByteArray())
                hash.joinToString(":") { String.format("%02X", it.toInt() and 0xff) }
            }
        } catch (_: Exception) {
            "未知"
        }
    }

    @Composable
    private fun AboutScreen(onClose: () -> Unit) {
        val activity = this
        var showDisclaimer by remember { mutableStateOf(false) }

        var versionName = "?"
        var versionCode = 0L
        try {
            val info = packageManager.getPackageInfo(packageName, 0)
            versionName = info.versionName ?: "?"
            versionCode = info.longVersionCode
        } catch (_: PackageManager.NameNotFoundException) {
        }
        val signature = remember { signingSha256() }

        Scaffold(
            topBar = {
                BackTopBar(
                    title = stringResource(R.string.about_open),
                    onBack = onClose,
                )
            },
        ) { innerPadding ->
            Box(Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(
                        start = 16.dp,
                        end = 16.dp,
                        top = innerPadding.calculateTopPadding() + 8.dp,
                        bottom = innerPadding.calculateBottomPadding() + 32.dp,
                    ),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Image(
                    painter = painterResource(R.drawable.ic_launcher),
                    contentDescription = null,
                    modifier = Modifier.size(84.dp),
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.app_name),
                    style = MiuixTheme.textStyles.title2,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = stringResource(R.string.about_subtitle),
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 4.dp, bottom = 18.dp),
                )

                Card(Modifier.fillMaxWidth()) {
                    InfoRow(
                        label = stringResource(R.string.about_version),
                        value = "$versionName ($versionCode)",
                    )
                    InfoRow(
                        label = stringResource(R.string.about_package),
                        value = packageName,
                    )
                    InfoRow(
                        label = stringResource(R.string.about_signature),
                        value = signature,
                    )
                }

                Text(
                    text = stringResource(R.string.about_description),
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onBackground,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 16.dp),
                )

                Text(
                    text = stringResource(R.string.disclaimer_heading),
                    style = MiuixTheme.textStyles.subtitle,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = top.yukonga.miuix.kmp.basic.CardDefaults.defaultColors(
                        color = MiuixTheme.colorScheme.secondaryContainer,
                    ),
                ) {
                    SelectionContainer {
                        Text(
                            text = stringResource(R.string.disclaimer_text),
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onBackground,
                            lineHeight = 20.sp,
                        )
                    }
                }
                TextButton(
                    text = stringResource(R.string.disclaimer_title),
                    onClick = { showDisclaimer = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp),
                )

                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                ) {
                    SuperArrow(
                        title = stringResource(R.string.about_repo),
                        summary = REPO_URL,
                        onClick = {
                            try {
                                activity.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse(REPO_URL)),
                                )
                            } catch (_: Exception) {
                            }
                        },
                    )
                }

                Text(
                    text = stringResource(R.string.about_license),
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceSecondary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 16.dp),
                )

                TextButton(
                    text = stringResource(R.string.mapping_done),
                    onClick = onClose,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }

        SuperDialog(
            show = showDisclaimer,
            title = stringResource(R.string.disclaimer_title),
            onDismissRequest = { showDisclaimer = false },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 400.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                SelectionContainer {
                    Text(
                        text = stringResource(R.string.disclaimer_text),
                        style = MiuixTheme.textStyles.body2,
                    )
                }
            }
            TextButton(
                text = stringResource(R.string.disclaimer_close),
                onClick = { showDisclaimer = false },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp),
                colors = ButtonDefaults.textButtonColorsPrimary(),
            )
        }
            }
        }
    }

    @Composable
    private fun InfoRow(label: String, value: String) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
        ) {
            Text(
                text = label,
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceSecondary,
            )
            SelectionContainer {
                Text(
                    text = value,
                    style = MiuixTheme.textStyles.body2,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }

    companion object {
        private const val REPO_URL = "https://github.com/miaizhe/DirectInput"
    }
}
