#!/usr/bin/env python3
"""endurance.py without a phone: the phone's commands run in this computer's shell, with stand-ins for Android's own.

  python3 verification/test_endurance.py          (needs python-chess, like endurance.py)
"""
import argparse, subprocess, sys, unittest
from pathlib import Path
from unittest import mock

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parent))
import chess  # noqa: E402
import endurance  # noqa: E402

FIREFOX = "  mCurrentFocus=Window{1a2 u0 org.mozilla.firefox/org.mozilla.fenix.HomeActivity}"
ELSEWHERE = "  mCurrentFocus=Window{3b4 u0 com.example.bank/.Main}"


class Phone(endurance.Phone):
    """The real class over a shell that knows `dumpsys`, `wm` and `input`; what was tapped and swiped is kept."""
    def __init__(self, focus=FIREFOX, size="Physical size: 1440x3168", state="{}"):
        super().__init__("none", 1)
        self.focus, self.wm_says, self.state, self.touched = focus, size, state, []

    def sh(self, command, timeout=40.0):
        stand_ins = f"""dumpsys() {{ case "$1" in window) echo '{self.focus}';; activity) echo '{self.state}';; esac; }}
wm() {{ echo '{self.wm_says}'; }}
input() {{ echo "touched $*"; }}
am() {{ :; }}
"""
        out = subprocess.run(["bash", "-c", stand_ins + command], capture_output=True, text=True).stdout
        self.touched += [l.removeprefix("touched ") for l in out.splitlines() if l.startswith("touched ")]
        return out


@mock.patch.object(endurance.time, "sleep", lambda s: None)
class Endurance(unittest.TestCase):
    def run_of(self, phone):
        run = endurance.Run.__new__(endurance.Run)
        run.a = argparse.Namespace(board_top=1173, sq=180.0)
        run.phone = phone
        run.say = lambda text: None
        return run

    def test_a_game_lost_on_time_waits_for_no_move(self):
        """Game 225 of the six hours of 29 December 2026: 0:00.3 left, one more move, 0:00. The app wrote the result down; the check called it a missed move."""
        clock = "2026-12-29 07:06:59.112 CLOCK_OCR opp=28000ms('0:28') | my={}ms('0:00.3') | strips=top(966..1173) bot(2613..2820)\n"
        out = clock.format(0) + "2026-12-29 07:06:59.863 CLOCK_ZERO_TIMEOUT side=MY(Moodfish) raw='0:00' opp='0:27' trigger=turn_clock\n"
        self.assertTrue(endurance.out_of_time(clock.format(800) + clock.format(300) + out))
        self.assertFalse(endurance.out_of_time(clock.format(41000) + out), "read as 0:00 with 41 seconds left: a fault")
        self.assertFalse(endurance.out_of_time(out), "never read before")
        self.assertFalse(endurance.out_of_time(clock.format(300)), "nothing said")
        opp = out.replace("side=MY(Moodfish)", "side=OPP")
        self.assertFalse(endurance.out_of_time(clock.format(300) + opp), "the opponent still had 28 seconds")

    def test_the_board_is_tapped_where_the_app_says_it_is(self):
        phone = Phone(state='{"plies":0,"place":"0,900,1220,2120"}')
        run = self.run_of(phone)
        run.look_for_the_board()
        run.move_tap(chess.Move.from_uci("a1h8"), white=True)
        self.assertEqual(["tap 76 2043", "tap 1143 976"], phone.touched)

    def test_without_a_board_from_the_app_the_oneplus_numbers_are_used(self):
        for state in ("{}", '{"place":"0,0,0,0"}', "no overlay"):
            phone = Phone(state=state)
            run = self.run_of(phone)
            run.look_for_the_board()
            run.move_tap(chess.Move.from_uci("a1h8"), white=True)
            self.assertEqual(["tap 90 2523", "tap 1350 1263"], phone.touched, state)

    def test_nothing_is_tapped_when_the_browser_is_not_in_front(self):
        for focus in (ELSEWHERE, "  mCurrentFocus=null"):
            phone = Phone(focus=focus)
            run = self.run_of(phone)
            run.look_for_the_board()
            with self.assertRaises(endurance.Elsewhere):
                run.move_tap(chess.Move.from_uci("e2e4"), white=True)
            self.assertEqual([], phone.touched, focus)

    def test_swipes_stay_as_they_were_on_the_oneplus_and_shrink_on_a_smaller_screen(self):
        for size, swipe in (("Physical size: 1440x3168", "swipe 700 2300 700 1300 300"),
                            ("", "swipe 700 2300 700 1300 300"),
                            ("Physical size: 1220x2656", "swipe 593 1928 593 1089 300")):
            phone = Phone(size=size)
            phone.nodes = lambda: []
            self.assertIsNone(phone.find("Start overlay$", swipes=1))
            self.assertEqual([swipe], phone.touched, size)

    def test_a_button_below_the_screen_edge_is_scrolled_to_first(self):
        phone = Phone(size="Physical size: 1220x2656")
        phone.nodes = lambda: [("Start overlay", 600, 2600)]
        self.assertIsNone(phone.find("Start overlay$", swipes=2))


if __name__ == "__main__":
    unittest.main()
