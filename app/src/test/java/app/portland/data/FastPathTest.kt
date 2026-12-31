package app.portland.data

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import kotlin.random.Random

/** The rewritten data code must answer exactly as the plain code it replaced ([Reference]). */
class FastPathTest {
    private val awkward = listOf(
        "", " ", "\"quoted\" \\ back/slash </tag>", "line\nbreak\ttab\r", "\u0000\u0001\u001f\u007f", "caf\u00e9 \u4f60\u597d \u0645\u0631\u062d\u0628\u0627",
        "\ud83c\udf38 flower", "\u2028\u2029", "\\u0041", "\u0130stanbul \u0131\u015f\u0131k stra\u00dfe \u03a3\u03c3\u03c2", "{\"id\":\"x\"}", "null",
    )

    private fun pin(id: String, note: String = "", caption: String? = null, board: String? = null, colors: List<String>? = null) =
        Pin(id, false, "jpg", 3, 4, note = note, boardId = board, createdAt = 1, caption = caption, colors = colors)

    private fun awkwardLibrary() = Library(
        pins = awkward.mapIndexed { i, s -> pin("p$i", note = s, caption = s.takeIf { i % 2 == 0 }, board = "b$i", colors = listOf("blue").takeIf { i % 3 == 0 }) },
        boards = awkward.mapIndexed { i, s -> Board("b$i", s, i.toLong(), Long.MAX_VALUE / 100) },
        deleted = awkward.withIndex().associate { (i, s) -> s to -i.toLong() },
        purge = awkward,
    )

    @Test
    fun `what is written reads back the same, by either reader`() {
        for (lib in listOf(Library(), awkwardLibrary(), sampleLibrary(300))) {
            val json = lib.toJson()
            assertEquals(lib, readLibrary(json))
            assertEquals(lib, Library.fromJsonTree(json))
        }
    }

    @Test
    fun `the written json holds exactly what it did before`() {
        for (lib in listOf(Library(), awkwardLibrary(), sampleLibrary(300))) for (remote in listOf(false, true)) {
            val before = JSONObject(Reference.toJson(lib, remote))
            assertEquals("remote=$remote", plain(before), plain(JSONObject(lib.toJson(remote))))
        }
    }

    /** JSON as plain values, which compare by content whatever the order of an object's fields. */
    private fun plain(json: Any?): Any? = when (json) {
        is JSONObject -> json.keys().asSequence().associateWith { plain(json[it]) }
        is JSONArray -> List(json.length()) { plain(json[it]) }
        is Number -> json.toLong()
        else -> json
    }

    @Test
    fun `files saved by earlier versions are read directly`() {
        for (lib in listOf(Library(), awkwardLibrary(), sampleLibrary(300))) assertEquals(lib, readLibrary(Reference.toJson(lib)))
        // Fields a pin may lack, one from a newer version, and white space.
        val old = """
            { "v": 1, "next": {"a": [1, -2.5e3, "x", null, true, {}], "b": []},
              "pins": [ { "id": "a", "video": false, "ext": "jpg", "w": 1, "h": 2, "created": 3, "updated": 4, "stars": 5 } ],
              "boards": [ ], "deleted": { } }
        """
        assertEquals(Library(listOf(Pin("a", false, "jpg", 1, 2, createdAt = 3, updatedAt = 4))), readLibrary(old))
        assertEquals(readLibrary(old), Library.fromJsonTree(old))
    }

    @Test
    fun `anything unexpected is left to org json`() {
        val quoted = """{"pins":[{"id":"a","video":false,"ext":"jpg","w":"1","h":2.0,"created":3,"updated":4}],"boards":[],"deleted":{}}"""
        assertThrows(UnexpectedJson::class.java) { readLibrary(quoted) }
        assertEquals(1, Library.fromJson(quoted).pins.single().w)
        // Broken files still throw, which is what makes the store set them aside instead of overwriting them.
        val good = sampleLibrary(3).toJson()
        for (bad in listOf("", "[]", "{}", good.dropLast(1), good.take(good.length / 2), good.replace("\"ext\"", "\"axt\""))) {
            assertThrows(bad.take(30), JSONException::class.java) { Library.fromJson(bad) }
        }
    }

    @Test
    fun `no cut-off file passes for a whole one`() {
        val good = awkwardLibrary().toJson()
        for (n in good.indices) assertThrows("cut at $n", UnexpectedJson::class.java) { readLibrary(good.take(n)) }
    }

    @Test
    fun `repeated values are kept once`() {
        val pins = readLibrary(Library(listOf(pin("a", board = "b", colors = listOf("red")), pin("c", board = "b", colors = listOf("red")))).toJson()).pins
        assertSame(pins[0].boardId, pins[1].boardId)
        assertSame(pins[0].ext, pins[1].ext)
        assertSame(pins[0].colors!![0], pins[1].colors!![0])
    }

