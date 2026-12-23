package replay

object Scenarios {
    private val RESULTS = listOf(
        "White won by resignation", "Black resigned", "You won on time", "Draw by agreement", "0-1 Black is victorious", "Game aborted",
        "Opponent timed out", "Draw by repetition", "1-0", "Stalemate", "game abandoned", "Checkmate - White wins"
    )

    /** Games with random moves and random trouble. */
    fun random(n: Int): List<Spec> = (0 until n).map { i ->
        val r = java.util.Random(i * 7717L + 5)
        Spec(
            name = "random-$i", seed = i.toLong() + 1,
            w = if (r.nextInt(3) == 0) 610 else 544, h = if (r.nextInt(2) == 0) 1170 else 1328,
            rowPad = if (r.nextInt(3) == 0) 28 else 0, theme = r.nextInt(3), userWhite = r.nextBoolean(),
            clockMs = listOf(600_000L, 300_000L, 180_000L, 60_000L, 30_000L, 12_000L, null)[r.nextInt(7)],
            incMs = listOf(0L, 0L, 0L, 2_000L, 5_000L)[r.nextInt(5)],
            plies = 16 + r.nextInt(50), moveList = r.nextInt(3) != 0,
            trouble = listOf(0.0, 0.08, 0.2)[r.nextInt(3)],
            ending = if (r.nextInt(6) == 0) "flag" else if (r.nextInt(5) == 0) "none" else RESULTS[r.nextInt(RESULTS.size)],
            resultPlace = listOf("below", "strip", "board", "top")[r.nextInt(4)],
            followMoodfish = r.nextDouble(), quick = r.nextInt(3) != 0, margin = if (r.nextInt(4) == 0) 20 else 0,
            ocrDelayMs = 0
        )
    }

