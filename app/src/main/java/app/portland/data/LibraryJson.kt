package app.portland.data

/**
 * library.json read and written straight through, without building a tree of JSONObjects in between: the first frame
 * waits for this read, and every change to the library ends in this write.
 *
 * The reader knows the shape the app writes. Fields may come in any order and unknown ones are skipped, but anything
 * else it does not expect (a number in quotes, a missing field) throws [UnexpectedJson], and [Library.fromJson] then
 * lets org.json decide, exactly as before.
 */
internal class UnexpectedJson(message: String) : Exception(message)

internal fun writeLibrary(lib: Library, forRemote: Boolean): String {
    val out = StringBuilder(256 + lib.pins.size * 320)
    out.append("{\"v\":1,\"pins\":[")
    var first = true
    for (p in lib.pins) {
        if (forRemote && !p.synced) continue
        if (first) first = false else out.append(',')
        out.append("{\"id\":").quoted(p.id)
            .append(",\"video\":").append(p.video)
            .append(",\"ext\":").quoted(p.ext)
            .append(",\"w\":").append(p.w)
            .append(",\"h\":").append(p.h)
            .append(",\"dur\":").append(p.durationMs)
            .append(",\"note\":").quoted(p.note)
            .append(",\"board\":").quoted(p.boardId)
            .append(",\"created\":").append(p.createdAt)
            .append(",\"updated\":").append(p.updatedAt)
            .append(",\"synced\":").append(p.synced)
            .append(",\"caption\":").quoted(p.caption)
            .append(",\"colors\":")
        if (p.colors == null) out.append("null") else out.strings(p.colors)
        out.append('}')
    }
    out.append("],\"boards\":[")
    lib.boards.forEachIndexed { i, b ->
        if (i > 0) out.append(',')
        out.append("{\"id\":").quoted(b.id)
            .append(",\"name\":").quoted(b.name)
            .append(",\"created\":").append(b.createdAt)
            .append(",\"updated\":").append(b.updatedAt)
            .append('}')
    }
    out.append("],\"deleted\":{")
    first = true
    for ((id, at) in lib.deleted) {
        if (first) first = false else out.append(',')
        out.quoted(id).append(':').append(at)
    }
    out.append('}')
    if (!forRemote) out.append(",\"purge\":").strings(lib.purge)
    return out.append('}').toString()
}

private fun StringBuilder.strings(items: List<String>): StringBuilder {
    append('[')
    for (i in items.indices) {
        if (i > 0) append(',')
        quoted(items[i])
    }
    return append(']')
}

private fun StringBuilder.quoted(s: String?): StringBuilder {
    if (s == null) return append("null")
    append('"')
    var from = 0 // copied in runs: almost no text has anything to escape
    for (i in s.indices) {
        val c = s[i]
        if (c >= ' ' && c != '"' && c != '\\') continue
        append(s, from, i)
        from = i + 1
        when (c) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> append("\\u00").append(HEX[c.code shr 4]).append(HEX[c.code and 15])
        }
    }
    return append(s, from, s.length).append('"')
}

private const val HEX = "0123456789abcdef"

internal fun readLibrary(json: String): Library = LibraryReader(json).library()

private class LibraryReader(private val s: String) {
    private var at = 0

    // Extensions, colour names and board ids repeat across thousands of pins: keep one copy of each.
    private val shared = HashMap<String, String>()

    fun library(): Library {
        var pins: List<Pin>? = null
        var boards: List<Board>? = null
        var deleted: Map<String, Long>? = null
        var purge: List<String> = emptyList()
        fields { key ->
            when (key) {
                "pins" -> pins = list(::pin)
                "boards" -> boards = list(::board)
                "deleted" -> deleted = LinkedHashMap<String, Long>().also { map -> fields { map[it] = long() } }
                "purge" -> purge = list(::string)
                else -> skip()
            }
        }
        if (peek() != END) fail("text after the library")
        return Library(pins ?: fail("no pins"), boards ?: fail("no boards"), deleted ?: fail("no deleted"), purge)
    }

    private fun pin(): Pin {
        var id: String? = null
        var video: Boolean? = null
        var ext: String? = null
        var w: Int? = null
        var h: Int? = null
        var duration = 0L
        var note = ""
        var board: String? = null
        var created: Long? = null
        var updated: Long? = null
        var caption: String? = null
        var synced = false
        var colors: List<String>? = null
        fields { key ->
            when (key) {
                "id" -> id = string()
                "video" -> video = boolean()
                "ext" -> ext = share(string())
                "w" -> w = int()
                "h" -> h = int()
                "dur" -> duration = long()
                "note" -> note = string()
                "board" -> board = if (isNull()) null else share(string())
                "created" -> created = long()
                "updated" -> updated = long()
                "caption" -> caption = if (isNull()) null else string()
                "synced" -> synced = boolean()
                "colors" -> colors = if (isNull()) null else list { share(string()) }
                else -> skip()
            }
        }
        return Pin(
            id = id ?: fail("pin without id"), video = video ?: fail("pin without video"), ext = ext ?: fail("pin without ext"),
            w = w ?: fail("pin without w"), h = h ?: fail("pin without h"), durationMs = duration, note = note, boardId = board,
            createdAt = created ?: fail("pin without created"), updatedAt = updated ?: fail("pin without updated"),
            caption = caption, synced = synced, colors = colors,
        )
    }

