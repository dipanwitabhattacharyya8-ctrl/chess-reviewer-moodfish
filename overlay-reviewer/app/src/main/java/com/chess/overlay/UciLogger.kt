package com.chess.overlay

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object UciLogger {
    private const val TAG = "MoodfishEngine"
    private const val LOG_FILE = "moodfish_uci.log"
    private const val MAX_BYTES = 5L * 1024L * 1024L
    private val lock = Any()
    private val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    @Volatile
    private var logFile: File? = null

    fun init(context: Context) {
        logFile = File(context.applicationContext.filesDir, LOG_FILE)
    }

    fun log(msg: String) {
        val buffered = BatterySwitches.current.bufferedLog
        if (!buffered || !isEngineChatter(msg)) Log.i(TAG, msg)
        if (ReplayRecorder.active) ReplayRecorder.onLog(msg)
        val file = logFile ?: return
        if (buffered) {
            logBuffered(msg)
            return
        }
        val line = "${fmt.format(Date())} $msg\n"
        synchronized(lock) {
            try {
                if (file.exists() && file.length() > MAX_BYTES) {
                    val tail = file.readText().takeLast((MAX_BYTES / 2).toInt())
                    file.writeText(tail)
                }
                file.appendText(line)
            } catch (_: Exception) {}
        }
    }

    // C9. The engine prints about a hundred lines a move. 1.3.0 opens, writes and closes the file for each one.
    // Here they wait in memory and go out together with the next line that matters (a move, a command, anything the app
    // logs itself), after 1 s, or at 16 KB. Every line keeps its order, its words and the time it was logged. The file is
    // never kept open, because the check suite deletes it while the app runs.

    private const val FLUSH_CHARS = 16 * 1024
    private const val FLUSH_AFTER_MS = 1_000L
    private val flushScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pending = StringBuilder()
    private var flushQueued = false
    private var second = Long.MIN_VALUE
    private var secondText = ""

    /** Lines that only describe the engine's thinking. Nothing waits for them. */
    fun isEngineChatter(msg: String): Boolean =
        msg.startsWith("<<< info ") || msg.startsWith("<<< option ") || msg.startsWith("<<< id ")

    private fun logBuffered(msg: String) {
        synchronized(lock) {
            pending.append(timeText(System.currentTimeMillis())).append(' ').append(msg).append('\n')
            if (!isEngineChatter(msg) || pending.length >= FLUSH_CHARS) {
                writePending()
            } else if (!flushQueued) {
                flushQueued = true
                flushScope.launch {
                    delay(FLUSH_AFTER_MS)
                    synchronized(lock) {
                        flushQueued = false
                        writePending()
                    }
                }
            }
        }
    }

    /** Writes what is waiting. Nothing ever waits with the switch off. */
    fun flush() {
        synchronized(lock) { writePending() }
    }

    private fun writePending() {
        val file = logFile ?: return
        if (pending.isEmpty()) return
        try {
            if (file.exists() && file.length() > MAX_BYTES) {
                val tail = file.readText().takeLast((MAX_BYTES / 2).toInt())
                file.writeText(tail)
            }
            file.appendText(pending.toString())
        } catch (_: Exception) {}
        pending.setLength(0)
    }

    /** Same text as [fmt], formatting the date only once a second. */
    fun timeText(ms: Long): String {
        val s = Math.floorDiv(ms, 1000L)
        if (s != second) {
            secondText = fmt.format(Date(s * 1000L)).dropLast(3)
            second = s
        }
        return secondText + Math.floorMod(ms, 1000L).toString().padStart(3, '0')
    }
}
