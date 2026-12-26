for r in ('/home/claude/fix/repo/','/home/claude/fix/old/'):
    p=r+'verification/replay/src/Fixes.kt'; t=open(p,encoding='utf-8').read()
    a='s("F20", "leaves-after-first-look", noBase'; assert t.count(a)==1
    t=t.replace(a,'s("F20", "leaves-after-first-look", blink = true, noBase')
    b='            boardGone = true; pass(20000)\n        }, check = {\n            val looks'; assert t.count(b)==1
    t=t.replace(b,'            if (log().none { it.startsWith("RESULT_SEEN_ONCE ") }) error("the result was not seen")\n            blink = false; boardGone = true; pass(20000)\n        }, check = {\n            val looks')
    open(p,'w',encoding='utf-8').write(t)
