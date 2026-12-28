package com.chess.overlay

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What the app's screen and the notification say, without anything of Android, so that it can be tested. */
object ScreenText {
    const val NO_BOARD = "No board found on the screen"
    private const val INSTALLING = "Installing the new engine…"
    private const val NOTHING_YET = "Waiting for a new game"

    enum class Card { OVERLAY_PERMISSION, NOTIFICATION_PERMISSION, UPDATE_FAILED, NEW_GAME, NO_MOVE, STAND_IN, NO_BOARD }

    data class Problem(val card: Card, val text: String, val action: String)

    /** The one problem the card at the top shows, the most pressing first. */
    fun problem(
        hasOverlay: Boolean, hasNotifications: Boolean, failedUpdate: String?, status: TrackerStatus?, noBoard: Boolean
    ): Problem? = when {
        !hasOverlay -> Problem(Card.OVERLAY_PERMISSION, "Display over other apps is turned off.", "Turn on")
        !hasNotifications -> Problem(Card.NOTIFICATION_PERMISSION, "Notifications are turned off.", "Allow")
        failedUpdate != null -> Problem(Card.UPDATE_FAILED, "The last update didn't work. $failedUpdate", "OK")
        status?.needsNewGame == true -> Problem(Card.NEW_GAME, "Moodfish lost track of the board and needs a new game.", "Try again")
        status != null && engineFailed(status) -> Problem(Card.NO_MOVE, "Moodfish's engine didn't answer.", "Ask again")
        status?.standIn != null -> Problem(Card.STAND_IN, status.standIn, "OK")
        noBoard -> Problem(Card.NO_BOARD, "$NO_BOARD. All 64 squares have to be visible.", "Help")
        else -> null
    }

    /** The engine gave no move, or doesn't start. */
    fun engineFailed(status: TrackerStatus): Boolean =
        status.engineState == EngineState.NOT_RUNNING && status.gameStatus != NOTHING_YET && status.gameStatus != INSTALLING && !status.gameOver

    /** What the engine is doing, in a few words. */
    fun doing(status: TrackerStatus?, paused: Boolean, moveReady: Boolean): String = when {
        status == null -> "Moodfish is starting"
        status.gameStatus == INSTALLING -> "Installing the new engine"
        status.engineState == EngineState.LOADING -> "Moodfish is loading"
        paused -> "Moodfish is paused"
        status.boardNotFound -> NO_BOARD
        status.needsNewGame -> "Moodfish needs a new game"
        status.gameOver -> "The game is over"
        status.resigned -> "Moodfish resigns"
        engineFailed(status) -> "Moodfish has a problem"
        status.engineState == EngineState.RESTARTING -> "Moodfish is restarting"
        status.engineState == EngineState.THINKING -> "Moodfish is thinking"
        moveReady -> "Moodfish's move is ready"
        else -> "Moodfish is waiting"
    }

    data class Notice(val title: String, val text: String)

    /**
     * The overlay's notification. It names no move: it can be read on a locked phone. FP-3: he reads it in the pulled down
     * shade, which hides the board itself; so in a game a board out of sight is no news.
     */
    fun notice(status: TrackerStatus?, paused: Boolean, moveReady: Boolean): Notice {
        val seen = if (status != null && status.moveCount > 0) status.copy(boardNotFound = false) else status
        return Notice(doing(seen, paused, moveReady), status?.mood?.let { "Mood: $it" } ?: "Tap to open Moodfish.")
    }

    /** The line about moods; null when the engine has none. [on] is null when it has no such setting. */
    fun moodLine(on: Boolean?, status: TrackerStatus?): String? = when {
        on == false -> "Moods are off. Every game is played at the level you set."
        status?.mood != null -> "Mood: ${status.mood}"
        on == null -> null
        status == null -> "Mood: shows while the overlay runs."
        else -> "Mood: from the next game."
    }

    /**
     * The line about the new brain on the engine card. [chosen] is the value in force of the engine's "Brain" setting,
     * null when it has none; [said] is what the running engine says.
     */
    fun brainLine(chosen: String?, there: Boolean, said: AppContract.FromEngine.Brain?): String? = when {
        chosen == null -> null
        said?.state == AppContract.BrainState.OK -> "New brain: plays"
        said?.state == AppContract.BrainState.FAILED && chosen != "Classic" -> // the engine says "failed" for the old brain too
            "New brain: the stand-in plays" + if (said.reason.isEmpty()) "" else " (${said.reason})"
        said?.state == AppContract.BrainState.MISSING || !there -> "New brain: missing, so the stand-in plays"
        chosen == "Classic" -> "New brain: switched off, the old one plays"
        else -> "New brain: on this phone"
    }

    /** The sentence of an installation that failed and that he hasn't tapped away; a "no" of his own is no failure. */
    fun failedUpdate(last: LastInstall?, seenAtMs: Long): String? = last?.why?.takeIf {
        !last.ok && last.atMs != seenAtMs &&
            it != EngineInstaller.NOT_WANTED && it != EngineInstaller.ALREADY && it != EngineInstaller.OLDER
    }

    fun lastUpdate(last: LastInstall?): String? {
        if (last == null) return null
        val at = SimpleDateFormat("d MMMM, HH:mm", Locale.US).format(Date(last.atMs))
        val what = if (last.ok) "${last.what.ifEmpty { "A file" }} was installed." else last.why
        return "Last update, $at: $what"
    }

    /** The tracker's words about the game, without its counting of half-moves. */
    fun gameLine(gameStatus: String): String = gameStatus.replace(Regex(" \\((ply \\d+|\\d+ plies)\\)"), "")

    fun question(offer: EngineInstaller.Offer): String {
        val day = if (offer.at > 0L) " of " + SimpleDateFormat("d MMMM", Locale.US).format(Date(offer.at * 1000)) else ""
        return "Install ${offer.name}$day?"
    }

    fun details(offer: EngineInstaller.Offer): String = listOfNotNull(
        "This is older than what is on the phone.".takeIf { offer.older },
        offer.news.joinToString("\n") { "• $it" }.ifEmpty { null }
    ).joinToString("\n\n")
}
