package com.chess.overlay

import org.junit.Test

/** Prints what the result reader makes of each end text of Moodfish Online (static/game.js, resultText). Not a test: a look. */
class OwnWebsiteProbeTest {
    private fun page(status: String, vararg result: String, opp: String = "Harbor 472", tag: String = "computer: Moodfish, level 1600") = listOf(
        "Moodfish Online", "against Moodfish, clock 5+0", opp, tag, "0:12.4", "CalmOtter42 (you)", "3:07", status, *result,
        "Resign", "New game", "1.", "e4", "e5", "2.", "Nf3", "Nc6",
        "Moodfish plays at \"Club player: about 1600\". Drag a piece or click it, then", "click where it goes.",
        "Moodfish is a chess engine (a computer program), not a person. No engine help on", "this site: no evaluations, no hints, no analysis."
    )

    private fun show(what: String, lines: List<String>) {
        for (white in listOf(true, false)) {
            val r = GameResultReader.parseResultLines(lines, white)
            println("PROBE ${if (white) "W" else "B"} | $what | ${r?.let { "${it.resultLabel}/${it.endedBy} match='${it.matchedText}'" } ?: "nothing"}")
        }
    }

    @Test fun look() {
        val n = "Harbor 472"
        val texts = listOf(
            "Checkmate. You win!", "Checkmate. $n wins.", "$n resigned. You win!", "You resigned.", "Moodfish resigns. You win.",
            "$n ran out of time. You win!", "Your time ran out. $n wins.", "Time ran out, but the other side can't checkmate: draw.",
            "Stalemate: draw.", "Neither side can checkmate: draw.", "The same position came up three times: draw.",
            "Fifty moves without a capture or pawn move: draw.", "Draw.", "Game over.", "The game was stopped because nobody was playing.",
            "The game was cancelled.", "The game was stopped.", "Checkmate. Full power wins.", "$n resigned. Full power wins.",
            "$n ran out of time. Full power wins.", "Full power's time ran out. $n wins."
        )
        for (t in texts) show(t, page(if (t.startsWith("Moodfish resigns")) "Moodfish resigns" else "Game over", t))
        // alone, without the page around it
        for (t in texts.take(13)) show("ALONE $t", listOf(t))
        // broken in two where a narrow box would break it
        show("BROKEN You resigned.", page("Game over", "You", "resigned."))
        show("BROKEN Checkmate. You win!", page("Game over", "Checkmate. You", "win!"))
        show("BROKEN Checkmate. / You win!", page("Game over", "Checkmate.", "You win!"))
        show("BROKEN long name resigned. You / win!", page("Game over", "Wilhelmina-Josephine resigned. You", "win!", opp = "Wilhelmina-Josephine", tag = ""))
        show("BROKEN ran out of time. You / win!", page("Game over", "Wilhelmina-Josephine ran out of time. You", "win!", opp = "Wilhelmina-Josephine", tag = ""))
        show("BROKEN ran out of / time. You win!", page("Game over", "Wilhelmina-Josephine ran out of", "time. You win!", opp = "Wilhelmina-Josephine", tag = ""))
        // names that are result words
        for (name in listOf("White", "Black", "Draw", "You", "Opponent", "Friend", "Your friend", "Stalemate", "J. Smith", "Mate-in-1")) {
            show("NAME '$name' Checkmate. $name wins.", page("Game over", "Checkmate. $name wins.", opp = name, tag = ""))
            show("NAME '$name' Your time ran out. $name wins.", page("Game over", "Your time ran out. $name wins.", opp = name, tag = ""))
            show("NAME '$name' resigned. You win!", page("Game over", "$name resigned. You win!", opp = name, tag = ""))
            show("NAME '$name' DURING to move", page("$name to move", opp = name, tag = ""))
            show("NAME '$name' DURING thinking", page("$name is thinking...", opp = name, tag = "computer: Stockfish 19, full power"))
        }
        for (s in listOf("Your move", "Moodfish is thinking...", "Stockfish is thinking...", "Full power is thinking...", "Waiting for your friend to join...",
            "Moodfish is getting ready...", "Stockfish is getting ready (this can take half a minute)...", "Connection problem, retrying...",
            "That move isn't legal.", "It isn't your turn.", "The game isn't in progress.", "Click again to resign")) show("STATUS $s", page(s))
    }
}
