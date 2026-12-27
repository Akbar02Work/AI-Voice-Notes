package com.example.voicenotes

import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavType
import androidx.navigation.compose.*
import androidx.navigation.navArgument
import com.example.voicenotes.data.*
import com.example.voicenotes.navigation.Screen
import com.example.voicenotes.ui.*
import com.example.voicenotes.ui.launch.AnimatedLaunchScreen
import com.example.voicenotes.ui.launch.bindAnimatedSplash
import com.example.voicenotes.ui.theme.AIVoiceNotesMotion
import com.example.voicenotes.ui.theme.AIVoiceNotesTheme
import com.example.voicenotes.util.RecordingStorage
import com.example.voicenotes.util.ErrorHandler
import dagger.hilt.android.AndroidEntryPoint
import java.io.File

private const val LEGACY_DARK_SYSTEM_BAR_SCRIM = -2145707237 // 0x801B1B1B

@AndroidEntryPoint
class MainActivity : AppCompatActivity() {

    private val settingsViewModel: SettingsViewModel by viewModels()
    private var barsDark: Boolean? = null

    @javax.inject.Inject lateinit var billing: dagger.Lazy<com.example.voicenotes.billing.BillingRepository>

    override fun onResume() {
        super.onResume()
        if (BuildConfig.CLOUD_API_BASE_URL.isNotBlank()) billing.get().syncPurchases()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        super.onCreate(savedInstanceState)
        val recordingsDir = RecordingStorage.directory(this)
        val platformBackground = ComposeColor(getColor(R.color.splash_background))
        val launchSession = settingsViewModel.launchSession
        val splash = bindAnimatedSplash(splashScreen, launchSession) { barsDark?.let(::applySystemBars) }

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, LEGACY_DARK_SYSTEM_BAR_SCRIM),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, LEGACY_DARK_SYSTEM_BAR_SCRIM)
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false

        setContent {
            val userPrefs by settingsViewModel.userPreferences.collectAsStateWithLifecycle()
            val systemDarkTheme = isSystemInDarkTheme()
            var entryVisible by remember { mutableStateOf(false) }
            val appDarkTheme = (userPrefs?.themeMode ?: ThemeMode.SYSTEM).isDark(systemDarkTheme)
            val systemBarsDark = if (entryVisible) appDarkTheme else systemDarkTheme
            // The launch overlay uses the phone palette and can draw before DataStore emits.
            SideEffect { splash.rootContentReady = true }
            LaunchedEffect(systemBarsDark) { applySystemBars(systemBarsDark) }

            AIVoiceNotesTheme(
                themeMode = userPrefs?.themeMode ?: ThemeMode.SYSTEM,
                appColor = userPrefs?.appColor ?: AppColorPreference(),
                applySystemBars = false
            ) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    AnimatedLaunchScreen(
                        userPrefs = userPrefs,
                        platformSplashFinished = splash.finished,
                        platformIcon = { splash.icon },
                        platformBackground = platformBackground,
                        launchSession = launchSession,
                        launchDarkTheme = systemDarkTheme,
                        animateLaunch = splash.animateLaunch,
                        onWelcomeSeen = {
                            if (userPrefs?.isLaunchWelcomeSeen != true) settingsViewModel.markLaunchWelcomeSeen()
                        }
                    ) { destinationVisible ->
                        SideEffect { entryVisible = destinationVisible }
                        when {
                            userPrefs == null -> Box(Modifier.fillMaxSize())
                            !userPrefs!!.isOnboardingCompleted -> OnboardingRoute(userPrefs!!, settingsViewModel)
                            else -> MainNavHost(recordingsDir)
                        }
                    }
                }
            }
        }
    }

    private fun applySystemBars(dark: Boolean) {
        barsDark = dark
        val style = if (dark) SystemBarStyle.dark(Color.TRANSPARENT)
        else SystemBarStyle.light(Color.TRANSPARENT, LEGACY_DARK_SYSTEM_BAR_SCRIM)
        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false
    }
}

@Composable
private fun OnboardingRoute(prefs: UserPreferences, vm: SettingsViewModel) {
    val localModels by vm.localModels.collectAsStateWithLifecycle()
    val isSaving by vm.isSaving.collectAsStateWithLifecycle()
    val settingsError by vm.settingsError.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(settingsError) {
        settingsError?.let {
            android.widget.Toast.makeText(context, ErrorHandler.getLocalizedMessage(context, it), android.widget.Toast.LENGTH_LONG).show()
            vm.clearSettingsError()
        }
    }
    var localModelId by rememberSaveable { mutableStateOf(prefs.selectedLocalModelId) }

    SetupScreen(
        selectedLocalModelId = localModelId,
        localModelStates = localModels,
        isSaving = isSaving,
        onLocalModelSelected = { localModelId = it },
        onLocalModelDownload = rememberDownloadAction(vm::downloadLocalModel),
        onLocalModelPause = vm::pauseLocalModel,
        onLocalModelCancel = vm::cancelLocalModel,
        onLocalModelDelete = { id ->
            if (localModelId == id) localModelId = null
            vm.deleteLocalModel(id)
        },
        onCompleteLocalSetup = { id -> vm.completeLocalSetup(id) },
        onCompleteCloudSetup = vm::completeCloudSetup,
        onSkipClick = { vm.completeOnboardingAsLocal() }
    )
}

@Composable
private fun MainNavHost(recordingsDir: File) {
    val nav = rememberNavController()
    NavHost(
        navController = nav,
        startDestination = Screen.NotesList.route,
        enterTransition = { slideIntoContainer(SlideDirection.Left, AIVoiceNotesMotion.navTween()) },
        exitTransition = { slideOutOfContainer(SlideDirection.Left, AIVoiceNotesMotion.navTween()) },
        popEnterTransition = { slideIntoContainer(SlideDirection.Right, AIVoiceNotesMotion.navTween()) },
        popExitTransition = { slideOutOfContainer(SlideDirection.Right, AIVoiceNotesMotion.navTween()) }
    ) {
        composable(Screen.NotesList.route) {
            NotesListScreen(
                viewModel = hiltViewModel(),
                recordingsDir = recordingsDir,
                onNoteClick = { nav.navigate(Screen.NoteDetails.createRoute(it)) },
                onPlayNoteClick = { nav.navigate(Screen.NoteDetails.createRoute(it, autoPlay = true)) },
                onSettingsClick = { nav.navigate(Screen.Settings.route) },
                onTrashClick = { nav.navigate(Screen.Trash.route) }
            )
        }
        composable(
            route = Screen.NoteDetails.route,
            arguments = listOf(
                navArgument("noteId") { type = NavType.LongType },
                navArgument("autoPlay") {
                    type = NavType.BoolType
                    defaultValue = false
                }
            )
        ) {
            NoteDetailsScreen(
                onBackClick = { nav.popBackStack() },
                onSettingsClick = { nav.navigate(Screen.Settings.route) }
            )
        }
        composable(Screen.Trash.route) { TrashScreen(onBackClick = { nav.popBackStack() }) }
        composable(Screen.Settings.route) { SettingsScreen(onBackClick = { nav.popBackStack() }) }
    }
}
