#!/usr/bin/env python3
"""The settings of the human brain, used on the phone as a finger would: are the switches drawn, do they answer a tap, is grey what doesn't matter?

    PY verification/settings_check.py --serial S --out verification/results/settings_<phone>.json [--no-weights]

Needs app 1.6 (debug build), the screen on and unlocked, the overlay closed, and a Python with numpy (Next Move's .venv-allie has it). Taps the new
brain off, the AI chip off and on, the new brain on again, and leaves every setting as it was. With --no-weights the new brain's switch must be grey and
the AI chip must work."""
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
IDS = ("switchNewBrain", "tvNewBrain", "rbModeCalm", "rbModePersistent", "switchAiChip")


class Phone:
    def __init__(self, serial: str): self.adb = ["adb", "-s", serial]

    def raw(self, *command: str) -> bytes: return subprocess.run([*self.adb, "exec-out", *command], stdin=subprocess.DEVNULL, capture_output=True, timeout=60).stdout

    def sh(self, *command: str) -> str: return self.raw(*command).decode(errors="replace")

    def tap(self, x: int, y: int): self.sh("input", "tap", str(x), str(y)); time.sleep(1.)

    def nodes(self) -> dict[str, dict]:
        """The settings that are on the screen now, by name."""
        out = {}
        for _ in range(3):
            self.sh("uiautomator", "dump", "/sdcard/ui.xml"); text = self.sh("cat", "/sdcard/ui.xml")
            try: root = ET.fromstring(text[text.index("<?xml"):])
            except (ValueError, ET.ParseError): time.sleep(1); continue
            for n in root.iter("node"):
                name = n.get("resource-id", "").split("/")[-1]
                if name in IDS: out[name] = dict({k: n.get(k) == "true" for k in ("enabled", "clickable", "checkable", "checked")}, text=n.get("text"), box=[int(x) for x in re.findall(r"-?\d+", n.get("bounds"))])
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

    def bring() -> dict[str, dict]:
        for _ in range(12):
            n = p.nodes()
            if all(x in n and n[x]["box"][3] < h * .93 and n[x]["box"][3] > n[x]["box"][1] for x in IDS): return n
            p.sh("input", "swipe", str(w // 2), str(int(h * .7)), str(w // 2), str(int(h * .5)), "400"); time.sleep(.8)
        raise SystemExit(f"the settings of the human brain aren't on the page: found {sorted(n)}")

    def look(step: str, new: str, chip: str, modes: bool) -> dict[str, dict]:
        """`new`, `chip`: on, off, grey-on or grey-off. modes: Calm and Persistent can be chosen."""
        n, img, ok = bring(), p.picture(), {}
        for name, want in (("switchNewBrain", new), ("switchAiChip", chip)):
            s = n[name]; colour = "grey" if want.startswith("grey") else want
            ok[name] = dict(state=s["enabled"] == (colour != "grey") and s["checked"] == want.endswith("on") and s["clickable"], knob_pixels=painted(img, s["box"], KNOB[colour], True), words_pixels=painted(img, s["box"], WORDS["grey" if colour == "grey" else "live"]))
        for name in ("rbModeCalm", "rbModePersistent"): s = n[name]; ok[name] = dict(state=s["enabled"] == modes, words_pixels=painted(img, s["box"], WORDS["live" if modes else "grey"]))
        good = all(v["state"] and v.get("knob_pixels", 999) >= 150 and v["words_pixels"] >= 60 for v in ok.values()); steps[step] = dict(ok=good, help=n["tvNewBrain"]["text"], **ok); print("PASS" if good else "FAIL", step, json.dumps(steps[step]), flush=True); return n

    knob = lambda s: (s["box"][2] - 60, (s["box"][1] + s["box"][3]) // 2)                                                                             # noqa: E731
    if a.no_weights:
        n = look("without the weights", "grey-off", "on", True); p.tap(*knob(n["switchAiChip"])); n = look("AI chip tapped off", "grey-off", "off", True); p.tap(*knob(n["switchAiChip"])); look("AI chip tapped on", "grey-off", "on", True)
    else:
        n = look("at the start", "on", "grey-on", False); p.tap(*knob(n["switchNewBrain"])); n = look("new brain tapped off", "off", "on", True); p.tap(*knob(n["switchAiChip"])); n = look("AI chip tapped off", "off", "off", True)
        p.tap(*knob(n["switchAiChip"])); n = look("AI chip tapped on", "off", "on", True); p.tap(*knob(n["switchNewBrain"])); look("new brain tapped on", "on", "grey-on", False)
    after = p.prefs(); keep = lambda x: [s for s in x if "moodfish_new_brain" not in s and "ai_chip" not in s]                                          # noqa: E731
    steps["everything else unchanged"] = dict(ok=bool(before) and keep(before) == keep(after)); ok = all(s["ok"] for s in steps.values())
    a.out.parent.mkdir(parents=True, exist_ok=True); a.out.write_text(json.dumps(dict(serial=a.serial, passed_all=ok, at=time.strftime("%Y-%m-%dT%H:%M:%S%z"), weights=not a.no_weights, steps=steps), indent=1)); print("ALL PASS" if ok else f"FAILED: {[k for k, v in steps.items() if not v['ok']]}", a.out); return 0 if ok else 1


if __name__ == "__main__": raise SystemExit(main())
