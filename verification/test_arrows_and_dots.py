#!/usr/bin/env python3
"""Verify indication arrows, OverlayArrowMask (S1), legal-move dot filter, Black orientation, and stash recovery."""
import argparse
import re
import shutil
import subprocess
import sys
import time
from pathlib import Path

from app_events import AppEvents, old_files_left

ADB = "/home/amitava/projects/moodfish-v3/.build-tools/android-sdk/platform-tools/adb"
if not Path(ADB).exists():          # outside the box
    ADB = shutil.which("adb") or ADB
SERIAL = ""  # --serial; no default, or a run could land on the owner's own phone
PKG = "com.chess.overlay"
BASE = "http://127.0.0.1:8765/clock_test.html"
TOP = 973
SQ = 152.5
OUT = Path("/home/amitava/projects/moodfish-v3/verification")


def sh(*args):
    return subprocess.run([ADB, "-s", SERIAL, "shell"] + list(args), text=True, errors="replace", capture_output=True)


def command(line, timeout=30.0):
    return subprocess.run([ADB, "-s", SERIAL, "shell", line], text=True, errors="replace", capture_output=True, timeout=timeout).stdout


EVENTS = AppEvents(command)


def tap(x, y, wait=0.25):
    sh("input", "tap", str(int(x)), str(int(y)))
    time.sleep(wait)


def sq_center(sq, user_is_white=True):
    f = ord(sq[0]) - ord("a")
    r = int(sq[1]) - 1
    col = f if user_is_white else 7 - f
    row = (7 - r) if user_is_white else r
    return int((col + 0.5) * SQ), int(TOP + (row + 0.5) * SQ)


def play(uci, user_is_white=True, wait=0.8):
    x1, y1 = sq_center(uci[:2], user_is_white)
    x2, y2 = sq_center(uci[2:4], user_is_white)
    tap(x1, y1, 0.22)
    tap(x2, y2, wait)


def open_url(url, wait=2.2):
    sh("am", "start", "-a", "android.intent.action.VIEW", "-d", f"'{url}'", "org.mozilla.firefox")
    time.sleep(wait)


def read_log():
    return EVENTS.read()


def shot(name):
    remote = f"/sdcard/{name}"
    sh("screencap", "-p", remote)
    subprocess.run([ADB, "-s", SERIAL, "pull", remote, str(OUT / name)], check=True, capture_output=True)
    sh("rm", "-f", remote)


def dump_xml():
    sh("rm", "-f", "/sdcard/ui.xml")
    sh("uiautomator", "dump", "/sdcard/ui.xml")
    return sh("cat", "/sdcard/ui.xml").stdout


def find_btn(label):
    pat = rf'text="{label}"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"'
    xml = dump_xml()
    m = re.search(pat, xml)
    if m:
        return (int(m.group(1)) + int(m.group(3))) // 2, (int(m.group(2)) + int(m.group(4))) // 2
    for d in ("down", "up"):
        for _ in range(3):
            if d == "down":
                sh("input", "swipe", "610", "2050", "610", "580", "260")
            else:
                sh("input", "swipe", "610", "580", "610", "2050", "260")
            time.sleep(0.35)
            xml = dump_xml()
            m = re.search(pat, xml)
            if m:
                return (int(m.group(1)) + int(m.group(3))) // 2, (int(m.group(2)) + int(m.group(4))) // 2
    return None


def wait_log(sub, since, timeout=18.0):
    t0 = time.monotonic()
    while time.monotonic() - t0 < timeout:
        chunk = read_log()[since:]
        if sub in chunk:
            return True, chunk
        time.sleep(0.3)
    return False, read_log()[since:]


