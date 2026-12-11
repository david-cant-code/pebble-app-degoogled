package com.anopticlabs.gravel.install

import DocumentAttachment
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.core.app.ActivityOptionsCompat
import androidx.test.platform.app.InstrumentationRegistry
import deliverPickedDocuments
import org.junit.Rule
import org.junit.Test
import rememberOpenDocumentLauncher
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * The shared document picker's opening of what was picked: off the main thread, within a deadline, leaving out what
 * cannot be opened, and closing what is opened late or for a screen that has gone.
 */
class PickedDocumentsTest {
    @get:Rule
    val compose = createComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val resolver = instrumentation.targetContext.contentResolver

    private fun document(name: String) = Uri.parse("content://${TestPickerProvider.AUTHORITY}/$name")

    private fun provider(method: String, arg: String? = null) =
        resolver.call(Uri.parse("content://${TestPickerProvider.AUTHORITY}"), method, arg, null)!!

    private fun providerDone(method: String, arg: String? = null) = provider(method, arg).getBoolean(TestPickerProvider.DONE)

    // Delivers the picks from the main thread, as the picker's result callback does.
    private fun deliverFromMain(
        names: List<String>,
        within: Duration = 60.seconds,
        wanted: () -> Boolean = { true },
    ): CompletableFuture<List<DocumentAttachment>?> {
        val result = CompletableFuture<List<DocumentAttachment>?>()
        instrumentation.runOnMainSync {
            deliverPickedDocuments(resolver, names.map(::document), within, wanted) { result.complete(it) }
        }
        return result
    }

    private fun deliver(vararg names: String) = deliverFromMain(names.toList()).get(15, TimeUnit.SECONDS)

    private fun List<DocumentAttachment>?.names() = orEmpty().map { it.source.close(); it.fileName }

    private fun mainThreadAnswersWithinTwoSeconds(): Boolean {
        val ran = CompletableFuture<Unit>()
        Handler(Looper.getMainLooper()).post { ran.complete(Unit) }
        return runCatching { ran.get(2, TimeUnit.SECONDS) }.isSuccess
    }

    @Test
    fun aDocumentWithNoStreamIsLeftOut() {
        assertEquals(emptyList(), deliver("null"))
        assertEquals(listOf("ok.pbw"), deliver("ok", "null").names())
    }

    @Test
    fun aDocumentThatFailsToOpenIsLeftOut() {
        assertEquals(listOf("ok.pbw"), deliver("throws", "denied", "ok").names())
    }

    @Test
    fun aDocumentWithoutADisplayNameIsNamedUnknown() {
        assertEquals(listOf("unknown"), deliver("noname").names())
    }

    @Test
    fun nothingPickedIsNull() {
        assertEquals(null, deliver())
    }

    @Test
    fun aBlockedProviderLeavesTheMainThreadFree() {
        val result = CompletableFuture<List<DocumentAttachment>?>()
        var onMainThread = false
        provider(TestPickerProvider.CLOSE_GATE)
        try {
            instrumentation.runOnMainSync {
                deliverPickedDocuments(resolver, listOf(document("block"))) {
                    onMainThread = Looper.myLooper() == Looper.getMainLooper()
                    result.complete(it)
                }
            }
            assertTrue(providerDone(TestPickerProvider.AWAIT_ENTRY), "the provider was not asked for the document")
            assertTrue(mainThreadAnswersWithinTwoSeconds(), "the main thread waited on the provider")
            assertFalse(result.isDone, "the document was delivered before the provider let go of it")
        } finally {
            provider(TestPickerProvider.OPEN_GATE)
        }
        assertEquals(listOf("block.pbw"), result.get(15, TimeUnit.SECONDS).names())
        assertTrue(onMainThread, "the result was not delivered on the main thread")
    }

