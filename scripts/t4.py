p='/home/claude/fix/dev/verification/replay/src/Fixes.kt'; t=open(p,encoding='utf-8').read()
a='''            play("f1c4"); pass(900); play("f8c5"); pass(600); waitMove(); pass(400)
        }, check = { if (shownMove() == null) "no arrow after play went on" else if (trackerMoves() != moves) "the game was not kept" else null }),
'''
assert t.count(a)==1
t=t.replace(a,'''            play("f1c4"); pass(900); play("f8c5"); pass(600); waitMove(); pass(400)
            if (shownMove() == null || trackerMoves() != moves) error("the game did not go on")
            running = false; popup = Triple("White won by resignation", "top", 1); pass(6000)
        }, check = {
            if (log().none { it.startsWith("GAME_LOG_") && it.contains("endedBy='resignation'") }) "the Game Log still has the misread time out, not the real result" else null
        }),
''')
open(p,'w',encoding='utf-8').write(t)
