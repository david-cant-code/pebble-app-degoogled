package com.anopticlabs.gravel

import coredevices.coreapp.TrackedTree
import kotlin.test.Test
import kotlin.test.assertTrue

/** The app manifest opts out of WebView's usage metrics, and the build checks the merged manifest of every variant for it. */
class WebViewMetricsOptOutTest {

    @Test
    fun theAppManifestOptsOut() {
        val manifest = TrackedTree.file("androidApp/src/main/AndroidManifest.xml").readText()
            .replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
        assertTrue(
            Regex("""<meta-data\s+android:name="android\.webkit\.WebView\.MetricsOptOut"\s+android:value="true"\s*/>""").containsMatchIn(manifest),
            "the app manifest no longer opts out of WebView's usage metrics",
        )
    }

    @Test
    fun theBuildChecksEveryVariant() {
        val build = TrackedTree.file("androidApp/build.gradle.kts").readText()
        assertTrue(
            Regex("""onVariants\s*\{\s*variant\s*->\s*val\s+\w+\s*=\s*tasks\.register<VerifyWebViewMetricsOptOut>""").containsMatchIn(build),
            "VerifyWebViewMetricsOptOut is no longer registered for every variant",
        )
        assertTrue(
            Regex("""wiredWith\(VerifyWebViewMetricsOptOut::mergedManifest\)\s*\.toListenTo\(com\.android\.build\.api\.artifact\.SingleArtifact\.MERGED_MANIFEST\)""")
                .containsMatchIn(build),
            "VerifyWebViewMetricsOptOut is no longer wired to the merged manifest",
        )
    }
}