    /** The cases run_check_suite.py checks on the phones, drawn. */
    fun named(): List<Spec> {
        fun s(name: String, clock: Long? = 600_000, inc: Long = 0, white: Boolean = true, theme: Int = 0, prefs: Map<String, Any> = emptyMap(), f: Game.() -> Unit) =
            Spec(name, 900 + name.hashCode() % 90L, clockMs = clock, incMs = inc, userWhite = white, theme = theme, script = f, prefs = prefs)
        fun Game.line(vararg ms: String) { for (m in ms) { if (pos.white == userWhite) { waitMove(); pass(400) } else pass(900); play(m); pass(800) } }
        return listOf(
            s("repetition-to-startpos") { pass(1000); line("g1f3", "g8f6", "f3g1", "f6g8"); waitMove(); pass(1000); line("e2e4", "e7e5") },
            s("startpos-blip-clocks-run") { pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); val k = moves; val p = pos; setPosition(emptyList()); pass(1000); setPosition(k); pos = p; pass(800); line("d2d3", "d7d6"); waitMove() },
            s("startpos-6s-clocks-run") { pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); val k = moves; setPosition(emptyList()); pass(6200); setPosition(k); pass(1500); line("d2d3", "d7d6"); waitMove() },
            s("startpos-no-clock-held", clock = null) { pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); setPosition(emptyList()); pass(6500); waitMove() },
            s("real-new-game-mid-game") { pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); pass(6000); newGame(); waitMove(); line("d2d4", "d7d5") },
            s("low-clock-1.5") { myMs = 1500; oppMs = 30_000; pass(1200); waitMove(); play("e2e4"); pass(900) },
            s("low-clock-2.0") { myMs = 2000; oppMs = 30_000; pass(1200); waitMove(); play("e2e4"); pass(900) },
            s("low-clock-2.8") { myMs = 2800; oppMs = 30_000; pass(1200); waitMove(); play("e2e4"); pass(900) },
            s("increment-5", inc = 5_000) { pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1b5", "a7a6", "b5a4", "g8f6"); waitMove() },
            s("castle-ep-promotion", white = false, theme = 1) {
                pass(1000)
                line("e2e4", "a7a6", "e4e5", "d7d5", "e5d6", "g8f6", "d6c7", "e7e6", "c7b8q", "f8e7", "g1f3", "e8g8", "f1e2", "b7b5", "e1g1", "a8b8"); waitMove()
            },
            s("undo-two") { pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); setPosition(moves.dropLast(2)); pass(2000); waitMove(); line("d2d4", "e5d4") },
            s("premove-pair") { pass(1000); line("e2e4", "e7e5"); waitMove(); play("g1f3"); play("b8c6"); pass(800); waitMove(); play("f1c4"); play("f8c5"); pass(1500); waitMove() },
            s("long-popup-recovers") { pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); popup = Triple("Settings", "board", 1); pass(5000); popup = null; pass(1500); waitMove(); line("f1c4", "f8c5") },
            s("lost-then-new-game") { pass(1000); line("e2e4", "e7e5"); setPosition(listOf("d2d4", "d7d5", "c2c4", "e7e6", "b1c3", "g8f6")); pass(6000); newGame(); pass(1500); waitMove(); line("e2e4", "c7c5") },
            s("away-and-back") { pass(1000); line("e2e4", "e7e5"); waitMove(); boardGone = true; pass(35_000); boardGone = false; pass(1500); waitMove(); line("g1f3", "b8c6") },
            s("mid-game-start") { setPosition(listOf("e2e4", "e7e5", "g1f3")); pass(4000); newGame(); pass(1500); waitMove() },
            s("fools-mate", white = false) { pass(1000); line("f2f3", "e7e5", "g2g4", "d8h4"); pass(5000) },
            s("scholars-mate") { pass(1000); line("e2e4", "e7e5", "f1c4", "b8c6", "d1h5", "g8f6", "h5f7"); pass(5000); newGame(); pass(1500); waitMove() },
            s("opponent-flags") { blink = true; oppMs = 6_000; pass(1000); line("e2e4", "e7e5"); waitMove(); play("g1f3"); pass(9_000); running = false; pass(4000) },
            s("i-flag") { blink = true; myMs = 7_000; pass(1000); line("e2e4", "e7e5"); pass(10_000); running = false; pass(4000) },
            s("opponent-flags-slowly", clock = 45_000) { blink = true; pass(1000); line("e2e4", "e7e5"); waitMove(); play("g1f3"); pass(50_000); running = false; pass(4000) },
            s("result-on-static-screen") { pass(1000); line("e2e4", "e7e5"); running = false; popup = Triple("White won by resignation", "below", 1); pass(8000); popup = null; newGame(); pass(3000) },
            s("result-in-strip") { blink = true; pass(1000); line("e2e4", "e7e5"); running = false; popup = Triple("White won by resignation", "strip", 1); pass(8000); popup = null; newGame(); pass(3000) },
            s("result-while-thinking") { blink = true; pass(1000); line("e2e4", "e7e5"); popup = Triple("Black resigned", "below", 1); pass(5000); popup = null; newGame(); pass(3000) },
            s("result-after-chat") { blink = true; pass(1000); line("e2e4", "e7e5"); popup = Triple("hello there", "below", 1); pass(5000); popup = Triple("Draw by agreement", "below", 2); pass(5000); popup = null; newGame(); pass(3000) },
            s("result-stays-into-new-game") { blink = true; pass(1000); line("e2e4", "e7e5", "g1f3"); running = false; popup = Triple("0-1", "below", 1); pass(5000); val p = popup; newGame(); popup = p; pass(2500); waitMove(); line("e2e4", "e7e5"); pass(4000) },
            s("no-clock", clock = null) { pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1b5", "a7a6"); waitMove(); popup = Triple("You won", "below", 1); pass(5000) },
            s("full-power-persistent", prefs = mapOf("moodfish_full_power" to true, "moodfish_mode" to "Persistent")) { pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove() }
        )
    }

    /** The two phones' real screen sizes. */
    fun phones(): List<Spec> = listOf(
        Spec("oneplus-13", 51, w = 1440, h = 3168, dpi = 560, rowPad = 0, plies = 10, clockMs = 300_000, ending = "White won by resignation", trouble = 0.1),
        Spec("oneplus-13-black", 52, w = 1440, h = 3168, dpi = 560, rowPad = 32, plies = 10, clockMs = 60_000, incMs = 2000, userWhite = false, theme = 1, ending = "0-1"),
        Spec("xiaomi-17", 53, w = 1220, h = 2656, dpi = 520, rowPad = 4, plies = 10, clockMs = 600_000, ending = "Draw by agreement", resultPlace = "strip"),
        Spec("xiaomi-17-list-off", 54, w = 1220, h = 2656, dpi = 520, rowPad = 60, plies = 10, clockMs = 30_000, moveList = false, theme = 2, ending = "flag"),
        // The game battery_run.py plays: a half-move every 12 s. Its totals say how much a switch saves in a calm game.
        Spec("steady-game", 55, w = 1220, h = 2656, dpi = 520, rowPad = 4, clockMs = 600_000, script = {
            pass(1000)
            for (m in STEADY.split(" ")) { play(m); pass(12_000) }
        })
    )

    private const val STEADY = "e2e4 e7e5 g1f3 b8c6 f1b5 a7a6 b5a4 g8f6 e1g1 f8e7 f1e1 b7b5 a4b3 d7d6 c2c3 e8g8 h2h3 c6a5 b3c2 c7c5 " +
        "d2d4 d8c7 b1d2 c5d4 c3d4 a5c6 d2b3 a6a5 c1e3 a5a4 b3d2 c8d7 a1c1 c7b7 d2f1 f8e8 f1g3 h7h6 d4d5 c6b4"

    fun pick(what: String): List<Spec> = when (what) {
        "named" -> named()
        "phones" -> phones()
        "random" -> random(120)
        "quick" -> named() + random(12)
        else -> named() + phones() + random(120)
    }
}
