package app.portland.data

import java.util.UUID
import kotlin.random.Random

/** A made-up library shaped like a real one: most pins described, some with notes, two in five on a board. */
internal fun sampleLibrary(pins: Int, seed: Int = 7): Library {
    val random = Random(seed)
    fun id() = UUID(random.nextLong(), random.nextLong()).toString()
    fun words(n: Int) = List(n) { WORDS.random(random) }.joinToString(" ")
    val boards = List(24) { Board(id(), words(2).replaceFirstChar(Char::uppercase), 1_700_000_000_000 + it, 1_700_000_100_000 + it) }
    val colors = listOf("red", "orange", "yellow", "green", "teal", "blue", "purple", "pink", "brown", "black", "gray", "white")
    return Library(
        pins = List(pins) { i ->
            val video = random.nextInt(10) == 0
            Pin(
                id = id(), video = video, ext = if (video) "mp4" else "jpg", w = random.nextInt(400, 4000), h = random.nextInt(400, 4000),
                durationMs = if (video) random.nextLong(60_000) else 0,
                note = if (random.nextInt(5) == 0) words(random.nextInt(2, 9)) else "",
                boardId = if (random.nextInt(5) < 2) boards.random(random).id else null,
                createdAt = 1_790_000_000_000 - i * 60_000L, updatedAt = 1_790_000_000_000 - i * 50_000L,
                caption = if (random.nextInt(10) == 0) null else words(random.nextInt(7, 13)).replaceFirstChar(Char::uppercase),
                synced = random.nextInt(4) != 0,
                colors = if (random.nextInt(20) == 0) null else colors.shuffled(random).take(random.nextInt(1, 4)),
            )
        },
        boards = boards,
        deleted = List(pins / 20) { id() to 1_780_000_000_000 + it }.toMap(),
        purge = List(3) { "media/${id()}.jpg" },
    )
}

private val WORDS = listOf(
    "a", "the", "with", "minimalist", "living", "room", "warm", "light", "oak", "chair", "Scandinavian", "poster", "bold", "type",
    "vintage", "car", "sunset", "over", "mountains", "watercolour", "café", "neon", "city", "street", "portrait", "soft", "shadows",
    "blue", "ceramic", "vase", "linen", "sofa", "garden", "path", "logo", "grid", "layout", "Überblick", "tattoo", "sketch",
)
