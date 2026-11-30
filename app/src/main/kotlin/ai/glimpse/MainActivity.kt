package ai.glimpse

import ai.glimpse.a11y.AccessibilityPreferences
import ai.glimpse.a11y.AccessibilityServiceStatus
import ai.glimpse.audit.AuditLog
import ai.glimpse.data.ApiKeySettings
import ai.glimpse.data.ApiKeyStore
import ai.glimpse.data.SpeechProfileStore
import ai.glimpse.data.ThemeMode
import ai.glimpse.llm.ModelConfig
import ai.glimpse.speech.AndroidOnDeviceSpeechRecognizer
import ai.glimpse.ui.AboutStatusScreen
import ai.glimpse.ui.OnboardingScreen
import ai.glimpse.ui.SettingsScreen
import ai.glimpse.data.resolveSolidSurfaces
import ai.glimpse.ui.components.GlassSurface
import ai.glimpse.ui.components.GlimpseBackdrop
import ai.glimpse.ui.components.GlimpseIcons
import ai.glimpse.ui.theme.rememberHighContrastText
import ai.glimpse.ui.theme.Glimpse
import ai.glimpse.ui.theme.GlimpseMotion
import ai.glimpse.ui.theme.GlimpseTheme
import android.Manifest
import android.graphics.Color as AndroidColor
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

private enum class GlimpseTab(
    val label: String,
    val icon: ImageVector,
) {
    SETUP("Setup", GlimpseIcons.Setup),
    SETTINGS("Settings", GlimpseIcons.Settings),
    ABOUT("Status", GlimpseIcons.Status),
}

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val app = application as GlimpseApplication

        setContent {
            val themeMode by app.themePreferences.mode.collectAsState()
            val darkTheme = themeMode.isDark(isSystemInDarkTheme())
            val storedSolidSurfaces by app.themePreferences.solidSurfaces.collectAsState()
            val solidSurfaces = resolveSolidSurfaces(storedSolidSurfaces, rememberHighContrastText())
            // Transparent bars; icon colour follows the in-app theme, not just the system's.
            DisposableEffect(darkTheme) {
                val style = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT) { darkTheme }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose { }
            }
            GlimpseTheme(darkTheme = darkTheme, solidSurfaces = solidSurfaces) {
                GlimpseAppShell(
                    themeMode = themeMode,
                    onThemeModeChange = app.themePreferences::setMode,
                    solidSurfaces = solidSurfaces,
                    onSolidSurfacesChange = app.themePreferences::setSolidSurfaces,
                    apiKeyStore = app.apiKeyStore,
                    speechProfileStore = app.speechProfileStore,
                    accessibilityPreferences = app.accessibilityPreferences,
                    speechRecognizer = app.speechRecognizer,
                    auditLog = app.auditLog,
                    modelConfig = app.modelConfig,
                )
            }
        }
    }
}

