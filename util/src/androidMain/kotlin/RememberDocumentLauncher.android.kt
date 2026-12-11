import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import co.touchlab.kermit.Logger
import com.anopticlabs.gravel.concurrent.Deadlined
import com.anopticlabs.gravel.concurrent.awaitWithin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.io.asSource
import kotlinx.io.buffered
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

@Composable
actual fun rememberOpenDocumentLauncher(onResult: (List<DocumentAttachment>?) -> Unit): (mimeTypeFilter: List<String>) -> Unit {
    val resolver = LocalContext.current.applicationContext.contentResolver
    val currentOnResult by rememberUpdatedState(onResult)
    val shown = remember { AtomicBoolean(true) }
    DisposableEffect(shown) { onDispose { shown.set(false) } }
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
            deliverPickedDocuments(resolver, it, wanted = shown::get) { picked -> currentOnResult(picked) }
        }
    return { mimeTypeFilter ->
        launcher.launch(mimeTypeFilter.toTypedArray())
    }
}

internal val PICKED_DOCUMENT_DEADLINE: Duration = 60.seconds

/**
 * Gravel: opens the picked [uris] off the main thread, where another app's provider can block or fail, and hands
 * [onResult] on the main thread what opened within [within]: null when nothing was picked, an empty list when nothing
 * opened. A document that opens later is closed, as is everything opened when [wanted] is false at delivery.
 */
fun deliverPickedDocuments(
    resolver: ContentResolver,
    uris: List<Uri>,
    within: Duration = PICKED_DOCUMENT_DEADLINE,
    wanted: () -> Boolean = { true },
    onResult: (List<DocumentAttachment>?) -> Unit,
) {
    if (uris.isEmpty()) return onResult(null)
    pickerScope.launch {
        val opened = uris.map { uri ->
            async {
                awaitWithin(openingScope, within, onLate = { it.source.close() }) { openPickedDocument(resolver, uri) }
            }
        }.awaitAll().mapNotNull { (it as? Deadlined.Done)?.value }
        if (wanted()) onResult(opened) else opened.forEach { it.source.close() }
    }
}

// Opens run at most four at a time. The waiting stays off those four threads, so a deadline still ends while all four
// are blocked in a provider.
private val pickerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
private val openingScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(4))

private fun openPickedDocument(resolver: ContentResolver, uri: Uri): DocumentAttachment? {
    val stream = try {
        resolver.openInputStream(uri)
    } catch (e: Exception) {
        null
    } ?: run {
        Logger.withTag("DocumentLauncher").w { "A picked document could not be opened" }
        return null
    }
    return try {
        val mimeType = runCatching {
            if (uri.scheme == "content") {
                resolver.getType(uri)
            } else {
                val extension = MimeTypeMap.getFileExtensionFromUrl(uri.toString())
                MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)
            }
        }.getOrNull()
        DocumentAttachment(
            fileName = runCatching { getNameFromUri(uri, resolver) }.getOrNull() ?: "unknown",
            mimeType = mimeType,
            source = stream.asSource().buffered(),
            size = stream.available().toLong(),
        )
    } catch (e: Exception) {
        stream.close()
        Logger.withTag("DocumentLauncher").w { "A picked document could not be read: ${e::class.simpleName}" }
        null
    }
}

private fun getNameFromUri(uri: Uri, contentResolver: ContentResolver): String? {
    if (uri.scheme == "content") {
        val cursor = contentResolver.query(uri, null, null, null, null)
        cursor?.use {
            if (it.moveToFirst()) {
                val idx = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                check(idx > -1)
                return it.getString(idx)
            }
        }
    } else {
        return uri.lastPathSegment
    }
    return null
}

@Composable
actual fun rememberOpenPhotoLauncher(onResult: (List<DocumentAttachment>?) -> Unit): () -> Unit {
    val launcher = rememberOpenDocumentLauncher(onResult)
    return {
        launcher(listOf("image/*"))
    }
}