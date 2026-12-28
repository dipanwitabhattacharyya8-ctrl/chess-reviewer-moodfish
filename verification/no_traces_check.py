#!/usr/bin/env python3
"""Does a game leave a name or a move behind? Needs the test phone (awake, unlocked, Firefox) and takes about two minutes.

  python3 verification/no_traces_check.py --serial SERIAL --page .../clock_test.html

Plays two short games on a copy of the local test page with two made-up players on it, the first with the debug mode off,
the second with it on; kills the engine once, so that a fault file is written; then stops the overlay. After each step it
searches every file of the app (but the weights, graphs, `.onnx` files and `files/levels_check/`) and Android's log since the start for the names and for moves.
An installed engine's engine.zip holds moves of its own (its opening books, python-chess). It is left out only while it is
byte for byte the one its manifest.json lists; test_no_traces_check.py tries that without a phone.
"""
import argparse, functools, http.server, json, re, sys, tempfile, threading, time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from run_check_suite import Device, PKG, find_adb  # noqa: E402

PLAYERS = ("Zebulon Quarkwell", "Marigold Vexley")
WORDS = ("zebulon", "quarkwell", "marigold", "vexley", "tremendously")
MOVE = re.compile(r"(?<![0-9A-Za-z])[a-h][1-8][a-h][1-8][qrbn]?(?![0-9A-Za-z])")
FEN = re.compile(r"(?:[pnbrqkPNBRQK1-8]{1,8}/){7}[pnbrqkPNBRQK1-8]{1,8}")
RESULT = re.compile(r"Moodfish won|Opponent won|won by|won on time", re.I)
PORT = 8766
# Not the app's doing: weights and graphs, and an engine-against-engine test someone put there on 20 December.
NOT_SEARCHED_PREFIX = ("./files/allie/", "./files/levels_check/")
NOT_SEARCHED_SUFFIX = (".graph", ".onnx")


def page(source: Path, folder: Path) -> None:
    t = source.read_text(encoding="utf-8")
    t, n = re.subn(r'(id="my-label"[^>]*>)[^<]*', rf"\g<1>{PLAYERS[0]} (1512)", t)
    t, m = re.subn(r'(id="opp-label"[^>]*>)[^<]*', rf"\g<1>{PLAYERS[1]} (1498)", t)
    if n != 1 or m != 1:
        sys.exit("the test page has changed: no player labels")
    # The page writes "You (White)" itself when it draws the board; put the names back each time.
    t = t.replace("</body>", f"""<div>{PLAYERS[1]}: tremendously good luck, {PLAYERS[0]}!</div><script>
setInterval(() => {{ document.getElementById('my-label').textContent = '{PLAYERS[0]} (1512)';
  document.getElementById('opp-label').textContent = '{PLAYERS[1]} (1498)'; }}, 50);</script></body>""")
    (folder / "names.html").write_text(t, encoding="utf-8")


def private_in(text: str) -> list:
    low = text.lower()
    # No moves: the name of a battery switch and the random numbers that Google's text reader gives an installation.
    text = re.sub(r"battery_c2c3|\b[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}\b", "", text)
    return [w for w in WORDS if w in low] + MOVE.findall(text)[:3] + FEN.findall(text)[:1] + RESULT.findall(text)[:2]


