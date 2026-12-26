package com.chess.overlay

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

enum class MoodfishMode(val uciValue: String) {
    CALM("Calm"),
    PERSISTENT("Persistent");

    companion object {
        val DEFAULT = CALM

        fun fromValue(v: String?): MoodfishMode {
            return entries.firstOrNull { it.uciValue.equals(v, ignoreCase = true) } ?: DEFAULT
        }
    }
}

data class EngineConfig(
    val elo: Int = LEVEL_PRESETS[0],
    val fullPower: Boolean = false,
    val mode: MoodfishMode = MoodfishMode.CALM
) {
    fun clamped(): EngineConfig {
        val cElo = elo.coerceIn(MIN_ELO, MAX_ELO)
        val stepped = MIN_ELO + (((cElo - MIN_ELO) + 25) / 50) * 50
        return copy(elo = stepped.coerceIn(MIN_ELO, MAX_ELO))
    }

    fun levelNumber(): Int? {
        if (fullPower) return null
        val idx = LEVEL_PRESETS.indexOf(elo)
        return if (idx >= 0) idx + 1 else null
    }

    fun displayLabel(): String {
        if (fullPower) return "Full power"
        val lvl = levelNumber()
        return if (lvl != null) "Level $lvl ($elo)" else "Custom ($elo)"
    }

    companion object {
        const val MIN_ELO = 400
        const val MAX_ELO = 3000
        const val ELO_STEP = 50
        val LEVEL_PRESETS = listOf(400, 500, 600, 900, 1200, 1500, 1800, 2200, 2600, 2800, 3000)
    }
}

data class GameLogEntry(
    val id: String,
    val timestampMs: Long,
    val dateText: String,
    val levelLabel: String,
    val mode: String,
    val result: String,
    val endedBy: String
)

data class SavedGameState(
    val moves: List<String>,
    val userIsWhite: Boolean,
    val activeConfig: EngineConfig,
    val resultLogged: Boolean,
    val hasClock: Boolean,
    val clockInitialMs: Long?,
    val clockIncMs: Long,
    val myLastClockMs: Long?,
    val oppLastClockMs: Long?,
    val timestampMs: Long
)