    private fun board(): Board {
        var id: String? = null
        var name: String? = null
        var created: Long? = null
        var updated: Long? = null
        fields { key ->
            when (key) {
                "id" -> id = share(string())
                "name" -> name = string()
                "created" -> created = long()
                "updated" -> updated = long()
                else -> skip()
            }
        }
        return Board(
            id ?: fail("board without id"), name ?: fail("board without name"),
            created ?: fail("board without created"), updated ?: fail("board without updated"),
        )
    }

    private fun share(v: String): String = shared.getOrPut(v) { v }

    private fun fail(why: String): Nothing = throw UnexpectedJson("$why at $at")

    /** The next character that is not white space, left unread; [END] after the last one. */
    private fun peek(): Char {
        while (at < s.length) {
            val c = s[at]
            if (c != ' ' && c != '\n' && c != '\r' && c != '\t') return c
            at++
        }
        return END
    }

    private fun expect(c: Char) {
        if (peek() != c) fail("expected $c")
        at++
    }

    /** Reads an object, calling [field] with each key; it must read that key's value. */
    private inline fun fields(field: (String) -> Unit) {
        expect('{')
        if (peek() == '}') { at++; return }
        while (true) {
            peek()
            val key = key()
            expect(':')
            field(key)
            if (peek() == ',') at++ else break
        }
        expect('}')
    }

    private inline fun <T> list(item: () -> T): List<T> {
        expect('[')
        val out = ArrayList<T>()
        if (peek() == ']') { at++; return out }
        while (true) {
            out += item()
            if (peek() == ',') at++ else break
        }
        expect(']')
        return out
    }

    /** A field name: one of the known ones without making a new string for it, else whatever it is. */
    private fun key(): String {
        val start = at + 1
        for (k in KEYS) {
            val end = start + k.length
            if (end < s.length && s[end] == '"' && s[start] == k[0] && s.startsWith(k, start) && s[at] == '"') {
                at = end + 1
                return k
            }
        }
        return string()
    }

    private fun string(): String {
        expect('"')
        val start = at
        while (at < s.length) {
            val c = s[at]
            if (c == '"') return s.substring(start, at++)
            if (c == '\\') return escaped(start)
            at++
        }
        fail("unfinished string")
    }

    /** The rest of a string that has an escape in it at [at]; it began at [start]. */
    private fun escaped(start: Int): String {
        val out = StringBuilder(s.length.coerceAtMost(at - start + 64)).append(s, start, at)
        while (at < s.length) {
            val c = s[at++]
            if (c == '"') return out.toString()
            if (c != '\\') { out.append(c); continue }
            if (at >= s.length) break
            when (val e = s[at++]) {
                '"', '\\', '/' -> out.append(e)
                'n' -> out.append('\n')
                'r' -> out.append('\r')
                't' -> out.append('\t')
                'b' -> out.append('\b')
                'f' -> out.append('\u000C')
                'u' -> {
                    if (at + 4 > s.length) fail("short \\u")
                    var code = 0
                    repeat(4) {
                        val digit = Character.digit(s[at++], 16)
                        if (digit < 0) fail("bad \\u")
                        code = code * 16 + digit
                    }
                    out.append(code.toChar())
                }
                else -> fail("bad escape")
            }
        }
        fail("unfinished string")
    }

    private fun long(): Long {
        val negative = peek() == '-'
        if (negative) at++
        val start = at
        var n = 0L
        while (at < s.length && s[at] in '0'..'9') n = n * 10 + (s[at++] - '0')
        // 18 digits always fit a Long. A fraction or an exponent is not something the app writes.
        if (at == start || at - start > 18) fail("not a whole number")
        if (at < s.length && (s[at] == '.' || s[at] == 'e' || s[at] == 'E')) fail("not a whole number")
        return if (negative) -n else n
    }

    private fun int(): Int = long().let { if (it in Int.MIN_VALUE..Int.MAX_VALUE) it.toInt() else fail("not an int") }

    private fun boolean(): Boolean = when {
        word("true") -> true
        word("false") -> false
        else -> fail("not a boolean")
    }

    private fun isNull(): Boolean = word("null")

    private fun word(w: String): Boolean {
        peek()
        if (!s.startsWith(w, at)) return false
        at += w.length
        return true
    }

    /** Passes over the value of a field this version does not know. */
    private fun skip() {
        when (peek()) {
            '{' -> fields { skip() }
            '[' -> list { skip() }
            '"' -> string()
            't', 'f' -> boolean()
            'n' -> if (!isNull()) fail("not a value")
            else -> {
                val start = at
                while (at < s.length && (s[at] in '0'..'9' || s[at] in "+-.eE")) at++
                if (at == start) fail("not a value")
            }
        }
    }

    private companion object {
        const val END = '\u0000'
        /** In the order a pin is written, so the next key is found in a step or two. */
        val KEYS = arrayOf(
            "id", "video", "ext", "w", "h", "dur", "note", "board", "created", "updated", "synced", "caption", "colors",
            "name", "pins", "boards", "deleted", "purge",
        )
    }
}
