package com.anopticlabs.gravel.rebble

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.russhwolf.settings.Settings
import coredevices.coreapp.ui.MODEL_DOWNLOADING_TITLE
import coredevices.coreapp.ui.MODEL_DOWNLOAD_FAILED_BODY
import coredevices.coreapp.ui.MODEL_DOWNLOAD_FAILED_TITLE
import coredevices.coreapp.ui.ModelDownloadProgress
import coredevices.coreapp.ui.rememberModelDownloadFlow
import coredevices.coreapp.ui.screens.SHOWN_ONBOARDING
import coredevices.util.CoreConfigHolder
import coredevices.util.models.ModelInfo
import coredevices.util.models.ModelManager
import coredevices.util.transcription.CactusModelPathProvider
import coredevices.whisper.isWhisperSupported
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import org.koin.compose.koinInject

/** Local Only's state on this phone: whisper support, and the selected model installed. */
suspend fun localSpeechNow(configHolder: CoreConfigHolder, modelProvider: CactusModelPathProvider): LocalSpeech =
    withContext(Dispatchers.IO) {
        val selected = configHolder.config.value.sttConfig.modelName
        localSpeech(isWhisperSupported(), selected?.let { modelProvider.isModelDownloaded(it) } == true)
    }

@Composable
fun RebbleAccountNoticeDialog() {
    val settings: Settings = koinInject()
    val configHolder: CoreConfigHolder = koinInject()
    val notice: RebbleAccountNotice = koinInject()
    val modelProvider: CactusModelPathProvider = koinInject()
    val modelManager: ModelManager = koinInject()
    val config by configHolder.config.collectAsState()
    val found by notice.owed.collectAsState()
    val ready by notice.ready.collectAsState()
    var local by remember { mutableStateOf<LocalSpeech?>(null) }
    var offer by remember { mutableStateOf<ModelInfo?>(null) }
    val shown = found?.shownFor(config.sttConfig.mode)
    val due = shown != null && rebbleAccountNoticeDue(ready, settings.getBoolean(SHOWN_ONBOARDING, false), config)

    LaunchedEffect(shown, due) {
        if (!due || shown == null) return@LaunchedEffect
        val now = localSpeechNow(configHolder, modelProvider)
        if (offersDownload(shown, now)) {
            // The speed probe first, so a slow phone is offered a model it can run.
            modelManager.ensureSpeedMeasured()
            val slug = modelManager.getRecommendedSTTModel().modelSlug
            offer = withContext(Dispatchers.IO) { modelManager.getAvailableSTTModels() }.firstOrNull { it.slug == slug }
        }
        local = now
    }

    fun select(slug: String) {
        val now = configHolder.config.value
        configHolder.update(now.copy(sttConfig = now.sttConfig.copy(modelName = slug)))
    }

    // Selected once its download is scheduled, so a download that finishes after the popup is gone still counts.
    val download = rememberModelDownloadFlow(
        key = offer?.slug,
        onStarted = { offer?.let { select(it.slug) } },
        onInstalled = { slug ->
            select(slug)
            notice.close()
        },
    )

    if (!due || shown == null) return
    val speech = local ?: return
    val model = offer.takeIf { offersDownload(shown, speech) }
    RebbleAccountNoticeContent(
        text = rebbleAccountNoticeText(shown, speech, model?.let { rebbleAccountNoticeDownload(it.sizeInMB) }),
        downloading = download.downloading,
        failed = download.failed,
        onOk = notice::close,
        onDownload = model?.let { { download.download(it.slug) } },
        onCancel = download::cancel,
    )
}

/** [onDownload] null shows no Download button. */
@Composable
fun RebbleAccountNoticeContent(
    text: String,
    downloading: Boolean,
    failed: Boolean,
    onOk: () -> Unit,
    onDownload: (() -> Unit)?,
    onCancel: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = {},
        title = {
            Text(
                when {
                    downloading -> MODEL_DOWNLOADING_TITLE
                    failed -> MODEL_DOWNLOAD_FAILED_TITLE
                    else -> REBBLE_ACCOUNT_NOTICE_TITLE
                }
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                when {
                    downloading -> ModelDownloadProgress(REBBLE_ACCOUNT_NOTICE_DOWNLOADING)
                    failed -> Text(MODEL_DOWNLOAD_FAILED_BODY)
                    else -> Text(text)
                }
            }
        },
        confirmButton = {
            when {
                downloading -> TextButton(onClick = onCancel) { Text("Cancel") }
                onDownload != null -> TextButton(onClick = onDownload) { Text(if (failed) "Retry" else "Download") }
                else -> TextButton(onClick = onOk) { Text("OK") }
            }
        },
        dismissButton = if (!downloading && onDownload != null) {
            { TextButton(onClick = onOk) { Text("OK") } }
        } else {
            null
        },
    )
}
