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
 * No intent filter offers Gravel for file: links: none names the file scheme, and none names a MIME type or a MIME
 * group without a scheme; a MIME type without one takes content: and file: links (android16-release,
 * IntentFilter.matchData). Covers the tracked manifests outside iosApp, the engine submodules and the experimental
 * module, which settings.gradle.kts leaves out of the build; manifests merged in from Maven libraries are not covered.
 */
class IncomingFileFilterTest {

    @Test
    fun noManifestFiltersFileLinks() {
        val manifests = TrackedTree.files
            .filter { it.endsWith("AndroidManifest.xml") && !it.startsWith("iosApp/") }
            .filter { path -> TrackedTree.submodulePaths.none { path.startsWith("$it/") } }
            .filter { !it.startsWith("experimental/") }
        assertTrue("androidApp/src/main/AndroidManifest.xml" in manifests, "the app manifest is not listed: $manifests")
        val filters = manifests.flatMap { path ->
            TrackedTree.file(path).inputStream().use(::parse).fileSchemes().map { "$path: $it" }
        }
        assertEquals(emptyList(), filters)
    }

    @Test
    fun aFileSchemeIsFoundUnderAnyPrefixAndCase() {
        assertEquals(1, sample("""<data android:scheme="file" />""").size)
        assertEquals(1, sample("""<data x:scheme=" FILE " />""").size)
        assertEquals(0, sample("""<data android:scheme="content" /><data tools:scheme="file" />""").size)
    }

    @Test
    fun aMimeTypeWithoutASchemeIsFound() {
        assertEquals(1, sample("""<data android:mimeType="*/*" />""").size)
        assertEquals(1, sample("""<data android:mimeGroup="files" />""").size)
        assertEquals(0, sample("""<data android:mimeType="*/*" android:scheme="content" />""").size)
        assertEquals(0, sample("""<data android:mimeType="*/*" /><data android:scheme="content" />""").size)
        assertEquals(0, sample("""<action android:name="android.intent.action.MAIN" />""").size)
    }

    private fun sample(data: String): List<String> = parse(
        """
            <manifest xmlns:android="$ANDROID" xmlns:x="$ANDROID" xmlns:tools="http://schemas.android.com/tools">
              <intent-filter>$data</intent-filter>
            </manifest>
        """.trimIndent().byteInputStream(),
    ).fileSchemes()

    private fun Document.fileSchemes(): List<String> {
        val filters = getElementsByTagName("intent-filter")
        return (0 until filters.length).flatMap { index ->
            val data = (filters.item(index) as Element).getElementsByTagName("data")
            val elements = (0 until data.length).map { data.item(it) as Element }
            val schemes = elements.map { it.getAttributeNS(ANDROID, "scheme").trim() }.filter { it.isNotEmpty() }
            val fileSchemes = schemes.filter { it.equals("file", ignoreCase = true) }.map { "<data> scheme=\"$it\"" }
            val mimeOnly = elements.any { it.hasAttributeNS(ANDROID, "mimeType") || it.hasAttributeNS(ANDROID, "mimeGroup") } &&
                schemes.isEmpty()
            fileSchemes + if (mimeOnly) listOf("<data> mimeType or mimeGroup with no scheme") else emptyList()
        }
    }

    private fun parse(input: InputStream): Document =
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(input)

    private companion object {
        const val ANDROID = "http://schemas.android.com/apk/res/android"
    }
}
