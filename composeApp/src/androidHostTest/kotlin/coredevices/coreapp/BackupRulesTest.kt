package coredevices.coreapp

import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Pins the semantics of the backup rule files that resource compilation and lint cannot check.
 *
 * The FullBackupContent lint check (fatal, runs in CI) already validates element names, domain
 * values, and paths, but it knows nothing about requireFlags: a typo there is ignored by the
 * platform parser at runtime, which silently turns "back up only when client-side encrypted"
 * into "back up in the clear". It also does not know that a single include element in
 * backup_rules.xml would flip those rules into allowlist mode and silently stop backing up
 * every domain not named. Those failure modes are pinned here, along with the directories that
 * must stay excluded.
 */
class BackupRulesTest {

    @Test
    fun `api 28 to 30 rules gate every included domain on client-side encryption`() {
        val document = parse(resFile("xml-v28", "full_backup_content.xml"))
        val includes = document.elementsNamed("include")

        // Allowlist mode covers only what is named, so the domain set must track what the app
        // uses; a domain dropped here silently stops being backed up, and a domain added
        // without the flag silently ships plaintext.
        assertEquals(
            setOf("root", "file", "database", "sharedpref", "external"),
            includes.map { it.getAttribute("domain") }.toSet(),
        )
        includes.forEach { include ->
            // An include that starts inside a directory is walked from there, past an exclude of that directory.
            assertEquals(".", include.getAttribute("path"), "include for domain '${include.getAttribute("domain")}'")
            val names = (0 until include.attributes.length).map { include.attributes.item(it).nodeName }.toSet()
            assertEquals(setOf("domain", "path", "requireFlags"), names)
            assertEquals(
                "clientSideEncryption",
                include.getAttribute("requireFlags"),
                "include for domain '${include.getAttribute("domain")}' is not gated",
            )
        }
    }

    @Test
    fun `api 26 and 27 rules are valid there and back up nothing`() {
        val document = parse(resFile("xml", "full_backup_content.xml"))
        val elements = document.elementsNamed("include") + document.elementsNamed("exclude")

        // The 8.x parser throws on any include/exclude with more than two attributes (only
        // domain and path exist there), and the default backup agent reacts to that parse
        // failure by silently backing up nothing. The file must stay inside that limit so the
        // no-backup outcome remains a deliberate rule set, not a swallowed exception.
        elements.forEach { element ->
            val names = (0 until element.attributes.length)
                .map { element.attributes.item(it).nodeName }
            assertTrue(
                names.all { it == "domain" || it == "path" },
                "<${element.tagName}> carries attributes the API 26/27 parser rejects: $names",
            )
        }

        // One include switches Auto Backup into allowlist mode, and the sentinel path never
        // exists, so the allowlist matches nothing. More includes, or an unexpected shape,
        // would start backing data up on devices that cannot client-side encrypt it.
        val includes = document.elementsNamed("include")
        assertEquals(1, includes.size)
        assertEquals("file", includes.single().getAttribute("domain"))
        assertEquals("gravel_no_backup_sentinel", includes.single().getAttribute("path"))
    }

    @Test
    fun `api 31 rules keep the encryption gate and stay exclude-only`() {
        val document = parse(resFile("xml", "backup_rules.xml"))

        val cloudBackup = document.elementsNamed("cloud-backup").single()
        assertEquals("true", cloudBackup.getAttribute("disableIfNoEncryptionCapabilities"))

        // A single include element would flip these rules into allowlist mode and silently
        // stop backing up every domain not named.
        assertEquals(emptyList(), document.elementsNamed("include"))
    }

    @Test
    fun `voice captures stay out of every backup and transfer set`() {
        // The debug capture hook writes the developer's own dictations under files/debug-captures;
        // each rule set that backs up the file domain must exclude that directory.
        val v28 = parse(resFile("xml-v28", "full_backup_content.xml"))
        assertEquals(
            setOf("models", "debug-captures", "notebook"),
            v28.elementsNamed("exclude").filter { it.getAttribute("domain") == "file" }.map { it.getAttribute("path") }.toSet(),
        )
        val v31 = parse(resFile("xml", "backup_rules.xml"))
        for (section in listOf("cloud-backup", "device-transfer")) {
            val excludes = v31.elementsNamed(section).single().childElements("exclude")
            assertTrue(
                excludes.any { it.getAttribute("domain") == "file" && it.getAttribute("path") == "debug-captures" },
                "$section does not exclude files/debug-captures",
            )
        }
    }

    @Test
    fun `the no-backup directory is excluded by name from every backup and transfer set`() {
        fun Element.namesNoBackup() = getAttribute("domain") == "root" && getAttribute("path") == "no_backup"
        val v28 = parse(resFile("xml-v28", "full_backup_content.xml"))
        assertTrue(v28.elementsNamed("exclude").any { it.namesNoBackup() }, "the API 28 to 30 rules do not exclude no_backup")
        val v31 = parse(resFile("xml", "backup_rules.xml"))
        for (section in listOf("cloud-backup", "device-transfer")) {
            assertTrue(
                v31.elementsNamed(section).single().childElements("exclude").any { it.namesNoBackup() },
                "$section does not exclude no_backup",
            )
        }
    }

    @Test
    fun `the watchapp ID secret is backed up with the watchapps' saved data`() {
        // The API 28 to 30 rules include both domains whole (tested above); the API 31 rules back up what they do not exclude.
        val rules = parse(resFile("xml-v28", "full_backup_content.xml")).elementsNamed("exclude") +
            parse(resFile("xml", "backup_rules.xml")).elementsNamed("exclude")
        rules.forEach { exclude ->
            val domain = exclude.getAttribute("domain")
            val path = exclude.getAttribute("path")
            assertTrue(domain != "sharedpref", "saved data is excluded: $path")
            assertTrue(domain != "file" || (path != "." && !"watchapp_id_secret".startsWith(path)), "the secret is excluded: $path")
            assertTrue(domain != "root" || path == "no_backup", "root/$path may hold either")
        }
    }

    @Test
    fun `excludes carry only a domain and a path`() {
        // The platform's parser throws at a third attribute on an exclude (android16-release,
        // FullBackup.BackupScheme.validateInnerTagContents).
        for (file in listOf(resFile("xml-v28", "full_backup_content.xml"), resFile("xml", "backup_rules.xml"))) {
            parse(file).elementsNamed("exclude").forEach { exclude ->
                val names = (0 until exclude.attributes.length).map { exclude.attributes.item(it).nodeName }.toSet()
                assertEquals(setOf("domain", "path"), names, "${file.name}: exclude of ${exclude.getAttribute("path")}")
            }
        }
    }

    private fun parse(file: File) = DocumentBuilderFactory.newInstance()
        .newDocumentBuilder()
        .parse(file)

    private fun org.w3c.dom.Document.elementsNamed(tag: String): List<Element> {
        val nodes = getElementsByTagName(tag)
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }

    private fun Element.childElements(tag: String): List<Element> =
        (0 until childNodes.length).map { childNodes.item(it) }.filterIsInstance<Element>().filter { it.tagName == tag }

    /** Locates the res file from wherever Gradle happens to set the test working directory. */
    private fun resFile(qualifier: String, name: String): File {
        var dir: File? = File(System.getProperty("user.dir"))
        while (dir != null) {
            // The backup rules live in the androidApp shell module (the app
            // manifest that references them moved there with AGP 9).
            val res = File(dir, "androidApp/src/main/res")
            if (res.isDirectory) return File(File(res, qualifier), name)
            dir = dir.parentFile
        }
        error("could not locate androidApp/src/main/res from ${System.getProperty("user.dir")}")
    }
}
