import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Properties
import java.util.zip.ZipFile

// Fork: upstream applies the google-services and firebase-crashlytics plugins
// here; both are removed with the rest of the Firebase/GMS stack. See
// DESIGN_NOTES.md for the de-Googling seams.
plugins {
    alias(libs.plugins.android.application)
    // Gravel: for the instrumented Compose tests; the module's main code has no composables, and the
    // compiler wants the Compose runtime (already in the app through composeApp) on its classpath too.
    alias(libs.plugins.composeCompiler)
}

val properties = Properties().apply {
    try {
        load(rootDir.resolve("local.properties").reader())
    } catch (e: Exception) {
        println("local.properties file not found")
    }
}
val localReleaseBuild = properties["LOCAL_RELEASE_BUILD"]?.toString()?.toBooleanStrictOrNull() ?: false

// Fork: release is signed with the keystore only when one is actually present
// next to the checkout. A checkout without one (a fresh clone, CI, an F-Droid
// build, which signs the APK itself afterwards) then packages release
// unsigned instead of failing on a missing keystore file. LOCAL_RELEASE_BUILD
// keeps its meaning: sign release with the debug key so it installs over a
// debug build.
val releaseKeystore = rootDir.resolve("keystore.jks")
val signReleaseWithKeystore = !localReleaseBuild && releaseKeystore.exists()

// Number of commits in the git history, so it always increases on main.
val gitVersionCode = providers.exec {
    isIgnoreExitValue = true
    commandLine("git", "rev-list", "--count", "HEAD")
}.standardOutput.asText.map {
    it.trim().toIntOrNull() ?: throw GradleException("Error reading current commit count")
}

// Fork: described from HEAD, so the value is a function of the built commit:
// exactly the tag name on a tag checkout, "<tag>-<n>-g<sha>" past one, and
// "unknown" when no tag is reachable. Upstream derives it from the newest tag
// anywhere in the repository, so an older tag rebuilt after a newer one
// exists reports the newer version and every branch reports the newest tag.
// F-Droid builds a tag checkout and requires the built versionName to equal
// the one declared for that tag, which needs the per-commit derivation.
// The walk follows the first-parent line only: every upstream sync merge
// makes upstream's tags reachable through its second parent, and git
// describe gives up after ten candidate tags, so without this a non-tag
// build reports the newest upstream tag. A release tag therefore sits on
// master's first-parent line, which tagging the release commit gives.
val gitVersionName = providers.exec {
    isIgnoreExitValue = true
    commandLine("git", "describe", "--tags", "--first-parent", "HEAD")
}.standardOutput.asText.map { it.trim().ifEmpty { "unknown" } }