@Composable
private fun GlimpseAppShell(
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    solidSurfaces: Boolean,
    onSolidSurfacesChange: (Boolean) -> Unit,
    apiKeyStore: ApiKeyStore,
    speechProfileStore: SpeechProfileStore,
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
    val requestAudioPermission = { permissionLauncher.launch(Manifest.permission.RECORD_AUDIO) }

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

    val reducedMotion = Glimpse.reducedMotion
    // Keeps each tab's rememberSaveable state (scroll position, typed keys) while it is off screen.
    val saveableStateHolder = rememberSaveableStateHolder()

    GlimpseBackdrop {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            // Transparent: the glass backdrop behind is the page background.
            containerColor = Color.Transparent,
            bottomBar = {
                GlimpseNavigationBar(
                    selected = selectedTab,
                    onSelect = { selectedTab = it },
                )
            },
        ) { innerPadding ->
            AnimatedContent(
                targetState = selectedTab,
                transitionSpec = { sharedAxisX(reducedMotion) },
                label = "tab",
                // Content sits between the status bar and the NavigationBar (never under
                // either), clears a landscape display cutout, and lifts above the keyboard.
                modifier = Modifier
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
                    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                    .imePadding(),
            ) { tab ->
                Box(Modifier.fillMaxSize()) {
                    saveableStateHolder.SaveableStateProvider(tab.name) {
                        when (tab) {
                            GlimpseTab.SETUP -> OnboardingScreen(
                                isAccessibilityEnabled = isAccessibilityEnabled,
                                hasAudioPermission = hasAudioPermission,
                                isPttEnabled = isPttEnabled,
                                onOpenAccessibilitySettings = openAccessibilitySettings,
                                onRequestAudioPermission = requestAudioPermission,
                                onOpenAppSettings = openAppSettings,
                            )
                            GlimpseTab.SETTINGS -> SettingsScreen(
                                storedSettings = storedSettings,
                                speechProfileStore = speechProfileStore,
                                isPttEnabled = isPttEnabled,
                                onTogglePtt = { enabled ->
                                    isPttEnabled = enabled
                                    accessibilityPreferences.setPttEnabled(enabled)
                                },
                                themeMode = themeMode,
                                onThemeModeChange = onThemeModeChange,
                                solidSurfaces = solidSurfaces,
                                onSolidSurfacesChange = onSolidSurfacesChange,
                                onSaveKeys = apiKeyStore::saveKeys,
                                onClearKeys = apiKeyStore::clearKeys,
                            )
                            GlimpseTab.ABOUT -> AboutStatusScreen(
                                storedSettings = storedSettings,
                                modelConfig = modelConfig,
                                isAccessibilityEnabled = isAccessibilityEnabled,
                                isPttEnabled = isPttEnabled,
                                isOnDeviceSpeechAvailable = isOnDeviceSpeechAvailable,
                                isAnySpeechAvailable = isAnySpeechAvailable,
                                hasAudioPermission = hasAudioPermission,
                                onRequestAudioPermission = requestAudioPermission,
                                auditLog = auditLog,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Bottom navigation. NavigationBarItem gives each destination Role.Tab and the selected
 * state inside a selectable group, so TalkBack announces the selected tab and its
 * position ("Selected, Setup, tab, 1 of 3"). Icons are decorative: the visible label is
 * the accessible name.
 *
 * It floats as a glass dock above the system navigation bar; content never scrolls
 * under it (the Scaffold insets content by its height), so the backdrop is its only
 * background.
 */
@Composable
private fun GlimpseNavigationBar(
    selected: GlimpseTab,
    onSelect: (GlimpseTab) -> Unit,
) {
    val colors = Glimpse.colors
    GlassSurface(
        shape = RoundedCornerShape(32.dp),
        elevation = 18.dp,
        modifier = Modifier
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 10.dp),
    ) {
        NavigationBar(
            containerColor = Color.Transparent,
            tonalElevation = 0.dp,
            windowInsets = WindowInsets(0, 0, 0, 0),
        ) {
            GlimpseTab.entries.forEach { tab ->
                val isSelected = tab == selected
                NavigationBarItem(
                    selected = isSelected,
                    onClick = { onSelect(tab) },
                    icon = { Icon(tab.icon, contentDescription = null) },
                    label = {
                        Text(
                            text = tab.label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                        )
                    },
                    alwaysShowLabel = true,
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = colors.onPrimary,
                        selectedTextColor = colors.onBackground,
                        indicatorColor = colors.primary,
                        unselectedIconColor = colors.onSurfaceVariant,
                        unselectedTextColor = colors.onSurfaceVariant,
                    ),
                )
            }
        }
    }
}

/**
 * Material shared-axis X: the outgoing tab shifts a little and fades out, the incoming
 * tab slides in from the direction of travel and fades in. Instant under reduced motion.
 */
private fun AnimatedContentTransitionScope<GlimpseTab>.sharedAxisX(reducedMotion: Boolean): ContentTransform {
    if (reducedMotion) return EnterTransition.None togetherWith ExitTransition.None
    val direction = if (targetState.ordinal > initialState.ordinal) 1 else -1
    val duration = GlimpseMotion.MediumMs
    val fadeOutMs = GlimpseMotion.MicroMs
    val slide = tween<IntOffset>(duration, easing = GlimpseMotion.Easing)
    val enter = slideInHorizontally(slide) { width -> direction * width / 10 } +
        fadeIn(tween(duration - fadeOutMs, delayMillis = fadeOutMs, easing = GlimpseMotion.Easing))
    val exit = slideOutHorizontally(slide) { width -> -direction * width / 10 } +
        fadeOut(tween(fadeOutMs, easing = GlimpseMotion.Easing))
    return enter togetherWith exit
}