def main():
    ok_all = True
    sh("am", "force-stop", PKG)
    open_url(f"{BASE}?tc=5+5&ts={int(time.time())}_w", 3.0)

    sh("am", "start", "-n", f"{PKG}/.MainActivity")
    for _ in range(10):
        time.sleep(0.5)
        if 'package="com.chess.overlay"' in dump_xml():
            break
    b = find_btn("Start overlay")
    assert b, "Start overlay not found"
    tap(b[0], b[1], 0.9)
    xml = dump_xml()
    if 'text="Stop overlay"' not in xml:
        m = re.search(r'text="(?:Cast|Share screen|Start now)"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
        assert m, "Share screen button not found"
        tap((int(m.group(1)) + int(m.group(3))) // 2, (int(m.group(2)) + int(m.group(4))) // 2, 0.4)
    EVENTS.debug(True)
    sh("am", "start", "-n", "org.mozilla.firefox/.App")
    time.sleep(0.8)

    ok_r, _ = wait_log("READY Moodfish initialized", 0, 120.0)
    ok_mv, c_w = wait_log("SHOW_MOVE", 0, 20.0)
    time.sleep(0.4)
    shot("xi_arrow_white.png")
    print(f"[1] White startpos arrow: ready={ok_r} show_move={ok_mv} lines={[l for l in c_w.splitlines() if 'NEW_GAME' in l or 'SHOW_MOVE' in l]}")
    ok_all &= ok_r and ok_mv

    # 2. Leave arrow on screen for 4 s -> verify ZERO TRANSIENT_DIFF / NEEDS_NEW_GAME (S1)
    l2 = len(read_log())
    time.sleep(4.0)
    c2 = read_log()[l2:]
    up2 = "OverlayService" in sh("dumpsys", "activity", "services", PKG).stdout
    st2 = command(f"dumpsys activity service {PKG}/.OverlayService json")
    s1_clean = up2 and ('"seen":true' in st2) and ('"arrow":"shown"' in st2) and ("TRANSIENT_DIFF" not in c2) and ("NEEDS_NEW_GAME" not in c2)
    print(f"[2] Arrow S1 self-interference (4 s idle): clean={s1_clean} up={up2}")
    ok_all &= s1_clean

    # 3a. Short mid-game blip (< 3.2 s effective grace) keeps the current game going, then 6 Chess.com-style 14% dots stay clean
    l3a = len(read_log())
    open_url(f"{BASE}?mid=1&ts={int(time.time())}_blip", 0.9)
    open_url(f"{BASE}?tc=5+5&dots=e3,e4,d3,d4,c3,c4&ts={int(time.time())}_dots_blip", 2.0)
    time.sleep(1.2)
    c3a = read_log()[l3a:]
    up3a = "OverlayService" in sh("dumpsys", "activity", "services", PKG).stdout
    st3a = command(f"dumpsys activity service {PKG}/.OverlayService json")
    blip_kept = up3a and ('"seen":true' in st3a) and ("NEEDS_NEW_GAME" not in c3a) and ("NEW_GAME" not in c3a)
    shot("xi_dots_startpos.png")
    print(f"[3a] Short blip (<3.2 s) + 6 legal-move dots keeps game: ok={blip_kept} up={up3a} transient={'TRANSIENT_DIFF' in c3a} needs_new={'NEEDS_NEW_GAME' in c3a}")
    ok_all &= blip_kept

    # 3b. Longer mid-game board (3.5 s; tight vs ~3.2 s effective grace + render) triggers "Needs a new game" (or stash recovery if plies > 0),
    # and returning to startpos with 6 legal-move dots starts a fresh NEW_GAME cleanly.
    l3b = len(read_log())
    open_url(f"{BASE}?mid=1&ts={int(time.time())}_mid_long", 3.5)
    ok_nng, c3b_mid = wait_log("NEEDS_NEW_GAME", l3b, 8.0)
    ok_triggered = ok_nng or ("STASHED_FOR_RECOVERY" in c3b_mid)
    l3b_back = len(read_log())
    open_url(f"{BASE}?tc=5+5&dots=e3,e4,d3,d4,c3,c4&ts={int(time.time())}_dots_after", 2.0)
    ok_ng_dots, _ = wait_log("NEW_GAME", l3b_back, 12.0)
    ok_d, c3b_after = wait_log("SHOW_MOVE", l3b_back, 18.0)
    time.sleep(1.2)
    c3b_tail = read_log()[l3b_back:]
    after_ng = c3b_tail[c3b_tail.find("NEW_GAME"):] if "NEW_GAME" in c3b_tail else ""
    dots_clean = ok_triggered and ok_ng_dots and ok_d and bool(after_ng) and ("SHOW_MOVE" in after_ng) and ("NEEDS_NEW_GAME" not in after_ng)
    print(f"[3b] Long mid-game (3.5 s) -> NEEDS_NEW_GAME/stash + fresh dots NEW_GAME: ok={dots_clean} triggered={ok_triggered} new_game={ok_ng_dots} show_move={ok_d}")
    ok_all &= dots_clean

    # 4. Black-bottom startpos + opponent plays e2e4 -> Black arrow + 4 s stability
    l4 = len(read_log())
    open_url(f"{BASE}?tc=5+5&flip=1&ts={int(time.time())}_blk", 2.0)
    ok_ng_b, c4 = wait_log("userIsWhite=false", l4, 12.0)
    play("e2e4", user_is_white=False, wait=0.8)
    ok_bm, c4_bm = wait_log("SHOW_MOVE", l4, 18.0)
    time.sleep(0.4)
    shot("xi_arrow_black.png")
    time.sleep(3.5)
    c4_end = read_log()[l4:]
    up4 = "OverlayService" in sh("dumpsys", "activity", "services", PKG).stdout
    blk_clean = up4 and ok_ng_b and ok_bm and bool(re.search(r"SHOW_MOVE \S+ plies=1\b", c4_bm)) and ("NEEDS_NEW_GAME" not in c4_end) and ("TRANSIENT_DIFF" not in c4_end)
    print(f"[4] Black startpos + arrow + 3.5 s idle: ok={blk_clean} lines={[l for l in c4_end.splitlines() if 'NEW_GAME' in l or 'MOVE_OPP' in l or 'SHOW_MOVE' in l]}")
    ok_all &= blk_clean

    # 5. Stash recovery: show ?mid=1 for 3.2 s -> STASHED_FOR_RECOVERY -> return to exact ?tc=5+5&flip=1&moves=e2e4
    l5 = len(read_log())
    open_url(f"{BASE}?mid=1&ts={int(time.time())}_stash_mid", 3.5)
    ok_st, c5_st = wait_log("STASHED_FOR_RECOVERY", l5, 10.0)
    open_url(f"{BASE}?tc=5+5&flip=1&moves=e2e4&ts={int(time.time())}_stash_back", 2.5)
    ok_rs, c5_rs = wait_log("RESUMED_FROM_STASH", l5, 10.0)
    no_ucn = ">>> ucinewgame" not in c5_rs
    print(f"[5] Stash recovery after 3.5s mid-game popup: stashed={ok_st} resumed={ok_rs} no_ucinewgame={no_ucn}")
    ok_all &= ok_st and ok_rs and no_ucn

    # 6. No game is stored: none of the old files is in the app's folder
    left = old_files_left(command)
    print(f"[6] No moves or games in the app's files: ok={not left} left={left}")
    ok_all &= not left

    # Clean stop overlay via button
    sh("am", "start", "-n", f"{PKG}/.MainActivity")
    time.sleep(0.7)
    sb = find_btn("Stop overlay")
    if sb:
        EVENTS.debug(False)
        tap(sb[0], sb[1], 0.8)

    print(f"OVERALL: {'PASS' if ok_all else 'FAIL'}")
    return 0 if ok_all else 1


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--serial", required=True)
    ap.add_argument("--top", type=float, default=TOP, help="y of the board's upper edge (OnePlus 13: 1173)")
    ap.add_argument("--sq", type=float, default=SQ, help="width of a square (OnePlus 13: 180)")
    ap.add_argument("--out", type=Path, default=OUT, help="folder for the pictures")
    args = ap.parse_args()
    SERIAL, TOP, SQ, OUT = args.serial, args.top, args.sq, args.out
    try:
        code = main()
    finally:
        EVENTS.debug_off_at_the_end()
    sys.exit(code)
