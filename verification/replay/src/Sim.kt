package replay

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import java.util.PriorityQueue
import java.util.concurrent.Semaphore
import kotlin.coroutines.CoroutineContext

/**
 * Runs the app's coroutines, main-thread posts and engine replies one at a time, in a fixed order, on a virtual clock.
 * Two runs of the same scenario therefore take exactly the same path unless the code itself differs.
 */
object Sim {
    @Volatile
    var now = 0L

    private class Timed(val at: Long, val seq: Long, val task: Runnable)
    private class Resume(val worker: Worker) : Runnable { override fun run() {} }

    private val lock = Any()
    private val ready = ArrayDeque<Runnable>()
    private val timed = PriorityQueue<Timed>(compareBy({ it.at }, { it.seq }))
    private var seq = 0L
    private val idle = ArrayDeque<Worker>()
    private val turn = Semaphore(0)
    var failures = mutableListOf<Throwable>()

    class Worker : Thread("sim-worker") {
        val go = Semaphore(0)
        val resume = Semaphore(0)
        lateinit var task: Runnable
        init { isDaemon = true; start() }
        override fun run() {
            while (true) {
                go.acquireUninterruptibly()
                try {
                    task.run()
                } catch (t: Throwable) {
                    synchronized(failures) { failures.add(t) }
                }
                synchronized(lock) { idle.addLast(this) }
                turn.release()
            }
        }
    }

    fun reset(start: Long) {
        synchronized(lock) {
            now = start
            ready.clear()
            timed.clear()
            seq = 0
            failures = mutableListOf()
        }
    }

    fun enqueue(r: Runnable) { synchronized(lock) { ready.addLast(r) } }

    fun at(time: Long, r: Runnable) { synchronized(lock) { timed.add(Timed(time, seq++, r)) } }

    fun remove(r: Runnable) {
        synchronized(lock) {
            timed.removeAll { it.task === r }
            ready.removeAll { it === r }
        }
    }

    /** For a blocking read: gives the turn back until [wake] is called for this worker. */
    fun block(): Worker {
        val w = Thread.currentThread() as Worker
        turn.release()
        w.resume.acquireUninterruptibly()
        return w
    }

    fun wake(w: Worker) = enqueue(Resume(w))

    /** Runs everything that is ready now. */
    fun drain() {
        while (true) {
            val t = synchronized(lock) { ready.removeFirstOrNull() } ?: return
            if (t is Resume) {
                t.worker.resume.release()
            } else {
                val w = synchronized(lock) { idle.removeFirstOrNull() } ?: Worker()
                w.task = t
                w.go.release()
            }
            check(turn.tryAcquire(30, java.util.concurrent.TimeUnit.SECONDS)) { "a task is stuck" }
        }
    }

    /** Moves the clock to [time], running what falls due on the way. */
    fun advanceTo(time: Long) {
        drain()
        while (true) {
            val t = synchronized(lock) { timed.peek()?.takeIf { it.at <= time }?.also { timed.poll() } } ?: break
            now = maxOf(now, t.at)
            enqueue(t.task)
            drain()
        }
        now = maxOf(now, time)
    }

    val mainQueue = object : android.os.Looper.Queue {
        override fun post(r: Runnable, delayMs: Long) { if (delayMs <= 0) enqueue(r) else at(now + delayMs, r) }
        override fun remove(r: Runnable) = Sim.remove(r)
        override fun removeAll() {}
    }
}

object SimDispatcher : CoroutineDispatcher() {
    override fun dispatch(context: CoroutineContext, block: Runnable) = Sim.enqueue(block)
}
