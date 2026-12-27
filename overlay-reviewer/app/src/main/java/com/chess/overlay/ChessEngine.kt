package com.chess.overlay

import android.content.Context
import android.os.Process as AndroidProcess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedReader
import java.io.File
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

    /** The mood of the game (see [Moods.Now.uci]); null with the moods off. Goes to the engine with the other options. */
    @Volatile
    var mood: String? = null
    // What this engine process has been told; null when it was never told a mood.
    @Volatile
    private var moodSent: String? = null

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

    /** Whether the engine that runs knows moods; null before it has said so. An engine from before 27 December 2026 doesn't. */
    val knowsMoods: Boolean?
        get() = if (advertisedOptions.isEmpty()) null else canonicalOptionName("Mood") != null


    companion object {
        const val UCI_TIMEOUT_MS = 60_000L
        const val INITIAL_READY_TIMEOUT_MS = 120_000L // First readyok waits for Maia-3 to load (up to 2 min)
        const val READY_TIMEOUT_MS = 30_000L
        const val NO_CLOCK_MOVETIME_MS = 3000L
        const val MIN_MOVETIME_MS = 2600L // Never send less than 2600 ms
        const val MIN_STUCK_TIMEOUT_MS = 30_000L // Wait at least 30 s (helper restart can take up to 19 s)
        /** An engine that was told to stop answers at once; after this long it hangs. */
        const val STOPPED_TIMEOUT_MS = 5_000L

        /**
         * How long a search may take before the engine counts as hung. It has to leave a part of the clock for the engine
         * that takes over: a third of the clock plus 30 s, and under a minute half of it (but 6 s for a restarted helper).
         */
        fun moveTimeoutMs(clockMs: Long): Long {
            val before = maxOf(MIN_STUCK_TIMEOUT_MS, clockMs + 10_000L)
            return minOf(before, if (clockMs < 60_000L) maxOf(6_000L, clockMs / 2) else clockMs / 3 + 30_000L)
        }

        const val BOARD_DELAY_MS = 2300 // Median SHOW_MOVE->MOVE_USER from owner's real Xiaomi games (n=119, raw 2305 ms, rounded to 50 ms)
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
    // The new human brain plays this engine's human levels (decided once, at the engine's start, like the AI chip).
    @Volatile
    private var newBrainOn = false
    // The engine update (EngineUpdate): whether the running engine was started with it, whether trouble has switched it
    // off for this object's life (one overlay session), and the moves that came back with it.
    @Volatile
    private var updateInUse = false
    @Volatile
    private var updateOff = false
    private var movesWithUpdate = 0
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
            stopSentAtMs = System.currentTimeMillis()
            stopSentForCurrentGo = true
            try {
                UciLogger.log(">>> stop (board changed mid-search)")
                w.write("stop\n")
                w.flush()
            } catch (e: Exception) {
                UciLogger.log("WARN failed sending stop: ${e.message}")
            }
        }
    }

    suspend fun startEngine(config: EngineConfig): Boolean = withContext(Dispatchers.IO) {
        isShuttingDown = false
        ioMutex.withLock {
            startEngineLocked(config)
        }
    }

    private suspend fun startEngineLocked(config: EngineConfig): Boolean {
        if (isShuttingDown) return false
        if (process != null && process?.isAlive == true && isEngineReady) {
            val ok = applyConfigLocked(config, READY_TIMEOUT_MS)
            if (ok) {
                setState(EngineState.READY)
                return true
            }
            noteEngineTrouble()
            updateTrouble("config")
        }

        // Guarantee at most one Moodfish process tree
        destroyProcessTreeLocked()
        setState(EngineState.LOADING)

        updateInUse = false
        try {
            val executable = getExecutableFile()
            if (!executable.exists()) {
                UciLogger.log("ERROR Moodfish launcher missing at ${executable.absolutePath}")
                noteEngineTrouble()
                setState(EngineState.NOT_RUNNING)
                return false
            }
            if (!executable.canExecute()) {
                executable.setExecutable(true)
            }

            UciLogger.log("LAUNCH ${executable.absolutePath} (config=${config.displayLabel()}, mode=${config.mode.uciValue})")
            val homeDir = File(context.filesDir, "moodfish_home").apply { mkdirs() }
            val xdgDataDir = File(homeDir, "data").apply { mkdirs() }
            val pinFlag = File(context.filesDir, "pin_slower_cores").exists()
            val tasksetMask = if (pinFlag) computeSlowerCoresMask() else null
            val cmd = if (tasksetMask != null && File("/system/bin/taskset").exists()) {
                UciLogger.log("TASKSET_PIN mask=$tasksetMask exec=${executable.absolutePath}")
                listOf("/system/bin/taskset", tasksetMask, executable.absolutePath)
            } else {
                listOf(executable.absolutePath)
            }
            val pb = ProcessBuilder(cmd)
            pb.environment()["HOME"] = homeDir.absolutePath
            pb.environment()["XDG_DATA_HOME"] = xdgDataDir.absolutePath
            // A newer engine zip in the app's own storage, if this start plays with one.
            val update = if (updateOff) null else EngineUpdate.inUse(context)
            updateInUse = update != null
            if (update != null) {
                pb.environment()["MOODFISH_ENGINE_ZIP"] = EngineUpdate.file(context).absolutePath
                UciLogger.log("ENGINE_UPDATE on=true commit=${update.commit}")
            } else {
                UciLogger.log("ENGINE_UPDATE on=false")
            }
            newBrainOn = NewBrain.isOn(context)
            if (NewBrain.isInstalled(context)) {
                pb.environment()["MOODFISH_ALLIE_DIR"] = NewBrain.dir(context).absolutePath
            }
            UciLogger.log("NEW_BRAIN on=$newBrainOn installed=${NewBrain.isInstalled(context)}")
            // The new brain runs on the processor; Maia is only its stand-in then, so the AI chip isn't started for it.
            val aiChipEnabled = !newBrainOn &&
                (PreferencesManager.isAiChipEnabled(context) || File(context.filesDir, "enable_ai_chip").exists())
            if (aiChipEnabled) {
                val (sockPath, owner) = MaiaQnnServer.startOwned(context)
                aiChipOwner = owner
                if (sockPath != null) {
                    pb.environment()["MOODFISH_MAIA_SOCK"] = sockPath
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
            at("start: uci")
            writeLineLocked(outWriter, "uci")
            val uciOk = readUntilTokenLocked(inReader, UCI_TIMEOUT_MS, "uciok") { trimmed ->
                if (trimmed.startsWith("option name ")) {
                    val after = trimmed.removePrefix("option name ")
                    val typeIdx = after.indexOf(" type ")
                    val optName = (if (typeIdx != -1) after.substring(0, typeIdx) else after).trim()
                    if (optName.isNotEmpty()) uciOpts.add(optName)
                }
            }
            if (uciOk) {
                advertisedOptions = uciOpts
                UciLogger.log("ADVERTISED_OPTIONS $uciOpts")
            }

            if (!uciOk) {
                UciLogger.log("ERROR Moodfish uci handshake timed out or EOF")
                return startFailedLocked(config)
            }

            // Set advertised options ONLY (never touch Skill Level!)
            applyConfigOptionsLocked(outWriter, config)

            // First readyok waits for Maia-3 sidecar to load (allow up to 2 minutes)
            at("start: loading")
            writeLineLocked(outWriter, "isready")
            val readyOk = readUntilTokenLocked(inReader, INITIAL_READY_TIMEOUT_MS, "readyok")

            if (readyOk) {
                if (abortStartIfShuttingDown("after_ready")) return false
                isEngineReady = true
                lastAppliedConfig = config
                Events.add("ENGINE_STARTED knows_moods=$knowsMoods", System.currentTimeMillis() - startedAtMs)
                at("waiting")
                if (tasksetMask != null) {
                    logProcessAffinities(extractPid(proc))
                }
                setState(EngineState.READY)
                UciLogger.log("READY Moodfish initialized (config=${config.displayLabel()}, mode=${config.mode.uciValue})")
                return true
            } else {
                UciLogger.log("ERROR Moodfish initial readyok timed out (>${INITIAL_READY_TIMEOUT_MS}ms) or EOF")
                return startFailedLocked(config)
            }
        } catch (e: Exception) {
            UciLogger.log("ERROR start failed: ${e.message}")
            return startFailedLocked(config, cancelled = e is CancellationException)
        }
    }

    /**
     * The engine didn't answer: says whether it died (exit code; 128 and more is a signal, 137 = killed) or hangs, and at
     * which step. Call it before the process tree is taken down.
     */
    private fun noteEngineTrouble() {
        if (isShuttingDown) return
        val p = process
        val end = when {
            p == null -> "what=never_started"
            // The pipe can close a moment before the process is gone.
            try { p.waitFor(200, TimeUnit.MILLISECONDS) } catch (_: Exception) { false } -> {
                val code = try { p.exitValue() } catch (_: Exception) { -1 }
                "what=died exit_code=$code" + if (code > 128) " signal=${code - 128}" else ""
            }
            else -> "what=hung"
        }
        val line = "ENGINE_ENDED $end step=[$step] update=$updateInUse"
        Events.add(line, sinceStep())
        onTrouble?.invoke(line)
    }

    /** A failed start. With a newer engine zip, the app's own engine is started instead, once. */
    private suspend fun startFailedLocked(config: EngineConfig, cancelled: Boolean = false): Boolean {
        if (!cancelled) noteEngineTrouble()
        destroyProcessTreeLocked()
        if (updateInUse && !cancelled && !isShuttingDown) {
            updateTrouble("start")
            return startEngineLocked(config)
        }
        setState(EngineState.NOT_RUNNING)
        return false
    }

    /** Trouble with the engine update in use: the app's own engine from now on, and a strike; the third puts it aside. */
    private fun updateTrouble(what: String) {
        if (!updateInUse || isShuttingDown) return
        updateInUse = false
        updateOff = true
        val strikes = EngineUpdate.strike(EngineUpdate.dir(context))
        UciLogger.log("ENGINE_UPDATE_TROUBLE what=$what strikes=$strikes")
        if (strikes >= 3) {
            EngineUpdate.reject(context)
            UciLogger.log("ENGINE_UPDATE_REJECTED")
        }
    }

    private fun abortStartIfShuttingDown(stage: String): Boolean {
        if (!isShuttingDown) return false
        UciLogger.log("START_ABORTED_SHUTDOWN stage=$stage")
        destroyProcessTreeLocked()
        setState(EngineState.NOT_RUNNING)
        return true
    }

    private fun getExecutableFile(): File {
        val nativeDir = File(context.applicationInfo.nativeLibraryDir)
        return File(nativeDir, "libstockfish.so")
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

    /**
     * Per Moodfish spec:
     * - Limited: UCI_LimitStrength true, then UCI_Elo <number>
     * - Full power: UCI_LimitStrength false
     * - Brain: Allie (the new human brain) or Classic; offered only where the new brain is installed
     * - Mode: Calm (default) or Persistent; no effect with Brain Allie
     * - Board Delay: real hand + detection time (ms), subtracted from wait only
     * - Mood: this game's Elo against the level and share of the thinking time, from [Moods]; not with full power
     * - NEVER touch Skill Level
     */
    private fun applyConfigOptionsLocked(out: OutputStreamWriter, config: EngineConfig) {
        val limitOpt = canonicalOptionName("UCI_LimitStrength")
        val eloOpt = canonicalOptionName("UCI_Elo")
        val brainOpt = canonicalOptionName("Brain")
        val modeOpt = canonicalOptionName("Mode")
        val boardDelayOpt = canonicalOptionName("Board Delay")

        if (config.fullPower) {
            limitOpt?.let { writeLineLocked(out, "setoption name $it value false") }
        } else {
            limitOpt?.let { writeLineLocked(out, "setoption name $it value true") }
            eloOpt?.let { writeLineLocked(out, "setoption name $it value ${config.elo}") }
        }
        brainOpt?.let { writeLineLocked(out, "setoption name $it value ${if (newBrainOn) "Allie" else "Classic"}") }
        modeOpt?.let { writeLineLocked(out, "setoption name $it value ${config.mode.uciValue}") }
        boardDelayOpt?.let { writeLineLocked(out, "setoption name $it value ${BOARD_DELAY_MS.coerceIn(0, 5000)}") }
        // Nothing is said about moods to an engine that was never told one: with Moods off it gets the same commands as before.
        val moodNow = if (config.fullPower) null else mood
        if (moodNow != moodSent) {
            canonicalOptionName("Mood")?.let { writeLineLocked(out, "setoption name $it value ${moodNow ?: "<empty>"}") }
            moodSent = moodNow
        }
        lastAppliedConfig = config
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
        lastAppliedConfig == config && moodSent == (if (config.fullPower) null else mood)

    private suspend fun applyConfigLocked(config: EngineConfig, timeoutMs: Long): Boolean {
        if (isApplied(config)) return true
        val w = writer ?: return false
        val r = reader ?: return false
        at("settings")
        applyConfigOptionsLocked(w, config)
        return drainReadyOkLocked(w, r, timeoutMs).also { if (it) at("waiting") }
    }

    suspend fun newGame(config: EngineConfig): Boolean = withContext(Dispatchers.IO) {
        isShuttingDown = false
        ioMutex.withLock {
            if (isShuttingDown) return@withLock false
            if (!isEngineReady || process?.isAlive != true) {
                if (!startEngineLocked(config)) return@withLock false
            }
            try {
                val w = writer ?: return@withLock false
                val r = reader ?: return@withLock false
                at("new game")
                applyConfigOptionsLocked(w, config)
                writeLineLocked(w, "ucinewgame")
                val ok = drainReadyOkLocked(w, r, READY_TIMEOUT_MS)
                if (!ok) {
                    if (isShuttingDown) return@withLock false
                    UciLogger.log("WARN newGame timed out/EOF; restarting")
                    noteEngineTrouble()
                    updateTrouble("newgame")
                    setState(EngineState.RESTARTING)
                    destroyProcessTreeLocked()
                    return@withLock startEngineLocked(config)
                }
                Events.add("NEW_GAME_READY", sinceStep())
                at("waiting")
                setState(EngineState.READY)
                true
            } catch (e: Exception) {
                if (isShuttingDown) return@withLock false
                UciLogger.log("WARN newGame error: ${e.message}; restarting")
                if (e !is CancellationException) {
                    noteEngineTrouble()
                    updateTrouble("newgame")
                }
                setState(EngineState.RESTARTING)
                destroyProcessTreeLocked()
                startEngineLocked(config)
            }
        }
    }

    /**
     * Strictly one `go` at a time via `ioMutex`.
     * Caller invokes `requestStop()` when the board changes mid-search; this call consumes and returns
     * the interrupted `bestmove` (which the caller discards via generation check) before the next
     * `searchMove()` acquires `ioMutex`.
     *
     * Timeout rule: [moveTimeoutMs]; 5 s once a `stop` was sent.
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
            for (attempt in 1..2) {
                if (shouldAbort() || isShuttingDown) {
                    if (isShuttingDown) setState(EngineState.NOT_RUNNING)
                    return@withLock null
                }

                // On retry after timeout/EOF, adjust clock for elapsed wall time and skip if < 3 s left (fixes CHECK.md A5)
                if (attempt == 2 && activeClockArgs != null) {
                    val elapsedMs = (System.currentTimeMillis() - activeClockArgs.readAtMs).coerceAtLeast(0L)
                    val adjusted = activeClockArgs.remainingAfterElapsed(elapsedMs)
                    if (adjusted == null) {
                        UciLogger.log("RETRY_SKIPPED_LOW_CLOCK elapsed=${elapsedMs}ms origActual=${activeClockArgs.myActualClockMs}ms")
                        setState(EngineState.NOT_RUNNING)
                        return@withLock null
                    }
                    UciLogger.log("RETRY_CLOCK_ADJUSTED elapsed=${elapsedMs}ms newActual=${adjusted.myActualClockMs}ms newReported=${adjusted.myReportedClockMs}ms")
                    activeClockArgs = adjusted
                }

                if (!isEngineReady || process?.isAlive != true) {
                    if (process != null) {
                        noteEngineTrouble()
                        updateTrouble("dead")
                    }
                    setState(EngineState.RESTARTING)
                    if (!startEngineLocked(config)) {
                        setState(EngineState.NOT_RUNNING)
                        return@withLock null
                    }
                } else if (!isApplied(config)) {
                    val ok = applyConfigLocked(config, READY_TIMEOUT_MS)
                    if (!ok) {
                        noteEngineTrouble()
                        updateTrouble("config")
                        setState(EngineState.RESTARTING)
                        destroyProcessTreeLocked()
                        continue
                    }
                }

                if (shouldAbort() || isShuttingDown) return@withLock null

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
                        noteEngineTrouble()
                        updateTrouble("ready")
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
                val res = try {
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
                    var result: EngineResult? = null
                    while (true) {
                        val now = System.currentTimeMillis()
                        val until = if (stopSentForCurrentGo) minOf(sentAtMs + attemptTimeout, stopSentAtMs + STOPPED_TIMEOUT_MS) else sentAtMs + attemptTimeout
                        if (now >= until) break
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
                        noteEngineTrouble()
                        deferred.cancel()
                        updateTrouble("move")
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
                            noteEngineTrouble()
                            updateTrouble("ready")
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
                        noteEngineTrouble()
                        updateTrouble("search")
                    }
                    setState(EngineState.RESTARTING)
                    destroyProcessTreeLocked()
                    null
                }

                if (res != null) {
                    if (updateInUse && ++movesWithUpdate == 20) EngineUpdate.clean(EngineUpdate.dir(context))
                    setState(EngineState.READY)
                    // If board changed while waiting (stop was sent), discard result immediately so next queued go runs
                    if (shouldAbort()) {
                        UciLogger.log("DISCARD_STOPPED_BESTMOVE ${res.bestMoveUci}")
                        return@withLock null
                    }
                    return@withLock res
                }

                if (attempt == 1 && !isShuttingDown && !shouldAbort()) {
                    // Check remaining clock BEFORE paying the 2.7–4.6 s engine restart cost (CHECK.md A5)
                    if (activeClockArgs != null) {
                        val elapsedBeforeRestart = (System.currentTimeMillis() - activeClockArgs.readAtMs).coerceAtLeast(0L)
                        if (activeClockArgs.remainingAfterElapsed(elapsedBeforeRestart) == null) {
                            UciLogger.log("RETRY_SKIPPED_LOW_CLOCK elapsed=${elapsedBeforeRestart}ms origActual=${activeClockArgs.myActualClockMs}ms stage=before_restart")
                            setState(EngineState.NOT_RUNNING)
                            return@withLock null
                        }
                    }
                    // Never send ucinewgame on restart/resume so Moodfish does not count an extra game
                    UciLogger.log("RESTART_RETRY resending config=${config.displayLabel()} mode=${config.mode.uciValue} + full moves (${movesUci.size} plies) [no ucinewgame]")
                    if (!startEngineLocked(config)) {
                        setState(EngineState.NOT_RUNNING)
                        return@withLock null
                    }
                }
            }
            setState(EngineState.NOT_RUNNING)
            null
        }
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
            moodSent = null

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
            val name = try { File("/proc/$pid/cmdline").readText().substringBefore('\u0000').substringAfterLast('/') } catch (_: Exception) { "?" }
            val rss = try {
                File("/proc/$pid/status").readLines().firstOrNull { it.startsWith("VmRSS:") }?.filter { it.isDigit() }?.toLongOrNull() ?: 0L
            } catch (_: Exception) { 0L }
            Triple(name, pid, rss / 1024)
        }
    }

    fun isAlive(): Boolean = process?.isAlive == true

    fun stepSeconds(): Long = sinceStep() / 1000

    fun playsWithUpdate(): Boolean = updateInUse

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
