package com.chess.overlay

import android.content.Context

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
    val timestampMs: Long
)

/** The settings, and nothing else: no game, move or result is stored. */
object PreferencesManager {
    private const val PREFS_NAME = "chess_overlay_prefs"
    private const val KEY_ELO = "moodfish_elo"
    private const val KEY_FULL_POWER = "moodfish_full_power"
    private const val KEY_MODE = "moodfish_mode"
    private const val KEY_AI_CHIP = "moodfish_ai_chip"
    private const val KEY_NEW_BRAIN = "moodfish_new_brain"
    private const val KEY_MOODS = "moodfish_moods"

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

    /** Moods are on unless switched off (see [Moods]). The mood itself is never stored. */
    fun areMoodsOn(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_MOODS, true)
    }

    fun setMoodsOn(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_MOODS, on)
            .apply()
    }
}
