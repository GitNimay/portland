package app.portland.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class FfmpegPackTest {
    /** Fails after a yt-dlp library update: put the new file's size and hash in [FfmpegPack]. */
    @Test
    fun `the app expects exactly the ffmpeg file that CI publishes`() {
        val pack = File(System.getProperty("ffmpeg.pack")!!)
        assertEquals(FfmpegPack.SHA256, sha256Hex(pack))
        assertEquals(FfmpegPack.BYTES, pack.length())
    }
}
