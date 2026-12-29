#!/usr/bin/env python3
"""Games in a row on the test phone against the local test page, for hours.

  python3 verification/endurance.py --serial SERIAL --page .../clock_test.html --minutes 360

Needs python-chess, the debug build, the overlay allowed and closed, Firefox, and the phone on power. It serves a copy
of the page with two buttons of its own at the bottom (END GAME shows the result and stops the clocks, NEXT GAME loads
the next game in the same tab), starts the overlay once and plays: mixed time controls, colours and levels, the app's
user following the shown move and the other side any legal one. One line per game, in --out/endurance.log, and at the
end PASS or FAIL: no death of the app or an engine, no missed move, a result noted, memory not growing. A dropped adb
connection is waited for; the game it broke doesn't count. Ctrl-C (or TERM) stops after the current move, stops the
overlay and prints the result. The level he had is chosen again at the end.

The board is tapped where the app says it is, and the page only while the browser is in front; test_endurance.py tries
this without a phone."""
from __future__ import annotations

import argparse
import functools
import http.server
import json
import random
import re
import signal
import statistics
import subprocess
import sys
import tempfile
import threading
import time
from datetime import datetime
from pathlib import Path

import chess

sys.path.insert(0, str(Path(__file__).resolve().parent))
from app_events import AppEvents  # noqa: E402

PKG = "com.chess.overlay"
ENGINES = ("libstockfish.so", "liballie_sidecar", "libmaia", "libsf19_", "/bin/start")
# name: (query of the page, seconds a side, increment)
TIMES = {"10+0": ("tc=10%2B0", 600, 0), "5+5": ("tc=5%2B5", 300, 5), "3+2": ("tc=3%2B2", 180, 2),
         "3+0": ("tc=10%2B0&my=3:00&opp=3:00", 180, 0), "1+0": ("tc=10%2B0&my=1:00&opp=1:00", 60, 0), "none": ("tc=none", 0, 0)}
LEVELS = ("400", "900", "1500", "2200", "3000", "full")
RESULTS = ("YW-R", "YL-T")
SCREEN = (1440, 3168)   # the OnePlus 13, for which the swipes below are written; other screens get them to scale
# Taps only while the browser is in front, asked and tapped in one go on the phone.
FOCUS = 'case "$(dumpsys window | grep mCurrentFocus)" in *org.mozilla.firefox*) '
# What the copy of the page gets: a pawn on the last rank becomes a queen (a tap can't choose), and the two buttons.
ADDED = """<div style="position:fixed;bottom:4px;left:0;right:0;display:flex;justify-content:space-around;z-index:99">
<button style="padding:14px" onclick="fetch('/result?'+Date.now()).then(r=>r.text()).then(t=>{const lost=t==='YL-T';showBanner(lost?'You lost on time':'You won by resignation',lost===userIsWhite?'0-1':'1-0');running=false;})">END GAME</button>
<button style="padding:14px" onclick="fetch('/next?'+Date.now()).then(r=>r.text()).then(q=>{location.search=q})">NEXT GAME</button></div>
<script>
const plainApply = applyUci;
applyUci = function (uci) {
  uci = uci.trim().toLowerCase();
  const p = board[uci.slice(0, 2)];
  if (uci.length === 4 && ((p === 'P' && uci[3] === '8') || (p === 'p' && uci[3] === '1'))) uci += 'q';
  return plainApply(uci);
};
</script></body>"""


class Dropped(Exception):
    """adb lost the phone."""


class Halt(Exception):
    pass


class Elsewhere(Exception):
    """Something else than the test page is in front."""


def board_place(state: str) -> tuple[int, int, float] | None:
    """(left, top, side of a square) of the board in the app's state; None when it names none."""
    m = re.search(r'"place":"(\d+),(\d+),(\d+),(\d+)"', state)
    if not m:
        return None
    left, top, right, bottom = map(int, m.groups())
    if right - left < 320 or abs((right - left) - (bottom - top)) >= 12:
        return None
    return left, top, (right - left) / 8


