package app.portland.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Test

class SaveQueueTest {
    @Test
    fun `lazy changes share one save, and it has the newest state`() = runBlocking {
        var state = 0
        val written = ArrayList<Int>()
        val queue = SaveQueue(this, lazyMs = 50) { written += state; true }
        repeat(100) {
            state++
            queue.changed()
            queue.soon()
            yield()
        }
        assertEquals(emptyList<Int>(), written)
        delay(200)
        assertEquals(listOf(100), written)
        // Changes after that save get one of their own.
        state++
        queue.changed()
        queue.soon()
        delay(200)
        assertEquals(listOf(100, 101), written)
    }

    @Test
    fun `flush writes at once, and only when something is unsaved`() = runBlocking {
        var writes = 0
        val queue = SaveQueue(this, lazyMs = 50) { writes++; true }
        queue.flush()
        assertEquals("nothing changed yet", 0, writes)
        queue.changed()
        queue.soon()
        queue.flush()
        assertEquals(1, writes)
        delay(200)
        assertEquals("the lazy save has nothing left to do", 1, writes)
    }

    @Test
    fun `changes made during a save share the next one`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        var writes = 0
        val queue = SaveQueue(this, lazyMs = 50) { if (writes++ == 0) gate.await(); true }
        val jobs = List(10) { launch { queue.commit(queue.changed()) } }
        // The first is in flight and covers the state it saw; the other nine are waiting behind it.
        yield()
        gate.complete(Unit)
        jobs.forEach { it.join() }
        assertEquals(2, writes)
    }

    @Test
    fun `a failed save is retried by the next one`() = runBlocking {
        val results = ArrayDeque(listOf(false, true))
        var writes = 0
        val queue = SaveQueue(this, lazyMs = 50) { writes++; results.removeFirst() }
        queue.commit(queue.changed())
        queue.flush()
        queue.flush()
        assertEquals(2, writes)
    }
}
