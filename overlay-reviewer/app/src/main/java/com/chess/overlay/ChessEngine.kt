package com.chess.overlay

import android.content.Context
import android.os.Process as AndroidProcess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.TimeUnit

enum class EngineState {
    NOT_RUNNING,
    LOADING,
    READY,
    THINKING,
    RESTARTING
}

data class EngineResult(
    val bestMoveUci: String,
    val from: String,
    val to: String,
    val scoreCp: Int? = null,
    val mateIn: Int? = null,
    val resigned: Boolean = false,
    val isNoneMove: Boolean = false
)

class ChessEngine(
    private val context: Context,
    private val onStateChanged: ((EngineState) -> Unit)? = null
) {
    /** Told in one line each time the engine died or hung. */
    @Volatile
    var onTrouble: ((String) -> Unit)? = null

    /** The newest `app keep` line: the engine's own memory (its mood), given back after a restart. In memory only. */
    @Volatile
    var keep: String? = null

    /** What the engine says of itself: whether the new brain plays, and one line about its mood. */
    @Volatile
    var brain: AppContract.FromEngine.Brain? = null
        private set
    @Volatile
    var statusLine: String? = null
        private set

    /** The engine that was started last; null before the first start. */
    @Volatile
    var playing: EngineEntry? = null
        private set

    /** What the engine is doing, and since when: named when it dies or hangs. */
    @Volatile
    var step = "not started"
        private set
    @Volatile
    private var stepSinceMs = 0L

    private fun at(step: String) {
        this.step = step
        stepSinceMs = System.currentTimeMillis()
        AppExits.step(context, "engine: $step")
    }

    private fun sinceStep(): Long = (System.currentTimeMillis() - stepSinceMs).coerceAtLeast(0L)

    companion object {
        const val READY_TIMEOUT_MS = 30_000L
        /** The least a start in the middle of a game gets, however little is on the clock (real starts take 1 to 4 s). */
        const val MIN_START_MS = 15_000L
        /** A clock reading older than this when the engine is asked is brought up to date (reading it takes less). */
        const val STALE_CLOCK_MS = 1_000L
        const val NO_CLOCK_MOVETIME_MS = 3000L
        const val MIN_MOVETIME_MS = 2600L // Never send less than 2600 ms
        const val MIN_STUCK_TIMEOUT_MS = 30_000L // Wait at least 30 s (helper restart can take up to 19 s)
        /** An engine that was told to stop answers at once; after this long it hangs. */
        const val STOPPED_TIMEOUT_MS = 5_000L

        /**
         * How long a search may take before the app sends `stop` itself; the engine counts as hung only when it then
         * gives no move either ([STOPPED_TIMEOUT_MS], or 2 s on a short clock). It has to leave a part of the clock for the engine
         * that takes over: a third of the clock plus 30 s, and under a minute half of it (but 6 s for a restarted helper).
         */
        fun moveTimeoutMs(clockMs: Long): Long {
            val before = maxOf(MIN_STUCK_TIMEOUT_MS, clockMs + 10_000L)
            return minOf(before, if (clockMs < 60_000L) maxOf(6_000L, clockMs / 2) else clockMs / 3 + 30_000L)
        }
    }

    private val ioMutex = Mutex()
    private val writeLock = Any()
    private val engineScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    @Volatile
    private var process: Process? = null
    @Volatile
    private var writer: OutputStreamWriter? = null
    @Volatile
    private var reader: BufferedReader? = null
    @Volatile
    private var isEngineReady = false
    @Volatile
    private var isGoInFlight = false
    @Volatile
    private var stopSentForCurrentGo = false
    @Volatile
    private var stopSentAtMs = 0L
    @Volatile
    private var pendingReadyDrain = false
    @Volatile
    private var isShuttingDown = false
    @Volatile
    private var advertisedOptions: Set<String> = emptySet()
    @Volatile
    private var lastAppliedConfig: EngineConfig? = null
    // Which MaiaQnnServer start belongs to this engine (null = none); teardown may only stop its own.
    @Volatile
    private var aiChipOwner: Long? = null
    // Whether the running engine was started for the AI chip; the user's settings may ask for the other way at the next game.
    @Volatile
    private var startedForChip = false
    private val store = Engines.store(context)
    private val run = RunFailures()
    // `app` lines that wait for the engine to be free. A line leaves when the engine has answered it.
    private val tells = java.util.concurrent.ConcurrentLinkedQueue<Pair<Long, String>>()
    private val tellCount = java.util.concurrent.atomic.AtomicLong()
    @Volatile
    var currentState: EngineState = EngineState.NOT_RUNNING
        private set

    private fun setState(state: EngineState) {
        if (currentState != state) {
            currentState = state
            onStateChanged?.invoke(state)
        }
    }

    /**
     * Thread-safe stop request when the board changes while Moodfish is thinking.
     * Sends "stop" immediately without killing the engine; the in-flight searchMove()
     * consumes and discards its bestmove before the next search sends a new "go".
     */
    fun requestStop() {
        if (!isGoInFlight || stopSentForCurrentGo) return
        val w = writer ?: return
        synchronized(writeLock) {
            if (!isGoInFlight || stopSentForCurrentGo) return
            sendStopLocked(w, "board changed mid-search")
        }
    }

    /** Only inside `synchronized(writeLock)`, with a go in flight that has had no stop yet. */
    private fun sendStopLocked(w: OutputStreamWriter, why: String) {
        stopSentAtMs = System.currentTimeMillis()
        stopSentForCurrentGo = true
        try {
            UciLogger.log(">>> stop ($why)")
            w.write("stop\n")
            w.flush()
        } catch (e: Exception) {
            UciLogger.log("WARN failed sending stop: ${e.message}")
        }
    }

    suspend fun startEngine(config: EngineConfig): Boolean = withContext(Dispatchers.IO) {
        isShuttingDown = false
        ioMutex.withLock {
            startEngineLocked(config)
        }
    }

    /** Starts the engine whose turn it is, or keeps the one that runs. Whatever fails to start, the next in the line is tried. */
    private suspend fun startEngineLocked(
        config: EngineConfig,
        tries: ArrayDeque<EngineEntry> = ArrayDeque(store.line(run.lost)),
        clock: ClockGoArgs? = null
    ): Boolean {
        if (isShuttingDown) return false
        if (process != null && process?.isAlive == true && isEngineReady) {
            if (applyConfigLocked(config, READY_TIMEOUT_MS)) {
                setState(EngineState.READY)
                return true
            }
            engineFailed("config")
        }
        while (!isShuttingDown) {
            val entry = tries.removeFirstOrNull() ?: break
            // Lost after this line was made: its first failure was in an earlier turn.
            if (entry.name in run.lost && tries.any { it.name !in run.lost }) continue
            if (startOneLocked(config, entry, clock)) return true
            currentCoroutineContext().ensureActive()
        }
        setState(EngineState.NOT_RUNNING)
        return false
    }

    private fun wantsAiChip(config: EngineConfig, entry: EngineEntry): Boolean {
        // The new brain runs on the processor; Maia is only its stand-in then, so the AI chip isn't started for it.
        val values = Engines.values(context, config, entry)
        return AppContract.classicBrain(values, values.keys) &&
            (PreferencesManager.isAiChipEnabled(context) || File(context.filesDir, "enable_ai_chip").exists())
    }

    private suspend fun startOneLocked(config: EngineConfig, entry: EngineEntry, clock: ClockGoArgs?): Boolean {
        // Guarantee at most one Moodfish process tree
        destroyProcessTreeLocked()
        setState(EngineState.LOADING)
        playing = entry
        brain = null
        try {
            val launcher = File(context.applicationInfo.nativeLibraryDir, "libstockfish.so")
            if (launcher.exists() && !launcher.canExecute()) launcher.setExecutable(true)

            val pinFlag = File(context.filesDir, "pin_slower_cores").exists()
            val tasksetMask = if (pinFlag && File("/system/bin/taskset").exists()) computeSlowerCoresMask() else null
            UciLogger.log("LAUNCH ${Engines.label(entry)} (config=${config.displayLabel()}, mode=${config.mode}) brain_there=${Engines.brainThere(context, entry)} taskset=$tasksetMask")
            var maiaSock: String? = null
            startedForChip = wantsAiChip(config, entry)
            if (startedForChip) {
                val (sockPath, owner) = MaiaQnnServer.startOwned(context)
                aiChipOwner = owner
                maiaSock = sockPath
                if (sockPath != null) {
                    UciLogger.log("AI_CHIP_ACTIVE sock=$sockPath backend=qnn-htp-fp16 model=maia3-79m")
                } else {
                    UciLogger.log("AI_CHIP_FALLBACK_CPU model=maia3-79m")
                }
                // Thinking-time Maia (maia3-23m-ponder) failed the Hexagon HTP FP16 accuracy gate
                // (max |value diff|=0.139 > 0.05 on bimodal logits) and passes CPU 1t FP32 strictly
                // (max |value diff|=0.000033), so keep MOODFISH_PONDER_SOCK unset -> CPU fallback.
                MaiaQnnServer.stopPonder()
                UciLogger.log("AI_CHIP_PONDER_CPU backend=cpu model=maia3-23m-ponder reason=htp_fp16_failed_gate")
            } else {
                MaiaQnnServer.stop()
                UciLogger.log("AI_CHIP_OFF backend=cpu model=maia3-79m,maia3-23m-ponder")
            }
            val launch = Engines.launch(context, entry, maiaSock, tasksetMask)
            val pb = ProcessBuilder(launch.command)
            pb.environment().putAll(launch.env)
            pb.redirectErrorStream(true)
            if (abortStartIfShuttingDown("before_launch")) return false
            at("start: launching")
            val startedAtMs = System.currentTimeMillis()
            val proc = pb.start()
            process = proc
            // stopEngineAsync() sets isShuttingDown BEFORE it looks at `process`, so checking again after publishing
            // `process` guarantees that one of the two sides kills an engine launched during a stop.
            if (abortStartIfShuttingDown("after_launch")) return false

            val outWriter = OutputStreamWriter(proc.outputStream, Charsets.UTF_8)
            val inReader = BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8))
            writer = outWriter
            reader = inReader

            val uciOpts = mutableSetOf<String>()
            var named: String? = null
            at("start: uci")
            val kept = keep // FA-3: what was kept before this start, whatever the engine says while it starts
            writeLineLocked(outWriter, "uci")
            // OG-2: on his clock a start gets half of what is left, so a hung engine leaves time for the next one.
            val until = clock?.let { startedAtMs + maxOf(MIN_START_MS, (it.myActualClockMs - (startedAtMs - it.readAtMs)) / 2) }
            fun wait(seconds: Int) = minOf(seconds * 1000L, until?.minus(System.currentTimeMillis()) ?: Long.MAX_VALUE)
            val uciOk = readUntilTokenLocked(inReader, wait(entry.spec.limits.startS), "uciok") { trimmed ->
                if (trimmed.startsWith("option name ")) {
                    val after = trimmed.removePrefix("option name ")
                    val typeIdx = after.indexOf(" type ")
                    val optName = (if (typeIdx != -1) after.substring(0, typeIdx) else after).trim()
                    if (optName.isNotEmpty()) uciOpts.add(optName)
                }
                if (trimmed.startsWith("info string build ")) named = trimmed.removePrefix("info string build ").substringBefore(' ')
            }
            kept?.let { keep = it }
            if (!uciOk) {
                UciLogger.log("ERROR Moodfish uci handshake timed out or EOF")
                return startFailedLocked()
            }
            // An engine that fell back to other files than the app meant would play unnoticed.
            if (entry.commit.isNotEmpty() && named != entry.commit) {
                UciLogger.log("ERROR another engine answered: wanted=${entry.commit} named=$named")
                return startFailedLocked()
            }
            advertisedOptions = uciOpts
            UciLogger.log("ADVERTISED_OPTIONS $uciOpts")

            // Set advertised options ONLY (never touch Skill Level!)
            applyConfigOptionsLocked(outWriter, config)
            if (entry.spec.speaksApp) AppContract.restoreLine(kept)?.let { writeLineLocked(outWriter, it) }

            // First readyok waits for the brain to load
            at("start: loading")
            writeLineLocked(outWriter, "isready")
            if (!readUntilTokenLocked(inReader, wait(entry.spec.limits.readyS), "readyok")) {
                UciLogger.log("ERROR Moodfish initial readyok timed out or EOF")
                return startFailedLocked()
            }
            if (abortStartIfShuttingDown("after_ready")) return false
            isEngineReady = true
            lastAppliedConfig = config
            Events.add("ENGINE_STARTED engine=${entry.name} commit=${entry.commit} brain=${brain?.state}", System.currentTimeMillis() - startedAtMs)
            at("waiting")
            if (tasksetMask != null) {
                logProcessAffinities(extractPid(proc))
            }
            setState(EngineState.READY)
            UciLogger.log("READY Moodfish initialized (config=${config.displayLabel()}, mode=${config.mode})")
            return true
        } catch (e: Exception) {
            UciLogger.log("ERROR start failed: ${e.message}")
            return startFailedLocked(cancelled = e is CancellationException)
        }
    }

    /**
     * The engine didn't answer: says whether it died (exit code; 128 and more is a signal, 137 = killed) or hangs, and at
     * which step. Call it before the process tree is taken down.
     */
    private fun engineFailed(what: String) {
        if (isShuttingDown) return
        val p = process
        val end = when {
            p == null -> "what=never_started"
            // The pipe can close a moment before the process is gone.
            try { p.waitFor(200, TimeUnit.MILLISECONDS) } catch (_: Exception) { false } -> {
                val code = try { p.exitValue() } catch (_: Exception) { -1 }
                "what=died exit_code=$code" + if (code > 128) " signal=${code - 128}" else ""
            }
            else -> if (what == "illegal_move") "what=illegal_move" else "what=hung" // it answered, so it doesn't hang
        }
        val line = "ENGINE_ENDED $end step=[$step] at=$what engine=${playing?.name}"
        Events.add(line, sinceStep())
        onTrouble?.invoke(line)
        val name = playing?.name ?: return
        if (run.failed(name)) UciLogger.log("ENGINE_LOST_FOR_THIS_RUN engine=$name strikes=${store.strike(name)}")
    }

    private fun startFailedLocked(cancelled: Boolean = false): Boolean {
        if (!cancelled) engineFailed("start")
        destroyProcessTreeLocked()
        return false
    }

    /** One plain sentence when another engine than the wanted one plays; null otherwise. */
    fun standIn(): String? {
        val lost = run.lost
        if (lost.isEmpty()) return null
        val now = playing ?: return null
        return if (now.name in lost) null else "The engine in use failed twice, so ${Engines.title(now)} plays now."
    }

    private fun abortStartIfShuttingDown(stage: String): Boolean {
        if (!isShuttingDown) return false
        UciLogger.log("START_ABORTED_SHUTDOWN stage=$stage")
        destroyProcessTreeLocked()
        setState(EngineState.NOT_RUNNING)
        return true
    }

    /**
     * Computes a taskset hex bitmask for all CPU cores whose cpuinfo_max_freq is strictly below
     * the fastest core's max frequency (works across big.LITTLE / tri-cluster SoCs without hardcoding).
     * Returns null if all cores share the same max frequency or cannot be queried.
     */
    private fun computeSlowerCoresMask(): String? {
        return try {
            val freqs = mutableListOf<Pair<Int, Long>>()
            val cpuRoot = File("/sys/devices/system/cpu")
            val dirs = cpuRoot.listFiles { f -> f.isDirectory && f.name.matches(Regex("cpu\\d+")) } ?: return null
            for (d in dirs) {
                val idx = d.name.removePrefix("cpu").toIntOrNull() ?: continue
                val fFile = File(d, "cpufreq/cpuinfo_max_freq")
                if (!fFile.canRead()) continue
                val maxFreq = fFile.readText().trim().toLongOrNull() ?: continue
                freqs.add(idx to maxFreq)
            }
            if (freqs.size < 2) return null
            val topMax = freqs.maxOf { it.second }
            val slow = freqs.filter { it.second < topMax }.map { it.first }.sorted()
            if (slow.isEmpty() || slow.size == freqs.size) return null
            var mask = 0L
            for (cpu in slow) {
                if (cpu in 0..62) mask = mask or (1L shl cpu)
            }
            if (mask == 0L) null else java.lang.Long.toHexString(mask)
        } catch (e: Exception) {
            UciLogger.log("WARN computeSlowerCoresMask failed: ${e.message}")
            null
        }
    }

    private fun canonicalOptionName(name: String): String? {
        return advertisedOptions.firstOrNull { it.equals(name, ignoreCase = true) }
    }

    /** The level, the user's choices among the engine's own settings, and Board Delay; only what the engine offers. */
    private fun applyConfigOptionsLocked(out: OutputStreamWriter, config: EngineConfig) {
        val entry = playing ?: return
        for (line in Engines.options(context, entry, config, advertisedOptions)) writeLineLocked(out, line)
        lastAppliedConfig = config
    }

    private fun hearFromEngine(line: String) {
        when (val said = AppContract.read(line) ?: return) {
            is AppContract.FromEngine.Brain -> {
                if (brain?.state != said.state) Events.add("BRAIN ${said.state} why=[${said.reason}]")
                brain = said
            }
            is AppContract.FromEngine.Status -> statusLine = said.text.ifEmpty { null }
            is AppContract.FromEngine.Keep -> keep = said.text
        }
    }

    /**
     * Tells the engine something about the game (`app result`, `app resumed`). It waits for a running search, and goes
     * out before the next new game or move.
     */
    fun tell(line: String) {
        tells.add(tellCount.incrementAndGet() to line)
        engineScope.launch {
            ioMutex.withLock {
                if (isEngineReady && process?.isAlive == true && !isShuttingDown) tellLocked()
            }
            onStateChanged?.invoke(currentState)
        }
    }

    /** Sends what waits, up to line number [upTo]. */
    private suspend fun tellLocked(upTo: Long = Long.MAX_VALUE): Boolean {
        if (playing?.spec?.speaksApp != true) {
            tells.clear()
            return true
        }
        while (true) {
            val (n, line) = tells.peek() ?: return true
            if (n > upTo) return true
            val w = writer ?: return false
            val r = reader ?: return false
            try {
                writeLineLocked(w, line)
            } catch (_: IOException) { // it has just died
                return false
            }
            if (!drainReadyOkLocked(w, r, READY_TIMEOUT_MS)) return false
            tells.poll()
        }
    }

    /**
     * Reads lines from a blocking BufferedReader on a dedicated IO coroutine so withTimeoutOrNull
     * actually fires even when the engine is hung/silent (fixes CHECK.md A2).
     */
    private suspend fun readUntilTokenLocked(
        r: BufferedReader,
        timeoutMs: Long,
        token: String,
        onLine: ((String) -> Unit)? = null
    ): Boolean {
        val deferred = engineScope.async {
            try {
                while (true) {
                    val line = r.readLine() ?: return@async false
                    val trimmed = line.trim()
                    if (trimmed.isNotEmpty()) {
                        UciLogger.log("<<< $trimmed")
                        hearFromEngine(trimmed)
                        onLine?.invoke(trimmed)
                    }
                    if (trimmed == token) return@async true
                }
                false
            } catch (_: Exception) {
                false
            }
        }
        val ok = withTimeoutOrNull(timeoutMs) {
            deferred.await()
        }
        if (ok == null) {
            deferred.cancel()
            return false
        }
        return ok
    }

    private suspend fun drainReadyOkLocked(w: OutputStreamWriter, r: BufferedReader, timeoutMs: Long): Boolean {
        return try {
            writeLineLocked(w, "isready")
            val ok = readUntilTokenLocked(r, timeoutMs, "readyok")
            if (ok) pendingReadyDrain = false
            ok
        } catch (e: Exception) {
            UciLogger.log("WARN drainReadyOk failed: ${e.message}")
            false
        }
    }

    private fun isApplied(config: EngineConfig): Boolean =
        lastAppliedConfig == config

    private suspend fun applyConfigLocked(config: EngineConfig, timeoutMs: Long): Boolean {
        if (isApplied(config)) return true
        val w = writer ?: return false
        val r = reader ?: return false
        at("settings")
        try {
            applyConfigOptionsLocked(w, config)
        } catch (_: IOException) { // it has just died
            return false
        }
        return drainReadyOkLocked(w, r, timeoutMs).also { if (it) at("waiting") }
    }

    /** Sends `ucinewgame`, once per real new game. An engine that fails here is replaced like one that fails at a move. */
    suspend fun newGame(config: EngineConfig): Boolean = withContext(Dispatchers.IO) {
        isShuttingDown = false
        // What is said from now on is about this new game: on a slow engine it must not overtake it.
        val before = tellCount.get()
        ioMutex.withLock {
            val tries = ArrayDeque(store.line(run.lost))
            if (isEngineReady && process?.isAlive == true) {
                if (playing?.let { wantsAiChip(config, it) != startedForChip } == true) {
                    // The AI chip's server is chosen at an engine's start, so a change of the brain needs a new one.
                    UciLogger.log("ENGINE_RESTART why=brain_or_chip_changed")
                    tellLocked(before)
                    destroyProcessTreeLocked()
                } else {
                    tries.removeFirstOrNull() // it is the one that runs
                }
            } else if (process != null) {
                engineFailed("dead")
            }
            while (!isShuttingDown) {
                if (!isEngineReady || process?.isAlive != true) {
                    if (!startEngineLocked(config, tries)) return@withLock false
                }
                val ok = try {
                    val w = writer
                    val r = reader
                    if (w == null || r == null || !tellLocked(before)) false else {
                        at("new game")
                        applyConfigOptionsLocked(w, config)
                        writeLineLocked(w, "ucinewgame")
                        drainReadyOkLocked(w, r, READY_TIMEOUT_MS)
                    }
                } catch (e: CancellationException) {
                    destroyProcessTreeLocked()
                    throw e
                } catch (e: Exception) {
                    UciLogger.log("WARN newGame error: ${e.message}")
                    false
                }
                if (ok) {
                    Events.add("NEW_GAME_READY", sinceStep())
                    at("waiting")
                    setState(EngineState.READY)
                    return@withLock true
                }
                if (isShuttingDown) break
                engineFailed("newgame")
                setState(EngineState.RESTARTING)
                destroyProcessTreeLocked()
            }
            false
        }
    }

    /**
     * Strictly one `go` at a time via `ioMutex`.
     * Caller invokes `requestStop()` when the board changes mid-search; this call consumes and returns
     * the interrupted `bestmove` (which the caller discards via generation check) before the next
     * `searchMove()` acquires `ioMutex`.
     *
     * Timeout rule: after [moveTimeoutMs] the app sends `stop` itself, and a `bestmove` that then comes in time is this
     * turn's normal result. The engine is restarted only if none comes. After a `stop` for a changed board: 5 s, and
     * never past [moveTimeoutMs].
     * Never sends `go movetime` below `2600 ms` (sends `3000 ms` without clock).
     */
    suspend fun searchMove(
        movesUci: List<String>,
        config: EngineConfig,
        clockArgs: ClockGoArgs?,
        timeoutMs: Long,
        shouldAbort: () -> Boolean
    ): EngineResult? = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            if (shouldAbort() || isShuttingDown) return@withLock null
            val effectiveTimeout = timeoutMs.coerceAtLeast(MIN_STUCK_TIMEOUT_MS)

            var activeClockArgs = clockArgs
            // One turn may try the current engine twice, then the one before, then the app's own.
            val tries = ArrayDeque(store.line(run.lost))
            var attempt = 0
            while (true) {
                attempt++
                if (shouldAbort() || isShuttingDown) {
                    if (isShuttingDown) setState(EngineState.NOT_RUNNING)
                    return@withLock null
                }

                // On retry after timeout/EOF, adjust clock for elapsed wall time and skip if < 3 s left (fixes CHECK.md A5)
                // Always from the reading itself, or a third try would take the same time off twice.
                if (attempt > 1 && clockArgs != null) {
                    val elapsedMs = (System.currentTimeMillis() - clockArgs.readAtMs).coerceAtLeast(0L)
                    val adjusted = clockArgs.remainingAfterElapsed(elapsedMs)
                    if (adjusted == null) {
                        UciLogger.log("RETRY_SKIPPED_LOW_CLOCK elapsed=${elapsedMs}ms origActual=${clockArgs.myActualClockMs}ms")
                        setState(EngineState.NOT_RUNNING)
                        return@withLock null
                    }
                    UciLogger.log("RETRY_CLOCK_ADJUSTED elapsed=${elapsedMs}ms newActual=${adjusted.myActualClockMs}ms newReported=${adjusted.myReportedClockMs}ms")
                    activeClockArgs = adjusted
                }

                var started = false
                if (!isEngineReady || process?.isAlive != true) {
                    if (process != null) {
                        engineFailed("dead")
                        if (attempt == 1) {
                            tries.clear()
                            tries.addAll(store.line(run.lost))
                        }
                    }
                    setState(EngineState.RESTARTING)
                    if (attempt > 1 && tries.isEmpty()) break
                    if (!startEngineLocked(config, tries, clockArgs)) {
                        setState(EngineState.NOT_RUNNING)
                        return@withLock null
                    }
                    started = true
                } else {
                    // The engine that runs is the first in the line.
                    if (attempt == 1) tries.removeFirstOrNull()
                    if (!isApplied(config) && !applyConfigLocked(config, READY_TIMEOUT_MS)) {
                        engineFailed("config")
                        setState(EngineState.RESTARTING)
                        destroyProcessTreeLocked()
                        continue
                    }
                }
                if (!tellLocked()) {
                    engineFailed("tell")
                    setState(EngineState.RESTARTING)
                    destroyProcessTreeLocked()
                    continue
                }

                if (shouldAbort() || isShuttingDown) return@withLock null

                // The start itself took seconds from his clock (T3's S7).
                if (started && clockArgs != null) {
                    val elapsedMs = (System.currentTimeMillis() - clockArgs.readAtMs).coerceAtLeast(0L)
                    activeClockArgs = clockArgs.remainingAfterElapsed(elapsedMs) ?: run {
                        UciLogger.log("RETRY_SKIPPED_LOW_CLOCK elapsed=${elapsedMs}ms origActual=${clockArgs.myActualClockMs}ms stage=after_start")
                        return@withLock null
                    }
                    UciLogger.log("START_CLOCK_ADJUSTED elapsed=${elapsedMs}ms newActual=${activeClockArgs.myActualClockMs}ms")
                } else if (clockArgs != null && System.currentTimeMillis() - clockArgs.readAtMs > STALE_CLOCK_MS) {
                    // OG-10: so did a wait for a "new game" or for an engine that was loading. No move is skipped for that.
                    val elapsedMs = System.currentTimeMillis() - clockArgs.readAtMs
                    activeClockArgs = clockArgs.remainingAfterElapsed(elapsedMs) ?: activeClockArgs
                    UciLogger.log("WAIT_CLOCK_ADJUSTED elapsed=${elapsedMs}ms newActual=${activeClockArgs?.myActualClockMs}ms")
                }

                val posCmd = if (movesUci.isEmpty()) {
                    "position startpos"
                } else {
                    "position startpos moves ${movesUci.joinToString(" ")}"
                }
                val goCmd = if (activeClockArgs != null) {
                    "go wtime ${activeClockArgs.wtimeMs} btime ${activeClockArgs.btimeMs} winc ${activeClockArgs.wincMs} binc ${activeClockArgs.bincMs}"
                } else {
                    "go movetime ${NO_CLOCK_MOVETIME_MS.coerceAtLeast(MIN_MOVETIME_MS)}"
                }

                val w = writer
                val r = reader
                if (w == null || r == null) {
                    setState(EngineState.RESTARTING)
                    destroyProcessTreeLocked()
                    continue
                }

                // Drain deferred isready -> readyok before the next position/go (stops v3.5 preparing while keeping prepared results).
                // Bound the wait on clock games (2-5 s, well above PREP_JOIN_S=1 s) so a hung engine fails fast and adjusts/skips retry.
                if (pendingReadyDrain) {
                    val preDrainTimeout = if (activeClockArgs != null) {
                        minOf(5_000L, maxOf(2_000L, activeClockArgs.myActualClockMs / 2L))
                    } else {
                        READY_TIMEOUT_MS
                    }
                    at("getting ready for a move")
                    val drainedPre = drainReadyOkLocked(w, r, preDrainTimeout)
                    if (!drainedPre) {
                        if (isShuttingDown) {
                            setState(EngineState.NOT_RUNNING)
                            return@withLock null
                        }
                        UciLogger.log("WARN pre-go readyok drain failed/timed out after ${preDrainTimeout}ms; restarting")
                        engineFailed("ready")
                        
                        setState(EngineState.RESTARTING)
                        destroyProcessTreeLocked()
                        continue
                    }
                }

                if (shouldAbort() || isShuttingDown) return@withLock null

                val attemptTimeout = if (activeClockArgs != null) {
                    moveTimeoutMs(activeClockArgs.myActualClockMs)
                } else {
                    effectiveTimeout
                }

                setState(EngineState.THINKING)
                at("thinking, ply ${movesUci.size}")
                var goSent = false
                var res = try {
                    synchronized(writeLock) {
                        if (shouldAbort() || isShuttingDown) {
                            // Do not start a stale go
                        } else {
                            stopSentForCurrentGo = false
                            UciLogger.log(">>> $posCmd")
                            w.write(posCmd)
                            w.write("\n")
                            UciLogger.log(">>> $goCmd")
                            w.write(goCmd)
                            w.write("\n")
                            w.flush()
                            isGoInFlight = true
                            goSent = true
                        }
                    }
                    if (!goSent) {
                        setState(if (isShuttingDown) EngineState.NOT_RUNNING else EngineState.READY)
                        return@withLock null
                    }
                    val deferred = engineScope.async {
                        readBestMoveBlocking(r)
                    }
                    val sentAtMs = System.currentTimeMillis()
                    // An engine still thinking at the limit gets this long to answer our stop. Only 2 s on a short clock:
                    // just above a minute the limit leaves 10 s, and a restarted engine needs most of that.
                    val graceMs = if (activeClockArgs != null && activeClockArgs.myActualClockMs < 75_000L) 2_000L else STOPPED_TIMEOUT_MS
                    var ownStopAtMs = 0L
                    var result: EngineResult? = null
                    while (true) {
                        val now = System.currentTimeMillis()
                        val until = when {
                            ownStopAtMs != 0L -> ownStopAtMs + graceMs
                            stopSentForCurrentGo -> minOf(sentAtMs + attemptTimeout, stopSentAtMs + STOPPED_TIMEOUT_MS)
                            else -> sentAtMs + attemptTimeout
                        }
                        if (now >= until) {
                            // The time limit: ask for the move it has before calling it hung. After any stop, give up.
                            synchronized(writeLock) {
                                if (!stopSentForCurrentGo) {
                                    sendStopLocked(w, "time limit")
                                    ownStopAtMs = stopSentAtMs
                                }
                            }
                            if (now >= (if (ownStopAtMs != 0L) ownStopAtMs + graceMs else until)) break
                            continue
                        }
                        // In short steps, because a stop can come at any time and shortens the wait.
                        withTimeoutOrNull(minOf(250L, until - now)) { deferred.join() }
                        if (deferred.isCompleted) {
                            result = deferred.await()
                            break
                        }
                    }
                    val wasStopped = synchronized(writeLock) {
                        val s = stopSentForCurrentGo
                        isGoInFlight = false
                        stopSentForCurrentGo = false
                        s
                    }

                    if (result == null) {
                        if (isShuttingDown) {
                            deferred.cancel()
                            setState(EngineState.NOT_RUNNING)
                            return@withLock null
                        }
                        UciLogger.log("TIMEOUT/EOF after ${System.currentTimeMillis() - sentAtMs}ms of ${attemptTimeout}ms (attempt=$attempt, clock=${activeClockArgs != null}); restarting Moodfish")
                        engineFailed("move")
                        deferred.cancel()
                        
                        setState(EngineState.RESTARTING)
                        destroyProcessTreeLocked()
                        null
                    } else if (wasStopped || shouldAbort() || activeClockArgs == null) {
                        // Drain isready -> readyok immediately after stop/abort or non-clock search (CHECK.md A7).
                        Events.add("ENGINE_ANSWERED stopped=$wasStopped", sinceStep())
                        at("after a move")
                        val drained = drainReadyOkLocked(w, r, READY_TIMEOUT_MS)
                        if (!drained) {
                            UciLogger.log("WARN post-bestmove readyok drain failed/timed out; restarting")
                            engineFailed("ready")
                            
                            destroyProcessTreeLocked()
                            if (shouldAbort()) {
                                UciLogger.log("DISCARD_STOPPED_BESTMOVE ${result.bestMoveUci}")
                                return@withLock null
                            }
                            result
                        } else {
                            at("waiting")
                            result
                        }
                    } else {
                        Events.add("ENGINE_ANSWERED", sinceStep())
                        at("waiting")
                        // Normal clock-game bestmove: defer isready -> readyok until right before the next position/go
                        // so Moodfish v3.5 can prepare quietly on the opponent's turn instead of being cancelled immediately.
                        pendingReadyDrain = true
                        result
                    }
                } catch (e: Exception) {
                    synchronized(writeLock) {
                        isGoInFlight = false
                        stopSentForCurrentGo = false
                    }
                    if (isShuttingDown) {
                        setState(EngineState.NOT_RUNNING)
                        return@withLock null
                    }
                    UciLogger.log("ERROR search attempt=$attempt failed: ${e.message}")
                    if (e !is CancellationException) {
                        engineFailed("search")
                        
                    }
                    setState(EngineState.RESTARTING)
                    destroyProcessTreeLocked()
                    null
                }

                // FA-1: a move his piece can't make would be drawn as the arrow. That is a failed move: the next try plays.
                if (res != null && !shouldAbort() && wouldDrawWrongArrow(movesUci, res)) {
                    UciLogger.log("ILLEGAL_MOVE ${res.bestMoveUci} plies=${movesUci.size} attempt=$attempt")
                    engineFailed("illegal_move")
                    setState(EngineState.RESTARTING)
                    destroyProcessTreeLocked()
                    res = null
                }

                if (res != null) {
                    playing?.let { if (run.moved(it.name)) store.clearStrikes(it.name) }
                    setState(EngineState.READY)
                    // If board changed while waiting (stop was sent), discard result immediately so next queued go runs
                    if (shouldAbort()) {
                        UciLogger.log("DISCARD_STOPPED_BESTMOVE ${res.bestMoveUci}")
                        return@withLock null
                    }
                    return@withLock res
                }

                if (!isShuttingDown && !shouldAbort()) {
                    // Check remaining clock BEFORE paying the 2.7–4.6 s engine restart cost (CHECK.md A5)
                    if (clockArgs != null) {
                        val elapsedBeforeRestart = (System.currentTimeMillis() - clockArgs.readAtMs).coerceAtLeast(0L)
                        if (clockArgs.remainingAfterElapsed(elapsedBeforeRestart) == null) {
                            UciLogger.log("RETRY_SKIPPED_LOW_CLOCK elapsed=${elapsedBeforeRestart}ms origActual=${clockArgs.myActualClockMs}ms stage=before_restart")
                            setState(EngineState.NOT_RUNNING)
                            return@withLock null
                        }
                    }
                    // Never send ucinewgame on restart/resume so Moodfish does not count an extra game
                    if (tries.isNotEmpty()) UciLogger.log("RESTART_RETRY resending config=${config.displayLabel()} mode=${config.mode} + full moves (${movesUci.size} plies) [no ucinewgame]")
                }
            }
            setState(EngineState.NOT_RUNNING)
            null
        }
    }

    /** Only a move from a piece of the side to move: one from any other square the tracker refuses by itself. */
    private fun wouldDrawWrongArrow(movesUci: List<String>, res: EngineResult): Boolean {
        if (res.isNoneMove) return false
        val now = ChessBoardState.replayMoves(movesUci) ?: return false
        val piece = now.board[res.from] ?: return false
        return piece.isUpperCase() == now.sideToMoveIsWhite && !ChessBoardState.isLegalMove(now, res.bestMoveUci)
    }

    private fun readBestMoveBlocking(r: BufferedReader): EngineResult? {
        var bestMove: String? = null
        var scoreCp: Int? = null
        var mateIn: Int? = null
        var resigned = false

        while (true) {
            val line = r.readLine() ?: return null
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            UciLogger.log("<<< $trimmed")
            hearFromEngine(trimmed)
            // A helper of the engine (Allie, Stockfish) failed and the engine plays on without it: worth a fault file too.
            if (trimmed.startsWith("info string Allie: ") && trimmed.endsWith("(today's engine plays instead)")) onTrouble?.invoke("ENGINE_HELPER_FAILED what=allie step=[$step]")

            if (trimmed == "info string resign" || trimmed.startsWith("info string resign ")) {
                resigned = true
            } else if (trimmed.startsWith("info ")) {
                val parts = trimmed.split(" ")
                val cpIdx = parts.indexOf("cp")
                if (cpIdx != -1 && cpIdx + 1 < parts.size) {
                    scoreCp = parts[cpIdx + 1].toIntOrNull()
                    mateIn = null
                }
                val mateIdx = parts.indexOf("mate")
                if (mateIdx != -1 && mateIdx + 1 < parts.size) {
                    mateIn = parts[mateIdx + 1].toIntOrNull()
                    scoreCp = null
                }
            } else if (trimmed.startsWith("bestmove ")) {
                val tokens = trimmed.split(" ")
                if (tokens.size >= 2) {
                    bestMove = tokens[1]
                }
                break
            }
        }

        if (bestMove == "(none)" || bestMove == "0000" || bestMove == null) {
            return EngineResult(
                bestMoveUci = bestMove ?: "(none)",
                from = "",
                to = "",
                scoreCp = scoreCp,
                mateIn = mateIn,
                resigned = resigned,
                isNoneMove = true
            )
        }

        return if (bestMove.length >= 4) {
            EngineResult(
                bestMoveUci = bestMove,
                from = bestMove.substring(0, 2),
                to = bestMove.substring(2, 4),
                scoreCp = scoreCp,
                mateIn = mateIn,
                resigned = resigned,
                isNoneMove = false
            )
        } else {
            EngineResult(
                bestMoveUci = bestMove,
                from = "",
                to = "",
                scoreCp = scoreCp,
                mateIn = mateIn,
                resigned = resigned,
                isNoneMove = true
            )
        }
    }

    private fun writeLineLocked(out: OutputStreamWriter, cmd: String) {
        synchronized(writeLock) {
            UciLogger.log(">>> $cmd")
            out.write(cmd)
            out.write("\n")
            out.flush()
        }
    }

    /**
     * Off-main-thread shutdown for OverlayService.onDestroy() / ScreenBoardTracker.stop() (fixes CHECK.md A1).
     */
    fun stopEngineAsync() {
        isShuttingDown = true
        at("stopped")
        AppExits.step(context, "stopped")
        Thread({
            destroyProcessTreeLocked()
            setState(EngineState.NOT_RUNNING)
        }, "MoodfishStop").apply {
            isDaemon = true
            start()
        }
    }

    fun stopEngine() {
        isShuttingDown = true
        destroyProcessTreeLocked()
        setState(EngineState.NOT_RUNNING)
    }

    /**
     * Teardown order (fixes CHECK.md A1 & A3):
     * 1. Collect descendant PIDs BEFORE killing the root (otherwise children reparent to init).
     * 2. Send stop (only if go is in flight) + quit; wait -> destroy -> destroyForcibly.
     * 3. SIGKILL all collected descendants (children first).
     * 4. ONLY THEN close reader/writer (killing guarantees EOF so readLine() never deadlocks close()).
     */
    private fun destroyProcessTreeLocked() {
        val wasGoInFlight: Boolean
        val proc: Process?
        val out: OutputStreamWriter?
        val inp: BufferedReader?
        synchronized(writeLock) {
            wasGoInFlight = isGoInFlight
            isEngineReady = false
            isGoInFlight = false
            stopSentForCurrentGo = false
            pendingReadyDrain = false
            lastAppliedConfig = null
            advertisedOptions = emptySet()

            proc = process
            out = writer
            inp = reader
            process = null
            writer = null
            reader = null
        }

        val rootPid = extractPid(proc)
        val descendants = if (rootPid != null) {
            collectDescendantPids(rootPid)
        } else {
            if (proc != null) {
                UciLogger.log("KILL_TREE_SKIPPED reason=pid_null proc=$proc")
            }
            emptyList()
        }

        synchronized(writeLock) {
            try {
                if (wasGoInFlight) {
                    out?.write("stop\nquit\n")
                } else {
                    out?.write("quit\n")
                }
                out?.flush()
            } catch (_: Exception) {}
        }

        if (proc != null) {
            try {
                if (!proc.waitFor(400, TimeUnit.MILLISECONDS)) {
                    proc.destroy()
                    if (!proc.waitFor(400, TimeUnit.MILLISECONDS)) {
                        proc.destroyForcibly()
                        if (rootPid != null) {
                            UciLogger.log("KILL_ROOT_SIGKILL rootPid=$rootPid")
                            try {
                                AndroidProcess.sendSignal(rootPid, 9) // Android destroyForcibly() may only send SIGTERM
                            } catch (_: Exception) {}
                        }
                        proc.waitFor(500, TimeUnit.MILLISECONDS)
                    }
                }
            } catch (_: Exception) {
                try { proc.destroyForcibly() } catch (_: Exception) {}
                if (rootPid != null) {
                    try { AndroidProcess.sendSignal(rootPid, 9) } catch (_: Exception) {}
                }
            }
        }

        for (pid in descendants.asReversed()) {
            UciLogger.log("KILL_ORPHAN_CHILD pid=$pid rootPid=$rootPid")
            try {
                AndroidProcess.sendSignal(pid, 9) // SIGKILL
            } catch (_: Exception) {}
        }

        // Only close streams after the process tree is dead so BufferedReader.close() never blocks on readLine()
        synchronized(writeLock) {
            try { out?.close() } catch (_: Exception) {}
        }
        try { inp?.close() } catch (_: Exception) {}
        aiChipOwner?.let { MaiaQnnServer.stopIfOwner(it) }
        aiChipOwner = null
    }

    /** The engine's processes for the state shown over adb: (name, pid, memory in MB), the engine first. */
    fun processes(): List<Triple<String, Int, Long>> {
        val root = extractPid(process) ?: return emptyList()
        return (listOf(root) + collectDescendantPids(root)).map { pid ->
            val name = try { File("/proc/$pid/cmdline").readText().split('\u0000').filter { it.isNotEmpty() }
                // Started by the linker, a program is the linker's first argument.
                .let { if (it.size > 1 && it[0].endsWith("/linker64")) it[1] else it.firstOrNull() ?: "?" }.substringAfterLast('/') } catch (_: Exception) { "?" }
            val rss = try {
                File("/proc/$pid/status").readLines().firstOrNull { it.startsWith("VmRSS:") }?.filter { it.isDigit() }?.toLongOrNull() ?: 0L
            } catch (_: Exception) { 0L }
            Triple(name, pid, rss / 1024)
        }
    }

    fun isAlive(): Boolean = process?.isAlive == true

    fun stepSeconds(): Long = sinceStep() / 1000

    fun playsWithUpdate(): Boolean = playing?.dir != null

    private fun extractPid(proc: Process?): Int? {
        if (proc == null) return null
        try {
            val f = proc.javaClass.getDeclaredField("pid")
            f.isAccessible = true
            return f.getInt(proc)
        } catch (_: Exception) {}
        return try {
            Regex("""pid=(\d+)""").find(proc.toString())?.groupValues?.get(1)?.toIntOrNull()
        } catch (_: Exception) {
            null
        }
    }

    private fun collectDescendantPids(rootPid: Int): List<Int> {
        return try {
            val procDir = File("/proc")
            val dirs = procDir.listFiles { f -> f.isDirectory && f.name.all { it.isDigit() } } ?: return emptyList()
            val childrenByParent = HashMap<Int, MutableList<Int>>()
            for (d in dirs) {
                val pid = d.name.toIntOrNull() ?: continue
                val statFile = File(d, "stat")
                if (!statFile.canRead()) continue
                val stat = try { statFile.readText() } catch (_: Exception) { continue }
                val after = stat.substringAfterLast(')')
                val parts = after.trim().split(Regex("\\s+"))
                if (parts.size < 2) continue
                val ppid = parts[1].toIntOrNull() ?: continue
                childrenByParent.getOrPut(ppid) { mutableListOf() }.add(pid)
            }
            val queue = ArrayDeque<Int>()
            val result = mutableListOf<Int>()
            queue.addLast(rootPid)
            while (queue.isNotEmpty()) {
                val cur = queue.removeFirst()
                val kids = childrenByParent[cur] ?: continue
                for (kid in kids) {
                    if (kid != rootPid && kid !in result) {
                        result.add(kid)
                        queue.addLast(kid)
                    }
                }
            }
            result
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun logProcessAffinities(rootPid: Int?) {
        if (rootPid == null) return
        try {
            val pids = listOf(rootPid) + collectDescendantPids(rootPid)
            for (pid in pids) {
                val statusFile = File("/proc/$pid/status")
                if (!statusFile.canRead()) continue
                val txt = statusFile.readText()
                val line = txt.lineSequence().firstOrNull { it.startsWith("Cpus_allowed_list:") } ?: continue
                UciLogger.log("TASKSET_AFFINITY pid=$pid ${line.trim()}")
            }
        } catch (_: Exception) {}
    }
}