def out_of_time(log: str) -> bool:
    """Has a clock really run out where the app says so? Its last reading before 0:00 must have been 3 seconds or less."""
    side = re.search(r"CLOCK_ZERO_TIMEOUT side=(MY|OPP)", log)
    if not side:
        return False
    read = [int(x) for x in re.findall(rf"CLOCK_OCR [^\n]*\b{side[1].lower()}=(\d+)ms", log[:side.start()])]
    while read and read[-1] == 0:
        read.pop()
    return bool(read) and read[-1] <= 3000


class Page(http.server.SimpleHTTPRequestHandler):
    next_query, result = "", "YW-R"

    def log_message(self, *a):
        pass

    def do_GET(self):
        for path, value in (("/next", Page.next_query), ("/result", Page.result)):
            if self.path.startswith(path + "?"):
                self.send_response(200)
                self.send_header("Cache-Control", "no-store")
                self.end_headers()
                self.wfile.write(value.encode())
                return
        super().do_GET()


class Phone:
    def __init__(self, serial: str, port: int):
        self.serial, self.port = serial, port
        self.events = AppEvents(self.sh)
        self.size: tuple[int, int] | None = None

    def adb(self, *args: str, timeout: float = 40.0) -> str:
        try:
            r = subprocess.run(["adb", "-s", self.serial, *args], stdin=subprocess.DEVNULL, capture_output=True,
                               text=True, errors="replace", timeout=timeout)
        except subprocess.TimeoutExpired:
            raise Dropped(f"no answer in {timeout:.0f} s") from None
        if r.returncode and re.search(r"^(adb: |error: )|device offline|no devices|not found$|protocol fault", r.stderr, re.M):
            raise Dropped(r.stderr.strip()[:200])
        return r.stdout

    def sh(self, command: str, timeout: float = 40.0) -> str:
        return self.adb("shell", "-T", command, timeout=timeout)

    def reverse(self):
        self.adb("reverse", f"tcp:{self.port}", f"tcp:{self.port}")

    def reconnect(self, until: float, stop) -> bool:
        while time.monotonic() < until and not stop():
            for args in (["reconnect", "offline"], ["connect", self.serial]):
                try:
                    subprocess.run(["adb", *args], capture_output=True, timeout=20)
                except subprocess.TimeoutExpired:
                    pass
            try:
                if self.sh("echo here", 15).strip() == "here":
                    self.reverse()
                    return True
            except Dropped:
                pass
            time.sleep(5)
        return False

    # ----- the screen ----------------------------------------------------------------------------------------
    def nodes(self) -> list[tuple[str, int, int]]:
        x = self.sh("uiautomator dump /data/local/tmp/ui.xml >/dev/null 2>&1; cat /data/local/tmp/ui.xml; rm -f /data/local/tmp/ui.xml")
        out = []
        for n in re.findall(r"<node [^>]*>", x):
            text = re.search(r' text="([^"]*)"', n)
            b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n)
            if text and b and text[1]:
                x0, y0, x1, y1 = map(int, b.groups())
                out.append((text[1].replace("&#10;", " / "), (x0 + x1) // 2, (y0 + y1) // 2))
        return out

    def tap(self, x: int, y: int, wait: float = 0.2):
        self.sh(f"input tap {x} {y}")
        time.sleep(wait)

    def page_tap(self, x: int, y: int, wait: float = 0.12):
        who: list[str] = []
        for _ in range(5):
            if "TAPPED" in self.sh(f"{FOCUS}input tap {x} {y}; echo TAPPED;; esac"):
                time.sleep(wait)
                return
            who = re.findall(r"u0 ([\w.]+)", self.sh("dumpsys window | grep mCurrentFocus"))
            time.sleep(4)
            if who and all(w == PKG for w in who):
                self.browser()                      # the app's own screen is left over: back to the page
        raise Elsewhere(f"something else is in front of the test page: {who}")

    def scaled(self, x: int, y: int) -> tuple[int, int]:
        """A point of the OnePlus 13's screen on this one."""
        if not self.size:
            sizes = re.findall(r"size: (\d+)x(\d+)", self.sh("wm size"))     # an override comes last and counts
            self.size = (int(sizes[-1][0]), int(sizes[-1][1])) if sizes else SCREEN
        return x * self.size[0] // SCREEN[0], y * self.size[1] // SCREEN[1]

    def find(self, pattern: str, swipes: int = 8):
        (x0, y0), (_, y1), (_, lowest) = self.scaled(700, 2300), self.scaled(700, 1300), self.scaled(0, 3000)
        for _ in range(swipes):
            for text, x, y in self.nodes():
                if re.match(pattern, text) and y < lowest:
                    return x, y
            self.sh(f"input swipe {x0} {y0} {x0} {y1} 300")
            time.sleep(0.6)
        return None

    def app_screen(self):
        self.sh(f"am start -n {PKG}/.MainActivity")
        time.sleep(1.2)
        (x, y0), (_, y1) = self.scaled(700, 900), self.scaled(700, 2900)
        for _ in range(4):
            self.sh(f"input swipe {x} {y0} {x} {y1} 120")
        time.sleep(0.6)

    def browser(self):
        self.sh("am start -n org.mozilla.firefox/.App")
        time.sleep(1.0)

    def overlay_running(self) -> bool:
        return "OverlayService" in self.sh(f"dumpsys activity services {PKG} | grep ServiceRecord")

    def app_pid(self) -> str:
        return (self.sh(f"pidof {PKG}").split() or [""])[0]

    def engine_pids(self) -> dict[str, str]:
        lines = self.sh("ps -A -o PID,ARGS").splitlines()
        if not lines or "PID" not in lines[0]:
            raise Dropped("ps returned no process list")
        out = {}
        for line in lines:
            pid, _, args = line.strip().partition(" ")
            if pid.isdigit() and any(e in args for e in ENGINES) and "sh -c" not in args:
                out[pid] = args
        return out

    def sample(self) -> dict:
        """Memory (PSS, MB), open files and threads of the app and of the engine's processes together; battery."""
        app, engines = self.app_pid(), list(self.engine_pids())
        res = {}
        for who, pids in (("app", [app] if app else []), ("engine", engines)):
            loop = (f"for p in {' '.join(pids)}; do grep ^Pss: /proc/$p/smaps_rollup; grep ^Threads: /proc/$p/status; "
                    "echo Files: $(ls /proc/$p/fd | wc -l); done")
            out = self.sh(f"run-as {PKG} sh -c '{loop}'") if pids else ""
            add = lambda k: sum(int(v) for v in re.findall(rf"^{k}:\s+(\d+)", out, re.M))  # noqa: E731
            res.update({f"{who}_mb": round(add("Pss") / 1024), f"{who}_threads": add("Threads"), f"{who}_files": add("Files"),
                        f"{who}_n": len(pids)})
        temp = re.search(r"temperature: (\d+)", self.sh("dumpsys battery"))
        res["battery_c"] = int(temp[1]) / 10 if temp else None
        return res


def limit_s(clock_ms: int) -> float:
    """The app's wait for a move (ChessEngine.moveTimeoutMs)."""
    before = max(5000, clock_ms + 10_000)
    return min(before, max(6000, clock_ms // 2) if clock_ms < 60_000 else clock_ms // 3 + 30_000) / 1000


def thinks(log: str) -> list[tuple[float, float]]:
    """(seconds, the app's limit) of every answered search. The limit is taken from the clock the engine was told."""
    out, sent = [], None
    for line in log.splitlines():
        m = re.match(r"(\d{4}-\d\d-\d\d \d\d:\d\d:\d\d\.\d+) (>>> go (?:wtime (\d+) btime (\d+))?|>>> position .*? moves (.*)|>>> position startpos$|ENGINE_ANSWERED)", line)
        if not m:
            continue
        at = datetime.strptime(m[1], "%Y-%m-%d %H:%M:%S.%f")
        if m[2].startswith(">>> position"):
            white = len((m[5] or "").split()) % 2 == 0
        elif m[2].startswith(">>> go"):
            clock = int(m[3] if white else m[4]) if m[3] else None
            sent = (at, limit_s(clock) if clock is not None else None)
        elif sent:
            if sent[1]:
                out.append(((at - sent[0]).total_seconds(), sent[1]))
            sent = None
    return out


class Run:
    def __init__(self, a):
        self.a, self.phone = a, Phone(a.serial, a.port)
        self.stop = False
        self.end = time.monotonic() + a.minutes * 60
        a.out.mkdir(parents=True, exist_ok=True)
        self.file = open(a.out / "endurance.log", "a", encoding="utf-8")
        self.rows: list[dict] = []
        self.pid = ""
        self.deaths: list[str] = []
        self.level = None
        self.buttons: dict[str, tuple[int, int]] = {}
        self.tab = False                          # the browser shows our page
        self.place: tuple[int, int, float] = (0, a.board_top, a.sq)

    def say(self, text: str):
        line = f"{time.strftime('%H:%M:%S')} {text}"
        print(line, flush=True)
        self.file.write(line + "\n")
        self.file.flush()

    # ----- the overlay ----------------------------------------------------------------------------------------
    def choose_level(self, level: str):
        if level == self.level:
            return
        p = self.phone
        p.app_screen()
        if level == "full":
            at = p.find(r"Full power( \(|$)")          # "... is on" stays as it is
            if at:
                p.tap(*at, 0.6)
            elif not p.find(r"Full power is on"):
                raise RuntimeError("no Full power button")
        else:
            at = p.find(rf"Level \d+ / {level}$")
            if not at:
                raise RuntimeError(f"no button for level {level}")
            p.tap(*at, 0.6)
        self.level = level

    def start_overlay(self):
        p = self.phone
        p.app_screen()
        at = p.find(r"Start overlay$")
        if not at:
            raise RuntimeError("no Start overlay button (is it running already?)")
        p.tap(*at, 1.5)
        for _ in range(12):
            hit = next(((x, y) for t, x, y in p.nodes() if t in ("Share screen", "Start now", "Cast")), None)
            if hit:
                p.tap(*hit, 1.0)
                break
            time.sleep(0.5)
        p.events.last, p.events.pid, p.events.text = 0, None, ""
        p.events.debug(True)
        self.pid = p.app_pid()

    def stop_overlay(self):
        p = self.phone
        if not p.overlay_running():
            return
        p.events.debug_off_at_the_end()
        p.app_screen()
        at = p.find(r"Stop overlay$")
        if at:
            p.tap(*at, 1.5)

    # ----- one game -------------------------------------------------------------------------------------------
    def wait(self, pattern: str, since: int, seconds: float):
        until = time.monotonic() + seconds
        while time.monotonic() < until:
            log = self.phone.events.read()[since:]
            m = re.search(pattern, log)
            if m:
                return m
            if "ENGINE_ENDED" in log and not self.phone.app_pid():
                return None
            if self.stop:
                raise Halt
            time.sleep(0.4)
        return None

    def look_for_the_board(self):
        """Where the app sees the board, once it follows a game; --board-top and --sq when it doesn't say."""
        found = board_place(self.phone.sh(f"dumpsys activity service {PKG}/.OverlayService json"))
        if not found:
            self.say("the app doesn't say where the board is; using --board-top and --sq")
        self.place = found or (0, self.a.board_top, self.a.sq)

    def move_tap(self, move: chess.Move, white: bool):
        left, top, sq = self.place
        for square in (move.from_square, move.to_square):
            f, r = chess.square_file(square), chess.square_rank(square)
            col, row = (f, 7 - r) if white else (7 - f, r)
            self.phone.page_tap(int(left + (col + 0.5) * sq), int(top + (row + 0.5) * sq))

    def open_page(self, query: str):
        self.phone.sh(f"am start -a android.intent.action.VIEW -d 'http://127.0.0.1:{self.a.port}/page.html?{query}' org.mozilla.firefox")
        time.sleep(2.0)
        self.tab = True

    def find_buttons(self):
        """Where the two buttons are. Read on a page without clocks: a screen that changes can't be dumped."""
        for _ in range(3):
            self.open_page(f"tc=none&ts={int(time.time() * 1000)}")
            found = {t: (x, y) for t, x, y in self.phone.nodes() if t in ("END GAME", "NEXT GAME")}
            if len(found) == 2:
                self.buttons = found
                return
        raise RuntimeError("the page's two buttons aren't on the screen (is Firefox in front?)")

    def game(self, n: int, rng: random.Random) -> dict:
        p, a = self.phone, self.a
        tc, level = rng.choice(a.tc), rng.choice(a.levels)
        white = rng.random() < 0.5 if a.colours == "both" else a.colours == "white"
        query, seconds, inc = TIMES[tc]
        query += ("" if white else "&flip=1") + f"&n={n}&ts={int(time.time() * 1000)}"
        row = dict(game=n, tc=tc, level=level, colour="white" if white else "black", plies=0, moves=0, missed=0, retaps=0,
                   wait_max=0.0, think_max=0.0, think_share=0.0, result=False, end="", new_engine_deaths=0)
        p.sh("input keyevent 224; wm dismiss-keyguard")
        self.choose_level(level)
        p.events.read()
        start = len(p.events.text)
        Page.next_query, Page.result = "?" + query, rng.choice(RESULTS)
        p.browser()
        if self.tab:                                   # the same tab, so hours don't pile up tabs
            p.page_tap(*self.buttons["NEXT GAME"], 0.8)
        else:
            self.open_page(query)
        if not self.wait(r"NEW_GAME count", start, 30):
            self.tab = False
            row.update(missed=1, end="no new game seen")
            return row
        self.look_for_the_board()
        board = chess.Board()
        plies_wanted = rng.randint(a.min_plies, a.max_plies)
        result_from = start
        while not board.is_game_over(claim_draw=True) and board.ply() < plies_wanted:
            mine = board.turn == (chess.WHITE if white else chess.BLACK)
            since = len(p.events.text)
            if mine:
                asked = time.monotonic()
                clock_left = seconds or 600
                m = self.wait(rf"SHOW_MOVE (\S+) plies={board.ply()}\b|RESIGN_SHOWN|CLOCK_ZERO_TIMEOUT", start, min(clock_left + 20, 260))
                waited = time.monotonic() - asked
                if m and m[0] == "RESIGN_SHOWN":
                    result_from = since
                    row["end"] = "resigned"
                    break
                if m and m[0] == "CLOCK_ZERO_TIMEOUT" and out_of_time(p.events.text[start:]):
                    result_from = since                    # lost or won on time: no move is due any more
                    row["end"] = "time out"
                    break
                if not m or m[0] == "CLOCK_ZERO_TIMEOUT":  # a clock taken for 0:00 with time left is a fault as well
                    row["missed"] += 1
                    row["end"] = f"no move at ply {board.ply()}" + (" (a clock read as 0:00)" if m else "")
                    break
                row["wait_max"] = max(row["wait_max"], round(waited, 1))
                move = chess.Move.from_uci(m[1])
                if move not in board.legal_moves:
                    row["missed"] += 1
                    row["end"] = f"illegal move at ply {board.ply()}"
                    break
                if move.promotion:
                    move.promotion = chess.QUEEN
                row["moves"] += 1
            else:
                move = rng.choice(sorted((x for x in board.legal_moves if x.promotion in (None, chess.QUEEN)), key=str))
            uci = move.uci()[:4]
            seen = rf"(MOVE_USER|MOVE_OPP|MOVE_PAIR|MOVE_PAIR_RECAPTURE|MOVE_CORRECTED)[^\n]*\b{uci}"
            result_from = len(p.events.text)
            self.move_tap(move, white)
            board.push(move)
            if board.is_checkmate() or board.is_stalemate():     # the app may end the game without naming the move
                time.sleep(1.5)
                break
            if not self.wait(seen, since, 6):
                row["retaps"] += 1
                if not self.wait(seen, since, 6):
                    row["missed"] += 1
                    row["end"] = f"move not read at ply {board.ply()}"
                    break
        row["plies"] = board.ply()
        if not row["end"]:
            row["end"] = "mate" if board.is_checkmate() else "draw on the board" if board.is_game_over(claim_draw=True) else "ended"
        if not row["missed"]:
            p.page_tap(*self.buttons["END GAME"], 0.8)
            row["result"] = bool(self.wait(r">>> app result", result_from, 20))
        p.events.read()
        times = thinks(p.events.text[start:])
        if times:
            row["think_max"] = round(max(t for t, _ in times), 1)
            row["think_share"] = round(max(t / limit for t, limit in times), 2)
        # From the last game's end on, not from this one's start: what went wrong between two games counts too.
        row["new_engine_deaths"] = p.events.text.count("ENGINE_ENDED")
        row["faults"] = len(re.findall(r"TRACKER_FAULT|CAPTURE_ERROR", p.events.text))
        row["limit_stops"] = p.events.text[start:].count(">>> stop (time limit)")   # the app asked for the move, no fault
        (a.out / f"game{n:04d}.log").write_text(p.events.text[start:], encoding="utf-8")
        p.events.text = ""                                        # hours of games: keep only the running one
        return row

    # ----- the whole run --------------------------------------------------------------------------------------
    def run(self) -> int:
        a, p = self.a, self.phone
        folder = Path(tempfile.mkdtemp(prefix="endurance-page-"))
        html = a.page.read_text(encoding="utf-8")
        if "</body>" not in html or "function applyUci" not in html:
            sys.exit("not the test page")
        (folder / "page.html").write_text(html.replace("</body>", ADDED), encoding="utf-8")
        web = http.server.ThreadingHTTPServer(("127.0.0.1", a.port), functools.partial(Page, directory=str(folder)))
        threading.Thread(target=web.serve_forever, daemon=True).start()
        for s in (signal.SIGINT, signal.SIGTERM):
            signal.signal(s, lambda *x: setattr(self, "stop", True))
        rng = random.Random(a.seed)
        had = None
        n = dropped = 0
        try:
            p.reverse()
            prefs = p.sh(f"run-as {PKG} cat shared_prefs/chess_overlay_prefs.xml")
            elo = re.search(r'"moodfish_elo" value="(\d+)"', prefs)
            had = "full" if 'name="moodfish_full_power" value="true"' in prefs else elo[1] if elo else "1500"
            self.say(f"start: {a.minutes:g} minutes, seed {a.seed}, level before {had}")
            self.level = had
            self.find_buttons()
            self.start_overlay()
            while time.monotonic() < self.end and not self.stop and (not a.games or n < a.games):
                try:
                    if p.app_pid() != self.pid or not p.overlay_running():
                        self.deaths.append(f"the app or its overlay was gone before game {n + 1}")
                        self.say(self.deaths[-1] + "; starting again")
                        self.level = None
                        self.start_overlay()
                    n += 1
                    row = self.game(n, rng)
                    row.update(p.sample())
                    if p.app_pid() != self.pid:
                        self.deaths.append(f"the app died in game {n}")
                    self.rows.append(row)
                    self.say(json.dumps(row))
                except Dropped as e:
                    dropped += 1
                    self.say(f"adb lost in game {n} ({e}); waiting")
                    if not p.reconnect(self.end, lambda: self.stop):
                        if not self.stop:
                            self.deaths.append(f"adb never came back after dropping in game {n}")
                        break
                    self.say("adb back")
                    self.tab = False
        except Halt:
            self.say("stopped by hand")
        except Exception as e:      # noqa: BLE001 - what was played still counts, and the phone is left in order
            self.deaths.append(f"the check itself failed: {type(e).__name__}: {e}")
            self.say(self.deaths[-1])
        finally:
            self.stop = False
            try:
                p.sh("input keyevent 224; wm dismiss-keyguard")
                self.stop_overlay()
                if had:
                    self.choose_level(had)
                    if had != "full" and "Full power is on" in [t for t, _, _ in p.nodes()]:
                        self.level = None
                        self.choose_level(had)
                p.sh("input keyevent KEYCODE_HOME")
                p.adb("reverse", "--remove", f"tcp:{a.port}")
            except (Dropped, RuntimeError) as e:
                self.say(f"could not tidy up: {e}")
            web.shutdown()
            (folder / "page.html").unlink()
            folder.rmdir()
        return self.verdict(dropped)

    def verdict(self, dropped: int) -> int:
        rows = self.rows
        fails = list(self.deaths)
        if not rows:
            fails.append("no game was played")
        fails += [f"game {r['game']}: {r['new_engine_deaths']} engine death(s)" for r in rows if r["new_engine_deaths"]]
        fails += [f"game {r['game']}: {r['faults']} error(s) in the reading of the screen" for r in rows if r.get("faults")]
        fails += [f"game {r['game']}: {r['end']}" for r in rows if r["missed"]]
        fails += [f"game {r['game']}: no result noted" for r in rows if not r["missed"] and not r["result"]]
        fails += [f"game {r['game']}: a think of {r['think_share']:.0%} of the app's limit" for r in rows if r["think_share"] >= 2 / 3]
        # Growth: the last quarter of the games against the first, after two games to warm up. Full power holds other memory.
        grown = {}
        for key, floor in (("app_mb", 80), ("app_files", 40), ("app_threads", 20), ("engine_mb", 200), ("engine_files", 30),
                           ("engine_threads", 20)):
            values = [r[key] for r in rows[2:] if r.get(key) and not (key.startswith("engine") and r["level"] == "full")]
            if len(values) >= 8:
                k = len(values) // 4
                first, last = statistics.median(values[:k]), statistics.median(values[-k:])
                grown[key] = [first, last]
                if last - first > max(floor, 0.25 * first):
                    fails.append(f"{key} grew from {first:g} to {last:g}")
            elif len(rows) >= 10 and key.startswith("app_"):
                fails.append(f"{key} could not be measured ({len(values)} samples)")
        self.say(f"games {len(rows)}, moves {sum(r['moves'] for r in rows)}, missed {sum(r['missed'] for r in rows)}, "
                 f"second taps {sum(r['retaps'] for r in rows)}, adb drops {dropped}, longest wait "
                 f"{max((r['wait_max'] for r in rows), default=0)} s, largest share of the limit "
                 f"{max((r['think_share'] for r in rows), default=0):.0%}")
        self.say(f"first and last quarter: {json.dumps(grown) if grown else 'too few games to judge growth'}")
        self.say("PASS" if not fails else f"FAIL: {'; '.join(fails[:20])}")
        return 1 if fails else 0


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--serial", required=True)
    ap.add_argument("--page", type=Path, required=True, help="verification/clock_test.html")
    ap.add_argument("--minutes", type=float, default=360)
    ap.add_argument("--out", type=Path, default=Path("endurance-out"), help="folder for the log and each game's events")
    ap.add_argument("--games", type=int, default=0, help="stop after this many")
    ap.add_argument("--tc", type=lambda s: s.split(","), default=["10+0", "5+5", "3+2", "3+0", "1+0", "none"])
    ap.add_argument("--levels", type=lambda s: s.split(","), default=list(LEVELS))
    ap.add_argument("--colours", choices=("both", "white", "black"), default="both")
    ap.add_argument("--min-plies", type=int, default=20)
    ap.add_argument("--max-plies", type=int, default=90)
    ap.add_argument("--seed", type=int, default=int(time.time()) % 100000)
    ap.add_argument("--port", type=int, default=8767)
    ap.add_argument("--board-top", type=int, default=1173, help="only if the app doesn't say (OnePlus 13)")
    ap.add_argument("--sq", type=float, default=180.0, help="only if the app doesn't say (OnePlus 13)")
    return Run(ap.parse_args()).run()


if __name__ == "__main__":
    sys.exit(main())
