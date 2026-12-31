package app.portland.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Group commit for the library file. Saves run one at a time and always write the newest state ([write] reads it), so
 * changes that pile up while a save is in flight share the next one instead of rewriting the file each.
 *
 * A change that is cheap to lose can also wait a moment for company ([soon]): marking a thousand pins uploaded, one by
 * one, then costs one write every [lazyMs] rather than a thousand. [write] returns false when it failed; the change
 * stays in memory and the next save retries.
 */
internal class SaveQueue(private val scope: CoroutineScope, private val lazyMs: Long, private val write: suspend () -> Boolean) {
    private val lock = Mutex()
    private val version = AtomicLong()
    private var saved = 0L // guarded by lock
    private val waiting = AtomicBoolean()

    /** Call after the new state is in place: a save that reads this version then also reads that state. */
    fun changed(): Long = version.incrementAndGet()

    /** Returns once [mine] (from [changed]) is on disk, or a save has been tried and failed. */
    suspend fun commit(mine: Long) = lock.withLock {
        if (saved >= mine) return@withLock // a save that began after this change already wrote it
        val covered = version.get() // read before the state: the save below includes at least this much
        if (write()) saved = covered
    }

    /** Commits what has changed within [lazyMs], without holding up the caller. */
    fun soon() {
        if (!waiting.compareAndSet(false, true)) return
        scope.launch {
            delay(lazyMs)
            waiting.set(false) // before the version is read: a change from here on asks for its own save
            flush()
        }
    }

    /** Commits everything changed so far; does nothing when it is all saved. */
    suspend fun flush() = commit(version.get())
}