    @Test
    fun aDocumentNotOpenedInTimeIsLeftOutAndClosedWhenItOpens() {
        provider(TestPickerProvider.CLOSE_GATE)
        val picked = try {
            deliverFromMain(listOf("block", "ok"), within = 2.seconds).get(8, TimeUnit.SECONDS).names()
        } finally {
            provider(TestPickerProvider.OPEN_GATE)
        }
        assertEquals(listOf("ok.pbw"), picked)
        assertTrue(providerDone(TestPickerProvider.AWAIT_CLOSED, "2"), "the late document was not closed")
    }

    // The provider holds every opening thread; its own gate gives up after ten seconds.
    @Test
    fun atMostFourDocumentsWaitAndTheDeadlineStillEnds() {
        provider(TestPickerProvider.CLOSE_GATE)
        val picked = try {
            val picked = deliverFromMain(List(5) { "block" }, within = 2.seconds).get(8, TimeUnit.SECONDS)
            assertEquals(4, provider(TestPickerProvider.COUNT_ENTRIES).getInt(TestPickerProvider.ENTRIES))
            picked
        } finally {
            provider(TestPickerProvider.OPEN_GATE)
        }
        assertEquals(emptyList(), picked)
        assertTrue(providerDone(TestPickerProvider.AWAIT_CLOSED, "4"), "the late documents were not closed")
    }

    @Test
    fun aPickNoLongerWantedIsClosedNotDelivered() {
        provider(TestPickerProvider.CLOSE_GATE)
        provider(TestPickerProvider.OPEN_GATE)
        val result = deliverFromMain(listOf("ok"), wanted = { false })
        assertTrue(providerDone(TestPickerProvider.AWAIT_CLOSED, "1"), "the document was not closed")
        instrumentation.runOnMainSync {}
        assertFalse(result.isDone, "the document was delivered")
    }

    // Shows a screen holding the shared launcher, under a stand-in for the system picker that picks "block" on every
    // launch; returns the launcher and the switch that shows the screen.
    private fun showPickerScreen(result: CompletableFuture<List<DocumentAttachment>?>): Pair<(List<String>) -> Unit, (Boolean) -> Unit> {
        val picksBlock = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                dispatchResult(requestCode, listOf(document("block")))
            }
        }
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = picksBlock
        }
        var shown by mutableStateOf(true)
        var launch: ((List<String>) -> Unit)? = null
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                if (shown) launch = rememberOpenDocumentLauncher { result.complete(it) }
            }
        }
        compose.waitForIdle()
        return Pair({ filter -> compose.runOnIdle { launch!!(filter) } }, { show -> compose.runOnIdle { shown = show } })
    }

    @Test
    fun aPickIsDeliveredToItsScreenAndLeftOpen() {
        val result = CompletableFuture<List<DocumentAttachment>?>()
        val (launch, _) = showPickerScreen(result)
        provider(TestPickerProvider.CLOSE_GATE)
        provider(TestPickerProvider.OPEN_GATE)
        launch(listOf("*/*"))
        val picked = result.get(15, TimeUnit.SECONDS).orEmpty()
        assertEquals(listOf("block.pbw"), picked.map { it.fileName })
        assertFalse(providerDone(TestPickerProvider.AWAIT_CLOSED, "1"), "the delivered document was closed")
        picked.forEach { it.source.close() }
        assertTrue(providerDone(TestPickerProvider.AWAIT_CLOSED, "1"), "the delivered document did not close")
    }

    @Test
    fun aPickWhoseScreenHasGoneIsClosedNotDelivered() {
        val result = CompletableFuture<List<DocumentAttachment>?>()
        val (launch, show) = showPickerScreen(result)
        provider(TestPickerProvider.CLOSE_GATE)
        try {
            launch(listOf("*/*"))
            assertTrue(providerDone(TestPickerProvider.AWAIT_ENTRY), "the provider was not asked for the document")
            show(false)
            compose.waitForIdle()
        } finally {
            provider(TestPickerProvider.OPEN_GATE)
        }
        assertTrue(providerDone(TestPickerProvider.AWAIT_CLOSED, "1"), "the document was not closed")
        instrumentation.runOnMainSync {}
        assertFalse(result.isDone, "the document was delivered to a screen that had gone")
    }
}
