"""The app's own events, read over adb while the overlay runs. They live in the app's memory (its newest 2,000), not in a file.

The debug mode, which keeps the moves in the events, can be switched only while the overlay runs, so it goes on after every start and off before
every stop. What was read is kept here, in this computer's memory; without_moves() is for whatever a script writes to a file."""
from __future__ import annotations

import re
import time

PKG = "com.chess.overlay"
SERVICE = f"{PKG}/.OverlayService"
RING = 2000
OLD_FILES = ("active_game.json", "game_log.json", "moodfish_uci.log")
MOVE = re.compile(r"(?<![A-Za-z0-9])[a-h][1-8][a-h][1-8][qrbnQRBN]?(?![A-Za-z0-9])")
FEN = re.compile(r"(?:[pnbrqkPNBRQK1-8]{1,8}/){7}[pnbrqkPNBRQK1-8]{1,8}")


class AppEvents:
    """`shell(command, timeout)` runs one command on the phone and gives back its output."""

    def __init__(self, shell):
        self.shell = shell
        self.text = ""       # every line since the last forget(), "yyyy-MM-dd HH:mm:ss.SSS text", as the log file had it
        self.last = 0        # number of the newest event read
        self.pid = None
        self.debug_was_set = False

    def _ask(self, what: str) -> tuple[str | None, list[str]]:
        """(process id, the lines the service printed); no process id when the overlay isn't running."""
        out = self.shell(f"dumpsys activity service {SERVICE} {what}", 20.0).replace("\r", "")
        m = re.search(r"^\s*SERVICE \S+ .*\bpid=(\d+)", out, re.M)
        return (m[1], out[m.end():].splitlines()) if m else (None, [])

    def read(self) -> str:
        """Fetches what is new and returns everything since the last forget()."""
        pid, lines = self._ask(f"since {self.last}")
        if pid is None:
            return self.text
        if pid != self.pid:                       # a new process counts from 1 again
            if self.last:
                self.last = 0
                pid, lines = self._ask("since 0")
                if pid is None:
                    return self.text
            self.pid = pid
        fresh: list[tuple[int, str]] = []
        for line in lines:
            m = re.match(r"\s*(\d+)\t(.*)", line)
            if m:
                fresh.append((int(m[1]), m[2]))
            elif fresh and line.strip():          # an event of more than one line
                fresh[-1] = (fresh[-1][0], fresh[-1][1] + "\n" + line.strip())
        fresh = [e for e in fresh if e[0] > self.last]
        if fresh:
            if self.last and len(fresh) >= RING and fresh[0][0] > self.last + 1:
                raise RuntimeError(f"{fresh[0][0] - self.last - 1} events were gone before they were read; read more often")
            self.last = fresh[-1][0]
            self.text += "".join(t + "\n" for _, t in fresh)
        return self.text

    def forget(self) -> None:
        """Starts an empty log, as deleting the log file did. What the app still holds is not read again."""
        self.read()
        self.text = ""

    def debug(self, on: bool, timeout: float = 15.0) -> None:
        """Waits until the overlay is up and has said that the mode is set."""
        want = f"debug {'on' if on else 'off'}"
        end = time.monotonic() + timeout
        while True:
            pid, lines = self._ask(want)
            if any(x.strip() == want for x in lines):
                self.debug_was_set = on
                return
            if time.monotonic() > end:
                raise RuntimeError("the overlay isn't running" if pid is None else "the installed app has no debug mode (it is older than the moods version)")
            time.sleep(0.15)

    def debug_off_at_the_end(self) -> None:
        """Also after a failure. With the overlay gone the mode can't be reached any more, so the app's process has to end."""
        if not self.debug_was_set:
            return
        try:
            self.debug(False, 1.0)
        except Exception:
            self.shell(f"am force-stop {PKG}", 20.0)
            self.debug_was_set = False


def old_files_left(shell) -> list[str]:
    """Which files with moves or games are in the app's folder: there should be none."""
    have = shell(f"run-as {PKG} ls -a files", 20.0).split()
    if ".." not in have:
        raise RuntimeError("the app's folder could not be read")
    return [f for f in have if any(f == n or f == n + ".tmp" for n in OLD_FILES)]


def without_moves(x):
    """The same results without moves and positions, for a file."""
    if isinstance(x, str):
        return MOVE.sub("*", FEN.sub("*", x))
    if isinstance(x, dict):
        return {k: without_moves(v) for k, v in x.items()}
    if isinstance(x, (list, tuple)):
        return [without_moves(v) for v in x]
    return x
