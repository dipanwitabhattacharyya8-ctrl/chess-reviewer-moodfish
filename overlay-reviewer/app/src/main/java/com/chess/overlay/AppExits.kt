package com.chess.overlay

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.Debug
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Why the app itself died or hung. Android keeps how each process ended; the app gives it the step it was at. */
object AppExits {
    private const val PREFS = "app_exits"
    private const val KEY_SEEN = "seen_until"
    private const val HUNG_AFTER_MS = 5_000L

    @Volatile
    private var lastStep = ""
    private var handlerSet = false

    /** What the app is doing, kept by Android (at most 128 bytes) so that it is still there after the app has died. */
    @Volatile
    private var saveCrash: ((String) -> Unit)? = null

    fun step(context: Context, step: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || step == lastStep) return
        lastStep = step
        try {
            manager(context)?.setProcessStateSummary(step.toByteArray().copyOf(minOf(step.length, 120)))
        } catch (_: Exception) {
        }
    }

    /** The ends since the last look that were no ordinary ones, oldest first, in words. */
    fun sinceLastLook(context: Context): List<String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
        return try {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val seen = prefs.getLong(KEY_SEEN, 0L)
            val ends = manager(context)?.getHistoricalProcessExitReasons(context.packageName, 0, 16).orEmpty()
            prefs.edit().putLong(KEY_SEEN, maxOf(ends.maxOfOrNull { it.timestamp } ?: 0L, if (seen == 0L) System.currentTimeMillis() else seen)).apply()
            if (seen == 0L) return emptyList() // the first start of this version: older ends aren't its own
            ends.filter { it.timestamp > seen && it.processName == context.packageName }.sortedBy { it.timestamp }.mapNotNull { words(it) }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun words(e: ApplicationExitInfo): String? {
        val why = when (e.reason) {
            ApplicationExitInfo.REASON_ANR -> "hung"
            ApplicationExitInfo.REASON_CRASH -> "crashed"
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "crashed_native"
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "used_too_much"
            ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "failed_to_start"
            ApplicationExitInfo.REASON_LOW_MEMORY -> "low_memory"
            ApplicationExitInfo.REASON_SIGNALED -> "killed_by_signal"
            ApplicationExitInfo.REASON_EXIT_SELF -> "exited_itself"
            ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "dependency_died"
            // Android 17's memory limiter: a reason of its own from 17 QPR2 (17, newer than what the app is built with), before
            // that "other" with the limiter's name.
            17 -> "memory_limit"
            ApplicationExitInfo.REASON_OTHER -> if (e.description?.contains("MemoryLimiter") == true) "memory_limit" else return null
            else -> return null // closed by the user, updated, permissions changed
        }
        val step = e.processStateSummary?.toString(Charsets.UTF_8).orEmpty()
        // An idle app that Android puts away is no fault.
        if (step.isEmpty() || step == "stopped") if (e.reason == ApplicationExitInfo.REASON_LOW_MEMORY || e.reason == ApplicationExitInfo.REASON_SIGNALED) return null
        return "APP_DIED why=$why exit_code=${e.status} at=${Events.time(e.timestamp).replace(' ', '_')} memory_mb=${e.pss / 1024} step=[$step]"
    }

    private fun manager(context: Context) = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager

    /** An uncaught error saves its fault file before the app goes down. */
    fun watchCrashes(save: (String) -> Unit) {
        // S8: the handler is set once, but the fault file needs the service that runs now, not the first one.
        saveCrash = save
        if (handlerSet) return
        handlerSet = true
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                saveCrash?.invoke("APP_CRASHED why=${where(e)} thread=${t.name.replace(' ', '_')} step=[$lastStep]")
            } catch (_: Throwable) {
            }
            before?.uncaughtException(t, e)
        }
    }

    /** The error's kind and the app's own lines it came through. Not its message, which could quote anything. */
    fun where(e: Throwable): String =
        e.javaClass.simpleName + "@" + e.stackTrace.filter { it.className.startsWith("com.chess.overlay") }.take(4)
            .joinToString("<") { "${it.fileName}:${it.lineNumber}" }.ifEmpty { "outside_the_app" }

    /** Null when the main thread answers, else what it is doing. Call it from another thread. */
    fun mainThreadStuck(): String? {
        val answered = CountDownLatch(1)
        Handler(Looper.getMainLooper()).post { answered.countDown() }
        if (answered.await(HUNG_AFTER_MS, TimeUnit.MILLISECONDS)) return null
        val at = Looper.getMainLooper().thread.stackTrace.take(12).joinToString("<") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
        return "APP_HUNG why=main_thread_silent_${HUNG_AFTER_MS}ms at=$at"
    }

    fun memory(): JSONObject = JSONObject().apply {
        val m = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }
        put("app_mb", m.totalPss / 1024)
        put("java_heap_mb", (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / 1_048_576)
    }
}
