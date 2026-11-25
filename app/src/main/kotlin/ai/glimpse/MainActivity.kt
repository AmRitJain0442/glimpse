package ai.glimpse

import ai.glimpse.a11y.AccessibilityPreferences
import ai.glimpse.a11y.AccessibilityServiceStatus
import ai.glimpse.audit.AuditLog
import ai.glimpse.data.ApiKeySettings
import ai.glimpse.data.ApiKeyStore
import ai.glimpse.llm.ModelConfig
import ai.glimpse.speech.AndroidOnDeviceSpeechRecognizer
import ai.glimpse.ui.AboutStatusScreen
import ai.glimpse.ui.theme.AccessibleTouchTargetMin
import ai.glimpse.ui.theme.GlimpseTheme
import ai.glimpse.ui.OnboardingScreen
import ai.glimpse.ui.SettingsScreen
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

private enum class GlimpseTab(
    val label: String,
    val description: String,
) {
    SETUP("Setup", "Setup tab, enable Accessibility Service and microphone"),
    SETTINGS("Settings", "Settings tab, toggle push-to-talk and configure API keys"),
    ABOUT("Status", "About and Status tab, check accessibility, speech, policy, and audit log"),
}

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)

        val app = application as GlimpseApplication

        setContent {
            val themeMode by app.themePreferences.mode.collectAsState()
            GlimpseTheme(darkTheme = themeMode.isDark(isSystemInDarkTheme())) {
                GlimpseAppShell(
                    apiKeyStore = app.apiKeyStore,
                    accessibilityPreferences = app.accessibilityPreferences,
                    speechRecognizer = app.speechRecognizer,
                    auditLog = app.auditLog,
                    modelConfig = app.modelConfig,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GlimpseAppShell(
    apiKeyStore: ApiKeyStore,
    accessibilityPreferences: AccessibilityPreferences,
    speechRecognizer: AndroidOnDeviceSpeechRecognizer,
    auditLog: AuditLog,
    modelConfig: ModelConfig,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var isAccessibilityEnabled by remember {
        mutableStateOf(AccessibilityServiceStatus.isServiceEnabled(context))
    }
    var hasAudioPermission by remember {
        mutableStateOf(speechRecognizer.hasAudioPermission())
    }
    var isPttEnabled by remember {
        mutableStateOf(accessibilityPreferences.isPttEnabled)
    }

    var selectedTab by rememberSaveable {
        mutableStateOf(
            if (isAccessibilityEnabled && hasAudioPermission) {
                GlimpseTab.SETTINGS
            } else {
                GlimpseTab.SETUP
            },
        )
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isAccessibilityEnabled = AccessibilityServiceStatus.isServiceEnabled(context)
                hasAudioPermission = speechRecognizer.hasAudioPermission()
                isPttEnabled = accessibilityPreferences.isPttEnabled
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val storedSettings by apiKeyStore.settingsFlow.collectAsState(initial = ApiKeySettings())
    val isOnDeviceSpeechAvailable = remember { speechRecognizer.isOnDeviceAvailable() }
    val isAnySpeechAvailable = remember { speechRecognizer.isAnyRecognitionAvailable() }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasAudioPermission = granted || speechRecognizer.hasAudioPermission()
    }

    val openAccessibilitySettings = remember(context) {
        {
            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    val openAppSettings = remember(context) {
        {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null),
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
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
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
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
            GlimpseTab.SETUP -> OnboardingScreen(
                isAccessibilityEnabled = isAccessibilityEnabled,
                hasAudioPermission = hasAudioPermission,
                isPttEnabled = isPttEnabled,
                onOpenAccessibilitySettings = openAccessibilitySettings,
                onRequestAudioPermission = {
                    permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                },
                onOpenAppSettings = openAppSettings,
                modifier = Modifier.padding(innerPadding),
            )
            GlimpseTab.SETTINGS -> SettingsScreen(
                storedSettings = storedSettings,
                isPttEnabled = isPttEnabled,
                onTogglePtt = { enabled ->
                    isPttEnabled = enabled
                    accessibilityPreferences.setPttEnabled(enabled)
                },
                onSaveKeys = apiKeyStore::saveKeys,
                onClearKeys = apiKeyStore::clearKeys,
                modifier = Modifier.padding(innerPadding),
            )
            GlimpseTab.ABOUT -> AboutStatusScreen(
                storedSettings = storedSettings,
                modelConfig = modelConfig,
                isAccessibilityEnabled = isAccessibilityEnabled,
                isPttEnabled = isPttEnabled,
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
