package ai.glimpse

import ai.glimpse.audit.AuditLog
import ai.glimpse.audit.FileAuditStorage
import ai.glimpse.data.ApiKeySettings
import ai.glimpse.data.ApiKeyStore
import ai.glimpse.llm.ModelConfig
import ai.glimpse.security.KeystoreAesGcmCipher
import ai.glimpse.speech.AndroidOnDeviceSpeechRecognizer
import ai.glimpse.ui.AboutStatusScreen
import ai.glimpse.ui.AccessibleTouchTargetMin
import ai.glimpse.ui.GlimpseTheme
import ai.glimpse.ui.SettingsScreen
import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.io.File

private enum class GlimpseTab(
    val label: String,
    val description: String,
) {
    SETTINGS("Settings", "Settings tab, configure encrypted API keys"),
    ABOUT("About & Status", "About and Status tab, check speech, policy, and audit log"),
}

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val apiKeyStore = ApiKeyStore(applicationContext)
        val speechRecognizer = AndroidOnDeviceSpeechRecognizer(applicationContext)
        val auditLog = AuditLog(
            storage = FileAuditStorage(
                file = File(applicationContext.filesDir, "glimpse_audit.jsonl"),
                cipher = KeystoreAesGcmCipher,
            ),
        )
        val modelConfig = ModelConfig()

        setContent {
            GlimpseTheme {
                GlimpseAppShell(
                    apiKeyStore = apiKeyStore,
                    speechRecognizer = speechRecognizer,
                    auditLog = auditLog,
                    modelConfig = modelConfig,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GlimpseAppShell(
    apiKeyStore: ApiKeyStore,
    speechRecognizer: AndroidOnDeviceSpeechRecognizer,
    auditLog: AuditLog,
    modelConfig: ModelConfig,
) {
    var selectedTab by rememberSaveable { mutableStateOf(GlimpseTab.SETTINGS) }
    val storedSettings by apiKeyStore.settingsFlow.collectAsState(initial = ApiKeySettings())
    var hasAudioPermission by remember { mutableStateOf(speechRecognizer.hasAudioPermission()) }
    val isOnDeviceSpeechAvailable = remember { speechRecognizer.isOnDeviceAvailable() }
    val isAnySpeechAvailable = remember { speechRecognizer.isAnyRecognitionAvailable() }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasAudioPermission = granted || speechRecognizer.hasAudioPermission()
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text("Glimpse") },
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    GlimpseTab.entries.forEach { tab ->
                        val isSelected = selectedTab == tab
                        val modifier = Modifier
                            .weight(1f)
                            .heightIn(min = AccessibleTouchTargetMin)
                            .semantics {
                                selected = isSelected
                                contentDescription = tab.description
                            }

                        if (isSelected) {
                            Button(
                                onClick = { selectedTab = tab },
                                modifier = modifier,
                            ) {
                                Text(tab.label)
                            }
                        } else {
                            OutlinedButton(
                                onClick = { selectedTab = tab },
                                modifier = modifier,
                            ) {
                                Text(tab.label)
                            }
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        when (selectedTab) {
            GlimpseTab.SETTINGS -> SettingsScreen(
                storedSettings = storedSettings,
                onSaveKeys = apiKeyStore::saveKeys,
                onClearKeys = apiKeyStore::clearKeys,
                modifier = Modifier.padding(innerPadding),
            )
            GlimpseTab.ABOUT -> AboutStatusScreen(
                storedSettings = storedSettings,
                modelConfig = modelConfig,
                isOnDeviceSpeechAvailable = isOnDeviceSpeechAvailable,
                isAnySpeechAvailable = isAnySpeechAvailable,
                hasAudioPermission = hasAudioPermission,
                onRequestAudioPermission = {
                    permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                },
                auditLog = auditLog,
                modifier = Modifier.padding(innerPadding),
            )
        }
    }
}
