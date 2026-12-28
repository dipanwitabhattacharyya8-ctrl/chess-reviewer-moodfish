package com.chess.overlay

import android.content.Context

data class EngineConfig(
    val elo: Int = LEVEL_PRESETS[0],
    val fullPower: Boolean = false,
    /** The user's choices among the engine's own settings, by name; only those he ever changed. See [AppContract]. */
    val settings: Map<String, String> = emptyMap()
) {
    val mode: String get() = settings["Mode"] ?: "Calm"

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

/** A game that may come back on the screen. Kept in memory only. */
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
    val timestampMs: Long,
    /** The moves after these when only an earlier position was looked at, each with its position: the live game may come back. */
    val lookBack: List<Pair<String, BoardSnapshot>> = emptyList()
)

/** The settings, and nothing else: no game, move or result is stored. */
object PreferencesManager {
    private const val PREFS_NAME = "chess_overlay_prefs"
    private const val KEY_ELO = "moodfish_elo"
    private const val KEY_FULL_POWER = "moodfish_full_power"
    private const val KEY_AI_CHIP = "moodfish_ai_chip"
    private const val KEY_TAKEN_OVER = "settings_from_1_6"
    private const val SETTING = "engine_setting:"

    /** The engine's settings as he chose them. The first call takes over what 1.6 had kept. */
    private fun engineSettings(prefs: android.content.SharedPreferences): Map<String, String> {
        val all = prefs.all
        if (all[KEY_TAKEN_OVER] != true) {
            val from16 = AppContract.settingsFrom16(all).filterKeys { "$SETTING$it" !in all }
            val edit = prefs.edit()
            for ((name, value) in from16) edit.putString("$SETTING$name", value)
            edit.putBoolean(KEY_TAKEN_OVER, true).apply()
            return engineSettingsIn(all) + from16
        }
        return engineSettingsIn(all)
    }

    private fun engineSettingsIn(all: Map<String, *>): Map<String, String> =
        all.entries.filter { it.key.startsWith(SETTING) && it.value is String }.associate { it.key.removePrefix(SETTING) to it.value as String }

    fun setEngineSetting(context: Context, name: String, value: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        engineSettings(prefs)
        prefs.edit().putString("$SETTING$name", value).apply()
    }

    fun getPendingConfig(context: Context): EngineConfig {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return EngineConfig(
            elo = prefs.getInt(KEY_ELO, EngineConfig.LEVEL_PRESETS[0]),
            fullPower = prefs.getBoolean(KEY_FULL_POWER, false),
            settings = engineSettings(prefs)
        ).clamped()
    }

    /** Keeps the level and Full power; the engine's settings go through [setEngineSetting]. */
    fun setPendingConfig(context: Context, config: EngineConfig): EngineConfig {
        val norm = config.clamped()
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_ELO, norm.elo)
            .putBoolean(KEY_FULL_POWER, norm.fullPower)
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
}