    @Test
    fun `search finds the same pins in the same order, typed or pasted`() {
        val queries = listOf(
            "scandinavian oak chair", "CAF\u00c9", "\u00fcberblick", "blue", "blue ceramic", "grey crimson", "red", "zzz", "  warm  light ", "a",
            "\u0130stanbul", "i\u015f\u0131k", "STRASSE", "\u03a3\u03a3", "\ud83c\udf38", "\"quoted\"", "\n", "sofa",
        )
        for (lib in listOf(Library(), awkwardLibrary(), sampleLibrary(400))) {
            val typed = LibrarySearch(lib) // one instance throughout: growing, shrinking and unrelated queries in turn
            for (q in queries) {
                for (n in (1..q.length) + (q.length downTo 0)) {
                    val part = q.take(n)
                    val expected = Reference.search(lib, part)
                    assertEquals("typed $part", expected, typed.search(part))
                    assertEquals("pasted $part", expected, lib.search(part))
                }
            }
        }
    }

    @Test
    fun `a query cannot match across a note and its description`() {
        val lib = Library(listOf(pin("a", note = "warm", caption = "light")))
        for (q in listOf("warm light", "warmlight", "m\uffffl".replace("\uffff", " "))) assertTrue(lib.search(q).isEmpty())
        assertEquals(1, lib.search("LIGHT").size)
    }

    @Test
    fun `colours are named the same`() {
        val random = Random(3)
        repeat(300) {
            val palette = IntArray(random.nextInt(1, 9)) { random.nextInt() or (if (random.nextInt(8) == 0) 0 else 0xFF shl 24) }
            val pixels = IntArray(random.nextInt(0, 700)) { palette[random.nextInt(palette.size)] }
            // Two colours covering exactly as much have no order of their own.
            assertEquals(Reference.colorsOf(pixels).toSet(), Colors.of(pixels).toSet())
        }
        for (r in 0..255 step 5) for (g in 0..255 step 5) for (b in 0..255 step 5) {
            val one = intArrayOf((0xFF shl 24) or (r shl 16) or (g shl 8) or b)
            assertEquals(Reference.colorsOf(one), Colors.of(one))
        }
    }

    @Test
    fun `listings read the same`() {
        val times = listOf("2026-01-02T03:04:05.000Z", "2024-02-29T23:59:59.999Z", "2025-12-31T00:00:00.001Z", "2026-03-01T00:00:00Z", "1999-07-15T12:30:00.500Z")
        val pages = listOf(
            "", "<ListBucketResult></ListBucketResult>", sampleListing(40, more = true), sampleListing(3, more = false),
            "<IsTruncated>true</IsTruncated><Contents><Key>a&amp;lt;b</Key></Contents><Contents><Size>4</Size></Contents><Contents><Key>x",
            times.joinToString("") { "<Contents>\n<Size> 12 </Size><LastModified>$it</LastModified><Owner><ID>q</ID></Owner><Key>k&quot;$it</Key></Contents>" },
        )
        for (xml in pages) assertEquals(Reference.parseList(xml), parseList(xml))
        assertThrows(java.time.DateTimeException::class.java) { parseList("<Contents><Key>k</Key><LastModified>2025-02-30T00:00:00.000Z</LastModified></Contents>") }
        assertEquals(Instant.parse(times[1]).toEpochMilli(), parseList(pages.last()).first[1].modified)
    }
}

/** A ListObjectsV2 page of [n] objects as R2 sends it. */
internal fun sampleListing(n: Int, more: Boolean): String = buildString {
    append("<?xml version=\"1.0\" encoding=\"UTF-8\"?><ListBucketResult xmlns=\"http://s3.amazonaws.com/doc/2006-03-01/\"><Name>portland-library</Name>")
    repeat(n) {
        append("<Contents><Key>media/3f2b8c1e-5d47-4a90-b6fe-%012d.jpg</Key><Size>${1000 + it}</Size>".format(it))
        append("<LastModified>2026-%02d-%02dT03:04:05.%03dZ</LastModified>".format(it % 12 + 1, it % 28 + 1, it % 1000))
        append("<ETag>&quot;9b2cf535f27731c974343645a3985328&quot;</ETag><StorageClass>STANDARD</StorageClass></Contents>")
    }
    append("<IsTruncated>$more</IsTruncated>")
    if (more) append("<NextContinuationToken>1ueGcxLPRx1Tr/XYExHnhbYLgveDs2J/wm36Hy4vbOwM=</NextContinuationToken>")
    append("</ListBucketResult>")
}
