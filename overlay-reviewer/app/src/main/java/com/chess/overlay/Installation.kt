package com.chess.overlay

import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * The one installation (or "Go back") that runs. It lives in the process, not in a screen: turning the phone or leaving
 * the app neither starts it twice nor loses what came of it.
 */
class Installation(private val answerWaitMs: Long = 10 * 60_000L) {
    sealed class State {
        object Idle : State()
        /** [offer] is set while the job waits for a yes or no. */
        data class Running(val percent: Int, val offer: EngineInstaller.Offer? = null) : State()
        /** Stays until it has been read. */
        data class Done(val outcome: EngineInstaller.Outcome) : State()
    }

    fun interface Job {
        /** Null when there turned out to be nothing to do. Both functions may only be used on this thread. */
        fun run(ask: (EngineInstaller.Offer) -> Boolean, progress: (Float) -> Unit): EngineInstaller.Outcome?
    }

    @Volatile
    var state: State = State.Idle
        private set

    /** Told after every change, on any thread. */
    @Volatile
    var onChange: (() -> Unit)? = null

    val running: Boolean get() = state is State.Running

    private val answers = LinkedBlockingQueue<Boolean>()

    /** False when another one still runs. */
    fun start(job: Job): Boolean {
        synchronized(this) {
            if (running) return false
            state = State.Running(0)
            answers.clear()
        }
        onChange?.invoke()
        thread(name = "Installation") {
            val outcome = try {
                job.run(::ask, ::progress)
            } catch (e: Throwable) {
                EngineInstaller.Outcome(false, EngineInstaller.UNREADABLE, e.toString())
            }
            set(if (outcome == null) State.Idle else State.Done(outcome))
        }
        return true
    }

    /** The answer to the question in [State.Running.offer]. */
    fun answer(yes: Boolean) {
        synchronized(this) {
            val now = state as? State.Running ?: return
            if (now.offer == null) return
            state = now.copy(offer = null)
            answers.add(yes)
        }
        onChange?.invoke()
    }

    fun acknowledge() {
        synchronized(this) {
            if (state !is State.Done) return
            state = State.Idle
        }
        onChange?.invoke()
    }

    private fun set(new: State) {
        synchronized(this) { state = new }
        onChange?.invoke()
    }

    private fun ask(offer: EngineInstaller.Offer): Boolean {
        set(State.Running((state as? State.Running)?.percent ?: 0, offer))
        // A question nobody answers must not keep the app busy for good.
        val yes = answers.poll(answerWaitMs, TimeUnit.MILLISECONDS) == true
        set(State.Running((state as? State.Running)?.percent ?: 0))
        return yes
    }

    private fun progress(part: Float) {
        val percent = (part * 100).toInt().coerceIn(0, 100)
        if ((state as? State.Running)?.percent != percent) set(State.Running(percent))
    }

    companion object {
        /** The app's own. */
        val shared = Installation()
    }
}
