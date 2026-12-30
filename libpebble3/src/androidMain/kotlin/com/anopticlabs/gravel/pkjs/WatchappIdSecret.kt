package com.anopticlabs.gravel.pkjs

import co.touchlab.kermit.Logger
import java.io.File
import java.io.IOException
import java.security.SecureRandom

/**
 * A random secret behind this install's watchapp IDs, kept in [file] and made on first use. A file that is missing,
 * not [SECRET_BYTES] long or all zeros is replaced, which changes the IDs made from it. A file that cannot be read is
 * left alone, and a new secret that may not be stored is still used; in both cases the secret may last only until the
 * process ends.
 */
class WatchappIdSecret internal constructor(
    private val file: File,
    private val fillRandom: (ByteArray) -> Unit,
    private val read: (File) -> ByteArray,
) {
    constructor(file: File) : this(file, SecureRandom()::nextBytes, File::readBytes)

    private var loaded: ByteArray? = null
    private var stored = false

    // Two first calls racing would otherwise each make a secret, and IDs from both would be handed out.
    @Synchronized
    fun bytes(): ByteArray = loaded ?: load().also { loaded = it }

    /** Whether a later process is sure to read the same secret. */
    @Synchronized
    fun isStored(): Boolean {
        bytes()
        return stored
    }

    /** Replaces the secret. Returns false when the new one may not be stored: [file] can then hold either. */
    @Synchronized
    fun renew(): Boolean {
        val new = fresh()
        if (!store(new)) return false
        loaded = new
        return true
    }

    private fun load(): ByteArray {
        if (!file.exists()) return fresh().also(::store)
        val saved = try {
            read(file)
        } catch (e: IOException) {
            logger.e { "Could not read the watchapp ID secret (${e::class.simpleName})" }
            return fresh()
        }
        if (saved.size != SECRET_BYTES || saved.all { it == 0.toByte() }) return fresh().also(::store)
        stored = true
        return saved
    }

    private fun fresh() = ByteArray(SECRET_BYTES).also(fillRandom)

    private fun store(secret: ByteArray): Boolean = try {
        writeDurably(file, secret)
        stored = true
        true
    } catch (e: IOException) {
        logger.e { "Could not store the watchapp ID secret (${e::class.simpleName})" }
        false
    }

    internal companion object {
        const val SECRET_BYTES = 32
        private val logger = Logger.withTag("WatchappIdSecret")
    }
}
