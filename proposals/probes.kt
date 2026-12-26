        // ---- probes, scratch copy only ----
        s("PROBE", "inc-lookback-opp-turn", blink = true, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(5000); play("f1c4"); pass(800)
            lookBack(1, 1200); pass(800); play("f8c5"); pass(600); waitMove(); pass(500)
        }, check = { "go=" + lastGo() + " inc=" + v.get(v.tracker, "clockIncMs") + " moves ok=" + (trackerMoves() == moves) }),
        s("PROBE", "inc-lookback-my-turn", blink = true, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(6000); play("f1c4"); pass(800); play("f8c5"); pass(600); waitMove(); pass(1500)
            lookBack(2, 1500); pass(600); waitMove(); pass(500)
        }, check = { "go=" + lastGo() + " inc=" + v.get(v.tracker, "clockIncMs") + " moves ok=" + (trackerMoves() == moves) }),
        s("PROBE", "lookback-opp-moves", blink = true, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5"); waitMove(); pass(400); play("d2d3"); pass(800)
            val full = moves
            setPosition(full.dropLast(3)); pass(1500); setPosition(full + "d7d6"); pass(8000)
        }, check = { "moves ok=" + (trackerMoves() == moves) + " app=" + trackerMoves().size + " needsNew=" + cnt("NEEDS_NEW_GAME ") + " arrow=" + shownMove() }),
        s("PROBE", "stash-1ply-aborted", white = false, blink = true, script = {
            pass(1000); play("e2e4"); pass(600); waitMove(); pass(400); running = false
            popup = Triple("Game aborted", "top", 1); pass(5000); popup = null
            newGame(); pass(2500); line("e2e4", "e7e5", "g1f3", "b8c6"); running = false
            popup = Triple("White won by resignation", "top", 1); pass(6000)
        }, check = { "logAdded=" + cnt("GAME_LOG_ADDED ") + " resumedFromStash=" + cnt("RESUMED_FROM_STASH ") + " newGames=" + cnt("NEW_GAME count") + " moves ok=" + (trackerMoves() == moves) }),
        s("PROBE", "saved-noclock-bot-black", clock = null, blink = true, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400)
            boardGone = true; pass(1000); restartOverlay(); pass(3000)
            userWhite = false; newGame(); boardGone = false; probeT = Sim.now; pass(1500); play("e2e4"); pass(1000); waitMove(); pass(500)
        }, check = { "newGame=" + since("NEW_GAME count") + " app=" + trackerMoves() + " needsNew=" + cnt("NEEDS_NEW_GAME ") + " arrow=" + shownMove() }),
        s("PROBE", "saved-noclock-bot-white", clock = null, blink = true, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400)
            boardGone = true; pass(1000); restartOverlay(); pass(3000)
            newGame(); boardGone = false; probeT = Sim.now; pass(8000)
        }, check = { "newGame=" + since("NEW_GAME count") + " firstArrow=" + since("SHOW_MOVE ") + " arrow=" + shownMove() }),
        s("PROBE", "saved-clock-already-running", blink = true, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4", "f8c5"); waitMove(); pass(400)
            boardGone = true; pass(1000); restartOverlay(); pass(2000)
            newGame(); running = true; pass(3000); boardGone = false; probeT = Sim.now; pass(5000)
            val a = shownMove(); play("e2e4"); pass(900); play("e7e5"); pass(600); waitMove(); pass(500); probeA = if (a == null) 0 else 1
        }, check = { "newGame=" + since("NEW_GAME count") + " arrowBeforeMove1=" + probeA + " app=" + trackerMoves() + " needsNew=" + cnt("NEEDS_NEW_GAME ") + " ignored=" + cnt("STARTPOS_IGNORED_CLOCKS") }),
        s("PROBE", "flipped-noclock-bot", clock = null, blink = true, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400)
            userWhite = false; newGame(); probeT = Sim.now; pass(1500); play("e2e4"); pass(1000); waitMove(); pass(500)
        }, check = { "newGame=" + since("NEW_GAME count") + " app=" + trackerMoves() + " needsNew=" + cnt("NEEDS_NEW_GAME ") + " arrow=" + shownMove() }),
        s("PROBE", "neednew-noclock-bot-black", clock = null, white = false, blink = true, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f1c4"); waitMove(); pass(400)
            val k = moves
            setPosition(k + listOf("f8c5", "d2d3", "d7d6")); pass(14000)
            newGame(); probeT = Sim.now; pass(1500); play("d2d4"); pass(1000); waitMove(); pass(500)
        }, check = { "needsNewBefore=" + tl().count { it.second.startsWith("NEEDS_NEW_GAME ") && it.first < probeT } + " newGame=" + since("NEW_GAME count") + " app=" + trackerMoves() + " needsNewAfter=" + tl().count { it.second.startsWith("NEEDS_NEW_GAME ") && it.first >= probeT } + " arrow=" + shownMove() }),
        s("PROBE", "flipped-short-game-clock-runs", blink = true, script = {
            pass(1000); waitMove(); pass(1200); play("e2e4"); pass(900); play("e7e5"); pass(500)
            userWhite = false; newGame(); running = true; probeT = Sim.now; pass(6000); play("e2e4"); pass(1000); waitMove(); pass(500)
        }, check = { "newGame=" + since("NEW_GAME count") + " app=" + trackerMoves() + " needsNew=" + cnt("NEEDS_NEW_GAME ") + " arrow=" + shownMove() }),
        s("PROBE", "repetition-step-forward", blink = true, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6", "f3g1", "c6b8", "g1f3", "b8c6", "f1c4", "f8c5"); waitMove(); pass(400)
            val full = moves; val m = left(true); val o = left(false); running = false; myMs = m; oppMs = o
            setPosition(full.take(2)); pass(1200)
            for (n in 3..10) { setPosition(full.take(n)); pass(900) }
            running = true; pass(600); waitMove(); pass(300)
        }, check = { "moves ok=" + (trackerMoves() == moves) + " app=" + trackerMoves().size + " page=" + moves.size + " pos=" + lastPos() + " needsNew=" + cnt("NEEDS_NEW_GAME ") }),
        s("PROBE", "estimate-after-pause", clock = 300_000, blink = true, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400); play("f1c4"); pass(800)
            togglePause(); play("f8c5"); pass(20000); play("d2d3"); pass(900); play("d7d6"); pass(20000); play("c2c3"); pass(900)
            probeT = left(true); clockHidden = true; play("g8f6"); pass(500); togglePause(); pass(2500)
        }, check = { "go=" + lastGo() + " realMyClockMs=" + probeT + " est=" + (log().lastOrNull { it.startsWith("CLOCK_ESTIMATED") } ?: "-") }),
        s("PROBE", "takeback-other-move", blink = true, script = {
            pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(400); play("f1c4"); pass(900); play("f8c5"); pass(900)
            setPosition(moves.dropLast(2)); pass(4000); play("f1b5"); pass(900); play("a7a6"); pass(600); waitMove(); pass(300)
        }, check = { "moves ok=" + (trackerMoves() == moves) + " pos=" + lastPos() + " needsNew=" + cnt("NEEDS_NEW_GAME ") }),
        // ---- end probes ----
