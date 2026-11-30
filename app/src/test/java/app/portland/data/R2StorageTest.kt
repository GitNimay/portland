package app.portland.data

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

/** The Settings → Storage counter: how many GB of pins the connected R2 bucket holds. */
class R2StorageTest {
    @Test
    fun `listing pages carry each object's size`() {
        val xml = """<ListBucketResult><IsTruncated>false</IsTruncated>
            <Contents><Key>media/a.jpg</Key><LastModified>2026-01-01T00:00:00.000Z</LastModified><Size>1500000000</Size></Contents>
            <Contents><Key>thumbs/a.webp</Key><Size> 2048 </Size><LastModified>2026-01-01T00:00:00.000Z</LastModified></Contents>
            <Contents><Key>media/odd.jpg</Key><Size>?</Size></Contents></ListBucketResult>"""
        assertEquals(listOf(1_500_000_000L, 2048L, 0L), parseList(xml).first.map { it.size })
    }

    @Test
    fun `stored bytes add up every object except the ones being deleted`() {
        val objects = listOf(
            R2Object("media/a.mp4", 0, 3_000_000_000),
            R2Object("thumbs/a.webp", 0, 40_000),
            R2Object("media/orphan.jpg", 0, 1_000_000),
        )
        assertEquals(3_001_040_000L, CloudPolicy.storedBytes(objects))
        assertEquals(3_000_040_000L, CloudPolicy.storedBytes(objects, gone = listOf("media/orphan.jpg")))
        assertEquals(0L, CloudPolicy.storedBytes(emptyList()))
    }

    @Test
    fun `storage always reads in gigabytes`() {
        val us = Locale.US
        assertEquals("0 GB", CloudPolicy.formatGb(0, us))
        assertEquals("< 0.01 GB", CloudPolicy.formatGb(3_000_000, us))
        assertEquals("0.01 GB", CloudPolicy.formatGb(5_000_000, us))
        assertEquals("0.42 GB", CloudPolicy.formatGb(420_000_000, us))
        assertEquals("9.99 GB", CloudPolicy.formatGb(9_990_000_000, us))
        assertEquals("12.5 GB", CloudPolicy.formatGb(12_500_000_000, us))
        assertEquals("250 GB", CloudPolicy.formatGb(250_000_000_000, us))
        assertEquals("1,25 GB", CloudPolicy.formatGb(1_250_000_000, Locale.GERMANY))
    }

    @Test
    fun `the count is unknown until connected and counted`() {
        assertNull(CloudState().storedBytes)
    }

    @Test
    fun `a paged bucket listing sums to the bucket's storage`() {
        MockWebServer().use { s3 ->
            s3.start()
            s3.enqueue(MockResponse.Builder().code(200).body(
                "<ListBucketResult><IsTruncated>true</IsTruncated><Contents><Key>media/a.jpg</Key>" +
                    "<LastModified>2026-01-01T00:00:00.000Z</LastModified><Size>700000000</Size></Contents>" +
                    "<NextContinuationToken>t2</NextContinuationToken></ListBucketResult>",
            ).build())
            s3.enqueue(MockResponse.Builder().code(200).body(
                "<ListBucketResult><IsTruncated>false</IsTruncated><Contents><Key>media/b.mp4</Key>" +
                    "<LastModified>2026-01-01T00:00:01.000Z</LastModified><Size>550000000</Size></Contents></ListBucketResult>",
            ).build())
            val client = R2Client(R2Config(FakeCloudflare.ACCOUNT, "b", "KEY", "SECRET"), s3.url("/b"), OkHttpClient())
            val objects = runBlocking { client.list("media/") }
            assertEquals("1.25 GB", CloudPolicy.formatGb(CloudPolicy.storedBytes(objects), Locale.US))
        }
    }
}
