package com.anopticlabs.gravel.rebble

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import com.russhwolf.settings.Settings
import coredevices.coreapp.ui.screens.SHOWN_ONBOARDING
import coredevices.util.CoreConfigHolder
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

@Composable
fun RebbleDownloadNoticeDialog() {
    val settings: Settings = koinInject()
    val configHolder: CoreConfigHolder = koinInject()
    val notice: RebbleDownloadNotice = koinInject()
    val accountNotice: RebbleAccountNotice = koinInject()
    val config by configHolder.config.collectAsState()
    val app by notice.owedApp.collectAsState()
    val accountOwed by accountNotice.owed.collectAsState()
    val scope = rememberCoroutineScope()
    val shown = app ?: return
    if (accountOwed != null) return
    if (!rebbleDownloadNoticeDue(settings.getBoolean(SHOWN_ONBOARDING, false), config)) return
    RebbleDownloadNoticeContent(shown.title) { scope.launch { notice.dismiss(shown.id) } }
}

/** Back and taps outside leave it open: only OK closes it. */
@Composable
fun RebbleDownloadNoticeContent(appTitle: String, onOk: () -> Unit) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text(rebbleDownloadNoticeTitle(appTitle)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(REBBLE_DOWNLOAD_NOTICE_TEXT) } },
        confirmButton = { TextButton(onClick = onOk) { Text("OK") } },
    )
}