class Check:
    def __init__(self, dev: Device):
        self.dev, self.bad, self.since = dev, [], dev.now_logcat_ts()

    def say(self, ok: bool, what: str) -> None:
        print(("ok    " if ok else "BAD   ") + what, flush=True)
        if not ok:
            self.bad.append(what)

    def app(self, command: str, timeout: float = 40.0) -> str:
        return self.dev.sh(f"run-as {PKG} sh -c '{command}'", timeout=timeout).stdout

    def as_installed(self, path: str) -> bool:
        """An installed engine's engine.zip, unchanged since it was installed: what is in it is the engine's, no trace."""
        m = re.fullmatch(r"(\./files/engine/[^/]+)/engine\.zip", path)
        if not m:
            return False
        try:
            listed = json.loads(self.app(f'cat "{m[1]}/manifest.json"'))["files"]["engine.zip"][1].lower()
        except (ValueError, KeyError, IndexError, TypeError, AttributeError):
            return False
        return self.app(f'sha256sum "{path}"').split()[:1] == [listed]

    def look(self, when: str) -> None:
        names = [f for f in self.app("find . -type f").split("\n") if f and not f.startswith(NOT_SEARCHED_PREFIX) and not f.endswith(NOT_SEARCHED_SUFFIX)]
        found, engines = {}, 0
        for f in names:
            own = self.as_installed(f)
            engines += own
            hits = private_in(f if own else f + "\n" + self.app(f'cat "{f}"'))
            if hits:
                found[f] = hits
        left_out = f" ({engines} engine.zip as installed, so not searched)" if engines else ""
        self.say(bool(names) and not found, f"{when}: no name, move or result in {len(names)} files" + left_out + (f"  {found}" if found else ""))
        old = [f for f in names if any(f.rsplit("/", 1)[-1] in (n, n + ".tmp") for n in ("active_game.json", "game_log.json", "moodfish_uci.log"))]
        self.say(not old, f"{when}: the old game files are gone {old or ''}")
        log = self.dev.logcat_since(self.since)
        uid = self.dev.sh("run-as", PKG, "id", "-u").stdout.strip()
        pids = set(re.findall(r"^\S+\s+(\d+)", self.dev.sh("ps", "-A", "-o", "USER,PID", "-U", uid).stdout, re.M)) | self.pids(log)
        named = [w for w in WORDS if w in log.lower()]
        self.say(not named, f"{when}: no name in Android's log ({len(log.splitlines())} lines) {named or ''}")
        ours = [l for l in log.splitlines() if PKG in l or (len(l.split()) > 2 and l.split()[2] in pids)]
        ours = [l for l in ours if " adbd " not in l]  # this script's own commands
        hits = [l[:160] for l in ours if MOVE.search(l) or FEN.search(l) or RESULT.search(l)]
        self.say(not hits, f"{when}: no move or result in the app's {len(ours)} lines there {hits[:3] or ''}")

    @staticmethod
    def pids(log: str) -> set:
        return set(re.findall(r"Start proc (\d+):com\.chess\.overlay", log))

    def play(self, moves: str, url: str) -> None:
        self.dev.open_url(url, 4.0)
        for m in moves.split():
            self.dev.play(m, 1.6)


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--serial", required=True)
    ap.add_argument("--page", required=True, type=Path)
    ap.add_argument("--shot", type=Path, help="save a picture of the test page here")
    a = ap.parse_args()
    folder = Path(tempfile.mkdtemp(prefix="names-page-"))
    page(a.page, folder)
    quiet = type("Q", (http.server.SimpleHTTPRequestHandler,), {"log_message": lambda *x: None})
    web = http.server.ThreadingHTTPServer(("127.0.0.1", PORT), functools.partial(quiet, directory=str(folder)))
    threading.Thread(target=web.serve_forever, daemon=True).start()
    dev = Device(find_adb(), a.serial)
    import subprocess
    subprocess.run(dev.base + ["reverse", f"tcp:{PORT}", f"tcp:{PORT}"], check=True, timeout=20, capture_output=True)
    dev.calibrate_board_geometry()
    c = Check(dev)
    url = f"http://127.0.0.1:{PORT}/names.html?tc=10+0&ts={int(time.time())}"  # a new address each run: Firefox goes back to an open tab with the same one
    try:
        set_debug, dev.events.debug = dev.events.debug, lambda *x: None
        dev.start_overlay()  # as a user starts it: the debug mode was never on
        dev.events.debug = set_debug
        c.play("e2e4 e7e5 g1f3 b8c6 f1c4 g8f6", url + "&n=1")
        if a.shot:
            a.shot.write_bytes(subprocess.run(dev.base + ["exec-out", "screencap", "-p"], capture_output=True, timeout=30).stdout)
        dump = dev.command(f"dumpsys activity service {PKG}/.OverlayService", timeout=20)
        c.say("plies=6" in dump, "game 1 was followed for 6 plies with the names on the page")
        c.say(bool(dump.strip()) and not private_in(dump), f"debug off: the state shown over adb has none of it {private_in(dump) or ''}")
        pid = dev.launcher_pids()
        dev.sh("run-as", PKG, "kill", "-9", str(pid[0]))
        for m in ("d2d3", "f8c5"):
            dev.play(m, 3.0)
        time.sleep(8)
        dump = dev.command(f"dumpsys activity service {PKG}/.OverlayService", timeout=20)
        c.say("ENGINE_ENDED what=died exit_code=137" in dump, "the killed engine is recorded with its exit code")
        c.say("plies=8" in dump, "the engine restart kept the game")
        dev.open_url(url + "&n=1&banner=R-W&moves=e2e4,e7e5,g1f3,b8c6,f1c4,g8f6,d2d3,f8c5", 6.0)
        c.look("after game 1")
        dev.events.debug(True)
        c.play("d2d4 d7d5 c2c4 e7e6", url + "&n=2")
        dump = dev.command(f"dumpsys activity service {PKG}/.OverlayService", timeout=20)
        c.say(bool(MOVE.search(dump)) and not [w for w in WORDS if w in dump.lower()], "debug on: the events hold the moves, and still no name")
        c.look("after game 2, debug on")
        dev.events.debug(False)
        dump = dev.command(f"dumpsys activity service {PKG}/.OverlayService", timeout=20)
        c.say(bool(dump.strip()) and not private_in(dump), f"debug off again: the moves are gone from the events {private_in(dump) or ''}")
    finally:
        dev.bring_main_to_front()
        stop = dev.find_button_center("Stop overlay")
        if stop:
            dev.tap(stop[0], stop[1], 2.0)
        subprocess.run(dev.base + ["reverse", "--remove", f"tcp:{PORT}"], timeout=20, capture_output=True)
        web.shutdown()
        (folder / "names.html").unlink()
        folder.rmdir()
    c.look("overlay stopped")
    print("PASS" if not c.bad else f"FAIL: {len(c.bad)} bad")
    return 1 if c.bad else 0


if __name__ == "__main__":
    sys.exit(main())
