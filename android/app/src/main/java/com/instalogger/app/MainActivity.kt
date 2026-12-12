package com.instalogger.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ExitToApp
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.*
import androidx.navigation.navArgument
import com.instalogger.app.service.BatteryHelper
import com.instalogger.app.service.InstaLoggerForegroundService
import com.instalogger.app.ui.animation.MotionSpecs
import com.instalogger.app.ui.components.AnimatedBottomBar
import com.instalogger.app.ui.components.AppModalBottomSheet
import com.instalogger.app.ui.components.LanguageBlurOverlay
import com.instalogger.app.ui.components.SheetCloseButton
import com.instalogger.app.ui.components.SplashOverlay
import com.instalogger.app.ui.components.UniformSheetShape
import com.instalogger.app.ui.components.UpdateBottomSheet
import com.instalogger.app.ui.components.languageTransitionBlur
import com.instalogger.app.ui.icons.InstagramIcons
import com.instalogger.app.ui.screens.*
import com.instalogger.app.ui.theme.InstaLoggerTheme
import com.instalogger.app.ui.theme.StatusRed
import com.instalogger.app.util.AppDisguiseManager
import com.instalogger.app.util.LanguageManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

@Immutable
sealed class Screen(
    val route: String,
    @StringRes val titleRes: Int,
    val icon: ImageVector,
    val selectedIcon: ImageVector = icon
) {
    object MainTabs : Screen("main_tabs", R.string.nav_dashboard, InstagramIcons.HomeOutlined, InstagramIcons.HomeFilled)
    object Dashboard : Screen("dashboard", R.string.nav_dashboard, InstagramIcons.HomeOutlined, InstagramIcons.HomeFilled)
    object Notifications : Screen("notifications", R.string.nav_notifications, InstagramIcons.HeartOutlined, InstagramIcons.HeartFilled)
    object Session : Screen("session", R.string.nav_session, InstagramIcons.ProfileOutlined, InstagramIcons.ProfileFilled)
    object Settings : Screen("settings", R.string.nav_settings, InstagramIcons.SettingsOutlined, InstagramIcons.SettingsFilled)
    object DeveloperLogs : Screen("developer_logs", R.string.dev_logs_title, Icons.Default.Terminal)
    object RelayGateway : Screen("relay_gateway", R.string.gateway_title, Icons.Default.CloudDone)
    object NetworkShield : Screen("network_shield", R.string.shield_title, Icons.Default.Shield)
    object TargetDetail : Screen("target/{username}?tab={tab}", R.string.target_detail_title, InstagramIcons.ProfileOutlined, InstagramIcons.ProfileFilled) {
        fun createRoute(username: String, initialTab: Int = 0) = "target/$username?tab=$initialTab"
    }
}

class MainActivity : FragmentActivity() {

