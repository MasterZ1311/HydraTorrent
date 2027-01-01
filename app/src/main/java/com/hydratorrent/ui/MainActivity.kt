package com.hydratorrent.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hydratorrent.HydraTorrentApplication
import com.hydratorrent.core.device.HydraHaptics
import com.hydratorrent.core.device.HydraSoundFeedback
import com.hydratorrent.ui.addtorrent.AddTorrentScreen
import com.hydratorrent.ui.community.ReferralCommunityScreen
import com.hydratorrent.ui.components.AnimatedHydraLogo
import com.hydratorrent.ui.details.TorrentDetailsScreen
import com.hydratorrent.ui.home.HomeScreen
import com.hydratorrent.ui.navigation.Screen
import com.hydratorrent.ui.onboarding.OnboardingFlow
import com.hydratorrent.ui.settings.SettingsScreen
import com.hydratorrent.ui.states.InvalidMagnetScreen
import com.hydratorrent.ui.states.InvalidTorrentFileScreen
import com.hydratorrent.ui.states.RouteNotFoundScreen
import com.hydratorrent.ui.states.TorrentNotFoundScreen
import com.hydratorrent.ui.theme.HydraDarkBackground
import com.hydratorrent.ui.theme.HydraLightBackground
import com.hydratorrent.ui.theme.HydraPrimary
import com.hydratorrent.ui.theme.HydraTorrentTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val incomingIntentData = mutableStateOf<Uri?>(null)
    private val incomingShortcutAction = mutableStateOf<String?>(null)

    private fun extractShortcutAction(intent: Intent?): String? {
        val action = intent?.action ?: return null
        return if (action.startsWith("com.nutorrent.shortcut.")) action else null
    }

    private fun extractIncomingUri(intent: Intent?): Uri? {
        if (intent == null) return null
        if (intent.action == Intent.ACTION_MAIN) return null
        if (intent.data != null) return intent.data
        if (intent.action == Intent.ACTION_SEND) {
            val text = intent.getStringExtra(Intent.EXTRA_TEXT)
            val decoded = if (!text.isNullOrBlank()) com.hydratorrent.core.util.UniversalLinkDecoder.decode(text) else ""
            if (decoded.startsWith("magnet:", ignoreCase = true) || decoded.startsWith("thunder://", ignoreCase = true)) {
                return Uri.parse(decoded)
            }
            val stream = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            if (stream != null) return stream
        }
        return null
    }

    private fun consumeIncomingIntent() {
        incomingIntentData.value = null
        incomingShortcutAction.value = null
        // Replace activity intent so configuration changes (rotation) never replay stale VIEW/SEND intents.
        setIntent(Intent(this, MainActivity::class.java).apply { action = Intent.ACTION_MAIN })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Only parse incoming URI/shortcut on fresh launch, never on Activity recreation (rotation / process restore).
        if (savedInstanceState == null) {
            incomingShortcutAction.value = extractShortcutAction(intent)
            if (incomingShortcutAction.value == null) {
                incomingIntentData.value = extractIncomingUri(intent)
            }
        }

        val app = application as HydraTorrentApplication
        app.clearShutdownFlag()
        val settingsRepo = app.settingsRepository

        val initialThemeDark = when (settingsRepo.settings.value.themeMode) {
            "DARK" -> true
            "LIGHT" -> false
            else -> (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
        }
        enableEdgeToEdge(
            statusBarStyle = if (initialThemeDark) {
                SystemBarStyle.dark(HydraDarkBackground.toArgb())
            } else {
                SystemBarStyle.light(HydraLightBackground.toArgb(), HydraLightBackground.toArgb())
            },
            navigationBarStyle = if (initialThemeDark) {
                SystemBarStyle.dark(HydraDarkBackground.toArgb())
            } else {
                SystemBarStyle.light(HydraLightBackground.toArgb(), HydraLightBackground.toArgb())
            }
        )

        setContent {
            val userSettings by settingsRepo.settings.collectAsStateWithLifecycle()
            val isDarkTheme = when (userSettings.themeMode) {
                "DARK" -> true
                "LIGHT" -> false
                else -> isSystemInDarkTheme()
            }

            // Keep system bars synchronized when the user switches themes dynamically
            LaunchedEffect(isDarkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = if (isDarkTheme) {
                        SystemBarStyle.dark(HydraDarkBackground.toArgb())
                    } else {
                        SystemBarStyle.light(HydraLightBackground.toArgb(), HydraLightBackground.toArgb())
                    },
                    navigationBarStyle = if (isDarkTheme) {
                        SystemBarStyle.dark(HydraDarkBackground.toArgb())
                    } else {
                        SystemBarStyle.light(HydraLightBackground.toArgb(), HydraLightBackground.toArgb())
                    }
                )
            }

            // Screen awake flag
            LaunchedEffect(userSettings.keepScreenAwake) {
                if (userSettings.keepScreenAwake) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }

            val notificationPermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission()
            ) { /* handled cleanly by OS & Settings status indicator */ }

            val requestNotificationPermission: () -> Unit = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    if (ContextCompat.checkSelfPermission(
                            this@MainActivity,
                            Manifest.permission.POST_NOTIFICATIONS
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
            }

            HydraTorrentTheme(
                darkTheme = isDarkTheme,
                dynamicColor = userSettings.dynamicColorEnabled,
                amoledBlack = userSettings.amoledBlackEnabled
            ) {
                var splashCompleted by rememberSaveable {
                    mutableStateOf(incomingIntentData.value != null || incomingShortcutAction.value != null)
                }

                LaunchedEffect(Unit) {
                    // Splash drives its own one-shot animation and invokes onDismiss() on completion.
                }

                Surface(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        HydraTorrentAppNavigation(
                            app = app,
                            incomingData = incomingIntentData.value,
                            shortcutAction = incomingShortcutAction.value,
                            onIncomingConsumed = { consumeIncomingIntent() },
                            onRequestNotificationPermission = requestNotificationPermission,
                            onOpenTorrentPicker = { launcher ->
                                launcher.launch(arrayOf("*/*", "application/x-bittorrent"))
                            }
                        )

                        androidx.compose.animation.AnimatedVisibility(
                            visible = !splashCompleted,
                            enter = fadeIn(),
                            exit = fadeOut(tween(240)) + scaleOut(targetScale = 1.03f, animationSpec = tween(240))
                        ) {
                            HydraAppSplashScreen(
                                isDarkTheme = isDarkTheme,
                                isAmoledBlack = userSettings.amoledBlackEnabled,
                                isDynamicColor = userSettings.dynamicColorEnabled,
                                onDismiss = { splashCompleted = true }
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val shortcut = extractShortcutAction(intent)
        incomingShortcutAction.value = shortcut
        incomingIntentData.value = if (shortcut == null) extractIncomingUri(intent) else null
    }
}

private fun encodeScreen(screen: Screen): String = when (screen) {
    is Screen.Home -> "home"
    is Screen.Settings -> "settings"
    is Screen.CommunityReferrals -> "community"
    is Screen.Details -> "details:${screen.infoHash}"
    is Screen.AddTorrent -> "add:${screen.fileUri}"
    is Screen.TorrentNotFound -> "notfound:${screen.infoHash}"
    is Screen.InvalidMagnet -> "invalidmagnet:${screen.rawUrl}\n${screen.errorReason}"
    is Screen.InvalidTorrentFile -> "invalidfile:${screen.fileName}\n${screen.errorReason}"
    is Screen.RouteNotFound -> "routenotfound"
}

private fun decodeScreen(encoded: String): Screen = when {
    encoded == "home" -> Screen.Home
    encoded == "settings" -> Screen.Settings
    encoded == "community" -> Screen.CommunityReferrals
    encoded.startsWith("details:") -> Screen.Details(encoded.removePrefix("details:"))
    encoded.startsWith("add:") -> Screen.AddTorrent(Uri.parse(encoded.removePrefix("add:")))
    encoded.startsWith("notfound:") -> Screen.TorrentNotFound(encoded.removePrefix("notfound:"))
    encoded.startsWith("invalidmagnet:") -> {
        val parts = encoded.removePrefix("invalidmagnet:").split("\n", limit = 2)
        Screen.InvalidMagnet(parts.getOrElse(0) { "" }, parts.getOrElse(1) { "Invalid magnet URI" })
    }
    encoded.startsWith("invalidfile:") -> {
        val parts = encoded.removePrefix("invalidfile:").split("\n", limit = 2)
        Screen.InvalidTorrentFile(parts.getOrElse(0) { "" }, parts.getOrElse(1) { "Invalid torrent file" })
    }
    else -> Screen.Home
}

@Composable
fun HydraTorrentAppNavigation(
    app: HydraTorrentApplication,
    incomingData: Uri? = null,
    shortcutAction: String? = null,
    onIncomingConsumed: () -> Unit = {},
    onRequestNotificationPermission: () -> Unit = {},
    onOpenTorrentPicker: (androidx.activity.result.ActivityResultLauncher<Array<String>>) -> Unit
) {
    val repository = app.torrentRepository
    val settingsRepo = app.settingsRepository
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val userSettings by settingsRepo.settings.collectAsState()
    val torrentsList by repository.torrentsList.collectAsState()

    var currentScreenKey by rememberSaveable { mutableStateOf("home") }
    val currentScreen = remember(currentScreenKey) { decodeScreen(currentScreenKey) }
    val navigateTo: (Screen) -> Unit = { screen ->
        currentScreenKey = encodeScreen(screen)
    }

    val onboardingFolderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            val takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            try {
                context.contentResolver.takePersistableUriPermission(uri, takeFlags)
            } catch (_: Exception) {}
            settingsRepo.updateSettings(userSettings.copy(defaultDownloadPath = uri.toString()))
        }
    }

    if (!userSettings.hasCompletedOnboarding && torrentsList.isEmpty()) {
        val onboardingPermLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestMultiplePermissions()
        ) { /* OS handles result cleanly */ }
        OnboardingFlow(
            onComplete = {
                scope.launch {
                    settingsRepo.updateSettings(settingsRepo.settings.value.copy(hasCompletedOnboarding = true))
                }
            },
            onChooseDownloadFolder = { onboardingFolderPicker.launch(null) },
            onRequestStoragePermission = {
                val perms = com.hydratorrent.core.util.PermissionManager.requiredStoragePermissions()
                if (perms.isNotEmpty()) onboardingPermLauncher.launch(perms)
            },
            onRequestNotificationPermission = onRequestNotificationPermission
        )
        return
    }

    var permissionVersion by remember { mutableStateOf(0) }
    val multiPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        permissionVersion++
    }
    var showPermissionsDialog by remember {
        mutableStateOf(
            !userSettings.hasShownPermissionPrompt &&
                com.hydratorrent.core.util.PermissionManager.missingRuntimePermissions(context).isNotEmpty()
        )
    }

    // Refresh permission badge states whenever returning from OS Settings
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                permissionVersion++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    if (showPermissionsDialog) {
        com.hydratorrent.ui.components.PermissionsDialog(
            defaultDownloadPath = userSettings.defaultDownloadPath,
            permissionVersion = permissionVersion,
            onRequestStorage = {
                val perms = com.hydratorrent.core.util.PermissionManager.requiredStoragePermissions()
                if (perms.isNotEmpty()) multiPermissionLauncher.launch(perms)
            },
            onChoosePublicFolder = { onboardingFolderPicker.launch(null) },
            onRequestNotifications = onRequestNotificationPermission,
            onGrantAll = {
                val missing = com.hydratorrent.core.util.PermissionManager.missingRuntimePermissions(context)
                if (missing.isNotEmpty()) {
                    multiPermissionLauncher.launch(missing)
                }
                showPermissionsDialog = false
                settingsRepo.updateSettings(settingsRepo.settings.value.copy(hasShownPermissionPrompt = true))
            },
            onDismiss = {
                showPermissionsDialog = false
                settingsRepo.updateSettings(settingsRepo.settings.value.copy(hasShownPermissionPrompt = true))
            }
        )
    }

    LaunchedEffect(incomingData) {
        val uri = incomingData ?: return@LaunchedEffect
        val uriStr = uri.toString()
        if (uri.scheme.equals("magnet", ignoreCase = true) ||
            uri.scheme.equals("thunder", ignoreCase = true) ||
            uriStr.startsWith("magnet:", ignoreCase = true) ||
            uriStr.startsWith("thunder://", ignoreCase = true)
        ) {
            try {
                val magnet = com.hydratorrent.torrent.metainfo.MagnetUri.parse(uriStr)
                onRequestNotificationPermission()
                scope.launch {
                    repository.addMagnetTorrent(
                        magnet = magnet,
                        destinationPath = settingsRepo.settings.value.defaultDownloadPath,
                        autoStart = true
                    )
                    HydraHaptics.heavyClick(context)
                    HydraSoundFeedback.playStartBeep(context)
                }
            } catch (e: Exception) {
                com.hydratorrent.core.util.Lg.e(
                    com.hydratorrent.core.util.LogCategory.ENGINE,
                    "Failed parsing magnet link from intent: $uri",
                    e
                )
                navigateTo(
                    Screen.InvalidMagnet(
                        rawUrl = uriStr,
                        errorReason = e.message ?: "Failed parsing magnet URI parameters"
                    )
                )
            }
        } else {
            navigateTo(Screen.AddTorrent(uri))
        }
        onIncomingConsumed()
    }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            HydraHaptics.click(context)
            navigateTo(Screen.AddTorrent(uri))
        }
    }

    var openMagnetShortcutTrigger by remember { mutableStateOf(0) }
    LaunchedEffect(shortcutAction) {
        val action = shortcutAction ?: return@LaunchedEffect
        when (action) {
            "com.nutorrent.shortcut.MAGNET" -> {
                navigateTo(Screen.Home)
                openMagnetShortcutTrigger++
            }
            "com.nutorrent.shortcut.FILE" -> {
                onOpenTorrentPicker(filePickerLauncher)
            }
            "com.nutorrent.shortcut.PAUSE_ALL" -> {
                HydraHaptics.pauseThud(context)
                repository.torrentsList.value
                    .filter { it.state.isActive }
                    .forEach { repository.pauseTorrent(it.torrentId) }
            }
            "com.nutorrent.shortcut.RESUME_ALL" -> {
                HydraHaptics.resumePulse(context)
                onRequestNotificationPermission()
                repository.torrentsList.value
                    .filter { it.state == com.hydratorrent.core.model.TorrentState.PAUSED }
                    .forEach { repository.resumeTorrent(it.torrentId) }
            }
        }
        onIncomingConsumed()
    }

    AnimatedContent(
        targetState = currentScreen,
        transitionSpec = {
            if (targetState is Screen.Details || targetState is Screen.AddTorrent || targetState is Screen.Settings || targetState is Screen.CommunityReferrals) {
                (slideInVertically(
                    initialOffsetY = { it / 6 },
                    animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)
                ) + fadeIn(animationSpec = tween(200))) togetherWith
                (fadeOut(animationSpec = tween(140)) + scaleOut(targetScale = 0.97f, animationSpec = tween(180)))
            } else {
                (fadeIn(animationSpec = tween(200)) + scaleIn(initialScale = 0.97f, animationSpec = tween(180))) togetherWith
                (slideOutVertically(
                    targetOffsetY = { it / 6 },
                    animationSpec = tween(180)
                ) + fadeOut(animationSpec = tween(140)))
            }
        },
        label = "screenTransitions"
    ) { screen ->
        when (screen) {
            is Screen.Home -> {
                HomeScreen(
                    repository = repository,
                    networkStatus = app.networkObserver.networkStatus,
                    openMagnetTrigger = openMagnetShortcutTrigger,
                    onAddTorrentClick = {
                        HydraHaptics.click(context)
                        onOpenTorrentPicker(filePickerLauncher)
                    },
                    onTorrentClick = { torrentId ->
                        HydraHaptics.click(context)
                        navigateTo(Screen.Details(torrentId.hex))
                    },
                    onSettingsClick = {
                        HydraHaptics.tick(context)
                        navigateTo(Screen.Settings)
                    },
                    onCommunityClick = {
                        HydraHaptics.tick(context)
                        navigateTo(Screen.CommunityReferrals)
                    },
                    onPauseClick = { torrentId ->
                        HydraHaptics.pauseThud(context)
                        scope.launch { repository.pauseTorrent(torrentId) }
                    },
                    onResumeClick = { torrentId ->
                        HydraHaptics.resumePulse(context)
                        HydraSoundFeedback.playStartBeep(context)
                        onRequestNotificationPermission()
                        scope.launch { repository.resumeTorrent(torrentId) }
                    },
                    onDeleteClick = { torrentId, deleteFiles ->
                        HydraHaptics.deleteConfirm(context)
                        scope.launch { repository.deleteTorrent(torrentId, deleteFiles) }
                    }
                )
            }
            is Screen.AddTorrent -> {
                BackHandler {
                    HydraHaptics.tick(context)
                    navigateTo(Screen.Home)
                }
                AddTorrentScreen(
                    fileUri = screen.fileUri,
                    repository = repository,
                    settingsRepository = settingsRepo,
                    onStartDownload = {
                        HydraHaptics.heavyClick(context)
                        HydraSoundFeedback.playStartBeep(context)
                        onRequestNotificationPermission()
                        navigateTo(Screen.Home)
                    },
                    onCancel = {
                        HydraHaptics.tick(context)
                        navigateTo(Screen.Home)
                    }
                )
            }
            is Screen.Details -> {
                BackHandler {
                    HydraHaptics.tick(context)
                    navigateTo(Screen.Home)
                }
                TorrentDetailsScreen(
                    infoHashHex = screen.infoHash,
                    repository = repository,
                    onBack = {
                        HydraHaptics.tick(context)
                        navigateTo(Screen.Home)
                    },
                    onPauseClick = { torrentId ->
                        HydraHaptics.click(context)
                        scope.launch { repository.pauseTorrent(torrentId) }
                    },
                    onResumeClick = { torrentId ->
                        HydraHaptics.click(context)
                        HydraSoundFeedback.playStartBeep(context)
                        onRequestNotificationPermission()
                        scope.launch { repository.resumeTorrent(torrentId) }
                    },
                    onDeleteClick = { torrentId, deleteFiles ->
                        HydraHaptics.warning(context)
                        scope.launch {
                            repository.deleteTorrent(torrentId, deleteFiles = deleteFiles)
                            navigateTo(Screen.Home)
                        }
                    },
                    onForceRecheckClick = { torrentId ->
                        HydraHaptics.click(context)
                        scope.launch { repository.forceRecheck(torrentId) }
                    },
                    onSequentialToggle = { torrentId, enabled ->
                        HydraHaptics.tick(context)
                        scope.launch { repository.setSequentialDownload(torrentId, enabled) }
                    },
                    onCategoryChange = { torrentId, category ->
                        HydraHaptics.tick(context)
                        scope.launch { repository.setCategory(torrentId, category) }
                    }
                )
            }
            is Screen.Settings -> {
                BackHandler {
                    HydraHaptics.tick(context)
                    navigateTo(Screen.Home)
                }
                SettingsScreen(
                    settingsRepository = settingsRepo,
                    torrentRepository = repository,
                    onBack = {
                        HydraHaptics.tick(context)
                        navigateTo(Screen.Home)
                    }
                )
            }
            is Screen.TorrentNotFound -> {
                BackHandler { navigateTo(Screen.Home) }
                TorrentNotFoundScreen(
                    infoHashHex = screen.infoHash,
                    onBack = { navigateTo(Screen.Home) },
                    onAddTorrentClick = { onOpenTorrentPicker(filePickerLauncher) }
                )
            }
            is Screen.InvalidMagnet -> {
                BackHandler { navigateTo(Screen.Home) }
                InvalidMagnetScreen(
                    rawUrl = screen.rawUrl,
                    errorReason = screen.errorReason,
                    onBack = { navigateTo(Screen.Home) },
                    onPasteAgain = { pastedText ->
                        try {
                            val mag = com.hydratorrent.torrent.metainfo.MagnetUri.parse(pastedText)
                            onRequestNotificationPermission()
                            scope.launch {
                                repository.addMagnetTorrent(
                                    magnet = mag,
                                    destinationPath = settingsRepo.settings.value.defaultDownloadPath,
                                    autoStart = true
                                )
                                navigateTo(Screen.Home)
                            }
                        } catch (e: Exception) {
                            navigateTo(
                                Screen.InvalidMagnet(
                                    rawUrl = pastedText,
                                    errorReason = e.message ?: "Invalid magnet link"
                                )
                            )
                        }
                    },
                    onPickTorrentFile = { onOpenTorrentPicker(filePickerLauncher) }
                )
            }
            is Screen.InvalidTorrentFile -> {
                BackHandler { navigateTo(Screen.Home) }
                InvalidTorrentFileScreen(
                    fileName = screen.fileName,
                    errorReason = screen.errorReason,
                    onBack = { navigateTo(Screen.Home) },
                    onChooseAnotherFile = { onOpenTorrentPicker(filePickerLauncher) }
                )
            }
            is Screen.CommunityReferrals -> {
                BackHandler { navigateTo(Screen.Home) }
                ReferralCommunityScreen(
                    userSettings = userSettings,
                    onBack = { navigateTo(Screen.Home) }
                )
            }
            is Screen.RouteNotFound -> {
                BackHandler { navigateTo(Screen.Home) }
                RouteNotFoundScreen(
                    onGoHome = { navigateTo(Screen.Home) },
                    onOpenSettings = { navigateTo(Screen.Settings) }
                )
            }
        }
    }
}

