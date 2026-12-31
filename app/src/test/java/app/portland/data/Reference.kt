package app.portland.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/**
 * The plain versions of the data code that was rewritten for speed, as they stood before. They are the oracle for
 * [FastPathTest] (same input, same answer) and the "before" in [PerformanceTest]; the app does not use them.
 */
internal object Reference {
    fun toJson(lib: Library, forRemote: Boolean = false): String = JSONObject()
        .put("v", 1)
        .put("pins", JSONArray().apply {
            lib.pins.filter { !forRemote || it.synced }.forEach { p ->
                put(JSONObject()
                    .put("id", p.id).put("video", p.video).put("ext", p.ext)
                    .put("w", p.w).put("h", p.h).put("dur", p.durationMs)
                    .put("note", p.note).put("board", p.boardId ?: JSONObject.NULL)
                    .put("created", p.createdAt).put("updated", p.updatedAt)
                    .put("synced", p.synced)
                    .put("caption", p.caption ?: JSONObject.NULL)
                    .put("colors", p.colors?.let(::JSONArray) ?: JSONObject.NULL))
            }
        })
        .put("boards", JSONArray().apply {
            lib.boards.forEach { put(JSONObject().put("id", it.id).put("name", it.name).put("created", it.createdAt).put("updated", it.updatedAt)) }
        })
        .put("deleted", JSONObject(lib.deleted as Map<*, *>))
        .apply { if (!forRemote) put("purge", JSONArray(lib.purge)) }
        .toString()

    fun search(lib: Library, q: String): List<Pin> = with(lib) {
        val text = q.trim()
        if (text.isEmpty()) return pins
        val colors = Colors.query(text)
        val boardHits = boards.filter { it.name.contains(text, ignoreCase = true) }.mapTo(HashSet()) { it.id }
        val hits = pins.filter { p ->
            (colors != null && p.colors.orEmpty().containsAll(colors)) ||
                p.note.contains(text, ignoreCase = true) || p.caption.orEmpty().contains(text, ignoreCase = true) || p.boardId in boardHits
        }
        if (colors == null) return hits
        // Stable sort: pins where the colours dominate first, ties stay newest first; text-only hits go last.
        hits.sortedBy { p -> colors.sumOf { c -> p.colors.orEmpty().indexOf(c).let { if (it < 0) 99 else it } } }
    }

    fun colorsOf(pixels: IntArray): List<String> {
        val counts = HashMap<String, Int>()
        for (c in pixels) {
            if ((c ushr 24) < 128) continue // transparent pixels say nothing about the image
            val n = name((c shr 16) and 255, (c shr 8) and 255, c and 255)
            counts[n] = (counts[n] ?: 0) + 1
        }
        val total = counts.values.sum().takeIf { it > 0 } ?: return emptyList()
        return counts.entries
            // A small accent of colour is what the eye remembers; neutrals must dominate to count.
            .filter { (n, k) -> k.toFloat() / total >= if (n == "black" || n == "white" || n == "gray") 0.2f else 0.05f }
            .sortedByDescending { it.value }
            .map { it.key }
    }

    private fun name(r: Int, g: Int, b: Int): String {
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val v = max / 255f
        val s = if (max == 0) 0f else (max - min).toFloat() / max
        if (v < 0.18f) return "black"
        if (s < 0.16f || (s < 0.28f && v < 0.35f)) return when {
            v > 0.86f -> "white"
            v < 0.3f -> "black"
            else -> "gray"
        }
        val d = (max - min).toFloat()
        val h = when (max) {
            r -> 60f * (((g - b) / d) % 6f)
            g -> 60f * ((b - r) / d + 2f)
            else -> 60f * ((r - g) / d + 4f)
        }.let { if (it < 0) it + 360f else it }
        return when {
            h < 15f || h >= 345f -> if (v > 0.8f && s < 0.45f) "pink" else if (v < 0.5f) "brown" else "red"
            h < 45f -> if (v < 0.65f) "brown" else "orange"
            h < 68f -> if (v < 0.5f) "green" else "yellow" // dark yellow reads as olive
            h < 165f -> "green"
            h < 195f -> "teal"
            h < 255f -> "blue"
            h < 290f -> "purple"
            else -> "pink"
        }
    }

    private val CONTENTS_REGEX = Regex("<Contents>(.*?)</Contents>", RegexOption.DOT_MATCHES_ALL)
    private val KEY_REGEX = Regex("<Key>([^<]*)</Key>")
    private val LAST_MODIFIED_REGEX = Regex("<LastModified>([^<]*)</LastModified>")
    private val SIZE_REGEX = Regex("<Size>([^<]*)</Size>")
    private val TRUNCATED_REGEX = Regex("<IsTruncated>([^<]*)</IsTruncated>")
    private val NEXT_TOKEN_REGEX = Regex("<NextContinuationToken>([^<]*)</NextContinuationToken>")

    fun parseList(xml: String): Pair<List<R2Object>, String?> {
        val items = CONTENTS_REGEX.findAll(xml).mapNotNull { m ->
            val body = m.groupValues[1]
            val key = KEY_REGEX.find(body)?.groupValues?.get(1)?.xmlUnescape() ?: return@mapNotNull null
            R2Object(
                key,
                LAST_MODIFIED_REGEX.find(body)?.groupValues?.get(1)?.let { Instant.parse(it).toEpochMilli() } ?: 0L,
                SIZE_REGEX.find(body)?.groupValues?.get(1)?.trim()?.toLongOrNull() ?: 0L,
            )
        }.toList()
        val more = TRUNCATED_REGEX.find(xml)?.groupValues?.get(1) == "true"
        return items to if (more) NEXT_TOKEN_REGEX.find(xml)?.groupValues?.get(1)?.xmlUnescape() else null
    }

    private fun String.xmlUnescape() =
        replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")
}