object PreferencesManager {
    private const val TAG = "PreferencesManager"
    private const val PREFS_NAME = "chess_overlay_prefs"
    private const val KEY_ELO = "moodfish_elo"
    private const val KEY_FULL_POWER = "moodfish_full_power"
    private const val KEY_MODE = "moodfish_mode"
    private const val KEY_AI_CHIP = "moodfish_ai_chip"
    private const val KEY_NEW_BRAIN = "moodfish_new_brain"
    private const val SAVED_GAME_FILE = "active_game.json"
    private const val GAME_LOG_FILE = "game_log.json"
    private const val MAX_LOG_ENTRIES = 100
    private val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)

    private fun writeAtomic(context: Context, fileName: String, content: String) {
        val dir = context.filesDir
        val tmp = File(dir, "$fileName.tmp")
        val dst = File(dir, fileName)
        tmp.writeText(content)
        if (!tmp.renameTo(dst)) {
            dst.writeText(content)
            tmp.delete()
        }
    }

    fun getPendingConfig(context: Context): EngineConfig {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return EngineConfig(
            elo = prefs.getInt(KEY_ELO, EngineConfig.LEVEL_PRESETS[0]),
            fullPower = prefs.getBoolean(KEY_FULL_POWER, false),
            mode = MoodfishMode.fromValue(prefs.getString(KEY_MODE, MoodfishMode.CALM.uciValue))
        ).clamped()
    }

    fun setPendingConfig(context: Context, config: EngineConfig): EngineConfig {
        val norm = config.clamped()
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_ELO, norm.elo)
            .putBoolean(KEY_FULL_POWER, norm.fullPower)
            .putString(KEY_MODE, norm.mode.uciValue)
            .apply()
        return norm
    }

    fun isAiChipEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_AI_CHIP, true)
    }

    fun setAiChipEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AI_CHIP, enabled)
            .apply()
    }

    /** The new human brain is wanted (default); it plays only where it is installed, see [NewBrain]. */
    fun isNewBrainWanted(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_NEW_BRAIN, true)
    }

    fun setNewBrainWanted(context: Context, wanted: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_NEW_BRAIN, wanted)
            .apply()
    }

    // --- Simple Game Log (date, level, mode, result, how it ended) ---

    fun getGameLog(context: Context): List<GameLogEntry> {
        return try {
            val f = File(context.filesDir, GAME_LOG_FILE)
            if (!f.exists()) return emptyList()
            val arr = JSONArray(f.readText())
            val out = ArrayList<GameLogEntry>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(
                    GameLogEntry(
                        id = o.optString("id", UUID.randomUUID().toString()),
                        timestampMs = o.optLong("timestampMs", 0L),
                        dateText = o.optString("dateText", ""),
                        levelLabel = o.optString("levelLabel", ""),
                        mode = o.optString("mode", ""),
                        result = o.optString("result", ""),
                        endedBy = o.optString("endedBy", "")
                    )
                )
            }
            out
        } catch (e: Exception) {
            Log.w(TAG, "Failed to load game_log.json", e)
            emptyList()
        }
    }

    private fun saveGameLog(context: Context, entries: List<GameLogEntry>) {
        try {
            val arr = JSONArray()
            for (e in entries.take(MAX_LOG_ENTRIES)) {
                arr.put(
                    JSONObject().apply {
                        put("id", e.id)
                        put("timestampMs", e.timestampMs)
                        put("dateText", e.dateText)
                        put("levelLabel", e.levelLabel)
                        put("mode", e.mode)
                        put("result", e.result)
                        put("endedBy", e.endedBy)
                    }
                )
            }
            writeAtomic(context, GAME_LOG_FILE, arr.toString())
        } catch (e: Exception) {
            Log.w(TAG, "Failed to save game_log.json", e)
        }
    }

    fun appendGameLog(
        context: Context,
        config: EngineConfig,
        result: String,
        endedBy: String
    ): GameLogEntry {
        val now = System.currentTimeMillis()
        val entry = GameLogEntry(
            id = UUID.randomUUID().toString(),
            timestampMs = now,
            dateText = dateFmt.format(Date(now)),
            levelLabel = config.displayLabel(),
            mode = NewBrain.playStyle(context, config),
            result = result,
            endedBy = endedBy
        )
        val updated = listOf(entry) + getGameLog(context)
        saveGameLog(context, updated)
        return entry
    }

    fun updateGameLogEntry(context: Context, id: String, newResult: String, newEndedBy: String) {
        val list = getGameLog(context).toMutableList()
        val idx = list.indexOfFirst { it.id == id }
        if (idx >= 0) {
            val old = list[idx]
            list[idx] = old.copy(result = newResult, endedBy = newEndedBy)
            saveGameLog(context, list)
        }
    }

    fun clearGameLog(context: Context) {
        try {
            File(context.filesDir, GAME_LOG_FILE).delete()
        } catch (_: Exception) {}
    }

    // --- Saved active game ---

    fun saveActiveGame(context: Context, state: SavedGameState) {
        try {
            val obj = JSONObject().apply {
                put("moves", JSONArray(state.moves))
                put("userIsWhite", state.userIsWhite)
                put("elo", state.activeConfig.elo)
                put("fullPower", state.activeConfig.fullPower)
                put("mode", state.activeConfig.mode.uciValue)
                put("resultLogged", state.resultLogged)
                put("hasClock", state.hasClock)
                if (state.clockInitialMs != null) put("clockInitialMs", state.clockInitialMs)
                put("clockIncMs", state.clockIncMs)
                if (state.myLastClockMs != null) put("myLastClockMs", state.myLastClockMs)
                if (state.oppLastClockMs != null) put("oppLastClockMs", state.oppLastClockMs)
                put("timestampMs", state.timestampMs)
            }
            writeAtomic(context, SAVED_GAME_FILE, obj.toString())
        } catch (e: Exception) {
            Log.w(TAG, "Failed to persist active game", e)
        }
    }

    fun loadActiveGame(context: Context): SavedGameState? {
        return try {
            val file = File(context.filesDir, SAVED_GAME_FILE)
            if (!file.exists()) return null
            val obj = JSONObject(file.readText())
            val arr = obj.optJSONArray("moves") ?: return null
            val moves = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) {
                val m = arr.optString(i, "")
                if (m.length !in 4..5) return null
                moves.add(m)
            }
            SavedGameState(
                moves = moves,
                userIsWhite = obj.optBoolean("userIsWhite", true),
                activeConfig = EngineConfig(
                    elo = obj.optInt("elo", EngineConfig.LEVEL_PRESETS[0]),
                    fullPower = obj.optBoolean("fullPower", false),
                    mode = MoodfishMode.fromValue(obj.optString("mode", MoodfishMode.CALM.uciValue))
                ).clamped(),
                resultLogged = obj.optBoolean("resultLogged", false),
                hasClock = obj.optBoolean("hasClock", false),
                clockInitialMs = if (obj.has("clockInitialMs")) obj.getLong("clockInitialMs") else null,
                clockIncMs = obj.optLong("clockIncMs", 0L),
                myLastClockMs = if (obj.has("myLastClockMs")) obj.getLong("myLastClockMs") else null,
                oppLastClockMs = if (obj.has("oppLastClockMs")) obj.getLong("oppLastClockMs") else null,
                timestampMs = obj.optLong("timestampMs", 0L)
            )
        } catch (e: Exception) {
            Log.w(TAG, "Failed to load saved game", e)
            null
        }
    }

    fun clearActiveGame(context: Context) {
        try {
            File(context.filesDir, SAVED_GAME_FILE).delete()
        } catch (_: Exception) {}
    }
}
