package com.lskycity.unrar

import android.os.Bundle
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.lskycity.unrar.ui.theme.UnrarTheme

class SettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyKeepScreenOnPreference()
        enableEdgeToEdge()
        setContent {
            UnrarTheme {
                SettingsScreen(onBack = { finish() })
            }
        }
    }

    override fun onResume() {
        super.onResume()
        applyKeepScreenOnPreference()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var keepScreenOn by rememberSaveable {
        mutableStateOf(AppSettings.isKeepScreenOnEnabled(context))
    }
    var showHiddenItems by rememberSaveable {
        mutableStateOf(AppSettings.isShowHiddenItemsEnabled(context))
    }
    var openTxtWithEditor by rememberSaveable {
        mutableStateOf(AppSettings.isOpenTxtWithEditorEnabled(context))
    }
    var recentPasswordsEnabled by rememberSaveable {
        mutableStateOf(AppSettings.isRecentPasswordsEnabled(context))
    }
    val versionName = remember {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "Unknown"
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_arrow_back),
                            contentDescription = "Back"
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            SettingSwitchRow(
                title = "Keep Screen On",
                summary = "Prevent the screen from locking while this app is open.",
                checked = keepScreenOn,
                onCheckedChange = { enabled ->
                    keepScreenOn = enabled
                    AppSettings.setKeepScreenOnEnabled(context, enabled)
                    (context as? ComponentActivity)?.applyKeepScreenOnPreference()
                }
            )
            SettingSwitchRow(
                title = "Show Hidden Items",
                summary = "Display files and folders whose names start with a dot.",
                checked = showHiddenItems,
                onCheckedChange = { enabled ->
                    showHiddenItems = enabled
                    AppSettings.setShowHiddenItemsEnabled(context, enabled)
                }
            )
            SettingSwitchRow(
                title = "Use Built-in TXT Editor",
                summary = "Open .txt files with the app editor. Turn off to use system/third-party apps.",
                checked = openTxtWithEditor,
                onCheckedChange = { enabled ->
                    openTxtWithEditor = enabled
                    AppSettings.setOpenTxtWithEditorEnabled(context, enabled)
                }
            )
            SettingSwitchRow(
                title = "Remember Recent Passwords",
                summary = "Store up to 3 successful archive passwords unencrypted in app-private storage and show them below password fields.",
                checked = recentPasswordsEnabled,
                onCheckedChange = { enabled ->
                    recentPasswordsEnabled = enabled
                    AppSettings.setRecentPasswordsEnabled(context, enabled)
                }
            )
            ListItem(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        context.startActivity(Intent(context, ExtractionHistoryActivity::class.java))
                    },
                headlineContent = { Text("Extraction history") },
                supportingContent = { Text("View and manage the latest 100 extraction results.") }
            )
            ListItem(
                headlineContent = { Text("Version") },
                supportingContent = { Text(versionName) }
            )
        }
    }
}

@Composable
fun SettingSwitchRow(
    title: String,
    summary: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    ListItem(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) },
        headlineContent = { Text(text = title) },
        supportingContent = { Text(text = summary) },
        trailingContent = {
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange
            )
        }
    )
}
