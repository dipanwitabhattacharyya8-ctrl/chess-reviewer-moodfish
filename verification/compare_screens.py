#!/usr/bin/env python3
"""C10: compares two screenshots of the same position and arrow, one with battery_off there (C10 off) and one without.

  python3 verification/compare_screens.py off.png on.png --board 0,1173,1440,2613

Looks at the board only (left,top,right,bottom). Pass: nothing differs by more than --shades in any color. Needs Pillow.
"""
import argparse
import sys

from PIL import Image, ImageChops

ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
ap.add_argument("off")
ap.add_argument("on")
ap.add_argument("--board", required=True)
ap.add_argument("--shades", type=int, default=2)
a = ap.parse_args()
box = tuple(int(v) for v in a.board.split(","))
off, on = (Image.open(p).convert("RGB").crop(box) for p in (a.off, a.on))
diff = ImageChops.difference(off, on)
most = max(hi for _, hi in diff.getextrema())
gray = ImageChops.lighter(ImageChops.lighter(*diff.split()[:2]), diff.split()[2])
count = sum(gray.histogram()[1:])
print(f"{count} of {gray.width * gray.height} pixels differ, by at most {most} shades" + (f", inside {diff.getbbox()} of the board" if count else ""))
ok = most <= a.shades
print("PASS" if ok else "FAIL")
sys.exit(0 if ok else 1)
