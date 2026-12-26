#!/usr/bin/env python3
"""A pretend phone with the app's settings page. MODE: ok, dead (today's fault: switches not drawn, no taps), noweights."""
import json, os, sys, struct
import numpy as np
S='/tmp/fakeadb2/state.json'; mode=os.environ.get('MODE','ok')
st=json.load(open(S)) if os.path.exists(S) else dict(scroll=0,new=True,chip=True)
a=sys.argv[4:]   # adb -s X exec-out ...
W,H=1440,3168; inst=mode!='noweights'
on=st['new'] and inst
def boxes():
    y=3400-st['scroll']; return dict(rbModeCalm=(120,y,700,y+110),rbModePersistent=(720,y,1300,y+110),switchNewBrain=(120,y+150,1320,y+320),tvNewBrain=(120,y+320,1320,y+420),switchAiChip=(120,y+450,1320,y+620))
def save(): json.dump(st,open(S,'w'))
if a[:2]==['wm','size']: print('Physical size: 1440x3168')
elif a[:2]==['input','swipe']: st['scroll']+=int(a[3])-int(a[5]); save()
elif a[:2]==['input','tap']:
    x,y=int(a[2]),int(a[3])
    for n,(x0,y0,x1,y1) in boxes().items():
        if x0<=x<x1 and y0<=y<y1 and mode!='dead':
            if n=='switchNewBrain' and inst: st['new']=not st['new']
            if n=='switchAiChip' and not on: st['chip']=not st['chip']
    save()
elif a[0]=='cat':
    print('<?xml version="1.0" encoding="UTF-8"?><hierarchy rotation="0">')
    en=dict(rbModeCalm=not on,rbModePersistent=not on,switchNewBrain=inst,tvNewBrain=True,switchAiChip=not on); ch=dict(switchNewBrain=on,switchAiChip=st['chip'],rbModeCalm=True)
    for n,(x0,y0,x1,y1) in boxes().items():
        if y0<H and y1>0: b=lambda v:'true' if v else 'false'; print(f'<node resource-id="com.chess.overlay:id/{n}" text="{n} &amp; more" enabled="{b(en[n])}" clickable="{b(n!="tvNewBrain" and mode!="dead")}" checkable="{b(n!="tvNewBrain")}" checked="{b(ch.get(n))}" bounds="[{x0},{max(0,y0)}][{x1},{min(H,y1)}]" />')
    print('</hierarchy>')
elif a[0]=='screencap':
    img=np.full((H,W,4),255,np.uint8); img[...,:3]=(0x1F,0x24,0x2C); K=dict(on=(0x4C,0xAF,0x50),off=(0xC3,0xCA,0xD4),grey=(0x5A,0x64,0x72)); T=dict(live=(0xEA,)*3,grey=(0x6B,0x73,0x80))
    for n,(x0,y0,x1,y1) in boxes().items():
        live=dict(rbModeCalm=not on,rbModePersistent=not on,switchNewBrain=inst,switchAiChip=not on).get(n,True); img[max(0,y0+40):max(0,y0+60),x0:x0+200,:3]=T['live' if live or mode=='dead' else 'grey']
        if n.startswith('switch') and mode!='dead': c=on if n=='switchNewBrain' else st['chip']; kx=x1-60 if c else x1-160; img[max(0,y0+50):max(0,y0+110),kx-30:kx+30,:3]=K['grey' if not live else 'on' if c else 'off']
    sys.stdout.buffer.write(struct.pack('<IIII',W,H,1,1)+img.tobytes())
elif a[0]=='run-as': print(f'<map>\n<int name="moodfish_elo" value="1500" />\n<boolean name="moodfish_new_brain" value="{st["new"]}" />\n</map>')
