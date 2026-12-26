import subprocess,re
R='/home/claude/fix/repo/'; A='overlay-reviewer/app/src/main/java/com/chess/overlay/'; T=A+'ScreenBoardTracker.kt'; S=A+'ScreenFrame.kt'
F='verification/replay/src/Fixes.kt'; C='verification/replay/src/Compare.kt'; U='overlay-reviewer/app/src/test/java/com/chess/overlay/DirectFrameTest.kt'
rd=lambda p:open(R+p,encoding='utf-8').read()
def wr(p,t): open(R+p,'w',encoding='utf-8').write(t)
def git(*a): return subprocess.run(['git','-C',R[:-1],*a],check=True,capture_output=True,text=True).stdout
final={p:rd(p) for p in (T,S,F,C,U)}
base={p:git('show','HEAD:'+p) for p in final}
src=open('/home/claude/fix/patch.py',encoding='utf-8').read()
ns={}; got=[]
exec(src.split("sub(J+'ScreenFrame.kt'")[0].replace('def sub(path, pairs):','def _old(path, pairs):'),ns)
def cap(path,pairs): got.append((path,pairs))
ns['sub']=cap
exec("sub(J+'ScreenFrame.kt'"+src.split("sub(J+'ScreenFrame.kt'")[1].replace("print('patched')",''),ns)
tp=[p for path,ps in got if path.endswith('Tracker.kt') for p in ps]
def pick(*keys):
    out=[p for p in tp if any(k in p[0] for k in keys)]
    assert len(out)==len(keys),(keys,len(out)); return out
def app(t,pairs):
    for o,n in pairs:
        assert t.count(o)==1,(t.count(o),o[:80]); t=t.replace(o,n)
    return t
def commit(msg,files):
    for p,t in files.items(): wr(p,t)
    git('add',*files); git('commit','-q','-m',msg)
# --- test blocks
ft=final[F]; bt=base[F]
def between(t,a,b): i=t.index(a); return t[i:t.index(b,i)]
h_start=ft.index('    private var shownAt = 0L\n'); 
h_all=ft[h_start:ft.index("    }\n",ft.index('        else -> arrowOffSquare()\n'))+6]
h_shown='    private var shownAt = 0L\n'
h_within=between(ft,'    /** Checks that a result shown at [shownAt]','    /** The game ends 1.2 s after')
h_scroll='    private var seenMoving = 0\n\n'+between(ft,'    /** Scrolls the page slowly under the arrow','    private fun Game.scrolledArrow()')+h_all[h_all.index('    private fun Game.scrolledArrow()'):]
F18='        // F18: another app opens the main screen with the bench extras.'
t20=between(ft,'        // F20: a result that comes less','        // F21: with C1 on'); t21=between(ft,'        // F21: with C1 on','        // F22: a slow scroll')
t22=between(ft,'        // F22: a slow scroll','        // F23: the page always'); t23=between(ft,'        // F23: the page always',F18)
mark='    private fun Game.markNow() { mark = newGames(); markLog = log().size }\n'
def tests(helpers,blocks): 
    t=bt.replace(mark,mark+helpers); return t.replace(F18,blocks+F18)
m23='        "F23" to listOf("RESULT_TEXT_ON_PAGE ")\n'; m22='        "F22" to listOf("STILL_SCREEN_RECHECK why=arrow_place")'
f5='"STILL_SCREEN_RECHECK why=startpos_clocks")\n'
cmp=lambda ls: base[C].replace(f5,f5[:-1]+',\n'+',\n'.join(ls)+'\n') if ls else base[C]
# F21
t=app(base[T],pick('resultGate?.onNoResultText()\n','ofCheckedFrame = true)\n'))
commit('F21: with C1 on, a result covered at the second look is read again',{T:t,F:tests(h_shown+'\n'+h_within,t21)})
# F23
t=app(t,pick('private data class ResultSighting','private val falseResults','pendingResult = ResultSighting(key, plies, nowMs','val seen = ResultSighting(','            pendingResult = seen\n','                falseResults.clear()\n','while (pendingResult?.plies =='))
commit("F23: text that belongs to the page no longer holds every arrow back 2 s",{T:t,F:tests(h_shown+'\n'+h_within,t21+t23),C:cmp([m23.rstrip('\n')])})
# F22
t=app(t,[('    private var stillRecheckLogged: String? = null\n','    private var stillRecheckLogged: String? = null\n    /** F22: the board moved since the arrow was drawn; the arrow comes back once two looks agree on the board\'s place. */\n    private var arrowWaitsForSteadyBoard = false\n'),
 ('arrowMask: OverlayArrowMask?) {\n        if (detected == null) {\n','arrowMask: OverlayArrowMask?) {\n        arrowWaitsForSteadyBoard = false\n        if (detected == null) {\n'),
 ('            pendingResult != null -> "result"\n','            pendingResult != null -> "result"\n            arrowWaitsForSteadyBoard -> "arrow_place"\n')]+pick('if (!boundsSteady) {','currentSnapshot != null && currentSnapshot?.board == activeRev.boardSnapshot'))
commit('F22: during a scroll the arrow stays hidden until the board stands still',{T:t,F:tests(h_shown+h_scroll+'\n'+h_within,t21+t22+t23),C:cmp([m22,m23.rstrip('\n')])})
# F20 = everything else
commit('F20: a result on a screen that then stays still is read, without searching it for a board',final)
print(git('log','--oneline','-6')); print(git('status','--short') or 'clean')
