#!/usr/bin/env python3
"""The settings of the human brain, used on the phone as a finger would: are they drawn, do they answer a tap, is grey what can't be chosen,
is hidden what doesn't matter?

    PY verification/settings_check.py --serial S --out verification/results/settings_<phone>.json [--no-weights]

Needs app 2.0.0 (debug build), the screen on and unlocked, the overlay closed, the new brain chosen (as it is from the start) and a Python with
numpy (Next Move's .venv-allie has it). Chooses the old brain, turns the AI chip off and on, chooses the new one again, and leaves every setting as
it was. The phone is in dark mode meanwhile, whose colours are checked. With --no-weights the new brain must be grey, say that its file is missing,
and the old brain's settings must work. The settings are found by "[name=value]" at the end of their description, the engine's own names."""
from __future__ import annotations

import argparse
import json
import re
import subprocess
import time
import xml.etree.ElementTree as ET
from pathlib import Path

import numpy as np

PKG = "com.chess.overlay"
KNOB = dict(on=(0x4C, 0xAF, 0x50), off=(0xC3, 0xCA, 0xD4), grey=(0x5A, 0x64, 0x72)); WORDS = dict(live=(0xEA, 0xEA, 0xEA), grey=(0x6B, 0x73, 0x80))      # res/color
NEW, OLD, CHIP = "[Brain=Allie]", "[Brain=Classic]", "switchAiChip"
MODES = ("[Mode=Calm]", "[Mode=Persistent]")
ALL = (NEW, OLD, *MODES, CHIP)


class Phone:
    def __init__(self, serial: str): self.adb = ["adb", "-s", serial]

    def raw(self, *command: str) -> bytes: return subprocess.run([*self.adb, "exec-out", *command], stdin=subprocess.DEVNULL, capture_output=True, timeout=60).stdout

    def sh(self, *command: str) -> str: return self.raw(*command).decode(errors="replace")

    def tap(self, x: int, y: int): self.sh("input", "tap", str(x), str(y)); time.sleep(1.)

    def nodes(self) -> dict[str, dict]:
        """The settings and notes that are on the screen now, by name."""
        out = {}
        for _ in range(3):
            self.sh("rm", "-f", "/sdcard/ui.xml")
            self.sh("uiautomator", "dump", "/sdcard/ui.xml"); text = self.sh("cat", "/sdcard/ui.xml")
            try: root = ET.fromstring(text[text.index("<?xml"):])
            except (ValueError, ET.ParseError): time.sleep(1); continue
            for n in root.iter("node"):
                ident, desc, words = n.get("resource-id", "").split("/")[-1], n.get("content-desc", ""), n.get("text", "")
                name = next((x for x in ALL if x == ident or (x.startswith("[") and desc.endswith(x))), None)
                if name is None and "brain's file is missing" in words: name = "missing note"
                if name: out[name] = dict({k: n.get(k) == "true" for k in ("enabled", "clickable", "checkable", "checked")}, text=words, box=[int(x) for x in re.findall(r"-?\d+", n.get("bounds"))])
            break
        return out

    def picture(self) -> np.ndarray:
        """The screen in sRGB, the colours res/color is written in. Phones with a wide-colour screen (Xiaomi 17) hand the picture over in Display P3: the header says so (2)."""
        b = self.raw("screencap"); w, h, _, space = np.frombuffer(b[:16], "<u4"); img = np.frombuffer(b[-int(w) * int(h) * 4:], np.uint8).reshape(int(h), int(w), 4)[..., :3]
        return srgb(img) if space == 2 and len(b) == 16 + int(w) * int(h) * 4 else img.astype(int)

    def prefs(self) -> list[str]: return sorted(self.sh("run-as", PKG, "cat", "shared_prefs/chess_overlay_prefs.xml").splitlines())


def srgb(p3: np.ndarray) -> np.ndarray:
    """Display P3 to sRGB, 8 bits each."""
    x = np.arange(256) / 255; light = np.where(x <= .04045, x / 12.92, ((x + .055) / 1.055) ** 2.4)[p3]
    y = np.clip(light @ np.array([[1.22494, -.22494, 0.], [-.04206, 1.04206, 0.], [-.01964, -.07864, 1.09828]]).T, 0, 1); return np.rint(255 * np.where(y <= .0031308, 12.92 * y, 1.055 * y ** (1 / 2.4) - .055)).astype(int)


def painted(img: np.ndarray, box: list[int], colour: tuple, right_side: bool = False) -> int:
    """How many pixels of the box have the colour (its right end only, where a switch has its knob)."""
    x0, y0, x1, y1 = box; x0 = max(x0, x1 - 260) if right_side else x0; return int((np.abs(img[y0:y1, x0:x1] - np.array(colour)).max(-1) <= 6).sum())