@Composable
fun HydraAppSplashScreen(
    isDarkTheme: Boolean = true,
    isAmoledBlack: Boolean = false,
    isDynamicColor: Boolean = false,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val bg = scheme.background
    val titleColor = scheme.primary
    val subtitleColor = when {
        isDynamicColor -> scheme.secondary
        isAmoledBlack && isDarkTheme -> com.hydratorrent.ui.theme.HydraOrchid
        isDarkTheme -> com.hydratorrent.ui.theme.HydraCream
        else -> com.hydratorrent.ui.theme.HydraSuccessDark
    }
    val ringColor = scheme.primary
    val sweepStops = remember(isDarkTheme, isAmoledBlack, isDynamicColor, scheme) {
        when {
            isDynamicColor -> listOf(
                scheme.onSurface,
                scheme.secondary,
                scheme.primary,
                scheme.tertiary,
                scheme.onSurface
            )
            !isDarkTheme -> listOf(
                com.hydratorrent.ui.theme.HydraPrimaryDark,
                com.hydratorrent.ui.theme.HydraSecondary,
                HydraPrimary,
                com.hydratorrent.ui.theme.HydraSuccessDark,
                com.hydratorrent.ui.theme.HydraPrimaryDark
            )
            isAmoledBlack -> listOf(
                com.hydratorrent.ui.theme.HydraLightSurface,
                com.hydratorrent.ui.theme.HydraOrchid,
                HydraPrimary,
                com.hydratorrent.ui.theme.HydraPrimaryDark,
                com.hydratorrent.ui.theme.HydraLightSurface
            )
            else -> listOf(
                com.hydratorrent.ui.theme.HydraLightSurface,
                com.hydratorrent.ui.theme.HydraOrchid,
                HydraPrimary,
                com.hydratorrent.ui.theme.HydraDarkBorderBright,
                com.hydratorrent.ui.theme.HydraLightSurface
            )
        }
    }
    val barBrush = remember(sweepStops) {
        androidx.compose.ui.graphics.Brush.horizontalGradient(
            colors = listOf(sweepStops[3], sweepStops[1], sweepStops[2], sweepStops[0])
        )
    }
    val bloomPrimary = if (isDynamicColor) scheme.primary else HydraPrimary
    val bloomSecondary = if (isDynamicColor) scheme.secondary else if (isDarkTheme) com.hydratorrent.ui.theme.HydraOrchid else com.hydratorrent.ui.theme.HydraPrimaryDark

    val reduceMotion = remember(context) {
        try {
            android.provider.Settings.Global.getFloat(
                context.contentResolver,
                android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
        } catch (_: Throwable) {
            false
        }
    }

    val logoAlpha = remember { androidx.compose.animation.core.Animatable(if (reduceMotion) 1f else 0f) }
    val logoScale = remember { androidx.compose.animation.core.Animatable(if (reduceMotion) 1f else 0.84f) }
    val logoOffsetY = remember { androidx.compose.animation.core.Animatable(if (reduceMotion) 0f else 14f) }
    val sweepProgress = remember { androidx.compose.animation.core.Animatable(if (reduceMotion) 1f else 0f) }
    val ringProgress = remember { androidx.compose.animation.core.Animatable(if (reduceMotion) 1f else 0f) }
    val glowAlpha = remember { androidx.compose.animation.core.Animatable(if (reduceMotion) 0.35f else 0f) }
    val titleProgress = remember { androidx.compose.animation.core.Animatable(if (reduceMotion) 1f else 0f) }
    val subProgress = remember { androidx.compose.animation.core.Animatable(if (reduceMotion) 1f else 0f) }
    val barProgress = remember { androidx.compose.animation.core.Animatable(if (reduceMotion) 1f else 0f) }

    LaunchedEffect(Unit) {
        if (reduceMotion) {
            kotlinx.coroutines.delay(180L)
            onDismiss()
            return@LaunchedEffect
        }
        val easingOut = androidx.compose.animation.core.CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
        val easingRing = androidx.compose.animation.core.CubicBezierEasing(0.16f, 1f, 0.3f, 1f)

        launch {
            logoAlpha.animateTo(1f, tween(340, easing = easingOut))
        }
        launch {
            logoScale.animateTo(1.03f, tween(380, easing = easingOut))
            logoScale.animateTo(1f, tween(220, easing = easingOut))
        }
        launch {
            logoOffsetY.animateTo(-2f, tween(380, easing = easingOut))
            logoOffsetY.animateTo(0f, tween(220, easing = easingOut))
        }
        launch {
            glowAlpha.animateTo(1f, tween(450, easing = easingOut))
            glowAlpha.animateTo(0.35f, tween(550, easing = easingOut))
        }
        launch {
            kotlinx.coroutines.delay(100L)
            sweepProgress.animateTo(1f, tween(1050, easing = easingOut))
        }
        launch {
            kotlinx.coroutines.delay(120L)
            ringProgress.animateTo(1f, tween(1150, easing = easingRing))
        }
        launch {
            kotlinx.coroutines.delay(520L)
            titleProgress.animateTo(1f, tween(580, easing = easingOut))
        }
        launch {
            kotlinx.coroutines.delay(690L)
            subProgress.animateTo(1f, tween(480, easing = androidx.compose.animation.core.FastOutSlowInEasing))
        }
        launch {
            barProgress.animateTo(1f, tween(1300, easing = androidx.compose.animation.core.CubicBezierEasing(0.25f, 0.46f, 0.45f, 0.94f)))
        }
        kotlinx.coroutines.delay(1380L)
        onDismiss()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bg)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                HydraHaptics.tick(context)
                onDismiss()
            },
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier.size(136.dp),
                contentAlignment = Alignment.Center
            ) {
                // Soft one-shot radial bloom behind crest
                androidx.compose.foundation.Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = glowAlpha.value }
                ) {
                    val r = size.minDimension * 0.65f
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                bloomPrimary.copy(alpha = 0.28f),
                                bloomSecondary.copy(alpha = 0.14f),
                                Color.Transparent
                            ),
                            center = center,
                            radius = r
                        ),
                        radius = r,
                        center = center
                    )
                }

                // Single expanding crest ring (one-shot, zero looping)
                val ringScale = 0.72f + (0.76f * ringProgress.value)
                val ringAlpha = when {
                    ringProgress.value < 0.28f -> (ringProgress.value / 0.28f) * 0.72f
                    else -> ((1f - ringProgress.value) / 0.72f) * 0.72f
                }.coerceIn(0f, 1f)
                androidx.compose.foundation.Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = ringScale
                            scaleY = ringScale
                            alpha = ringAlpha
                        }
                ) {
                    drawCircle(
                        color = ringColor,
                        radius = size.minDimension * 0.38f,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx())
                    )
                }

                // Real Hydra mark vector with one-shot diagonal color-theme sweep (SrcIn mask)
                val density = androidx.compose.ui.platform.LocalDensity.current
                val offsetYPx = with(density) { logoOffsetY.value.dp.toPx() }
                androidx.compose.foundation.Image(
                    painter = androidx.compose.ui.res.painterResource(com.hydratorrent.R.drawable.ic_launcher_monochrome),
                    contentDescription = "HydraTorrent Logo",
                    modifier = Modifier
                        .size(104.dp)
                        .graphicsLayer {
                            alpha = logoAlpha.value
                            scaleX = logoScale.value
                            scaleY = logoScale.value
                            translationY = offsetYPx
                            compositingStrategy = CompositingStrategy.Offscreen
                        }
                        .drawWithContent {
                            drawContent()
                            val w = size.width
                            val h = size.height
                            val startX = (-w * 1.1f) + (w * 2.4f * sweepProgress.value)
                            val endX = startX + (w * 1.25f)
                            drawRect(
                                brush = Brush.linearGradient(
                                    colors = sweepStops,
                                    start = androidx.compose.ui.geometry.Offset(startX, 0f),
                                    end = androidx.compose.ui.geometry.Offset(endX, h)
                                ),
                                blendMode = BlendMode.SrcIn
                            )
                        }
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            val t = titleProgress.value
            val titleOffsetYPx = with(androidx.compose.ui.platform.LocalDensity.current) { ((1f - t) * 10f).dp.toPx() }
            Text(
                text = "HydraTorrent",
                style = MaterialTheme.typography.headlineMedium.copy(
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (2.0f - (2.5f * t)).sp
                ),
                color = titleColor,
                modifier = Modifier.graphicsLayer {
                    alpha = t.coerceIn(0f, 1f)
                    translationY = titleOffsetYPx
                }
            )

            Spacer(modifier = Modifier.height(6.dp))

            val spVal = subProgress.value
            val subOffsetYPx = with(androidx.compose.ui.platform.LocalDensity.current) { ((1f - spVal) * 6f).dp.toPx() }
            Text(
                text = "FAST • AD-FREE • TRANSPARENT",
                style = MaterialTheme.typography.labelSmall.copy(
                    letterSpacing = 1.6.sp,
                    fontWeight = FontWeight.SemiBold
                ),
                color = subtitleColor,
                modifier = Modifier.graphicsLayer {
                    alpha = (spVal * 0.85f).coerceIn(0f, 1f)
                    translationY = subOffsetYPx
                }
            )
        }

        // Bottom hairline one-shot progress ribbon
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(2.dp)
                .background(
                    if (isDarkTheme) Color.White.copy(alpha = 0.10f)
                    else com.hydratorrent.ui.theme.HydraPrimaryDark.copy(alpha = 0.12f)
                )
        ) {
            androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxSize()) {
                val filledWidth = size.width * barProgress.value.coerceIn(0f, 1f)
                if (filledWidth > 0f) {
                    drawRect(
                        brush = barBrush,
                        size = androidx.compose.ui.geometry.Size(filledWidth, size.height)
                    )
                }
            }
        }
    }
}
