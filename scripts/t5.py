p='/home/claude/fix/dev/verification/replay/src/Fixes.kt'; t=open(p,encoding='utf-8').read()
F18='        // F18: another app opens the main screen with the bench extras.'
assert t.count(F18)==1 and 'fun Game.timeOut(' not in t
t=t.replace('''    /** F24: the page's new game is tracked''','''    /** F34: a clock ran out at [shownAt]; the loss on time must be in the Game Log within 5 s. */
    private fun Game.timeOut(): String? = resultWithin(5000) ?: if (log().none { it.startsWith("CLOCK_ZERO_TIMEOUT ") }) "no CLOCK_ZERO_TIMEOUT line" else null

    /** F24: the page's new game is tracked''',1)
C1='flags = listOf("battery_c1")'
ALL='flags = listOf("battery_c1", "battery_c9", "battery_c10", "battery_c2c3")'
def jump(name,flags,mine):
    turn='play("g1f3"); pass(900); ' if not mine else ''
    side='myMs' if mine else 'oppMs'
    return f'''        s("F34", "{name}", {flags}, noBase = "C1 only", script = {{
            pass(1000); line("e2e4", "e7e5"); waitMove(); pass(400); {turn}
            {side} = 2_000L + (Sim.now - turnStart); pass(2100); running = false; {side} = 0; shownAt = Sim.now; pass(8000)
        }}, check = {{ timeOut() }}),
'''
new='''        // F34: with C1 on, a clock that jumps down (a page reload, as the phone test does it) and then runs out.
'''+jump('opponent-time-out-after-a-jump',C1,False)+jump('own-time-out-after-a-jump',C1,True)+jump('opponent-time-out-after-a-jump-all',ALL,False)+'''        // F34: with C1 on, clocks that run down in the usual way, on a page where nothing else moves.
        s("F34", "opponent-time-out", clock = 40_000, '''+C1+''', noBase = "C1 only", script = {
            pass(1000); line("e2e4", "e7e5"); waitMove(); pass(400); play("g1f3"); pass(left(false)); running = false; oppMs = 0; shownAt = Sim.now; pass(8000)
        }, check = { timeOut() }),
        s("F34", "own-time-out", clock = 40_000, '''+C1+''', noBase = "C1 only", script = {
            pass(1000); line("e2e4", "e7e5"); pass(left(true)); running = false; myMs = 0; shownAt = Sim.now; pass(8000)
        }, check = { timeOut() }),
'''
t=t.replace(F18,new+F18); open(p,'w',encoding='utf-8').write(t)
