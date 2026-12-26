package com.chess.overlay

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipFile

/**
 * A newer engine than the app's own: an engine zip that tools/push_engine.py puts into filesDir/engine over adb, so
 * an engine update reaches the phone without installing the app again. The app's own engine plays when there is none,
 * when it isn't newer, when it was made for other native parts, or when it doesn't start.
 */
object EngineUpdate {
    /** BUILD.json of an engine zip: the commit, its time in seconds (the later one is newer), the native parts' id. */
    data class Build(val commit: String, val at: Long, val native: String)

    fun dir(context: Context): File = File(context.filesDir, "engine")

    fun file(context: Context): File = File(dir(context), "engine.zip")

    private fun ownFile(context: Context): File = File(context.applicationInfo.nativeLibraryDir, "libmfpy_engine.so")

    /** null when the file is missing, damaged or says nothing about itself. */
    fun read(zip: File): Build? = try {
        val json = ZipFile(zip).use { z ->
            z.getEntry("BUILD.json")?.let { e -> z.getInputStream(e).use { it.readBytes().toString(Charsets.UTF_8) } }
        }
        fun value(name: String, pattern: String): String? =
            json?.let { Regex("\"$name\"\\s*:\\s*$pattern").find(it)?.groupValues?.get(1) }
        val commit = value("commit", "\"([^\"]*)\"")
        val at = value("at", "(\\d+)")?.toLongOrNull()
        val native = value("native", "\"([^\"]*)\"")
        if (commit != null && at != null && native != null) Build(commit, at, native) else null
    } catch (_: Exception) {
        null
    }

    fun usable(own: Build?, update: Build?): Boolean =
        own != null && update != null && update.native == own.native && update.at > own.at

    /** The update the next engine start plays with, or null for the app's own. */
    fun inUse(context: Context): Build? {
        val update = read(file(context)) ?: return null
        return update.takeIf { usable(read(ownFile(context)), it) }
    }

    fun label(build: Build): String =
        "Engine ${build.commit.ifEmpty { "unknown" }}, ${SimpleDateFormat("d MMM yyyy", Locale.US).format(Date(build.at * 1000))}"

    /** The engine that plays, in words; empty when not even the app's own says which it is. */
    fun label(context: Context): String = (inUse(context) ?: read(ownFile(context)))?.let { label(it) } ?: ""

    /** One more trouble with the update; how many there are without a clean stretch in between. */
    fun strike(dir: File): Int {
        val file = File(dir, "strikes")
        val before = try {
            file.readText().trim().toIntOrNull()?.coerceAtLeast(0) ?: 0
        } catch (_: Exception) {
            0
        }
        val strikes = before + 1
        try {
            file.writeText("$strikes")
        } catch (_: Exception) {
        }
        return strikes
    }

    fun clean(dir: File) {
        File(dir, "strikes").delete()
    }

    /** An update that keeps giving trouble is put aside (engine.zip.bad), so it isn't tried again. */
    fun reject(context: Context) = reject(dir(context))

    fun reject(dir: File) {
        val zip = File(dir, "engine.zip")
        if (!zip.renameTo(File(zip.path + ".bad"))) zip.delete()
        clean(dir)
    }
}
