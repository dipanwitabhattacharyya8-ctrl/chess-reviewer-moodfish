package com.chess.overlay

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class GameLogEntry(
    val id: String,
    val timestampMs: Long,
    val dateText: String,
    val levelLabel: String,
    val mode: String,
    val result: String,
    val endedBy: String
)

/** The games since the overlay started, newest first. In memory only; stopping the overlay forgets them. */
object GameLog {
    private const val MAX_ENTRIES = 100
    private val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
    private val games = ArrayList<GameLogEntry>()
    private var nextId = 1

    @Synchronized
    fun all(): List<GameLogEntry> = games.toList()

    @Synchronized
    fun add(config: EngineConfig, playStyle: String, result: String, endedBy: String): GameLogEntry {
        val now = System.currentTimeMillis()
        val entry = GameLogEntry("game-${nextId++}", now, dateFmt.format(Date(now)), config.displayLabel(), playStyle, result, endedBy)
        games.add(0, entry)
        while (games.size > MAX_ENTRIES) games.removeAt(games.lastIndex)
        return entry
    }

    @Synchronized
    fun update(id: String, result: String, endedBy: String) {
        val i = games.indexOfFirst { it.id == id }
        if (i >= 0) games[i] = games[i].copy(result = result, endedBy = endedBy)
    }

    @Synchronized
    fun clear() = games.clear()
}

/** Up to 1.6 the moves, the games and the log were files. They are deleted at the first start after the update. */
object OldGameFiles {
    val NAMES = listOf("active_game.json", "game_log.json", "moodfish_uci.log")

    fun remove(context: Context) {
        // Recordings of the debug mode from before; once only, or a new one would be gone before it is fetched.
        val prefs = context.getSharedPreferences("moodfish_cleanup", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("old_recordings", false)) {
            File(context.filesDir, "replay").deleteRecursively()
            prefs.edit().putBoolean("old_recordings", true).apply()
        }
        for (name in NAMES) for (f in listOf(File(context.filesDir, name), File(context.filesDir, "$name.tmp"))) if (f.exists()) f.delete()
    }
}
