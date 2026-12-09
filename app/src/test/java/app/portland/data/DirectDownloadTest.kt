package app.portland.data

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

/** The single item of a post goes straight to its file; anything that is not media falls back to the page. */
class DirectDownloadTest {
    @get:Rule val tmp = TemporaryFolder()

    private val png = ByteArray(40_000) { (it * 7).toByte() }

    @Test
    fun `an image is saved as it is served`() = MockWebServer().use { cdn ->
        cdn.start()
        cdn.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "image/png").body(Buffer().write(png)).build())
        val got = runBlocking { Links.directOrNull(cdn.url("/media/a.png").toString(), tmp.newFolder("post")) }
        assertNotNull(got)
        assertEquals("image/png", got!!.mime)
        assertArrayEquals(png, got.file.readBytes())
    }

    @Test
    fun `a refused or expired media link gives null, so the page is tried`() = MockWebServer().use { cdn ->
        cdn.start()
        cdn.enqueue(MockResponse.Builder().code(403).build())
        assertNull(runBlocking { Links.directOrNull(cdn.url("/media/a.mp4").toString(), tmp.newFolder("post")) })
    }

    @Test
    fun `a page or playlist instead of media gives null and leaves no file behind`() = MockWebServer().use { cdn ->
        cdn.start()
        cdn.enqueue(MockResponse.Builder().code(200).addHeader("Content-Type", "text/html").body("<html></html>").build())
        val dir = tmp.newFolder("post")
        assertNull(runBlocking { Links.directOrNull(cdn.url("/pin/1").toString(), dir) })
        assertEquals(0, dir.listFiles()!!.size)
    }

    @Test
    fun `a server error is retried, not mistaken for missing media`() {
        MockWebServer().use { cdn ->
            cdn.start()
            cdn.enqueue(MockResponse.Builder().code(503).build())
            assertThrows(IOException::class.java) {
                runBlocking { Links.directOrNull(cdn.url("/media/a.jpg").toString(), tmp.newFolder("post")) }
            }
        }
    }
}
