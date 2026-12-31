package app.portland.data

/**
 * Finds pins in one [Library] while someone types. Every pin's text is case-folded once, on first use ([warm] does it
 * off the main thread as the search field opens), and a query that only grows looks through the last hits instead of
 * the whole library, so a keystroke costs far less than a frame whatever the size of the library.
 *
 * Newest first: pins whose note, AI description or board name contains the query, or, when every word is a colour
 * ("blue", "red pink"), pins showing all those colours, most dominant first.
 *
 * Not thread-safe apart from [warm]: search from one thread.
 */
class LibrarySearch(private val lib: Library) {
    /** Per pin: its note and description, folded, with a [GAP] between them that no query can match across. */
    private val texts: Array<String> by lazy {
        val out = StringBuilder()
        Array(lib.pins.size) { i ->
            val p = lib.pins[i]
            if (p.note.isEmpty() && p.caption.isNullOrEmpty()) return@Array ""
            out.setLength(0)
            out.appendFolded(p.note).append(GAP).appendFolded(p.caption.orEmpty()).toString()
        }
    }
    private val boardNames by lazy { lib.boards.map { fold(it.name) } }

    // The last text query and the pins it matched (indices into lib.pins, ascending).
    private var lastText = ""
    private var lastHits: IntArray? = null

    /** Does the one-off work ahead of the first [search]. Safe from any thread. */
    fun warm() {
        texts
        boardNames
    }

    fun search(q: String): List<Pin> {
        val query = q.trim()
        if (query.isEmpty()) return lib.pins
        val hits = textHits(fold(query))
        val colors = Colors.query(query) ?: return hits.map { lib.pins[it] }
        // The pins showing the colours first, by how dominant they are; the ones that only mention them go last. The
        // sort is stable, so ties stay newest first.
        val mentioned = hits.toHashSet()
        return lib.pins.filterIndexed { i, p -> i in mentioned || p.colors.orEmpty().containsAll(colors) }
            .sortedBy { p -> colors.sumOf { c -> p.colors.orEmpty().indexOf(c).let { if (it < 0) 99 else it } } }
    }

    private fun textHits(text: String): IntArray {
        // Whatever contains the longer query also contains the shorter one it grew from.
        val within = lastHits?.takeIf { lastText in text }
        val boards = HashSet<String>()
        for (i in boardNames.indices) if (text in boardNames[i]) boards += lib.boards[i].id
        val out = IntArray(within?.size ?: lib.pins.size)
        var n = 0
        for (k in out.indices) {
            val i = if (within != null) within[k] else k
            if (text in texts[i] || (boards.isNotEmpty() && lib.pins[i].boardId in boards)) out[n++] = i
        }
        return out.copyOf(n).also { lastText = text; lastHits = it }
    }

    private companion object {
        /** A code point Unicode reserves as never being a character. */
        const val GAP = '\uFFFF'

        fun fold(s: String): String = StringBuilder(s.length).appendFolded(s).toString()

        /** Folds as String.contains(ignoreCase = true) compares: by character, upper then lower case, in no language. */
        fun StringBuilder.appendFolded(s: String): StringBuilder {
            var i = 0
            while (i < s.length) {
                val c = s[i]
                when {
                    c in 'A'..'Z' -> append(c + 32)
                    c.code < 128 -> append(c)
                    c.isHighSurrogate() -> {
                        val cp = s.codePointAt(i)
                        appendCodePoint(Character.toLowerCase(Character.toUpperCase(cp)))
                        if (cp > 0xFFFF) i++
                    }
                    else -> append(Character.toLowerCase(Character.toUpperCase(c)))
                }
                i++
            }
            return this
        }
    }
}
