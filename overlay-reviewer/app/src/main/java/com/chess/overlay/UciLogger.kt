package com.chess.overlay

import android.content.Context
import android.util.Log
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
        Log.i(TAG, msg)
        if (ReplayRecorder.active) ReplayRecorder.onLog(msg)
        val file = logFile ?: return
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
}