    private val pendingNotificationDeepLink = MutableStateFlow<Pair<String, Int>?>(null)

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            startLoggerService()
        }
    }

    private fun extractNotificationDeepLink(sourceIntent: Intent?) {
        val rawUser = sourceIntent?.getStringExtra(EXTRA_TARGET_USERNAME)?.trim()?.trimStart('@')
        if (rawUser.isNullOrBlank()) return
        val eventType = sourceIntent.getStringExtra(EXTRA_EVENT_TYPE)?.lowercase().orEmpty()
        val tab = when {
            eventType.startsWith("repost_") -> 1
            eventType in setOf(
                "bio_change", "name_change", "avatar_change", "privacy_change",
                "follower_count_change", "following_count_change", "followers_change",
                "following_change", "follower_pool_flush", "following_pool_flush",
                "follower_spike", "follower_gained", "follower_lost",
                "following_gained", "following_lost"
            ) -> 2
            else -> 0
        }
        pendingNotificationDeepLink.value = rawUser to tab
        sourceIntent.removeExtra(EXTRA_TARGET_USERNAME)
        sourceIntent.removeExtra(EXTRA_EVENT_TYPE)
    }

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(LanguageManager.wrapBaseContext(newBase))
    }

    private fun requestHighestRefreshRate() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val activeDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    display ?: @Suppress("DEPRECATION") windowManager?.defaultDisplay
                } else {
                    @Suppress("DEPRECATION")
                    windowManager?.defaultDisplay
                }
                if (activeDisplay != null) {
                    val currentMode = activeDisplay.mode
                    val bestMode = activeDisplay.supportedModes
                        .filter {
                            it.physicalWidth == currentMode.physicalWidth &&
                                it.physicalHeight == currentMode.physicalHeight
                        }
                        .maxByOrNull { it.refreshRate }
                        ?: activeDisplay.supportedModes.maxByOrNull { it.refreshRate }
                    if (bestMode != null && bestMode.refreshRate >= 60f) {
                        val lp = window.attributes
                        lp.preferredDisplayModeId = bestMode.modeId
                        lp.preferredRefreshRate = bestMode.refreshRate
                        window.attributes = lp
                    }
                }
            }
        } catch (_: Throwable) {
            // Best-effort high refresh rate hint
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        requestHighestRefreshRate()
        LanguageManager.init(this)
        extractNotificationDeepLink(intent)
        val app = application as InstaLoggerApp

        // Sync Recents screen label & icon with active disguise preset / custom name
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(
                    app.settingsManager.activeDisguisePreset,
                    app.settingsManager.customRecentsName
                ) { preset, customName -> preset to customName }
                    .collect { (preset, customName) ->
                        AppDisguiseManager.applyRecentsTaskDescription(
                            this@MainActivity,
                            preset,
                            customName.takeIf { it.isNotBlank() }
                        )
                    }
            }
        }

        // Dynamic FLAG_SECURE management to block screenshots and recents previews
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                app.appLockManager.isSecureScreenEnabled.collect { isSecure ->
                    if (isSecure) {
                        window.setFlags(
                            WindowManager.LayoutParams.FLAG_SECURE,
                            WindowManager.LayoutParams.FLAG_SECURE
                        )
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    }
                }
            }
        }

        // Request notification permission on Android 13+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        // Start background monitoring service
        startLoggerService()

        // Trigger silent GitHub update check (respects 6-hour throttle & autoCheckUpdates setting)
        val openUpdateFromNotif = intent?.getBooleanExtra(EXTRA_OPEN_UPDATE_SHEET, false) == true
        app.updateManager.checkForUpdatesAsync(
            manual = openUpdateFromNotif,
            openSheetIfAvailable = openUpdateFromNotif,
            notifyIfAvailable = false
        )
        if (openUpdateFromNotif) {
            app.updateManager.openSheet()
        }

        setContent {
            val currentLanguage by LanguageManager.currentLanguage.collectAsState()
            val themeMode by app.settingsManager.themeMode.collectAsState()
            val startupState by app.startupProgress.collectAsStateWithLifecycle()
            val isCalculatorVaultLocked by app.appLockManager.isCalculatorVaultLocked.collectAsStateWithLifecycle()
            val isAppLocked by app.appLockManager.isAppLocked.collectAsStateWithLifecycle()
            val isLockConfigured = app.appLockManager.isLockConfigured()

            val baseConfiguration = LocalConfiguration.current
            val localizedConfiguration = remember(currentLanguage, baseConfiguration) {
                LanguageManager.getLocalizedConfiguration(baseConfiguration, currentLanguage)
            }
            val localizedContext = remember(currentLanguage, baseConfiguration) {
                LanguageManager.getLocalizedContext(this@MainActivity, currentLanguage, baseConfiguration)
            }

            CompositionLocalProvider(
                LocalContext provides localizedContext,
                LocalConfiguration provides localizedConfiguration
            ) {
                InstaLoggerTheme(themeMode = themeMode) {
                    val gateState = when {
                        isCalculatorVaultLocked -> 0
                        isAppLocked && isLockConfigured -> 1
                        else -> 2
                    }
                    Box(modifier = Modifier.fillMaxSize()) {
                        AnimatedContent(
                            targetState = gateState,
                            transitionSpec = {
                                (fadeIn(tween(240, easing = FastOutSlowInEasing)) +
                                    scaleIn(initialScale = 0.96f, animationSpec = tween(240, easing = FastOutSlowInEasing)))
                                    .togetherWith(
                                        fadeOut(tween(180, easing = FastOutSlowInEasing)) +
                                            scaleOut(targetScale = 1.03f, animationSpec = tween(180, easing = FastOutSlowInEasing))
                                    )
                            },
                            label = "vault_gate_transition"
                        ) { activeGate ->
                            when (activeGate) {
                                0 -> {
                                    CalculatorVaultScreen(
                                        appLockManager = app.appLockManager
                                    )
                                }
                                1 -> {
                                    AppLockScreen(
                                        activity = this@MainActivity,
                                        appLockManager = app.appLockManager
                                    )
                                }
                                else -> {
                            val navController = rememberNavController()
                            val navBackStackEntry by navController.currentBackStackEntryAsState()
                            val currentNavRoute = navBackStackEntry?.destination?.route

                            val bottomNavItems = remember {
                                listOf(
                                    Screen.Dashboard,
                                    Screen.Notifications,
                                    Screen.Session,
                                    Screen.Settings
                                )
                            }
                            var selectedTabRoute by rememberSaveable { mutableStateOf(Screen.Dashboard.route) }
                            val selectedMainTab = remember(selectedTabRoute) {
                                bottomNavItems.firstOrNull { it.route == selectedTabRoute } ?: Screen.Dashboard
                            }

                            val isLanguageTransitioning by LanguageManager.isTransitioning.collectAsState()
                            val isThemeTransitioning by app.settingsManager.isTransitioning.collectAsState()
                            val isSettingsTransitionActive = isLanguageTransitioning || isThemeTransitioning

                            // Transition safety watchdog: guaranteed release within 600ms
                            LaunchedEffect(isSettingsTransitionActive) {
                                if (isSettingsTransitionActive) {
                                    kotlinx.coroutines.delay(600)
                                    LanguageManager.resetTransition()
                                    app.settingsManager.resetThemeTransition()
                                }
                            }

                            val deepLink by pendingNotificationDeepLink.collectAsStateWithLifecycle()
                            LaunchedEffect(deepLink) {
                                val target = deepLink ?: return@LaunchedEffect
                                pendingNotificationDeepLink.value = null
                                navController.navigate(Screen.TargetDetail.createRoute(target.first, target.second)) {
                                    launchSingleTop = true
                                }
                            }

                            val unreadCount by app.notificationRepository.unreadCount.collectAsStateWithLifecycle(initialValue = 0)

                            // Check battery optimization only after the splash screen has smoothly revealed the app
                            LaunchedEffect(startupState.isReady) {
                                if (startupState.isReady && !BatteryHelper.isBatteryOptimizationIgnored(this@MainActivity)) {
                                    BatteryHelper.requestIgnoreBatteryOptimization(this@MainActivity)
                                }
                            }

                            val isOnMainTabs = currentNavRoute == null || currentNavRoute == Screen.MainTabs.route
                            var showExitConfirmSheet by remember { mutableStateOf(false) }

                            BackHandler(enabled = isOnMainTabs && selectedMainTab != Screen.Dashboard) {
                                selectedTabRoute = Screen.Dashboard.route
                            }
                            BackHandler(enabled = isOnMainTabs && selectedMainTab == Screen.Dashboard && !showExitConfirmSheet) {
                                showExitConfirmSheet = true
                            }

                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .languageTransitionBlur(isSettingsTransitionActive)
                            ) {
                                Scaffold(
                                    modifier = Modifier.fillMaxSize(),
                                    bottomBar = {
                                        if (isOnMainTabs) {
                                            AnimatedBottomBar(
                                                items = bottomNavItems,
                                                currentRoute = selectedMainTab.route,
                                                unreadCount = unreadCount,
                                                onItemSelected = { screen ->
                                                    if (selectedTabRoute != screen.route) {
                                                        selectedTabRoute = screen.route
                                                    }
                                                }
                                            )
                                        }
                                    }
                                ) { innerPadding ->
                                    NavHost(
                                        navController = navController,
                                        startDestination = Screen.MainTabs.route,
                                        modifier = Modifier.padding(innerPadding),
                                        enterTransition = { MotionSpecs.PushEnter },
                                        exitTransition = { MotionSpecs.PushExit },
                                        popEnterTransition = { MotionSpecs.PopEnter },
                                        popExitTransition = { MotionSpecs.PopExit }
                                    ) {
                                        composable(Screen.MainTabs.route) {
                                            SmoothMainTabHost(
                                                tabs = bottomNavItems,
                                                selectedTab = selectedMainTab,
                                                modifier = Modifier.fillMaxSize()
                                            ) { tab, isSelected ->
                                                when (tab) {
                                                    Screen.Dashboard -> {
                                                        DashboardScreen(
                                                            onNavigateToDetail = { username ->
                                                                navController.navigate(Screen.TargetDetail.createRoute(username))
                                                            }
                                                        )
                                                    }
                                                    Screen.Notifications -> {
                                                        NotificationCenterScreen(
                                                            onNavigateToDetail = { username, initialTab ->
                                                                navController.navigate(Screen.TargetDetail.createRoute(username, initialTab))
                                                            }
                                                        )
                                                    }
                                                    Screen.Session -> {
                                                        InstagramSessionScreen(
                                                            isActiveTab = isSelected && isOnMainTabs
                                                        )
                                                    }
                                                    Screen.Settings -> {
                                                        SettingsScreen(
                                                            isActiveTab = isSelected && isOnMainTabs,
                                                            onOpenDeveloperLogs = {
                                                                navController.navigate(Screen.DeveloperLogs.route)
                                                            },
                                                            onOpenRelayGateway = {
                                                                navController.navigate(Screen.RelayGateway.route)
                                                            },
                                                            onOpenNetworkShield = {
                                                                navController.navigate(Screen.NetworkShield.route)
                                                            }
                                                        )
                                                    }
                                                    else -> Unit
                                                }
                                            }
                                        }
                                        composable(Screen.DeveloperLogs.route) {
                                            DeveloperLogsScreen(
                                                onBack = { navController.popBackStack() }
                                            )
                                        }
                                        composable(Screen.RelayGateway.route) {
                                            RelayGatewayScreen(
                                                onBack = { navController.popBackStack() }
                                            )
                                        }
                                        composable(Screen.NetworkShield.route) {
                                            NetworkShieldScreen(
                                                onBack = { navController.popBackStack() }
                                            )
                                        }
                                        composable(
                                            route = Screen.TargetDetail.route,
                                            arguments = listOf(
                                                navArgument("username") { type = NavType.StringType },
                                                navArgument("tab") {
                                                    type = NavType.IntType
                                                    defaultValue = 0
                                                }
                                            )
                                        ) { backStackEntry ->
                                            val username = backStackEntry.arguments?.getString("username") ?: ""
                                            val initialTab = backStackEntry.arguments?.getInt("tab") ?: 0
                                            ProfileDetailScreen(
                                                username = username,
                                                initialTab = initialTab,
                                                onBack = { navController.popBackStack() },
                                                onNavigateToSession = {
                                                    selectedTabRoute = Screen.Session.route
                                                    navController.popBackStack(Screen.MainTabs.route, inclusive = false)
                                                }
                                            )
                                        }
                                    }
                                }

                                LanguageBlurOverlay(isBlurActive = isSettingsTransitionActive)
                                UpdateBottomSheet(updateManager = app.updateManager)
                                if (showExitConfirmSheet) {
                                    ExitAppConfirmBottomSheet(
                                        onDismiss = { showExitConfirmSheet = false },
                                        onConfirmExit = {
                                            showExitConfirmSheet = false
                                            this@MainActivity.finish()
                                        }
                                    )
                                }
                            }
                                }
                            }
                        }

                        if (!isCalculatorVaultLocked) {
                            SplashOverlay(state = startupState)
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractNotificationDeepLink(intent)
        if (intent.getBooleanExtra(EXTRA_OPEN_UPDATE_SHEET, false)) {
            (application as? InstaLoggerApp)?.updateManager?.let { um ->
                um.openSheet()
                um.checkForUpdatesAsync(manual = false, openSheetIfAvailable = true)
            }
        }
    }

    override fun onStop() {
        super.onStop()
        (application as? InstaLoggerApp)?.appLockManager?.onAppBackgrounded()
    }

    override fun onResume() {
        super.onResume()
        LanguageManager.applyLocaleToResources(this)
        val app = application as? InstaLoggerApp
        app?.appLockManager?.onAppForegrounded()
        app?.updateManager?.onActivityResumed()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        LanguageManager.applyLocaleToResources(this)
    }

    companion object {
        const val EXTRA_OPEN_UPDATE_SHEET = "extra_open_update_sheet"
        const val EXTRA_TARGET_USERNAME = "extra_target_username"
        const val EXTRA_EVENT_TYPE = "extra_event_type"
    }

    private fun startLoggerService() {
        try {
            InstaLoggerForegroundService.start(this)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}

@Composable
private fun ExitAppConfirmBottomSheet(
    onDismiss: () -> Unit,
    onConfirmExit: () -> Unit
) {
    AppModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = UniformSheetShape
    ) { dismiss ->
        LanguageManager.ProvideLocalizedContext {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 22.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(StatusRed.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ExitToApp,
                            contentDescription = null,
                            tint = StatusRed,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    Text(
                        text = stringResource(R.string.exit_confirm_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    SheetCloseButton(
                        onClick = dismiss,
                        contentDescription = stringResource(R.string.action_close),
                        modifier = Modifier.testTag("exit_confirm_close_btn")
                    )
                }

                Text(
                    text = stringResource(R.string.exit_confirm_message),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(Modifier.height(2.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = dismiss,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("exit_confirm_stay_btn")
                    ) {
                        Text(
                            text = stringResource(R.string.exit_confirm_stay),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Button(
                        onClick = onConfirmExit,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = StatusRed),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("exit_confirm_exit_btn")
                    ) {
                        Text(
                            text = stringResource(R.string.exit_confirm_exit),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SmoothMainTabHost(
    tabs: List<Screen>,
    selectedTab: Screen,
    modifier: Modifier = Modifier,
    content: @Composable (tab: Screen, isSelected: Boolean) -> Unit
) {
    var currentActiveTab by remember { mutableStateOf(selectedTab) }
    var outgoingTab by remember { mutableStateOf<Screen?>(null) }
    var transitionDirection by remember { mutableFloatStateOf(1f) }
    var transitionProgress by remember { mutableFloatStateOf(1f) }

    val retainedTabs = remember { mutableStateListOf<Screen>() }
    if (selectedTab !in retainedTabs) {
        retainedTabs.add(selectedTab)
    }

    LaunchedEffect(selectedTab) {
        if (selectedTab != currentActiveTab) {
            val prevTab = currentActiveTab
            val oldIdx = tabs.indexOf(prevTab)
            val newIdx = tabs.indexOf(selectedTab)
            transitionDirection = if (newIdx >= oldIdx) 1f else -1f
            outgoingTab = prevTab
            currentActiveTab = selectedTab
            transitionProgress = 0f

            val durationSec = 0.16f
            var elapsed = 0f
            var lastFrameNanos = 0L

            while (elapsed < durationSec) {
                withFrameNanos { frameNanos ->
                    val rawDt = if (lastFrameNanos == 0L) 0.016f else (frameNanos - lastFrameNanos) / 1_000_000_000f
                    lastFrameNanos = frameNanos
                    elapsed += rawDt.coerceIn(0.001f, 0.055f)
                    val linear = (elapsed / durationSec).coerceIn(0f, 1f)
                    transitionProgress = FastOutSlowInEasing.transform(linear)
                }
            }
            transitionProgress = 1f
            outgoingTab = null
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        for (tab in tabs) {
            val isCurrent = (tab == currentActiveTab)
            val isOutgoing = (tab == outgoingTab)
            val isVisible = isCurrent || isOutgoing
            val isRetained = tab in retainedTabs

            if (isVisible || isRetained) {
                key(tab.route) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .zIndex(
                                when {
                                    isCurrent -> 1f
                                    isOutgoing -> 0f
                                    else -> -1f
                                }
                            )
                            .layout { measurable, constraints ->
                                if (isVisible) {
                                    val placeable = measurable.measure(constraints)
                                    layout(placeable.width, placeable.height) {
                                        placeable.placeRelative(0, 0)
                                    }
                                } else {
                                    // Zero measure/layout/draw/touch cost for hidden tabs while retaining state
                                    val w = if (constraints.hasBoundedWidth) constraints.maxWidth else constraints.minWidth
                                    val h = if (constraints.hasBoundedHeight) constraints.maxHeight else constraints.minHeight
                                    layout(w, h) {}
                                }
                            }
                            .graphicsLayer {
                                val p = transitionProgress
                                val w = size.width
                                when {
                                    isCurrent -> {
                                        alpha = (p * 1.15f).coerceIn(0f, 1f)
                                        translationX = (1f - p) * transitionDirection * w * 0.045f
                                    }
                                    isOutgoing -> {
                                        alpha = (1f - p * 1.15f).coerceIn(0f, 1f)
                                        translationX = -p * transitionDirection * w * 0.03f
                                    }
                                    else -> {
                                        alpha = 0f
                                    }
                                }
                            }
                    ) {
                        content(tab, isCurrent)
                    }
                }
            }
        }
    }
}
