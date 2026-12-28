package com.umv.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VaultBlobStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val sample = "synthetic local media fixture".toByteArray()
    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun write(store: VaultBlobStore, bytes: ByteArray): File {
        val stage = store.stage(ByteArrayInputStream(bytes))
        return try { store.finalize(stage) } finally { store.discard(stage) }
    }

    @Test fun duplicateBytesAndExportAreIdentical() {
        val root = tmp.newFolder()
        val store = VaultBlobStore(root)
        val first = write(store, sample)
        val second = write(store, sample)
        assertEquals(sha(sample), first.name)
        assertEquals(first, second)
        assertEquals(1, root.listFiles()!!.size)
        val export = ByteArrayOutputStream()
        assertEquals(sample.size.toLong(), store.export(second, sample.size.toLong(), export))
        assertArrayEquals(sample, export.toByteArray())
    }

    @Test fun missingAndEqualSizeDamageAreRepaired() {
        val store = VaultBlobStore(tmp.newFolder())
        val first = write(store, sample)
        first.writeBytes(ByteArray(sample.size))
        assertFalse(store.valid(first, first.name, sample.size.toLong()))
        val repaired = write(store, sample)
        assertArrayEquals(sample, repaired.readBytes())
        assertTrue(store.valid(repaired, repaired.name))
        assertTrue(repaired.delete()) // synthetic fixture, not an app user's storage
        assertNull(store.available(repaired.absolutePath, sample.size.toLong()))
        assertArrayEquals(sample, write(store, sample).readBytes())
    }

    @Test fun truncatedBlobIsNotAvailable() {
        val store = VaultBlobStore(tmp.newFolder())
        val local = write(store, sample)
        local.writeBytes(byteArrayOf(1))
        assertNull(store.available(local.absolutePath, sample.size.toLong()))
        assertNotNull(store.available(local.absolutePath, null)) // legacy v1 has unknown size
        assertFalse(store.valid(local, local.name))
    }

    @Test fun limitAndEmptyRejectedWithoutTemporaryFiles() {
        val root = tmp.newFolder()
        val store = VaultBlobStore(root, maxBytes = 4)
        assertThrows(VaultSizeLimitException::class.java) { store.stage(ByteArrayInputStream(ByteArray(5))) }
        assertThrows(IllegalArgumentException::class.java) { store.stage(ByteArrayInputStream(byteArrayOf())) }
        assertEquals(0, root.listFiles()!!.size)
        assertArrayEquals(ByteArray(4), write(store, ByteArray(4)).readBytes())
    }

    @Test fun cancellationFailureRetainsOtherMediaAndDiscardsOwnPartial() {
        val root = tmp.newFolder()
        val store = VaultBlobStore(root)
        val committed = write(store, sample)
        var calls = 0
        assertThrows(CancellationException::class.java) {
            store.stage(ByteArrayInputStream(ByteArray(100000))) {
                if (++calls == 2) throw CancellationException()
            }
        }
        assertEquals(listOf(committed.name), root.list()!!.toList())
        assertArrayEquals(sample, committed.readBytes())
    }

    @Test fun readFailureDiscardsOnlyCurrentPartial() {
        val root = tmp.newFolder()
        val store = VaultBlobStore(root)
        val committed = write(store, sample)
        val broken = object : InputStream() {
            override fun read(): Int = throw IOException("fixture failure")
        }
        assertThrows(IOException::class.java) { store.stage(broken) }
        assertEquals(listOf(committed.name), root.list()!!.toList())
    }

    @Test fun interruptedPublicationIsRetainedAndReusable() {
        val root = tmp.newFolder()
        val store = VaultBlobStore(root)
        val orphan = write(store, sample) // model process loss after file publication, before DB row insertion
        val part = File(root, "import-fixture.part").apply { writeBytes(byteArrayOf(7)) }
        val health = VaultBlobStore(root).inventory(emptySet())
        assertEquals(1, health.untrackedBlobs)
        assertEquals(1, health.abandonedParts)
        assertEquals(sample.size.toLong() + 1L, health.retainedBytes)
        assertEquals(orphan, write(store, sample))
        assertEquals(0, store.inventory(setOf(orphan.name)).untrackedBlobs)
        assertTrue(orphan.isFile)
        assertTrue(part.isFile) // never delete a potentially recoverable file indiscriminately
    }

    @Test fun externalPathsAndSymlinksCannotBecomeVaultBlobs() {
        val root = tmp.newFolder()
        val external = tmp.newFolder()
        val data = File(external, sha(sample)).apply { writeBytes(sample) }
        val store = VaultBlobStore(root)
        assertNull(store.resolve(data.absolutePath))
        assertNull(store.resolve("../${external.name}/${data.name}"))
        Files.createSymbolicLink(File(root, data.name).toPath(), data.toPath())
        assertNull(store.resolve(data.name))
        val stage = store.stage(ByteArrayInputStream(sample))
        try {
            assertThrows(IOException::class.java) { store.finalize(stage) }
        } finally { store.discard(stage) }
        assertArrayEquals(sample, data.readBytes())
    }

    @Test fun damagedContentNeverExportsAsAValidCopy() {
        val store = VaultBlobStore(tmp.newFolder())
        val file = write(store, sample)
        file.writeBytes(ByteArray(sample.size))
        val sink = ByteArrayOutputStream()
        assertThrows(IOException::class.java) { store.export(file, sample.size.toLong(), sink) }
        assertEquals(0, sink.size())
    }
}
