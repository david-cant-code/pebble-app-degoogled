package com.anopticlabs.gravel

import coredevices.coreapp.TrackedTree
import java.io.InputStream
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.w3c.dom.Document
import org.w3c.dom.Element

/**
 * The intent filters name exactly two link schemes, pebble: and content: (shared files), so adding a scheme to any filter
 * means changing this list. Covers the tracked manifests outside iosApp and the engine submodules, the unplugged
 * experimental module's included; manifests merged in from Maven libraries are not covered.
 */
class IncomingLinkSchemesTest {

    @Test
    fun theManifestsOfferExactlyPebbleAndContentLinks() {
        val manifests = TrackedTree.files
            .filter { it.endsWith("AndroidManifest.xml") && !it.startsWith("iosApp/") }
            .filter { path -> TrackedTree.submodulePaths.none { path.startsWith("$it/") } }
        assertTrue(APP_MANIFEST in manifests, "the app manifest is not listed: $manifests")
        val schemes = manifests.flatMap { path ->
            TrackedTree.file(path).inputStream().use(::parse).filterSchemes().map { "$path: $it" }
        }.toSet()
        assertEquals(setOf("$APP_MANIFEST: pebble", "$APP_MANIFEST: content"), schemes)
    }

    @Test
    fun aSchemeIsFoundUnderAnyPrefixAndInAnyDataElement() {
        assertEquals(listOf("pebblejs"), sample("""<data x:scheme=" pebblejs " />"""))
        assertEquals(listOf("content", "voiceapp"), sample("""<data android:scheme="content" /><data android:host="*" android:scheme="voiceapp" />"""))
        assertEquals(emptyList(), sample("""<data tools:scheme="pebblejs" /><data android:mimeType="*/*" />"""))
    }

    private fun sample(data: String): List<String> = parse(
        """
            <manifest xmlns:android="$ANDROID" xmlns:x="$ANDROID" xmlns:tools="http://schemas.android.com/tools">
              <intent-filter>$data</intent-filter>
            </manifest>
        """.trimIndent().byteInputStream(),
    ).filterSchemes()

    private fun Document.filterSchemes(): List<String> {
        val filters = getElementsByTagName("intent-filter")
        return (0 until filters.length).flatMap { index ->
            val data = (filters.item(index) as Element).getElementsByTagName("data")
            (0 until data.length).map { (data.item(it) as Element).getAttributeNS(ANDROID, "scheme").trim() }
                .filter { it.isNotEmpty() }
        }
    }

    private fun parse(input: InputStream): Document =
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(input)

    private companion object {
        const val ANDROID = "http://schemas.android.com/apk/res/android"
        const val APP_MANIFEST = "androidApp/src/main/AndroidManifest.xml"
    }
}