android {
    namespace = "coredevices.coreapp"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    if (signReleaseWithKeystore) {
        signingConfigs {
            create("release") {
                storeFile = releaseKeystore
                storePassword = System.getenv("RELEASE_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("RELEASE_KEYSTORE_ALIAS")
                keyPassword = System.getenv("RELEASE_KEY_PASSWORD")
            }
        }
    }

    defaultConfig {
        // Fork identity: the installed package is Gravel's. The Kotlin namespace above
        // deliberately stays "coredevices.coreapp" so source packages match upstream and
        // merges stay cheap; only the applicationId is rebranded.
        applicationId = "com.anopticlabs.gravel"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            //noinspection ChromeOsAbiSupport
            abiFilters += setOf("armeabi-v7a", "arm64-v8a")
        }
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    androidResources {
        // Fork: the two Wispr Flow logos are compose resources of :pebble
        // (packaged as assets) that nothing references in fork builds, where
        // the remote Wispr transcription path can never be enabled. Dropped
        // at the packaging boundary rather than deleted from the upstream
        // resource directory, which an upstream sync would resurrect. The
        // property replaces the AGP default, so the default patterns are
        // restated ahead of the two additions.
        ignoreAssetsPattern = "!.svn:!.git:!.ds_store:!*.scc:.*:<dir>_*:!CVS:!thumbs.db:!picasa.ini:!*~" +
            ":!wispr_flow_logo_black.png:!wispr_flow_logo_white.png"
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            if (localReleaseBuild) {
                signingConfig = signingConfigs.getByName("debug")
            } else if (signReleaseWithKeystore) {
                signingConfig = signingConfigs.getByName("release")
            }
            isDebuggable = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        getByName("debug") {
            isMinifyEnabled = false
            isDebuggable = true
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // Fork: AGP by default appends a dependency-metadata block to the APK
    // signing block, compressed and encrypted so that only Google Play can
    // read it. Nothing in this fork's distribution can consume it, and
    // F-Droid's APK scan reports it as an extra signing block.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

// Fork: compose ui-tooling contributes an exported
// androidx.compose.ui.tooling.PreviewActivity to the merged manifest. The KMP
// library modules declare it in androidMain (the AGP 9 KMP plugin has no
// debug/release split a debugImplementation could scope it to), so it is
// pruned from release here at the app boundary instead; debug keeps preview
// tooling. Both coordinate spellings are excluded because the JetBrains
// artifact redirects to the AndroidX one. The VerifyExportedComponents task
// below fails the release build if PreviewActivity ever reappears.
// configureEach because these configurations do not exist yet while the
// script body runs; AGP creates them per variant later.
configurations.matching {
    it.name == "releaseRuntimeClasspath" || it.name == "releaseCompileClasspath"
}.configureEach {
    exclude(group = "androidx.compose.ui", module = "ui-tooling")
    exclude(group = "org.jetbrains.compose.ui", module = "ui-tooling")
}

dependencies {
    implementation(project(":composeApp"))
    // Components this module's manifest declares, so lint can resolve them.
    implementation(project(":util"))
    // Gravel: the Notebook's receivers, which the merged manifest declares.
    implementation(project(":notebook"))
    implementation(libs.compose.runtime)
    // Gravel: the text engine's isolated service, which the merged manifest declares.
    implementation(project(":llm"))
    implementation(libs.androidx.core.ktx)
    // The manifest's androidx.startup provider entry, so lint can resolve it.
    implementation(libs.androidx.work)
    // Fork: string notation on purpose, mirroring composeApp; the catalog has
    // no health-kmp alias so that upstream's plain libs.health.kmp fails at
    // configuration time instead of silently resolving the Google Fit
    // transitives these excludes keep out of the APK.
    implementation("com.viktormykhailiv:health-kmp:${libs.versions.health.kmp.get()}") {
        exclude(group = "com.google.android.gms", module = "play-services-auth")
        exclude(group = "com.google.android.gms", module = "play-services-fitness")
    }

    // Fork: host-side sentinels (classpath-absence probes, network security
    // config pins) run against this module because it owns the shipping
    // dependency graph after the AGP 9 split; see AppClasspathSentinelTest.
    // This must stay the junit binding: in a plain android module nothing
    // wires a kotlin-test framework capability the way the KMP plugin does
    // in the library modules, so bare kotlin-test resolves to the
    // framework-agnostic jar, which has no kotlin.test.Test annotation.
    testImplementation(libs.kotlin.test.junit)

    // Fork: the debug-only SttDebugReceiver (src/debug) resolves the config
    // holder through Koin and logs through Kermit; neither reaches the app
    // module's own classpath otherwise.
    debugImplementation(libs.koin.core)
    debugImplementation(libs.kermit)
    // Gravel: the debug-only NotebookDebugReceiver drives the Notebook stores
    // from adb inside a coroutine; the notebook module keeps coroutines private.
    debugImplementation(libs.coroutines)
    // Gravel: LargestFontTestActivity's superclass; the same activity library the app's modules ship.
    debugImplementation(libs.androidx.activity.compose)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.ktor.client.okhttp)
    androidTestImplementation(libs.koin.core)
    androidTestImplementation(libs.koin.android)
    androidTestImplementation(libs.coroutines)
    androidTestImplementation(libs.kotlin.test)
    // RendererGoneAwareWebViewClient's supertype, which :util does not export.
    androidTestImplementation(libs.webview)
    // The fork suites reach through the app into these modules directly
    // (watchModule seam checks, whisper STT lifecycle), and project deps of
    // :composeApp are not on the androidTest compile classpath transitively.
    androidTestImplementation(project(":pebble"))
    androidTestImplementation(project(":socketfilter"))
    androidTestImplementation(project(":whisper"))
    androidTestImplementation(project(":notebook"))
    // The SQLite driver :util opens CoreDatabase with, for RebbleStoreResetTest's own database.
    androidTestImplementation(libs.sqlite.bundled)
    // In-memory settings for the Locker that AppFetchRefusalTest builds; libpebble3's own tests use the same artifact.
    androidTestImplementation(libs.settings.test)
    // The app's image loader, for RebbleStoreGraphTest.
    androidTestImplementation(libs.coil)
    androidTestImplementation(libs.markdown.renderer)
    androidTestImplementation(libs.jetbrains.markdown)
    androidTestImplementation(libs.compose.ui)
    androidTestImplementation(libs.compose.ui.test.junit4)
    // The material3 the app's modules already use, for the drawn-text tests' Material pieces.
    androidTestImplementation(libs.compose.material3)
    androidTestImplementation(libs.espresso.core)
    debugImplementation(libs.compose.ui.test.manifest)
    androidTestImplementation(project(":llm"))
    androidTestImplementation(project(":libpebble3"))
    androidTestImplementation(libs.serialization)
    // Same artifact and version the app already ships via libpebble3; test-scope only,
    // so the binder test can speak the PebbleKit 2 AIDL types to the exported service.
    androidTestImplementation(libs.pebblekit)
    // The codec :pebble ships, for a test that decodes into a buffer larger than the decoder's frame.
    androidTestImplementation(libs.coredevices.speex)
    // Fork: upstream additionally pulls firebase-auth, :cactus, :experimental,
    // :libindex, :index-ai, and :mcp into androidTest for its Ring recording
    // suites. Those suites are deleted here (Ring is unplugged and Firebase is
    // stripped), and :experimental is not even in settings.gradle.kts, so the
    // dependencies would break configuration if kept.
}

/**
 * Components this app is allowed to export, pinned including whatever permission protects each
 * one. Anything exported and absent from this set fails the release build.
 *
 * The exported surface is what any other app on the device can reach, and it grows silently: a
 * dependency can contribute a component through manifest merging without a line of app code
 * changing, which is how an exported Compose preview activity once reached a release build. It
 * also survives review, because a branch diff shows no manifest change to notice.
 *
 * Deliberately checked against the merged manifest at build time rather than from an
 * instrumentation test. A release variant cannot be instrumented at all (R8 renames the classes
 * the test APK refers to), so a runtime test could only ever have pinned the debug surface,
 * which is exactly where the preview activity looked harmless.
 *
 * Note this cannot see receivers registered at runtime with RECEIVER_EXPORTED, which are
 * invisible to every manifest-based check. Classic PebbleKit registers several.
 */
val allowedExportedComponents = setOf(
    "activity|coredevices.coreapp.MainActivity|perm=|read=|write=",
    "activity-alias|coredevices.coreapp.HealthPermissionsRationaleActivity|perm=|read=|write=",
    "activity-alias|coredevices.coreapp.ViewPermissionUsageActivity|perm=android.permission.START_VIEW_PERMISSION_USAGE|read=|write=",
    "service|androidx.health.platform.client.impl.sdkservice.HealthDataSdkService|perm=|read=|write=",
    "service|io.rebble.libpebblecommon.notification.LibPebbleNotificationListener|perm=android.permission.BIND_NOTIFICATION_LISTENER_SERVICE|read=|write=",
    "service|io.rebble.libpebblecommon.calls.LibPebbleInCallService|perm=android.permission.BIND_INCALL_SERVICE|read=|write=",
    "service|io.rebble.libpebblecommon.pebblekit.two.PebbleSenderReceiver|perm=|read=|write=",
    "service|androidx.work.impl.background.systemjob.SystemJobService|perm=android.permission.BIND_JOB_SERVICE|read=|write=",
    "receiver|androidx.work.impl.diagnostics.DiagnosticsReceiver|perm=android.permission.DUMP|read=|write=",
    "receiver|androidx.profileinstaller.ProfileInstallReceiver|perm=android.permission.DUMP|read=|write=",
    "provider|io.rebble.libpebblecommon.pebblekit.two.PebbleKitProvider|perm=|read=|write=",
    "provider|io.rebble.libpebblecommon.pebblekit.classic.PebbleKitProvider|perm=|read=|write=",
)

abstract class VerifyExportedComponents : DefaultTask() {

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val mergedManifest: RegularFileProperty

    @get:Input
    abstract val allowed: SetProperty<String>

    @TaskAction
    fun verify() {
        val android = "http://schemas.android.com/apk/res/android"
        val document = javax.xml.parsers.DocumentBuilderFactory.newInstance()
            .apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(mergedManifest.get().asFile)

        val found = mutableSetOf<String>()
        listOf("activity", "activity-alias", "service", "receiver", "provider").forEach { tag ->
            val nodes = document.getElementsByTagName(tag)
            for (index in 0 until nodes.length) {
                val element = nodes.item(index) as org.w3c.dom.Element
                if (element.getAttributeNS(android, "exported") != "true") continue
                val name = element.getAttributeNS(android, "name")
                val permission = element.getAttributeNS(android, "permission")
                val read = element.getAttributeNS(android, "readPermission")
                val write = element.getAttributeNS(android, "writePermission")
                found += "$tag|$name|perm=$permission|read=$read|write=$write"
            }
        }

        val allowedSet = allowed.get()
        val unexpected = (found - allowedSet).sorted()
        // A stale entry is reported too: it usually means a component was renamed or its
        // permission changed, and the matching new entry is sitting in `unexpected`.
        val stale = (allowedSet - found).sorted()

        if (unexpected.isEmpty() && stale.isEmpty()) {
            logger.lifecycle("Exported components verified: ${found.size}, all allowlisted.")
            return
        }

        val report = buildString {
            appendLine("Exported component surface changed.")
            if (unexpected.isNotEmpty()) {
                appendLine()
                appendLine("Exported but NOT allowlisted:")
                unexpected.forEach { appendLine("  $it") }
                appendLine()
                appendLine("Each of these is reachable by any app on the device. Confirm it is")
                appendLine("meant to be, and that the permission shown actually protects it,")
                appendLine("before adding it to allowedExportedComponents.")
            }
            if (stale.isNotEmpty()) {
                appendLine()
                appendLine("Allowlisted but no longer exported as described:")
                stale.forEach { appendLine("  $it") }
            }
        }
        throw GradleException(report)
    }
}

/**
 * Fork: services that must ship isolated and unexported in the merged manifest of every variant.
 * Each engine parses untrusted model bytes in a process of its own, and
 * `android:isolatedProcess` on its service is what makes that process isolated. The attribute is
 * declared in the engine module's manifest, which WhisperEngineManifestTest and
 * LlmEngineManifestTest pin, but a merge rule in this module (`tools:remove`, `tools:replace`)
 * can take it out of the manifest the APK ships without touching that file, and the merged
 * manifest is what installs. Wired like
 * VerifyApkContents, as a listener on the artifact, so it runs whenever a variant's merged
 * manifest is produced.
 */
val isolatedServices = setOf(
    "coredevices.whisper.WhisperEngineService",
    // Gravel: the llama.cpp text engine behind the Notebook, in a process of its own.
    "com.anopticlabs.gravel.llm.LlmEngineService",
)

abstract class VerifyIsolatedServices : DefaultTask() {

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val mergedManifest: RegularFileProperty

    @get:Input
    abstract val isolated: SetProperty<String>

    @TaskAction
    fun verify() {
        val android = "http://schemas.android.com/apk/res/android"
        val document = javax.xml.parsers.DocumentBuilderFactory.newInstance()
            .apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(mergedManifest.get().asFile)
        val services = document.getElementsByTagName("service")
        val declared = (0 until services.length)
            .map { services.item(it) as org.w3c.dom.Element }
            .groupBy { it.getAttributeNS(android, "name") }

        val problems = mutableListOf<String>()
        for (name in isolated.get().sorted()) {
            val declarations = declared[name].orEmpty()
            if (declarations.size != 1) {
                problems += "$name: expected one <service> declaration, found ${declarations.size}"
                continue
            }
            val service = declarations.single()
            if (service.getAttributeNS(android, "isolatedProcess") != "true") {
                problems += "$name: android:isolatedProcess is not \"true\""
            }
            if (service.getAttributeNS(android, "exported") != "false") {
                problems += "$name: android:exported is not \"false\""
            }
        }
        if (problems.isEmpty()) {
            logger.lifecycle("Isolated services verified: ${isolated.get().size}, isolated and unexported.")
            return
        }
        throw GradleException(
            buildString {
                appendLine("Engine containment changed in the merged manifest ${mergedManifest.get().asFile}:")
                problems.forEach { appendLine("  $it") }
                appendLine()
                appendLine("An engine parses untrusted model bytes; isolatedProcess=\"true\" and exported=\"false\" on")
                appendLine("its service are its containment. A merge rule in this module can drop either without")
                appendLine("changing the engine module's manifest, so fix the manifest rather than this list.")
            },
        )
    }
}

/** Gravel: fails unless the merged manifest opts the app out of WebView's usage metrics. Wired like VerifyIsolatedServices. */
abstract class VerifyWebViewMetricsOptOut : DefaultTask() {

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val mergedManifest: RegularFileProperty

    @TaskAction
    fun verify() {
        val android = "http://schemas.android.com/apk/res/android"
        val manifest = mergedManifest.get().asFile
        val document = javax.xml.parsers.DocumentBuilderFactory.newInstance()
            .apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(manifest)
        val metaData = document.getElementsByTagName("meta-data")
        val values = (0 until metaData.length)
            .map { metaData.item(it) as org.w3c.dom.Element }
            .filter { it.parentNode.nodeName == "application" }
            .filter { it.getAttributeNS(android, "name") == "android.webkit.WebView.MetricsOptOut" }
            .map { it.getAttributeNS(android, "value") }
        if (values != listOf("true")) {
            throw GradleException("$manifest must set android.webkit.WebView.MetricsOptOut to \"true\" once; found $values")
        }
        logger.lifecycle("WebView metrics opt-out verified.")
    }
}

/**
 * Fork: inspects every APK a variant packages, so the packaging decisions taken in this file are
 * verified against the built artifact on every build rather than by hand:
 * - no entry matches [forbiddenEntries]: the Wispr Flow logo assets ignoreAssetsPattern drops,
 *   the two native libraries of the Ring satellite AAR that :haversine-stubs replaces, and in
 *   release the debug variant's dictation test clip;
 * - both ABIs carry the UDP socket filter's library, and no release dex names one of the
 *   [forbiddenDexTypes];
 * - the APK Signing Block is present or absent as the variant's signing configuration says
 *   ([expectSigned]: a release built without a keystore must come out unsigned, which is the
 *   shape F-Droid builds), and when present never carries the dependency-metadata pair
 *   (id 0x504b4453) that the dependenciesInfo block above turns off.
 * Wired with toListenTo(SingleArtifact.APK), which runs the task as a finalizer of the packaging
 * task whenever the APK is produced (assemble, install), for every variant. AGP generates the
 * dependency metadata for release builds only and an unsigned APK has no signing block to carry
 * it, so that check bites on signed release builds (a keystore build, or LOCAL_RELEASE_BUILD);
 * the debug build still exercises the signing-block parse on a signed APK.
 */
abstract class VerifyApkContents : DefaultTask() {

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val apkDirectory: DirectoryProperty

    /** Regular expressions over zip entry names; any match fails the build. */
    @get:Input
    abstract val forbiddenEntries: ListProperty<String>

    /** Exact zip entry names; a missing one fails the build. */
    @get:Input
    abstract val requiredEntries: ListProperty<String>

    /**
     * Type descriptors that no classes*.dex may name. Where Gravel's UDP socket filter is
     * installed, code that opens one of the listed Java UDP socket types fails at run time;
     * this turns naming one into a build failure. DatagramPacket is listed with them and opens
     * no socket.
     */
    @get:Input
    abstract val forbiddenDexTypes: ListProperty<String>

    @get:Input
    abstract val expectSigned: Property<Boolean>

    @TaskAction
    fun verify() {
        val apks = apkDirectory.get().asFile.walkTopDown().filter { it.isFile && it.extension == "apk" }.toList()
        if (apks.isEmpty()) throw GradleException("No APK found under ${apkDirectory.get().asFile}")
        val forbidden = forbiddenEntries.get().map(::Regex)
        val report = StringBuilder()
        for (apk in apks) {
            ZipFile(apk).use { zip ->
                val hits = zip.entries().asSequence().map { it.name }.filter { name -> forbidden.any { it.matches(name) } }.toList()
                if (hits.isNotEmpty()) report.appendLine("${apk.name} packages forbidden entries: $hits")
                val missing = requiredEntries.get().filter { zip.getEntry(it) == null }
                if (missing.isNotEmpty()) report.appendLine("${apk.name} lacks required entries: $missing")
                val dexTypes = forbiddenDexTypes.get().map { it to it.toByteArray(Charsets.UTF_8) }
                if (dexTypes.isNotEmpty()) {
                    zip.entries().asSequence().filter { Regex("classes\\d*\\.dex").matches(it.name) }.forEach { dex ->
                        val bytes = zip.getInputStream(dex).use { it.readBytes() }
                        val named = dexTypes.filter { (_, needle) -> bytes.indexOfSequence(needle) >= 0 }.map { it.first }
                        if (named.isNotEmpty()) {
                            report.appendLine(
                                "${apk.name} ${dex.name} names $named, which the UDP socket filter " +
                                    "(:socketfilter) refuses when installed",
                            )
                        }
                    }
                }
            }
            val ids = signingBlockIds(apk)
            if (expectSigned.get() && ids == null) report.appendLine("${apk.name} has no APK Signing Block but this variant is configured to sign")
            if (!expectSigned.get() && ids != null) report.appendLine("${apk.name} is signed (block ids ${ids.map { it.toString(16) }}) but no keystore was configured for this variant")
            if (ids != null && DEPENDENCY_METADATA_ID in ids) report.appendLine("${apk.name} carries the dependency-metadata signing block (0x504b4453); dependenciesInfo must stay disabled")
        }
        if (report.isNotEmpty()) throw GradleException("APK contents check failed:\n$report")
        logger.lifecycle("APK contents verified: ${apks.joinToString { it.name }}")
    }

    private fun ByteArray.indexOfSequence(needle: ByteArray): Int {
        outer@ for (start in 0..size - needle.size) {
            for (offset in needle.indices) if (this[start + offset] != needle[offset]) continue@outer
            return start
        }
        return -1
    }

    /**
     * The pair ids in the APK Signing Block, or null when the APK has none (an unsigned APK).
     * Layout, per the APK signature scheme v2 documentation: the block sits immediately before
     * the ZIP central directory and ends with a uint64 size followed by the 16-byte magic
     * "APK Sig Block 42"; the size covers the pairs, the trailing size field, and the magic, and
     * the same size is repeated as a uint64 at the very start of the block. Each pair is a uint64
     * length, a uint32 id, and (length - 4) bytes of value.
     */
    private fun signingBlockIds(apk: File): List<Long>? = RandomAccessFile(apk, "r").use { raf ->
        val little = ByteOrder.LITTLE_ENDIAN
        val length = raf.length()
        val tailStart = maxOf(0L, length - 22 - 0xFFFF)
        val tail = ByteArray((length - tailStart).toInt()).also { raf.seek(tailStart); raf.readFully(it) }
        val tailBuffer = ByteBuffer.wrap(tail).order(little)
        val eocd = (tail.size - 22 downTo 0).firstOrNull { tailBuffer.getInt(it) == 0x06054b50 }
            ?: throw GradleException("${apk.name}: no end-of-central-directory record; not a zip")
        val centralDirectory = tailBuffer.getInt(eocd + 16).toLong() and 0xFFFFFFFFL
        if (centralDirectory < 32) return null
        val footer = ByteArray(24).also { raf.seek(centralDirectory - 24); raf.readFully(it) }
        if (String(footer, 8, 16, Charsets.US_ASCII) != "APK Sig Block 42") return null
        val size = ByteBuffer.wrap(footer).order(little).getLong(0)
        val blockStart = centralDirectory - size - 8
        val header = ByteArray(8).also { raf.seek(blockStart); raf.readFully(it) }
        if (ByteBuffer.wrap(header).order(little).getLong(0) != size) {
            throw GradleException("${apk.name}: APK Signing Block size fields disagree")
        }
        val ids = mutableListOf<Long>()
        var position = blockStart + 8
        val pairsEnd = centralDirectory - 24
        while (position < pairsEnd) {
            val pair = ByteArray(12).also { raf.seek(position); raf.readFully(it) }
            val pairBuffer = ByteBuffer.wrap(pair).order(little)
            ids += pairBuffer.getInt(8).toLong() and 0xFFFFFFFFL
            position += 8 + pairBuffer.getLong(0)
        }
        ids
    }

    private companion object {
        const val DEPENDENCY_METADATA_ID = 0x504b4453L
    }
}

/**
 * Gravel: fails if a merged native library (every ABI, before stripping) names this checkout by absolute path, if a
 * library built here ([builtHere], each required) names the SDK or a home directory ([machinePaths]), or if a library
 * is named in neither [builtHere] nor [dependencies]. Dependencies' prebuilt libraries can name their builders'
 * machines, so only [builtHere] is checked for [machinePaths]. -ffile-prefix-map in the native modules' CMakeLists.txt
 * remaps paths in debug info and in __FILE__ (clang release/19.x clang/include/clang/Driver/Options.td
 * ffile_prefix_map_EQ); the check reads the libraries before stripping because the linker hashes the whole output,
 * debug info included, into the build ID (lld release/19.x lld/ELF/Writer.cpp writeBuildId). Wired like
 * VerifyApkContents, as a listener on AGP 9.3.1 SingleArtifact.MERGED_NATIVE_LIBS ("not yet been stripped").
 */
abstract class VerifyNativeLibPaths : DefaultTask() {

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val nativeLibs: DirectoryProperty

    @get:Input
    abstract val checkoutPaths: SetProperty<String>

    @get:Input
    abstract val machinePaths: SetProperty<String>

    @get:Input
    abstract val builtHere: SetProperty<String>

    @get:Input
    abstract val dependencies: SetProperty<String>

    @TaskAction
    fun verify() {
        val checkout = needles(checkoutPaths.get())
        val machine = needles(machinePaths.get())
        if (checkout.isEmpty() || machine.isEmpty()) throw GradleException("Native library path check has no path to look for")
        // Every build first finds each needle in a planted sample, so a broken match fails here.
        for ((path, needle) in checkout + machine) {
            if (!names("\u0000$needle/x\u0000", needle)) throw GradleException("Native library path check cannot find $path")
        }
        val dir = nativeLibs.get().asFile
        val libs = dir.walkTopDown().filter { it.isFile && it.extension == "so" }.toList()
        val found = libs.map { it.name }.toSet()
        val problems = mutableListOf<String>()
        val missing = builtHere.get() - found
        if (missing.isNotEmpty()) problems += "libraries built here are missing: ${missing.sorted()}"
        val unknown = found - builtHere.get() - dependencies.get()
        if (unknown.isNotEmpty()) problems += "libraries named neither built here nor a dependency's: ${unknown.sorted()}"
        for (lib in libs) {
            val text = latin1(lib.readBytes())
            val paths = if (lib.name in builtHere.get()) checkout + machine else checkout
            for ((path, needle) in paths) {
                if (names(text, needle)) problems += "${lib.relativeTo(dir)} names $path"
            }
        }
        if (problems.isNotEmpty()) {
            throw GradleException("Native library path check failed:\n" + problems.joinToString("\n") { "  $it" })
        }
        logger.lifecycle("Native library paths verified: ${libs.size} libraries")
    }

    // ISO-8859-1 maps bytes to chars one to one, so a byte search becomes a string search.
    private fun latin1(bytes: ByteArray) = String(bytes, Charsets.ISO_8859_1)

    /** Each path (without a trailing slash; the filesystem root dropped) to its UTF-8 bytes as a search string. */
    private fun needles(paths: Set<String>) =
        paths.map { it.trimEnd('/') }.filter { it.isNotEmpty() }.associateWith { latin1(it.toByteArray(Charsets.UTF_8)) }.toList()

    /** Whether [text] holds [needle] as a whole path: not the tail of a longer name, and followed by '/' or NUL. */
    private fun names(text: String, needle: String): Boolean {
        var at = text.indexOf(needle)
        while (at >= 0) {
            val before = text.getOrElse(at - 1) { '\u0000' }
            val after = text.getOrElse(at + needle.length) { '\u0000' }
            if (!before.inName() && (after == '/' || after == '\u0000')) return true
            at = text.indexOf(needle, at + 1)
        }
        return false
    }

    // Bytes from 0x80 up are parts of UTF-8 names.
    private fun Char.inName() = code >= 0x80 || isLetterOrDigit() || this in "._~+-/"
}

// Fork: F-Droid's update checker reads the versionCode of a tagged release from
// androidApp/version.properties (the recipe's UpdateCheckData names that file);
// it cannot count commits the way the build does. The file is bumped in the
// commit that gets tagged, so on a tag checkout it must equal the count the
// build itself uses, and anywhere else it names the last tagged release and only
// its shape is checked. The task runs before every build (preBuild), so a tag
// build with a stale file fails locally, in CI, and on the buildserver alike;
// the unit-test copy of the check is FdroidGuardrailsTest, and F-Droid compares
// the built APK against the recipe as a third, independent layer.
val gitTagsAtHead = providers.exec {
    isIgnoreExitValue = true
    commandLine("git", "tag", "--points-at", "HEAD")
}.let { exec ->
    // Fail closed: an empty answer means "not a tag checkout" and skips the
    // value check, so a git failure must not be mistaken for one.
    exec.result.zip(exec.standardOutput.asText) { result, output ->
        if (result.exitValue != 0) {
            throw GradleException("git tag --points-at HEAD failed (exit ${result.exitValue}); cannot tell whether this is a tag checkout")
        }
        output.trim()
    }
}

abstract class VerifyReleaseVersionFile : DefaultTask() {

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val versionFile: RegularFileProperty

    /** Tags pointing at the built commit, one per line; empty on an untagged commit. */
    @get:Input
    abstract val tagsAtHead: Property<String>

    @get:Input
    abstract val builtVersionCode: Property<Int>

    @TaskAction
    fun verify() {
        val file = versionFile.get().asFile
        val text = file.readText()
        // Same regex as FdroidGuardrailsTest.declaredVersionCode; LF only, so
        // the three layers (this task, the test, the CI sed) agree on shape.
        val declared = Regex("""versionCode=(\d+)\n?""").matchEntire(text)?.groupValues?.get(1)?.toIntOrNull()
            ?: throw GradleException("$file must be exactly one line, versionCode=<digits>, but reads:\n$text")
        val tags = tagsAtHead.get().lines().filter { it.isNotBlank() }
        if (tags.isEmpty()) return
        val built = builtVersionCode.get()
        if (declared != built) {
            throw GradleException(
                "Tag ${tags.joinToString()} builds versionCode $built but $file declares $declared; " +
                    "the release commit must set the file to the commit count it will have once committed.",
            )
        }
    }
}

val verifyReleaseVersionFile = tasks.register<VerifyReleaseVersionFile>("verifyReleaseVersionFile") {
    group = "verification"
    description = "Fails a tag build whose version.properties disagrees with the built versionCode."
    versionFile.set(layout.projectDirectory.file("version.properties"))
    tagsAtHead.set(gitTagsAtHead)
    builtVersionCode.set(gitVersionCode)
}

// preBuild is created by AGP after this script runs, hence configureEach.
tasks.configureEach {
    if (name == "preBuild") dependsOn(verifyReleaseVersionFile)
}

// Fork: the tree-reading sentinels (the tests that use TrackedTree) read the
// git-tracked tree (build files, tracked binaries, sources) through git rather
// than through declared task inputs, so Gradle cannot tell when their verdict is
// stale. Left tracked, an unchanged test classpath would let the unit test
// task be skipped as up-to-date or restored from the build cache while the
// tree they judge had changed, which is the silent-skip shape the guardrails
// exist to prevent. The module's unit tests are few and fast, so they simply
// always run.
tasks.withType<Test>().configureEach {
    doNotTrackState("The tree-reading sentinels scan the git-tracked tree, which is not a declared input")
}

// Resolved at execution time — a configuration-time .get() makes every commit invalidate the
// configuration cache.
androidComponents {
    onVariants { variant ->
        variant.outputs.forEach {
            it.versionCode.set(gitVersionCode)
            it.versionName.set(gitVersionName)
        }

        // Fork: artifact-level check of the packaging decisions above, for
        // every variant; see VerifyApkContents.
        val verifyApk = tasks.register<VerifyApkContents>(
            "verify${variant.name.replaceFirstChar { it.uppercase() }}ApkContents",
        ) {
            group = "verification"
            description = "Fails if the packaged APK carries excluded assets, replaced natives, or an unexpected signing block."
            forbiddenEntries.set(
                listOfNotNull(
                    """.*wispr_flow_logo_(black|white)\.png""",
                    """lib/[^/]+/libhaversinesatellitelibrary\.so""",
                    """lib/[^/]+/libppcommon\.so""",
                    // The dictation test clip lives in src/debug/assets and must stay out of release.
                    """assets/debug-dictation-clip\.raw""".takeIf { variant.buildType == "release" },
                ),
            )
            requiredEntries.set(
                listOf("lib/arm64-v8a/libgravelsocketfilter.so", "lib/armeabi-v7a/libgravelsocketfilter.so"),
            )
            // Release only: unminified debug dex carries the unused UDP halves of androidx.core
            // and ktor-network, which R8 removes.
            forbiddenDexTypes.set(
                if (variant.buildType == "release") {
                    listOf(
                        "Ljava/net/DatagramSocket;",
                        "Ljava/net/DatagramPacket;",
                        "Ljava/net/MulticastSocket;",
                        "Ljava/nio/channels/DatagramChannel;",
                    )
                } else {
                    emptyList()
                },
            )
            expectSigned.set(variant.buildType != "release" || localReleaseBuild || signReleaseWithKeystore)
        }
        variant.artifacts.use(verifyApk)
            .wiredWith(VerifyApkContents::apkDirectory)
            .toListenTo(com.android.build.api.artifact.SingleArtifact.APK)
    }

    // Fork: every variant fails unless the services in isolatedServices ship isolated and
    // unexported in its merged manifest; see VerifyIsolatedServices.
    onVariants { variant ->
        val verifyIsolated = tasks.register<VerifyIsolatedServices>(
            "verify${variant.name.replaceFirstChar { it.uppercase() }}IsolatedServices",
        ) {
            group = "verification"
            description = "Fails if the merged manifest ships an isolated service without isolatedProcess, or exported."
            isolated.set(isolatedServices)
        }
        variant.artifacts.use(verifyIsolated)
            .wiredWith(VerifyIsolatedServices::mergedManifest)
            .toListenTo(com.android.build.api.artifact.SingleArtifact.MERGED_MANIFEST)
    }

    // Gravel: every variant runs VerifyWebViewMetricsOptOut on its merged manifest.
    onVariants { variant ->
        val verifyOptOut = tasks.register<VerifyWebViewMetricsOptOut>(
            "verify${variant.name.replaceFirstChar { it.uppercase() }}WebViewMetricsOptOut",
        ) {
            group = "verification"
            description = "Fails unless the merged manifest opts out of WebView's usage metrics."
        }
        variant.artifacts.use(verifyOptOut)
            .wiredWith(VerifyWebViewMetricsOptOut::mergedManifest)
            .toListenTo(com.android.build.api.artifact.SingleArtifact.MERGED_MANIFEST)
    }

    // Gravel: every variant runs VerifyNativeLibPaths on its merged native libraries.
    onVariants { variant ->
        val verifyPaths = tasks.register<VerifyNativeLibPaths>(
            "verify${variant.name.replaceFirstChar { it.uppercase() }}NativeLibPaths",
        ) {
            group = "verification"
            description = "Fails if a merged native library names the checkout, or one built here the SDK or a home directory."
            checkoutPaths.set(setOf(rootDir.absolutePath, rootDir.canonicalPath))
            val homes = listOf(File(System.getProperty("user.home")), gradle.gradleUserHomeDir)
            machinePaths.set(
                sdkComponents.sdkDirectory.map { sdk ->
                    (homes + sdk.asFile).flatMap { listOf(it.absolutePath, it.canonicalPath) }.toSet()
                },
            )
            builtHere.set(
                setOf("libwhisperjni.so", "libwhispercpu.so", "libllmjni.so", "libllmcpu.so", "libgravelsocketfilter.so"),
            )
            dependencies.set(setOf("libsqliteJni.so", "libspeex_codec.so", "libandroidx.graphics.path.so"))
        }
        variant.artifacts.use(verifyPaths)
            .wiredWith(VerifyNativeLibPaths::nativeLibs)
            .toListenTo(com.android.build.api.artifact.SingleArtifact.MERGED_NATIVE_LIBS)
    }

    // Fork: release builds fail unless every exported component is allowlisted
    // above. Lives in this module because the merged manifest is produced here.
    onVariants(selector().withBuildType("release")) { variant ->
        val verifyName = "verify${variant.name.replaceFirstChar { it.uppercase() }}ExportedComponents"
        val verify = tasks.register<VerifyExportedComponents>(verifyName) {
            group = "verification"
            description = "Fails if the release manifest exports anything not on the allowlist."
            mergedManifest.set(variant.artifacts.get(com.android.build.api.artifact.SingleArtifact.MERGED_MANIFEST))
            allowed.set(allowedExportedComponents)
        }
        // Attached to the packaging tasks rather than the assemble lifecycle anchor: every
        // path that produces or deploys a release artifact (assembleRelease, installRelease,
        // bundleRelease) runs through packageRelease or packageReleaseBundle, whereas only
        // assembleRelease runs through the anchor, so anchoring there let an AAB or a direct
        // install ship with the check never executing. Matched lazily rather than looked up:
        // the packaging tasks do not exist yet while onVariants is running.
        val variantName = variant.name.replaceFirstChar { it.uppercase() }
        val packageNames = setOf("package$variantName", "package${variantName}Bundle")
        tasks.matching { it.name in packageNames }.configureEach { dependsOn(verify) }

        // tasks.matching is silent when nothing matches, which is the same silent-failure
        // shape the verification exists to prevent, so assert the wiring itself: a release
        // packaging task in the executed graph without its verify task means the name-based
        // attachment above has rotted (an AGP task rename, most likely) and must fail loudly
        // rather than ship an unchecked artifact.
        gradle.taskGraph.whenReady {
            val projectPath = project.path
            val packaging = allTasks.any {
                it.name in packageNames && it.project.path == projectPath
            }
            val verifying = allTasks.any {
                it.name == verifyName && it.project.path == projectPath
            }
            if (packaging && !verifying) {
                throw GradleException(
                    "$verifyName is not in the task graph although a $variantName packaging " +
                        "task is. The exported-component check has silently detached; fix the " +
                        "wiring in androidApp/build.gradle.kts before building a release."
                )
            }
        }
    }
}
