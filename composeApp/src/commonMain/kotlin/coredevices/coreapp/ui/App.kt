package coredevices.coreapp.ui

import CommonRoutes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.navigation.NavController
import androidx.navigation.compose.rememberNavController
import co.touchlab.kermit.Logger
import com.anopticlabs.gravel.app.WeatherOfferDialog
import com.anopticlabs.gravel.rebble.RebbleAccountNoticeDialog
import com.anopticlabs.gravel.rebble.RebbleDownloadNoticeDialog
import com.russhwolf.settings.Settings
import coredevices.coreapp.ui.navigation.AppNavHost
import coredevices.coreapp.ui.screens.SHOWN_ONBOARDING
import coredevices.coreapp.ui.screens.WhatsNewDialog
import coredevices.pebble.ui.PebbleRoutes
import coredevices.ui.dismissKeyboardOnTapOutside
import org.jetbrains.compose.ui.tooling.preview.Preview
import org.koin.compose.koinInject
import theme.AppTheme

@Composable
@Preview
fun App() {
    val navHostController = rememberNavController()
    DisposableEffect(navHostController) {
        val listener = NavController.OnDestinationChangedListener { controller, destination, arguments ->
            val route = destination.route
            Logger.d("Nav: Destination Changed to route='$route'")
        }
        navHostController.addOnDestinationChangedListener(listener)
        onDispose {
            navHostController.removeOnDestinationChangedListener(listener)
        }
    }
    AppTheme {
        val settings: Settings = koinInject()
        val startDestination = if (settings.getBoolean(SHOWN_ONBOARDING, false)) {
            PebbleRoutes.WatchHomeRoute
        } else {
            CommonRoutes.OnboardingRoute
        }
        Box(Modifier.fillMaxSize().dismissKeyboardOnTapOutside()) {
            AppNavHost(navHostController, startDestination)
            SttModelUpdatePrompt()
            SttSpeedNudgePrompt()
            // Fork: one-time update notice (currently: watchapp permissions). Self-gates
            // to onboarded installs whose last-seen revision is behind the current one.
            WhatsNewDialog()
            // Gravel: shows once What's New is closed (weatherOfferDue).
            WeatherOfferDialog()
            RebbleAccountNoticeDialog()
            RebbleDownloadNoticeDialog()
        }
    }
}