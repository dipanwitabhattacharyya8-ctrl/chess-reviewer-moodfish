R='/home/claude/fix/repo/'
p=R+'verification/replay/src/Fixes.kt'
t=open(p,encoding='utf-8').read()
a='''    private fun Game.markNow() { mark = newGames(); markLog = log().size }
'''
assert t.count(a)==1
t=t.replace(a,a+'''    private var shownAt = 0L
    private var seenMoving = 0

    /** Checks that a result shown at [shownAt] was logged within [ms]. */
    private fun Game.resultWithin(ms: Long): String? {
        val at = synchronized(v.timedLog) { v.timedLog.firstOrNull { it.second.startsWith("GAME_LOG_ADDED ") } }?.let { it.first.toString().toLong() - shownAt }
        return if (at == null) "the result was never logged" else if (at > ms) "the result was logged only after $at ms" else null
    }

    /** The game ends 1.2 s after the user's move, right after a text scan, and then nothing on the screen moves. */
    private fun Game.endsOnStillScreen() {
        pass(1000); line("e2e4", "e7e5"); waitMove(); pass(400); play("g1f3"); pass(1200)
        running = false; popup = Triple("White won by resignation", "top", 1); shownAt = Sim.now; pass(8000)
    }

    /** Scrolls the page slowly under the arrow, then leaves it still. */
    private fun Game.slowScroll() {
        pass(1000); line("e2e4", "e7e5", "g1f3", "b8c6"); waitMove(); pass(600); seenMoving = 0
        repeat(12) { n -> scroll(-14); pass(200); if (n > 0 && v.call(v.service, "getArrowMask") != null) seenMoving++ }
        pass(1500)
    }

    private fun Game.scrolledArrow(): String? = when {
        seenMoving > 0 -> "the arrow showed at $seenMoving of 11 looks while the board moved"
        v.call(v.service, "getArrowMask") == null -> "no arrow 1.5 s after the board stopped"
        log().none { it.startsWith("ARROW_MOVED_WITH_BOARD ") } -> "no ARROW_MOVED_WITH_BOARD line"
        else -> arrowOffSquare()
    }
''')
b='''        // F18: another app opens the main screen with the bench extras.'''
assert t.count(b)==1
ALL='listOf("battery_c1", "battery_c9", "battery_c10", "battery_c2c3")'
t=t.replace(b,'''        // F20: a result that comes less than 3 s after the last text scan, on a screen that then stays still.
        s("F20", "result-on-still-screen", script = { endsOnStillScreen() }, check = { resultWithin(5000) }),
        s("F20", "result-on-still-screen-switches", flags = '''+ALL+''', script = { endsOnStillScreen() }, check = { resultWithin(5000) }),
        // F20: the owner leaves the page right after a result was first seen. The home screen must not be searched for a board forever.
        s("F20", "leaves-after-first-look", noBase = "1.3.0 has no second look; fails on cec18a9's code", script = {
            pass(1000); line("e2e4", "e7e5"); running = false; popup = Triple("White won by resignation", "top", 1)
            var n = 0; while (log().none { it.startsWith("RESULT_SEEN_ONCE ") } && n++ < 40) pass(200)
            boardGone = true; pass(20000)
        }, check = {
            val looks = (v.get(v.tracker, "framesNoBoard") as java.util.concurrent.atomic.AtomicLong).get()
            if (looks > 20) "a still home screen was searched for a board $looks times in 20 s" else null
        }),
        // F21: with C1 on, something covers the result at the second look, then goes away.
        s("F21", "covered-at-second-look", blink = true, flags = listOf("battery_c1"), noBase = "1.3.0 has no second look and no C1; fails on cec18a9's code", script = {
            pass(1000); line("e2e4", "e7e5"); running = false
            val result = Triple("White won by resignation", "top", 1)
            popup = result; var n = 0
            while (log().none { it.startsWith("RESULT_SEEN_ONCE ") } && n++ < 40) pass(200)
            popup = Triple("New message", "top", 2); n = 0
            while (log().none { it.startsWith("RESULT_NOT_CONFIRMED ") } && n++ < 30) pass(200)
            popup = result; shownAt = Sim.now; pass(10000)
        }, check = { resultWithin(6000) }),
        // F22: a slow scroll, with a running clock and on a page where nothing else moves.
        s("F22", "slow-scroll", script = { slowScroll() }, check = { scrolledArrow() }),
        s("F22", "slow-scroll-still-page", clock = null, script = { slowScroll() }, check = { scrolledArrow() }),
        s("F22", "slow-scroll-switches", clock = null, flags = '''+ALL+''', script = { slowScroll() }, check = { scrolledArrow() }),
        // F23: the page always shows a result-like text. It may hold the first arrow back for a moment, no later one.
        s("F23", "text-on-the-page", script = {
            pass(1000); line("e2e4", "e7e5"); popup = Triple("White wins 54%", "top", 1)
            line("g1f3", "b8c6"); markLog = log().size; line("f1c4", "f8c5", "d2d3", "d7d6"); waitMove(); pass(600)
        }, check = {
            falseResult() ?: log().drop(markLog).firstOrNull { it.startsWith("ARROW_WAITS_FOR_RESULT_CHECK ") }?.let { "an arrow waited for the page's own text: $it" }
        }),
'''+b)
open(p,'w',encoding='utf-8').write(t)
# unit test for copyInto
q=R+'overlay-reviewer/app/src/test/java/com/chess/overlay/DirectFrameTest.kt'
u=open(q,encoding='utf-8').read()
i=u.index('@Test fun clockStripsAndWholeScreenAreTheSame'); print(u[i:i+1500])
