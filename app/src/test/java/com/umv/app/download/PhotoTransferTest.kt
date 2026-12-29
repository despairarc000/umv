package com.umv.app.download

import com.umv.app.VaultBlobStore
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.BufferedSource
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream

/** Synthetic fixtures and in-process responses only; no external publisher is contacted. */
class PhotoTransferTest {
    private val feed = "https://press.example/news.xml"
    private val image = "https://press.example/edition/photo.png"
    private val sig = byteArrayOf(-119,80,78,71,13,10,26,10)
    private fun png(width: Int = 1, height: Int = 1, apng: Boolean = false): ByteArray {
        val bytes = ByteArrayOutputStream(); val out = DataOutputStream(bytes)
        out.write(sig)
        fun chunk(name: String, data: ByteArray) {
            val type = name.toByteArray(Charsets.US_ASCII)
            out.writeInt(data.size); out.write(type); out.write(data)
            out.writeInt(CRC32().apply { update(type); update(data) }.value.toInt())
        }
        val hdr = ByteArrayOutputStream()
        DataOutputStream(hdr).apply { writeInt(width); writeInt(height); write(byteArrayOf(8,2,0,0,0)) }
        chunk("IHDR", hdr.toByteArray())
        if (apng) chunk("acTL", ByteArray(8))
        val pixels = ByteArrayOutputStream()
        DeflaterOutputStream(pixels).use { it.write(byteArrayOf(0,11,22,33)) }
        chunk("IDAT", pixels.toByteArray()); chunk("IEND", byteArrayOf())
        return bytes.toByteArray()
    }
    private fun engine(body: ResponseBody, code: Int = 200, header: Pair<String, String>? = null,
                       seen: () -> Unit = {}) = OkHttpClient.Builder().addInterceptor { chain ->
        seen()
        val req = chain.request()
        assertEquals("identity", req.header("Accept-Encoding"))
        assertNull(req.header("Cookie")); assertNull(req.header("Authorization")); assertNull(req.header("Referer"))
        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(code).message("fixture").body(body)
            .apply { header?.let { header(it.first, it.second) } }.build()
    }.build()
    private fun engine(data: ByteArray, type: String = "image/png", code: Int = 200,
                       header: Pair<String, String>? = null) = engine(data.toResponseBody(type.toMediaType()), code, header)
    private fun fetch(engine: OkHttpClient, meter: PhotoMeter = PhotoMeter(1024)): ByteArray =
        PhotoTransfer.fetch(feed, image, "image/png", meter, {}, engine) { stream, _ -> stream.readBytes() }
    private fun refused(retry: Boolean = false, op: () -> Unit) {
        val failure = assertThrows(PhotoProblem::class.java) { op() }
        assertEquals(failure.message, retry, failure.retry)
    }
    @Test fun acceptsOnlyExactPublicOriginAndSourceType() {
        assertNotNull(PublicPhotoPolicy.target(feed, image))
        assertNotNull(PublicPhotoPolicy.target(feed, "https://PRESS.example:443/Photo"))
        val bad = listOf("http://press.example/p", "https://child.press.example/p", "https://press.example.evil.test/p",
            "https://press.example:444/p", "https://me@press.example/p", "https://press.example/p#x",
            "https://press.example/p?unknown=key", "https://press.example/private/p",
            "https://press.example/p;session=abc", "https://press.example/%74oken/123", "file:///photo.png")
        for (it in bad) assertNull(it, PublicPhotoPolicy.target(feed, it))
        for (host in listOf("www.instagram.com","scontent.facebook.com","youtube.com","i.fbcdn.net",
            "169.254.2.3","127.0.0.1","x.local","localhost"))
            assertNull(host, PublicPhotoPolicy.target("https://$host/feed","https://$host/p"))
        assertNull(PublicPhotoPolicy.target("https://press.example/rss?access_token=private", image))
        for (type in listOf("video/mp4","image/svg+xml","text/html","image/gif","audio/mpeg")) assertNull(PublicPhotoPolicy.mime(type))
        assertFalse(PublicPhotoPolicy.opaqueKey("https://press.example/private?secret=x"))
    }
    @Test fun socketDnsRejectsTheEntireMixedOrLocalAnswer() {
        fun ip(vararg bytes: Int) = java.net.InetAddress.getByAddress(bytes.map(Int::toByte).toByteArray())
        val public=ip(93,184,216,34)
        assertEquals(listOf(public),PhotoTransfer.verifiedDns { listOf(public) }.lookup("press.example"))
        for (bad in listOf(ip(127,0,0,1), ip(169,254,169,254), ip(10,0,0,1), ip(100,64,0,1))) {
            assertThrows(java.net.UnknownHostException::class.java) {
                PhotoTransfer.verifiedDns { listOf(public,bad) }.lookup("press.example")
            }
        }
        assertThrows(java.net.UnknownHostException::class.java) {
            PhotoTransfer.verifiedDns { emptyList() }.lookup("press.example")
        }
    }
    @Test fun urlAndConsentRejectedBeforeRequest() {
        var calls = 0
        val http = engine(png().toResponseBody("image/png".toMediaType())) { calls++ }
        refused { PhotoTransfer.fetch(feed, "https://cdn.example/p", "image/png", PhotoMeter(100), {}, http) { _,_ -> } }
        assertThrows(CancellationException::class.java) {
            PhotoTransfer.fetch(feed, image, "image/png", PhotoMeter(100), { throw CancellationException() }, http) { _,_ -> }
        }
        assertEquals(0, calls)
    }
    @Test fun exactContentIsStagedWithDigestAndNoDuplicateCopiesOfBytes() {
        val dir=java.nio.file.Files.createTempDirectory("umv-photo-test").toFile()
        try {
            val photo = png()
            val meter = PhotoMeter(photo.size.toLong())
            val blobs = VaultBlobStore(dir)
            val staged = PhotoTransfer.fetch(feed, image, "image/png", meter, {}, engine(photo)) { input,_ -> blobs.stage(input) }
            assertEquals(photo.size.toLong(), meter.bytes)
            assertEquals(PhotoFile.Size(1,1), PhotoFile.inspect(staged.temp, "image/png"))
            val first = blobs.finalize(staged); blobs.discard(staged)
            val second = blobs.stage(photo.inputStream()); assertEquals(first, blobs.finalize(second)); blobs.discard(second)
            assertArrayEquals(photo, first.readBytes()); assertEquals(1, dir.listFiles()?.size)
        } finally { dir.deleteRecursively() }
    }
    @Test fun rejectsRedirectsIncompleteTypesAuthRangesAndNonidentityEncoding() {
        for (http in listOf(engine(png(),code=302,header="Location" to image),engine(png(),code=403),
            engine(png(),"text/html"),engine(png(),"image/jpeg"),engine(png(),code=206),
            engine(png(),header="Content-Encoding" to "gzip"),engine(png(),header="Content-Range" to "bytes 0-9/30")))
            refused { fetch(http) }
        refused(true) { fetch(engine(png(),code=429)) }
        refused(true) { fetch(engine(png(),code=503)) }
        val meter = PhotoMeter(1024)
        refused { fetch(engine("<html>not an image</html>".toByteArray()),meter) }
        assertEquals(1, meter.bytes)
    }
    private fun wireBody(n: Long, data: ByteArray) = object : ResponseBody() {
        override fun contentType() = "image/png".toMediaType()
        override fun contentLength() = n
        override fun source(): BufferedSource = Buffer().write(data)
    }
    @Test fun boundedReadingKnownUnknownTruncatedAndBudget() {
        val bytes = png()
        val huge = PhotoMeter(PublicPhotoPolicy.MAX_BYTES)
        refused { fetch(engine(wireBody(PublicPhotoPolicy.MAX_BYTES+1,byteArrayOf())), huge) }
        assertEquals(0, huge.bytes)
        val small = PhotoMeter(20)
        refused(true) { fetch(engine(bytes), small) }; assertEquals(0, small.bytes)
        refused(true) { fetch(engine(wireBody(-1L,bytes)), small) }; assertEquals(20, small.bytes)
        val meter = PhotoMeter(1000)
        refused(true) { fetch(engine(wireBody(500,bytes)), meter) }; assertEquals(bytes.size.toLong(), meter.bytes)
        assertArrayEquals(bytes, fetch(engine(wireBody(-1L,bytes))))
    }
    @Test fun invalidCrcDimensionsAnimationTruncationAndTrailingBytesNeverPass() {
        val valid = png()
        val dir = java.nio.file.Files.createTempDirectory("umv-sig-test").toFile()
        try {
            val f=File(dir,"photo")
            for (b in listOf(png(0),png(9000),png(8192,8192),png(apng=true),
                valid.copyOf(valid.size-1),valid+byteArrayOf(1,2),valid.clone().apply { this[size-3]=0 }))
                refused { f.writeBytes(b); PhotoFile.inspect(f,"image/png") }
            // Synthetically assembled JPEG with a 1x1 frame, a scan and a terminal EOI marker.
            val jpeg = intArrayOf(255,216,255,192,0,11,8,0,1,0,1,1,1,17,0,255,218,0,8,1,1,0,0,63,0,0,255,217).map(Int::toByte).toByteArray()
            f.writeBytes(jpeg); assertEquals(PhotoFile.Size(1,1), PhotoFile.inspect(f,"image/jpeg"))
            val wire = PhotoTransfer.fetch(feed,image,"image/jpeg",PhotoMeter(1024),{},engine(jpeg,"image/jpeg")) { s,_ -> s.readBytes() }
            assertArrayEquals(jpeg,wire)
            for (b in listOf(jpeg.copyOf(jpeg.size-2),jpeg+byteArrayOf(0),jpeg.clone().apply {this[7]=100;this[8]=0},
                byteArrayOf(-1,-40,-1,-39))) refused { f.writeBytes(b); PhotoFile.inspect(f,"image/jpeg") }
        } finally { dir.deleteRecursively() }
    }
    @Test fun revokedStreamDeletesOnlyItsUncommittedPart() {
        val dir=java.nio.file.Files.createTempDirectory("umv-photo-abort").toFile()
        try {
            val blobs=VaultBlobStore(dir)
            val meter=PhotoMeter(1000); val keep=File(dir,"keep").apply { writeText("unchanged") }
            assertThrows(IOException::class.java) {
                PhotoTransfer.fetch(feed,image,"image/png",meter,{ if(meter.bytes>8) throw IOException("stopped") },engine(png())) {
                    s,_ -> blobs.stage(s)
                }
            }
            assertEquals(listOf(keep),dir.listFiles()?.toList())
        } finally { dir.deleteRecursively() }
    }
}
