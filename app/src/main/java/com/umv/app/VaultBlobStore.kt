package com.umv.app

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

internal class VaultSizeLimitException : IOException("File exceeds import limit")

/** Private, content-addressed byte storage. A DB row is a separate, recoverable step. */
internal class VaultBlobStore(
    directory: File,
    private val maxBytes: Long = 512L * 1024L * 1024L
) {
    private val root = directory.canonicalFile
    private val digestPattern = Regex("[0-9a-f]{64}")
    data class Staged(val temp: File, val digest: String, val bytes: Long)
    data class Inventory(val untrackedBlobs: Int, val abandonedParts: Int, val retainedBytes: Long)

    private fun ensureRoot() {
        if (!root.isDirectory && !root.mkdirs()) throw IOException("Cannot create vault storage")
    }

    fun stage(input: InputStream, checkCancelled: () -> Unit = {}): Staged =
        stageAtMost(input, maxBytes, checkCancelled)

    fun stageAtMost(input: InputStream, limit: Long, checkCancelled: () -> Unit = {}): Staged {
        require(limit in 1..maxBytes)
        ensureRoot()
        val temp = File.createTempFile("import-", ".part", root)
        try {
            val hash = MessageDigest.getInstance("SHA-256")
            val total = temp.outputStream().use { output ->
                val count = transfer(input, output, hash, limit, checkCancelled)
                require(count > 0) { "Empty file" }
                output.fd.sync()
                count
            }
            checkCancelled()
            return Staged(temp, hex(hash.digest()), total)
        } catch (failure: Throwable) {
            // Only this operation's private, uncommitted file can be removed here.
            temp.delete()
            throw failure
        }
    }

    /** Accept only exact, digest-named entries in our private folder, never arbitrary database paths. */
    fun resolve(path: String): File? {
        val supplied = File(path)
        if (!digestPattern.matches(supplied.name)) return null
        val expected = File(root, supplied.name)
        if (!supplied.isAbsolute && path != supplied.name) return null
        return try {
            // Android storage aliases such as /data/data and /data/user/0 may both be valid.
            if (supplied.isAbsolute && (supplied.parentFile?.canonicalFile != root || supplied.canonicalFile != expected)) null
            else expected.takeIf { it.canonicalFile == expected }
        } catch (_: IOException) { null }
    }

    fun available(path: String, expectedBytes: Long?): File? = resolve(path)?.takeIf {
        it.isFile && it.canRead() && it.length() > 0 && (expectedBytes == null || it.length() == expectedBytes)
    }

    fun valid(file: File, digest: String, expectedBytes: Long? = null, checkCancelled: () -> Unit = {}): Boolean {
        val safe = available(file.absolutePath, expectedBytes) ?: return false
        return try {
            val hash = MessageDigest.getInstance("SHA-256")
            val count = safe.inputStream().use { transfer(it, null, hash, maxBytes, checkCancelled) }
            count > 0 && hex(hash.digest()) == digest
        } catch (_: IOException) {
            false
        }
    }

    /** Call under the store's process-wide import lock. A retry may reuse a verified orphan. */
    fun finalize(staged: Staged, checkCancelled: () -> Unit = {}): File {
        val destination = resolve(staged.digest) ?: throw IOException("Unsafe vault destination")
        if (valid(destination, staged.digest, staged.bytes, checkCancelled)) return destination
        checkCancelled()
        // Same-directory rename on Android. Never remove the existing destination first:
        // a failing rename must leave a prior blob (even a damaged one) untouched.
        if (!staged.temp.renameTo(destination)) throw IOException("Cannot finalize saved file")
        return destination
    }

    fun discard(staged: Staged) {
        staged.temp.delete()
    }

    fun export(file: File, expectedBytes: Long?, output: OutputStream): Long {
        if (!valid(file, file.name, expectedBytes)) throw IOException("Local copy is missing or damaged")
        return file.inputStream().use { transfer(it, output, null, maxBytes, {}) }
    }

    /** Read-only cleanup inventory. A killed process may leave recoverable bytes: keep them. */
    fun inventory(referenced: Set<String>): Inventory {
        var orphans = 0
        var parts = 0
        var bytes = 0L
        for (entry in root.listFiles().orEmpty()) {
            if (resolveEntry(entry) == null || !entry.isFile) continue
            when {
                entry.name.startsWith("import-") && entry.name.endsWith(".part") -> parts++
                digestPattern.matches(entry.name) && entry.name !in referenced -> orphans++
                else -> continue
            }
            bytes += entry.length()
        }
        return Inventory(orphans, parts, bytes)
    }

    private fun resolveEntry(file: File): File? = try {
        file.takeIf { it.canonicalFile == it }
    } catch (_: IOException) { null }

    private fun transfer(
        input: InputStream, output: OutputStream?, hash: MessageDigest?, limit: Long,
        checkCancelled: () -> Unit
    ): Long {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            checkCancelled()
            val n = input.read(buffer)
            if (n < 0) break
            if (n == 0) {
                // Defensive handling of streams that incorrectly return zero on bulk reads.
                val single = input.read()
                if (single < 0) break
                if (total >= limit) throw VaultSizeLimitException()
                total++
                hash?.update(single.toByte())
                output?.write(single)
                continue
            }
            if (n > limit - total) throw VaultSizeLimitException()
            total += n.toLong()
            hash?.update(buffer, 0, n)
            output?.write(buffer, 0, n)
        }
        return total
    }

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it.toInt() and 255) }
}
