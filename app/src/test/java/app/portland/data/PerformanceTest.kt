package app.portland.data

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.lang.management.ManagementFactory
import java.time.Instant
import java.util.Locale
import okhttp3.Request

/**
 * Times the data code against what it replaced ([Reference]) and writes the medians to [OUT]. Not a check, so it runs
 * only when asked:
 *
 *   PORTLAND_BENCH=1 ./gradlew :app:testDebugUnitTest --tests '*PerformanceTest*' --rerun
 *
 * These are desktop JVM times. A phone is several times slower; read the ratios, not the milliseconds.
 */
class PerformanceTest {
    private class Sample(val ms: Double, val bytes: Long)

    private val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
    private var sink = 0

    private fun median(rounds: Int, work: () -> Any?): Sample {
        repeat(rounds) { sink += work().hashCode() and 1 } // warm up
        val ms = DoubleArray(rounds)
        val bytes = LongArray(rounds)
        for (i in 0 until rounds) {
            val heap = threads.currentThreadAllocatedBytes
            val start = System.nanoTime()
            val result = work()
            ms[i] = (System.nanoTime() - start) / 1e6
            bytes[i] = threads.currentThreadAllocatedBytes - heap
            if (result === this) sink++
        }
        ms.sort()
        bytes.sort()
        return Sample(ms[rounds / 2], bytes[rounds / 2])
    }

    @Test
    fun compare() {
        assumeTrue("set PORTLAND_BENCH=1 to run", System.getenv("PORTLAND_BENCH") != null)
        val rows = ArrayList<String>()
        fun row(name: String, rounds: Int, before: () -> Any?, after: () -> Any?) {
            // Interleaved, best of three medians each: a busy machine must not favour one side.
            val b = List(3) { median(rounds, before) to median(rounds, after) }
            val old = b.map { it.first }.minBy { it.ms }
            val new = b.map { it.second }.minBy { it.ms }
            rows += String.format(Locale.US, "%s,%.4f,%.4f,%d,%d", name, old.ms, new.ms, old.bytes, new.bytes)
        }

        val lib = sampleLibrary(3000)
        val json = Reference.toJson(lib)
        row("Open the library", 40, { Library.fromJsonTree(json) }, { Library.fromJson(json) })
        row("Save the library", 40, { Reference.toJson(lib) }, { lib.toJson() })

        val typed = "scandinavian oak chair".let { q -> (1..q.length).map(q::take) }
        row("Type a search (22 keys)", 20, { typed.map { Reference.search(lib, it).size } }, {
            val search = LibrarySearch(lib)
            typed.map { search.search(it).size }
        })
        val ready = LibrarySearch(lib).apply { warm() }
        row("Type a search (22 keys, warmed)", 20, { typed.map { Reference.search(lib, it).size } }, { typed.map { ready.search(it).size } })

        val random = kotlin.random.Random(1)
        val pixels = IntArray(48 * 64) { (0xFF shl 24) or random.nextInt(0x1000000) }
        row("Tag a picture's colours", 300, { Reference.colorsOf(pixels) }, { Colors.of(pixels) })

        val page = sampleListing(1000, more = true)
        row("Read a bucket listing (1000)", 60, { Reference.parseList(page) }, { parseList(page) })

        val config = R2Config("0123456789abcdef0123456789abcdef", "portland-library", "key", "secret")
        val requests = List(50) { Request.Builder().url(R2Client(config).url("thumbs/$it.webp")).build() }
        val now = Instant.parse("2026-01-02T03:04:05Z")
        val client = R2Client(config)
        // The key derivation is what the client now does once a day; the rest of a signature is unchanged.
        row("Sign 50 thumbnail requests", 60, {
            requests.map { signingKey(config.secretAccessKey, "20260102", "auto", "s3").size + client.sign(it, now).headers.size }
        }, { requests.map { client.sign(it, now).headers.size } })

        File(OUT).apply { absoluteFile.parentFile.mkdirs() }.writeText("name,before_ms,after_ms,before_bytes,after_bytes\n" + rows.joinToString("\n") + "\n")
        println(File(OUT).readText() + sink)
    }

    private companion object {
        const val OUT = "build/reports/performance.csv"
    }
}
