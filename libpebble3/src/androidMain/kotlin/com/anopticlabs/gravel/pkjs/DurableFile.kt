package com.anopticlabs.gravel.pkjs

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption

/** Replaces [file] with [content] in one step and returns once that is on the disk. */
@Throws(IOException::class)
internal fun writeDurably(file: File, content: ByteArray) {
    val staged = File(file.parentFile, "${file.name}.new")
    FileOutputStream(staged).use { out ->
        out.write(content)
        out.fd.sync()
    }
    if (!staged.renameTo(file)) throw IOException("the new file could not be moved into place")
    // The rename is on the disk once the directory is synced (Linux man-pages, fsync(2)).
    FileChannel.open(file.parentFile!!.toPath(), StandardOpenOption.READ).use { it.force(true) }
}
