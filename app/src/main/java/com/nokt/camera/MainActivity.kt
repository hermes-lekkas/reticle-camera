package com.nokt.camera

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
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
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.nokt.camera.storage.UserSettings
import com.nokt.camera.ui.components.PermissionGateScreen
import com.nokt.camera.ui.gallery.ReticleGalleryScreen
import com.nokt.camera.ui.lab.LabEditorScreen
import com.nokt.camera.ui.licensing.UnlockProSheet
import com.nokt.camera.ui.settings.DiagnosticsScreen
import com.nokt.camera.ui.settings.SettingsScreen
import com.nokt.camera.ui.theme.NoktTheme
import com.nokt.camera.ui.viewfinder.CameraDeckMode
import com.nokt.camera.ui.viewfinder.ViewfinderScreen
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

private enum class NoktRoute {
    VIEWFINDER,
    GALLERY,
    LAB,
    SETTINGS,
    DIAGNOSTICS
}

class MainActivity : ComponentActivity() {

    private var deepLinkLicenseKeyState = mutableStateOf<String?>(null)
    private var shortcutActionState = mutableStateOf<String?>(null)
    private val volumeShutterFlow = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    private var isViewfinderActive = true

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )

        handleIncomingIntent(intent)

        val container = (application as NoktApp).container

        setContent {
            NoktTheme {
                NoktRootApp(
                    activity = this,
                    deepLinkKey = deepLinkLicenseKeyState.value,
                    onConsumeDeepLinkKey = { deepLinkLicenseKeyState.value = null },
                    shortcutAction = shortcutActionState.value,
                    onConsumeShortcut = { shortcutActionState.value = null },
                    volumeShutterEvents = volumeShutterFlow.asSharedFlow(),
                    onViewfinderVisibilityChanged = { isViewfinderActive = it },
                    container = container
                )
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (isViewfinderActive &&
            (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)
        ) {
            if (event?.repeatCount == 0) {
                volumeShutterFlow.tryEmit(Unit)
            }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val action = intent?.action
        if (action != null && action.startsWith("com.reticle.camera.ACTION_")) {
            shortcutActionState.value = action
        }
        val data = intent?.data ?: return
        if ((data.scheme.equals("reticle", ignoreCase = true) ||
                data.scheme.equals("nokt", ignoreCase = true)) &&
            data.host.equals("activate", ignoreCase = true)
        ) {
            val key = data.getQueryParameter("key")?.trim()
            if (!key.isNullOrEmpty()) {
                deepLinkLicenseKeyState.value = key
            }
        }
    }
}

@Composable
private fun NoktRootApp(
    activity: ComponentActivity,
    deepLinkKey: String?,
    onConsumeDeepLinkKey: () -> Unit,
    shortcutAction: String?,
    onConsumeShortcut: () -> Unit,
    volumeShutterEvents: SharedFlow<Unit>,
    onViewfinderVisibilityChanged: (Boolean) -> Unit,
    container: com.nokt.camera.di.AppContainer
) {
    val settings by container.settingsStore.settingsFlow.collectAsState(initial = UserSettings())

    val requiredPermissions = remember {
        buildList {
            add(Manifest.permission.CAMERA)
            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
                add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }.toTypedArray()
    }

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(activity, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var hasRequestedOnce by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        hasRequestedOnce = true
        hasCameraPermission = grants[Manifest.permission.CAMERA] == true ||
            ContextCompat.checkSelfPermission(activity, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
    }

    var currentRoute by remember { mutableStateOf(NoktRoute.VIEWFINDER) }
    var initialCameraMode by remember { mutableStateOf(CameraDeckMode.PHOTO) }
    var pendingLabUri by remember { mutableStateOf<Uri?>(null) }
    var pendingLabIsVideo by remember { mutableStateOf(false) }

    var showProSheet by remember { mutableStateOf(false) }
    var proTriggeredFeature by remember { mutableStateOf<String?>(null) }
    var proPrefillKey by remember { mutableStateOf<String?>(null) }
    var proAutoActivate by remember { mutableStateOf(false) }

    // Keep Screen Awake + Optional Outdoor Brightness Boost while viewfinder is active
    LaunchedEffect(currentRoute, hasCameraPermission, settings.keepScreenOn, settings.outdoorBrightnessBoost) {
        val inCamera = currentRoute == NoktRoute.VIEWFINDER && hasCameraPermission
        onViewfinderVisibilityChanged(inCamera)
        val win = activity.window
        if (inCamera && settings.keepScreenOn) {
            win.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            win.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        val attrs = win.attributes
        attrs.screenBrightness = if (inCamera && settings.outdoorBrightnessBoost) {
            1.0f
        } else {
            WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
        win.attributes = attrs
    }

    // Handle Android Launcher App Shortcuts
    LaunchedEffect(shortcutAction) {
        when (shortcutAction) {
            "com.reticle.camera.ACTION_OPEN_PRO" -> {
                initialCameraMode = CameraDeckMode.PRO
                currentRoute = NoktRoute.VIEWFINDER
                onConsumeShortcut()
            }
            "com.reticle.camera.ACTION_OPEN_VIDEO" -> {
                initialCameraMode = CameraDeckMode.VIDEO
                currentRoute = NoktRoute.VIEWFINDER
                onConsumeShortcut()
            }
            "com.reticle.camera.ACTION_OPEN_LAB" -> {
                pendingLabUri = null
                pendingLabIsVideo = false
                currentRoute = NoktRoute.LAB
                onConsumeShortcut()
            }
            "com.reticle.camera.ACTION_OPEN_GALLERY" -> {
                currentRoute = NoktRoute.GALLERY
                onConsumeShortcut()
            }
        }
    }

    LaunchedEffect(deepLinkKey) {
        if (!deepLinkKey.isNullOrBlank()) {
            proPrefillKey = deepLinkKey
            proAutoActivate = true
            proTriggeredFeature = null
            showProSheet = true
            onConsumeDeepLinkKey()
        }
    }

    val viewfinderViewModel = remember { container.createViewfinderViewModel() }
    val labViewModel = remember { container.createLabViewModel() }

    DisposableEffect(Unit) {
        onDispose {
            viewfinderViewModel.dispose()
            labViewModel.dispose()
        }
    }

    BackHandler(enabled = currentRoute != NoktRoute.VIEWFINDER) {
        currentRoute = when (currentRoute) {
            NoktRoute.DIAGNOSTICS -> NoktRoute.SETTINGS
            NoktRoute.SETTINGS, NoktRoute.LAB, NoktRoute.GALLERY -> NoktRoute.VIEWFINDER
            NoktRoute.VIEWFINDER -> NoktRoute.VIEWFINDER
        }
    }

    AnimatedContent(
        targetState = currentRoute,
        transitionSpec = {
            val isOpeningSubscreen = targetState != NoktRoute.VIEWFINDER
            if (isOpeningSubscreen) {
                (fadeIn(tween(210)) + slideInHorizontally(spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)) { it / 5 })
                    .togetherWith(fadeOut(tween(150)))
            } else {
                (fadeIn(tween(200)) + scaleIn(initialScale = 0.97f, animationSpec = tween(200)))
                    .togetherWith(fadeOut(tween(160)) + slideOutHorizontally { it / 5 })
            }
        },
        label = "reticleLivingFlowNav"
    ) { route ->
        when (route) {
            NoktRoute.VIEWFINDER -> {
                if (!hasCameraPermission) {
                    val permanentlyDenied = hasRequestedOnce &&
                        !activity.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)
                    PermissionGateScreen(
                        permanentlyDenied = permanentlyDenied,
                        onRequestPermission = { permissionLauncher.launch(requiredPermissions) },
                        onOpenLab = {
                            pendingLabUri = null
                            pendingLabIsVideo = false
                            currentRoute = NoktRoute.LAB
                        }
                    )
                } else {
                    ViewfinderScreen(
                        viewModel = viewfinderViewModel,
                        initialMode = initialCameraMode,
                        volumeShutterEvents = volumeShutterEvents,
                        onOpenGallery = { currentRoute = NoktRoute.GALLERY },
                        onOpenLab = { uri ->
                            pendingLabUri = uri
                            pendingLabIsVideo = false
                            currentRoute = NoktRoute.LAB
                        },
                        onOpenSettings = { currentRoute = NoktRoute.SETTINGS },
                        onRequestProUnlock = { feature ->
                            proTriggeredFeature = feature
                            proPrefillKey = null
                            proAutoActivate = false
                            showProSheet = true
                        }
                    )
                }
            }

            NoktRoute.GALLERY -> {
                ReticleGalleryScreen(
                    settingsStore = container.settingsStore,
                    onOpenInLab = { uri, isVideo ->
                        pendingLabUri = uri
                        pendingLabIsVideo = isVideo
                        currentRoute = NoktRoute.LAB
                    },
                    onBack = { currentRoute = NoktRoute.VIEWFINDER }
                )
            }

            NoktRoute.LAB -> {
                LabEditorScreen(
                    viewModel = labViewModel,
                    initialUri = pendingLabUri,
                    initialIsVideo = pendingLabIsVideo,
                    onBack = { currentRoute = NoktRoute.VIEWFINDER },
                    onRequestProUnlock = { feature ->
                        proTriggeredFeature = feature
                        proPrefillKey = null
                        proAutoActivate = false
                        showProSheet = true
                    }
                )
            }

            NoktRoute.SETTINGS -> {
                SettingsScreen(
                    settingsStore = container.settingsStore,
                    licenseRepository = container.licenseRepository,
                    customLutStore = container.customLutStore,
                    filmRecipeStore = container.filmRecipeStore,
                    onOpenProSheet = {
                        proTriggeredFeature = null
                        proPrefillKey = null
                        proAutoActivate = false
                        showProSheet = true
                    },
                    onOpenDiagnostics = { currentRoute = NoktRoute.DIAGNOSTICS },
                    onBack = { currentRoute = NoktRoute.VIEWFINDER }
                )
            }

            NoktRoute.DIAGNOSTICS -> {
                DiagnosticsScreen(
                    diagnostics = container.cameraDiagnostics,
                    onBack = { currentRoute = NoktRoute.SETTINGS }
                )
            }
        }
    }

    if (showProSheet) {
        UnlockProSheet(
            licenseRepository = container.licenseRepository,
            triggeredFeature = proTriggeredFeature,
            prefillKey = proPrefillKey,
            autoActivate = proAutoActivate,
            onDismiss = {
                showProSheet = false
                proAutoActivate = false
            }
        )
    }
}