def main() -> int:
    a = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter); a.add_argument("--serial", required=True); a.add_argument("--out", type=Path, required=True); a.add_argument("--no-weights", action="store_true"); a = a.parse_args(); p = Phone(a.serial); steps: dict[str, dict] = {}
    p.sh("am", "start", "-n", f"{PKG}/.MainActivity"); time.sleep(2.5); w, h = map(int, re.findall(r"(\d+)x(\d+)", p.sh("wm", "size"))[-1]); before = p.prefs()

    def swipe(up: bool): y0, y1 = (.7, .45) if up else (.45, .85); p.sh("input", "swipe", str(w // 2), str(int(h * y0)), str(w // 2), str(int(h * y1)), "300"); time.sleep(.8)

    def scan(wanted: str | None = None) -> dict[str, dict]:
        """Down the whole page from its top: every setting that shows, with its pixels counted where it was whole. Stops at `wanted`."""
        for _ in range(8): swipe(False)
        found: dict[str, dict] = {}; last = None
        for _ in range(30):
            n = p.nodes(); img = p.picture()
            for name, s in n.items():
                x0, y0, x1, y1 = s["box"]
                if name in found or not (h * .07 < y0 < y1 < h * .93): continue
                found[name] = dict(s, **{f"knob_{c}": painted(img, s["box"], KNOB[c], True) for c in KNOB}, **{f"words_{c}": painted(img, s["box"], WORDS[c]) for c in WORDS})
                if name == wanted: return found
            if n == last and last: break
            last = n; swipe(True)
        return found

    def tap(name: str):
        s = scan(name).get(name)
        if not s: raise SystemExit(f"{name} isn't on the page")
        x0, y0, x1, y1 = s["box"]; p.tap(x1 - 60 if name == CHIP else x0 + 40, (y0 + y1) // 2)

    def look(step: str, want: dict[str, str], missing: bool = False):
        """want: name -> on, off, grey-on or grey-off; a name that isn't given must not be on the page."""
        n, ok = scan(), {}
        for name in ALL:
            if name not in want: ok[name] = dict(state=name not in n, shown=name in n); continue
            s = n.get(name)
            if not s: ok[name] = dict(state=False, shown=False); continue
            grey = want[name].startswith("grey"); knob = "grey" if grey else want[name]
            ok[name] = dict(state=s["enabled"] == (not grey) and s["checked"] == want[name].endswith("on") and s["clickable"], words_pixels=s["words_grey" if grey else "words_live"])
            if name == CHIP: ok[name]["knob_pixels"] = s[f"knob_{knob}"]
        note = n.get("missing note")
        good = all(v["state"] and v.get("knob_pixels", 999) >= 150 and v.get("words_pixels", 999) >= 60 for v in ok.values()) and bool(note) == missing
        steps[step] = dict(ok=good, note=note and note["text"], **ok); print("PASS" if good else "FAIL", step, json.dumps(steps[step]), flush=True)

    old = {OLD: "on", MODES[0]: None, MODES[1]: None, CHIP: "on"}
    mode = "Persistent" if any('"engine_setting:Mode">Persistent<' in x for x in before) else "Calm"
    for m in MODES: old[m] = "on" if m.endswith(f"={mode}]") else "off"
    night = p.sh("cmd", "uimode", "night").split()[-1]; p.sh("cmd", "uimode", "night", "yes"); time.sleep(2)
    try:
        if a.no_weights:
            old[NEW] = "grey-off"
            look("without the weights", old, missing=True); tap(CHIP); look("AI chip tapped off", {**old, CHIP: "off"}, missing=True); tap(CHIP); look("AI chip tapped on", old, missing=True)
        else:
            old[NEW] = "off"; new = {NEW: "on", OLD: "off"}
            look("at the start", new); tap(OLD); look("old brain chosen", old); tap(CHIP); look("AI chip tapped off", {**old, CHIP: "off"})
            tap(CHIP); look("AI chip tapped on", old); tap(NEW); look("new brain chosen", new)
    finally:
        p.sh("cmd", "uimode", "night", night)
    after = p.prefs(); keep = lambda x: [s for s in x if "engine_setting:Brain" not in s and "ai_chip" not in s]                                          # noqa: E731
    steps["everything else unchanged"] = dict(ok=bool(before) and keep(before) == keep(after)); ok = all(s["ok"] for s in steps.values())
    a.out.parent.mkdir(parents=True, exist_ok=True); a.out.write_text(json.dumps(dict(serial=a.serial, passed_all=ok, at=time.strftime("%Y-%m-%dT%H:%M:%S%z"), weights=not a.no_weights, steps=steps), indent=1)); print("ALL PASS" if ok else f"FAILED: {[k for k, v in steps.items() if not v['ok']]}", a.out); return 0 if ok else 1


if __name__ == "__main__": raise SystemExit(main())
