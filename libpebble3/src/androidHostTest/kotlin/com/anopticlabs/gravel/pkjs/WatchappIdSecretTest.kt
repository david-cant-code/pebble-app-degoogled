package com.anopticlabs.gravel.pkjs

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WatchappIdSecretTest {
    private val dir: File = Files.createTempDirectory("watchapp-id-secret-test").toFile()
    private val file = File(dir, "secret")

    @AfterTest
    fun cleanUp() {
        dir.deleteRecursively()
    }

    @Test
    fun theFirstUseStoresA32ByteSecret() {
        val new = WatchappIdSecret(file)
        val secret = new.bytes()

        assertEquals(32, secret.size)
        assertContentEquals(secret, file.readBytes())
        assertEquals(listOf("secret"), dir.list()!!.toList())
        assertTrue(new.isStored())
    }

    @Test
    fun aLaterProcessReadsTheStoredSecret() {
        val first = WatchappIdSecret(file).bytes()

        assertContentEquals(first, WatchappIdSecret(file).bytes())
        assertTrue(WatchappIdSecret(file).isStored())
    }

    @Test
    fun twoInstallsGetDifferentSecrets() {
        val other = File(dir, "other")

        assertFalse(WatchappIdSecret(file).bytes().contentEquals(WatchappIdSecret(other).bytes()))
    }

    @Test
    fun aFileOfTheWrongLengthOrAllZerosIsReplaced() {
        listOf(ByteArray(0), ByteArray(31) { 1 }, ByteArray(33) { 1 }, ByteArray(32)).forEach { damaged ->
            file.writeBytes(damaged)

            val new = WatchappIdSecret(file)
            assertTrue(new.isStored())
            val secret = new.bytes()

            assertEquals(32, secret.size)
            assertFalse(secret.contentEquals(damaged), "kept a damaged file of ${damaged.size} bytes")
            assertContentEquals(secret, file.readBytes())
        }
    }

    @Test
    fun aFileThatCannotBeReadIsLeftAlone() {
        val good = WatchappIdSecret(file).bytes()
        val unreadable = WatchappIdSecret(file, SecureRandom()::nextBytes) { throw IOException("read failed") }

        val used = unreadable.bytes()

        assertEquals(32, used.size)
        assertFalse(used.contentEquals(good))
        assertContentEquals(used, unreadable.bytes())
        assertFalse(unreadable.isStored())
        assertContentEquals(good, file.readBytes())
        assertContentEquals(good, WatchappIdSecret(file).bytes())
    }

    @Test
    fun aSecretThatCannotBeStoredStillServesTheProcess() {
        // The parent is a regular file, so nothing can be written under it.
        val unwritable = File(File(dir, "not-a-directory").apply { writeText("x") }, "secret")
        val secret = WatchappIdSecret(unwritable)

        val first = secret.bytes()

        assertEquals(32, first.size)
        assertFalse(first.all { it == 0.toByte() })
        assertContentEquals(first, secret.bytes())
        assertFalse(secret.isStored())
    }

    @Test
    fun aRenewedSecretIsANewOneAndStored() {
        val secret = WatchappIdSecret(file)
        val before = secret.bytes()

        assertTrue(secret.renew())

        assertFalse(secret.bytes().contentEquals(before))
        assertContentEquals(secret.bytes(), WatchappIdSecret(file).bytes())
    }

    @Test
    fun aRenewalThatCannotBeStoredKeepsTheSecret() {
        val secret = WatchappIdSecret(file)
        val before = secret.bytes()
        // The staged file's name is taken by a directory.
        assertTrue(File(dir, "secret.new").mkdir())

        assertFalse(secret.renew())

        assertContentEquals(before, secret.bytes())
        assertContentEquals(before, WatchappIdSecret(file).bytes())
    }

    @Test
    fun twoFirstCallsAtOnceMakeOneSecret() {
        val made = AtomicInteger()
        val bothMaking = CountDownLatch(2)
        // Holds the first maker until a second arrives, which only happens when both are let in.
        val fillRandom = { bytes: ByteArray ->
            bytes.fill(made.incrementAndGet().toByte())
            bothMaking.countDown()
            bothMaking.await(300, TimeUnit.MILLISECONDS)
            Unit
        }
        val secret = WatchappIdSecret(file, fillRandom, File::readBytes)
        val seen = arrayOfNulls<ByteArray>(2)

        (0..1).map { i -> thread { seen[i] = secret.bytes() } }.forEach { it.join() }

        assertEquals(1, made.get())
        assertContentEquals(seen[0], seen[1])
    }
}
