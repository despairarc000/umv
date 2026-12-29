package com.umv.app.download

import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.CRC32

/** Cheap, bounded container checks precede any platform decoder; avoid full-size decoded bitmaps. */
internal object PhotoFile {
    data class Size(val width: Int, val height: Int)
    private fun invalid(): Nothing = throw PhotoProblem(false, "Malformed or unsupported photo")
    private fun size(w: Int, h: Int) = Size(w, h).also {
        if (w !in 1..8192 || h !in 1..8192 || w.toLong() * h > 32_000_000L) invalid()
    }
    fun inspect(file: File, mime: String): Size {
        if (file.length() !in 1..PublicPhotoPolicy.MAX_BYTES) invalid()
        try {
            return when (mime) { "image/png" -> png(file); "image/jpeg" -> jpeg(file); else -> invalid() }
        } catch (_: EOFException) { invalid() }
    }

    private fun png(file: File): Size = DataInputStream(file.inputStream().buffered()).use { input ->
        if (input.readLong() != 0x89504e470d0a1a0aUL.toLong()) invalid()
        var dimensions: Size? = null
        var hasData = false
        val buf = ByteArray(8192)
        // Reject APNG and trailing/ancillary payloads after IEND. CRC checks also catch truncation.
        repeat(4096) { index ->
            val length = input.readInt()
            if (length !in 0..PublicPhotoPolicy.MAX_BYTES.toInt()) invalid()
            val type = ByteArray(4).also { input.readFully(it) }
            val name = type.toString(Charsets.US_ASCII)
            if (index == 0 && name != "IHDR" || name in setOf("acTL", "fcTL", "fdAT")) invalid()
            val crc = CRC32().apply { update(type) }
            when (name) {
                "IHDR" -> {
                    if (index != 0 || length != 13) invalid()
                    input.readFully(buf, 0, 13); crc.update(buf, 0, 13)
                    fun u32(i: Int): Int = (0..3).fold(0) { acc, j -> (acc shl 8) or (buf[i + j].toInt() and 255) }
                    dimensions = size(u32(0), u32(4))
                    if (buf[10] != 0.toByte() || buf[11] != 0.toByte() || buf[12].toInt() !in 0..1) invalid()
                }
                else -> {
                    if (name == "IEND" && length != 0) invalid()
                    var left = length
                    while (left > 0) {
                        val n = minOf(left, buf.size)
                        input.readFully(buf, 0, n); crc.update(buf, 0, n); left -= n
                    }
                    if (name == "IDAT" && length > 0) hasData = true
                }
            }
            if (input.readInt().toLong() and 0xffffffffL != crc.value) invalid()
            if (name == "IEND") {
                if (!hasData || input.read() != -1) invalid()
                return@use dimensions ?: invalid()
            }
        }
        invalid()
    }

    private fun jpeg(file: File): Size = RandomAccessFile(file, "r").use { f ->
        if (f.length() < 12L || f.readUnsignedShort() != 0xffd8) invalid()
        f.seek(f.length() - 2)
        if (f.readUnsignedShort() != 0xffd9) invalid()
        f.seek(2)
        var dims: Size? = null
        repeat(2048) {
            if (f.readUnsignedByte() != 0xff) invalid()
            var code = f.readUnsignedByte()
            // Cap runs of fill bytes as well as the number of segments.
            var fills = 0
            while (code == 0xff) { if (++fills > 64) invalid(); code = f.readUnsignedByte() }
            if (code == 0 || code == 0xd8 || code == 0xd9 || code in 0xd0..0xd7 || code == 1) invalid()
            val length = f.readUnsignedShort()
            val end = f.filePointer + length - 2
            if (length < 2 || end > f.length() - 2) invalid()
            when (code) {
                0xc0, 0xc1, 0xc2 -> {
                    if (dims != null || length < 11 || f.readUnsignedByte() != 8) invalid()
                    val h = f.readUnsignedShort()
                    val w = f.readUnsignedShort()
                    dims = size(w, h)
                }
                0xda -> {
                    if (length < 8 || end >= f.length() - 2) invalid()
                    return@use dims ?: invalid()
                }
            }
            f.seek(end)
        }
        invalid()
    }
}
