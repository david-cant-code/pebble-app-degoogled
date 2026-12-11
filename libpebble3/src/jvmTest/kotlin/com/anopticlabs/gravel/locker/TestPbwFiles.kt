package com.anopticlabs.gravel.locker

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.uuid.Uuid

/** A zip archive of [entries]. */
fun zipBytes(entries: Map<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { out ->
    ZipOutputStream(out).use { zip ->
        entries.forEach { (name, bytes) ->
            zip.putNextEntry(ZipEntry(name))
            zip.write(bytes)
            zip.closeEntry()
        }
    }
}.toByteArray()

fun appInfo(id: Uuid) = """{"uuid":"$id","shortName":"A","versionLabel":"1.0","resources":{"media":[]}}"""
