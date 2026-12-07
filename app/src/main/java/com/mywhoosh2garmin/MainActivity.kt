package com.mywhoosh2garmin

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.mywhoosh2garmin.model.UiState
import com.mywhoosh2garmin.ui.GarminWebViewLoginActivity
import com.mywhoosh2garmin.ui.GarminStatsScreen
import com.mywhoosh2garmin.ui.HomeScreen
import com.mywhoosh2garmin.ui.StravaAuthCallbackActivity
import com.mywhoosh2garmin.ui.TrainingLoadScreen
import com.mywhoosh2garmin.ui.LoginScreen
import com.mywhoosh2garmin.ui.MyWhooshColor
import com.mywhoosh2garmin.viewmodel.MainViewModel

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                AppNavigation(viewModel)
            }
        }
        handleStravaCallback(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleStravaCallback(intent)
    }

    /** Ritorno dal login Strava (vedi StravaAuthCallbackActivity). */
    private fun handleStravaCallback(intent: Intent?) {
        if (intent?.getBooleanExtra(StravaAuthCallbackActivity.EXTRA_STRAVA_CALLBACK, false) != true) return
        viewModel.completeStravaLogin(
            intent.getStringExtra(StravaAuthCallbackActivity.EXTRA_STRAVA_CODE),
            intent.getStringExtra(StravaAuthCallbackActivity.EXTRA_STRAVA_ERROR)
        )
        intent.removeExtra(StravaAuthCallbackActivity.EXTRA_STRAVA_CALLBACK)
    }

    override fun onResume() {
        super.onResume()
        // Il Worker può aver invalidato la sessione Garmin mentre l'app era in background
        viewModel.refreshConnectionState()
    }
}

@Composable
fun AppNavigation(viewModel: MainViewModel) {
    val navController = rememberNavController()
    val context = LocalContext.current

    val isMyWhooshConnected by viewModel.isMyWhooshConnected.collectAsState()
    val isGarminConnected   by viewModel.isGarminConnected.collectAsState()
    val myWhooshLoginState  by viewModel.myWhooshLoginState.collectAsState()
    val garminAuthState     by viewModel.garminAuthState.collectAsState()
    val activitiesState     by viewModel.activitiesState.collectAsState()
    val syncState           by viewModel.syncState.collectAsState()
    val autoSyncEnabled     by viewModel.autoSyncEnabled.collectAsState()
    val rangeProgress       by viewModel.rangeProgress.collectAsState()
    val isStravaConnected   by viewModel.isStravaConnected.collectAsState()
    val stravaAuthState     by viewModel.stravaAuthState.collectAsState()

    // Permesso notifiche (Android 13+). La sync funziona anche senza: le notifiche sono solo informative.
    val notificationPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> viewModel.setAutoSync(true) }

    // Login Garmin nella WebView
    val garminWebViewLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val ticket = result.data?.getStringExtra(GarminWebViewLoginActivity.EXTRA_SERVICE_TICKET)
            if (!ticket.isNullOrBlank()) {
                viewModel.onGarminServiceTicketReceived(ticket)
            } else {
                viewModel.onGarminLoginCancelled()
            }
        } else {
            val reason = result.data?.getStringExtra(GarminWebViewLoginActivity.EXTRA_ERROR_MESSAGE)
            viewModel.onGarminLoginCancelled(reason)
        }
    }

    NavHost(navController = navController, startDestination = "home") {

        composable("home") {
            HomeScreen(
                isMyWhooshConnected  = isMyWhooshConnected,
                isGarminConnected    = isGarminConnected,
                garminAuthState      = garminAuthState,
                activitiesState      = activitiesState,
                syncState            = syncState,
                onConnectMyWhoosh    = { navController.navigate("login_mywhoosh") },
                onConnectGarmin      = {
                    garminWebViewLauncher.launch(Intent(context, GarminWebViewLoginActivity::class.java))
                },
                onDisconnectMyWhoosh = { viewModel.logoutMyWhoosh() },
                onDisconnectGarmin   = { viewModel.logoutGarmin() },
                onLoadActivities     = { viewModel.loadActivities() },
                onSyncActivity       = { viewModel.syncActivity(it) },
                onSyncLatest         = { viewModel.syncLatestActivity() },
                onDismissSyncResult  = { viewModel.resetSyncState() },
                onDismissGarminError = { viewModel.resetGarminAuthError() },
                onToggleAutoSync     = { enable ->
                    val needsPermission = enable &&
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        ContextCompat.checkSelfPermission(
                            context, Manifest.permission.POST_NOTIFICATIONS
                        ) != PackageManager.PERMISSION_GRANTED
                    if (needsPermission) {
                        notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        viewModel.setAutoSync(enable)
                    }
                },
                autoSyncEnabled      = autoSyncEnabled,
                rangeProgress        = rangeProgress,
                onSyncRange          = { from, to -> viewModel.syncRange(from, to) },
                onOpenGarminStats    = { navController.navigate("garmin_stats") },
                isStravaConnected    = isStravaConnected,
                stravaAuthState      = stravaAuthState,
                stravaClientId       = viewModel.stravaClientId,
                onConnectStrava      = { id, secret ->
                    val url = viewModel.prepareStravaLogin(id, secret)
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                },
                onDisconnectStrava   = { viewModel.logoutStrava() },
                onDismissStravaError = { viewModel.resetStravaAuthError() },
                onOpenTrainingLoad   = { navController.navigate("training_load") }
            )
        }

        composable("training_load") {
            val load by viewModel.trainingLoad.collectAsState()
            LaunchedEffect(Unit) { viewModel.loadTrainingLoad() }
            TrainingLoadScreen(
                state             = load,
                garminConnected   = isGarminConnected,
                onRefresh         = { viewModel.loadTrainingLoad() },
                onBack            = { navController.popBackStack() }
            )
        }

        composable("garmin_stats") {
            val stats by viewModel.garminStats.collectAsState()
            LaunchedEffect(Unit) { viewModel.loadGarminStats() }
            GarminStatsScreen(
                state     = stats,
                onRefresh = { viewModel.loadGarminStats() },
                onBack    = { navController.popBackStack() }
            )
        }

        composable("login_mywhoosh") {
            LoginScreen(
                title       = "Accedi a MyWhoosh",
                accentColor = MyWhooshColor,
                loginState  = myWhooshLoginState,
                onLogin     = { email, pwd -> viewModel.loginMyWhoosh(email, pwd) },
                onBack      = {
                    viewModel.resetMyWhooshLoginState()
                    navController.popBackStack()
                }
            )
            LaunchedEffect(myWhooshLoginState) {
                if (myWhooshLoginState is UiState.Success) {
                    viewModel.resetMyWhooshLoginState()
                    navController.popBackStack()
                }
            }
        }
    }
}
