package com.anopticlabs.gravel.install

import android.content.Context
import kotlinx.io.files.Path
import java.io.File
import java.nio.ByteBuffer
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.uuid.Uuid

/** The bytes of an app file that names itself [title] with the id [id]; it holds no watch binary. */
fun testPbwBytes(id: String, title: String): ByteArray {
    val bytes = java.io.ByteArrayOutputStream()
    ZipOutputStream(bytes).use { zip ->
        zip.putNextEntry(ZipEntry("appinfo.json"))
        zip.write("""{"uuid":"$id","shortName":"$title","versionLabel":"1.0","resources":{"media":[]}}""".toByteArray())
        zip.closeEntry()
    }
    return bytes.toByteArray()
}

/** [testPbwBytes] written to a file in the app's cache. */
fun testPbw(context: Context, id: String, title: String = "Install Test"): Path {
    val file = File(context.cacheDir, "install-test-$title.pbw".replace(' ', '-'))
    file.writeBytes(testPbwBytes(id, title))
    return Path(file.path)
}

/** An app file with the id [id] and one chalk binary, a header only, whose header names [headerId]. */
fun testPbwWithBinary(context: Context, id: Uuid, headerId: Uuid, name: String = "install-test-binary"): Path {
    val header = ByteArray(120).also { "PBLAPP".toByteArray().copyInto(it) }
    ByteBuffer.wrap(header, 104, 16).putLong(headerId.toLongs { high, _ -> high }).putLong(headerId.toLongs { _, low -> low })
    val manifest = """{"application":{"name":"pebble-app.bin","size":120,"crc":null,"timestamp":null},"resources":null,""" +
        """"debug":null,"generatedAt":null,"generatedBy":null,"manifestVersion":null,"type":null}"""
    val file = File(context.cacheDir, "$name.pbw")
    ZipOutputStream(file.outputStream()).use { zip ->
        mapOf(
            "appinfo.json" to """{"uuid":"$id","shortName":"Binary Test","versionLabel":"1.0","resources":{"media":[]}}""".toByteArray(),
            "chalk/manifest.json" to manifest.toByteArray(),
            "chalk/pebble-app.bin" to header,
        ).forEach { (name, bytes) ->
            zip.putNextEntry(ZipEntry(name))
            zip.write(bytes)
            zip.closeEntry()
        }
    }
    return Path(file.path)
}
