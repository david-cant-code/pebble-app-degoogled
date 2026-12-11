package coredevices.coreapp

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.lifecycleScope
import co.touchlab.kermit.Logger
import com.anopticlabs.gravel.app.linkForLog
import com.anopticlabs.gravel.app.NotebookIntents
import com.anopticlabs.gravel.firmware.firmwarePickerRouteForNotification
import com.anopticlabs.gravel.firmware.firmwarePickerServes
import com.eygraber.uri.toKmpUriOrNull
import coredevices.ExperimentalDevices
import coredevices.coreapp.ui.App
import coredevices.coreapp.ui.navigation.CoreDeepLinkHandler
import coredevices.pebble.PebbleAndroidDelegate
import coredevices.pebble.PebbleAppDelegate
import coredevices.pebble.PebbleDeepLinkHandler
import io.rebble.libpebblecommon.connection.LibPebble
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import theme.CoreAppTheme
import theme.ThemeProvider


class MainActivity : ComponentActivity() {
    private val pebbleDeepLinkHandler: PebbleDeepLinkHandler by inject()
    private val pebbleDelegate: PebbleAndroidDelegate by inject()
    private val themeProvider: ThemeProvider by inject()
    private val pebbleAppDelegate: PebbleAppDelegate by inject()
    private val coreDeepLinkHandler: CoreDeepLinkHandler by inject()
    private val experimentalDevices: ExperimentalDevices by inject()
    private val pebbleBackgroundManager: PebbleBackgroundManager by inject()
    private val libPebble: LibPebble by inject()
    private val notebookIntents: NotebookIntents by inject()

    companion object {
        private val logger = Logger.withTag(MainActivity::class.simpleName!!)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(themeProvider.theme.value)
        super.onCreate(savedInstanceState)

        lifecycleScope.launch(Dispatchers.Main) {
            pebbleDelegate.initPostPermissions()
        }

        setContent {
            App()
        }

        lifecycleScope.launch {
            themeProvider.theme.collect {
                setTheme(it)
            }
        }
        if (savedInstanceState == null) {
            handleIntent(intent)
        }
        // Gravel: the navigation library reads the activity's intent when a graph is set on an empty back stack before it
        // has handled a deep link, and in navigateUp (navigation-runtime 2.9.7, NavControllerImpl.onGraphCreated,
        // NavController.checkDeepLinkHandled and navigateUp). Clear it before the nav host first composes.
        setIntent(null)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
        setIntent(null)
    }

    private fun handleIntent(intent: Intent) {
        if (notebookIntents.take(
                action = intent.action,
                readString = intent::getStringExtra,
                readInt = { if (intent.hasExtra(it)) intent.getIntExtra(it, 0) else null },
                readLong = { if (intent.hasExtra(it)) intent.getLongExtra(it, 0L) else null },
                launchedFromHistory = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0,
            )
        ) {
            return
        }
        firmwarePickerRouteForNotification(
            readExtra = intent::getStringExtra,
            launchedFromHistory = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0,
            isConnectedCoreWatch = { id ->
                libPebble.watches.value.any { it.identifier.asString == id && it.firmwarePickerServes() }
            },
        )?.let { route ->
            coreDeepLinkHandler.navigateTo(route)
            return
        }
        val uri = intent.data?.toKmpUriOrNull()
        logger.d { "handleIntent uri = ${linkForLog(uri?.toString())}" }
        uri ?: return
        // Gravel: a relaunch from Recents of a task with no live activity replays the task's saved intent with this flag
        // (android16-release, ActivityTaskSupervisor.startActivityFromRecents); its link is not handled again.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) {
            logger.d { "handleIntent: not handling a link reopened from Recents" }
            return
        }
        pebbleDeepLinkHandler.handle(uri)
        coreDeepLinkHandler.handle(uri)
        experimentalDevices.handleDeepLink(uri)
    }

    override fun onResume() {
        super.onResume()
        pebbleAppDelegate.onAppResumed()
        // Retry the background service start in case it failed while backgrounded (e.g. no CDM exemption).
        pebbleBackgroundManager.retryStartIfNeeded()
    }

    override fun onDestroy() {
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        logger.d { "onConfigurationChanged" }
        super.onConfigurationChanged(newConfig)
        setTheme(themeProvider.theme.value)
    }

    private fun setTheme(theme: CoreAppTheme) {
        val dark = android.R.style.Theme_Material_NoActionBar
        val light = android.R.style.Theme_Material_Light_NoActionBar
        val themeRes = when (theme) {
            CoreAppTheme.Light -> light
            CoreAppTheme.Dark -> dark
            CoreAppTheme.Black -> coredevices.coreapp.shared.R.style.Theme_CoreApp_Black
            CoreAppTheme.System -> if (isNightMode(this)) {
                dark
            } else {
                light
            }
        }
        setTheme(themeRes)
    }
}

fun isNightMode(context: Context): Boolean {
    val nightModeFlags =
        context.getResources().getConfiguration().uiMode and Configuration.UI_MODE_NIGHT_MASK
    return nightModeFlags == Configuration.UI_MODE_NIGHT_YES
}

@Preview
@Composable
fun AppAndroidPreview() {
    App()
}