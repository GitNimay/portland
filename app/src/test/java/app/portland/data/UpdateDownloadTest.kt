package app.portland.data

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okio.Buffer
import okhttp3.OkHttpClient
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** The self-update download: resumes where it stopped and only ever keeps a file whose hash matches. */
class UpdateDownloadTest {
    @get:Rule val tmp = TemporaryFolder()

    private val apk = ByteArray(300_000) { (it * 31).toByte() }
    private val http = OkHttpClient()

    private fun release(url: String, bytes: ByteArray = apk) = Release(192, "1.0.192", url, sha256Hex(bytes))
    private fun downloadResumable(http: OkHttpClient, r: Release, into: File) = downloadResumable(http, r.apk, r.sha256, into)
    private fun body(bytes: ByteArray) = Buffer().write(bytes)
    private fun target() = File(tmp.root, "portland.apk")
    private fun part() = File(tmp.root, "portland.apk.part")

    @Test
    fun `a fresh download lands whole under its final name`() = MockWebServer().use { gh ->
        gh.start()
        gh.enqueue(MockResponse.Builder().code(200).body(body(apk)).build())
        downloadResumable(http, release(gh.url("/a.apk").toString()), target())
        assertArrayEquals(apk, target().readBytes())
        assertFalse(part().exists())
        assertNull("nothing to resume", gh.takeRequest().headers["Range"])
    }

    @Test
    fun `an interrupted download resumes from where it stopped`() = MockWebServer().use { gh ->
        gh.start()
        val have = 120_000
        part().writeBytes(apk.copyOfRange(0, have))
        gh.enqueue(MockResponse.Builder().code(206).body(body(apk.copyOfRange(have, apk.size))).build())
        downloadResumable(http, release(gh.url("/a.apk").toString()), target())
        assertEquals("bytes=$have-", gh.takeRequest().headers["Range"])
        assertArrayEquals(apk, target().readBytes())
    }

    @Test
    fun `a server that ignores the range starts the file over`() = MockWebServer().use { gh ->
        gh.start()
        part().writeBytes(ByteArray(5_000) { 7 })
        gh.enqueue(MockResponse.Builder().code(200).body(body(apk)).build())
        downloadResumable(http, release(gh.url("/a.apk").toString()), target())
        assertArrayEquals(apk, target().readBytes())
    }

    @Test
    fun `a part that is already whole only needs its hash checked`() = MockWebServer().use { gh ->
        gh.start()
        part().writeBytes(apk)
        gh.enqueue(MockResponse.Builder().code(416).build())
        downloadResumable(http, release(gh.url("/a.apk").toString()), target())
        assertArrayEquals(apk, target().readBytes())
    }

    @Test
    fun `a download that does not match the checksum is thrown away`() = MockWebServer().use { gh ->
        gh.start()
        gh.enqueue(MockResponse.Builder().code(200).body(body(apk)).build())
        try {
            downloadResumable(http, release(gh.url("/a.apk").toString(), bytes = byteArrayOf(1, 2, 3)), target())
            fail("expected a checksum mismatch")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("checksum"))
        }
        assertFalse(target().exists())
        assertFalse("the next try starts clean", part().exists())
    }

    @Test
    fun `a build already downloaded is not fetched again`() = MockWebServer().use { gh ->
        gh.start()
        target().writeBytes(apk)
        downloadResumable(http, release(gh.url("/a.apk").toString()), target())
        assertEquals(0, gh.requestCount)
    }

    @Test
    fun `a server error keeps what was downloaded for next time`() = MockWebServer().use { gh ->
        gh.start()
        part().writeBytes(apk.copyOfRange(0, 1_000))
        gh.enqueue(MockResponse.Builder().code(503).build())
        try {
            downloadResumable(http, release(gh.url("/a.apk").toString()), target())
            fail("expected a 503")
        } catch (e: IOException) {
            assertEquals("download 503", e.message)
        }
        assertEquals(1_000L, part().length())
    }

    @Test
    fun `only a higher version code is an update`() {
        val r = release("https://example.com/a.apk")
        assertTrue(UpdatePolicy.isNewer(r, 191))
        assertFalse(UpdatePolicy.isNewer(r, 192))
        assertFalse(UpdatePolicy.isNewer(r, 300))
    }

    @Test
    fun `a downloaded release is remembered across restarts`() {
        val r = Release(192, "1.0.192", "https://github.com/GitNimay/portland/releases/download/v1.0.192/app-release.apk", "ab".repeat(32))
        assertEquals(r, Release.parse(r.toJson()))
    }
}
