# Job 6 (1.4 battery): agy's steps on the phones

Branch `duet/1.4-battery`, from `main` `722d203` (1.3.0). Engine stays v3.6. Written and checked on a computer without a phone (2026-12-23). Nothing here is switched on by default, and nothing goes to `main` before the owner says so.

## The commits

| Commit | Switch (a file in the app's `files/`) | What it does when on | Replay check on the computer |
|---|---|---|---|
| `ebad959` M6 | `replay_record` (debug builds only) | records what the app sees, for playback on the PC | `off` = 1.3.0 |
| `0e06c1b` C1 | `battery_c1` | reads the whole screen and the clocks for a result only when something new is there | same as 1.3.0; in a calm game 64% fewer whole-screen reads and 81% fewer reads in all |
| `8502d1b` C9 | `battery_c9` | writes the engine's thinking lines in batches, not to logcat | same as 1.3.0, same log |
| `ce4f4b1` C10 | `battery_c10` | the arrow's window covers the board, not the whole screen | same as 1.3.0 |
| `23ae84d` C2+C3 | `battery_c2c3` | reads the board and cuts the clock strips straight from the captured picture | same as 1.3.0; about 95% fewer bytes copied |

Replay check on the finished branch: 153 games, 77,919 looks at the screen, 1,685 `go` lines, 0 differences, for every switch alone, all off and all on. 48 unit tests pass. Nine faults put in on purpose were all caught (by the replay check, the unit tests or both).

Switches are read when the overlay starts. Turn one on or off with the overlay stopped:

```sh
adb shell run-as com.chess.overlay touch files/battery_c1
adb shell run-as com.chess.overlay rm -f files/battery_c1
```

The log then says `BATTERY_SWITCHES ...` at the start. **With every switch off that line is missing**; check this first in every "off" run.

## What the computer could not check

Real ML Kit, real timing and battery use, the graphics chip's pixels, and the real engine (the engine files are not in git, so the APK built there can't play). Steps 2 to 7 are for those.

## Rules for every step

- One switch at a time, all others off. Xiaomi 17 first, then OnePlus 13.
- Only the local test page and bot or local games. No live games against people, no sign-ins.
- Stop at the first failed mark on a phone: turn that switch off, save the log and the recording outside git, write the failure in the results table, go on to the next switch. Don't fix code on the phone's word alone: a failure in step 3 can be replayed on the PC.
- If `run_check_suite.py` still has `ROOT = /home/amitava/...`, set it to the workspace on the PC first.

## Step 0. Build and install

1. `git fetch && git checkout duet/1.4-battery`, add the engine files of 1.3.0 unchanged, build the debug APK the way 1.3.0 was built.
2. **Pass:** `libmfpy_engine.so` and the Maia files have 1.3.0's SHA-256, `libstockfish.so bench` = `2497913`, and the manifest has no `INTERNET`, `ACCESS_NETWORK_STATE` or `VIBRATE`.
3. On the PC: `python3 verification/replay/run_replay.py` and `--unit`. **Pass:** `PASS`, 0 differences; all unit tests OK.

## Step 1. Every switch off

Run `run_check_suite.py` and `levels_game.py` on both phones.
**Pass:** the same as 1.3.0: 20/20 and 0 late. No `BATTERY_SWITCHES` line in the log.

## Step 2. Record real games (switches off)

Per phone, record 3 games: one on the local page with clocks, one bot game in the owner's app that ends with a result on screen, one with at least one popup, one takeback and one trip to another app.

```sh
adb shell run-as com.chess.overlay touch files/replay_record   # start the overlay after this
# play, then stop the overlay
adb shell run-as com.chess.overlay ls files/replay
adb exec-out run-as com.chess.overlay tar -C files/replay -cf - NAME | tar -xf - -C recordings/
adb shell run-as com.chess.overlay rm -rf files/replay_record files/replay/NAME   # after checking the copy
```

The recorder takes extra time per picture, so never measure with it on. Recordings show the whole screen: keep them out of git (`recordings/` is ignored).

## Step 3. Play the recordings back on the PC, every switch

```sh
python3 verification/replay/run_replay.py --recording recordings/NAME
```

This uses what the real ML Kit read from the real pictures.
**Pass, for each of the 6 recordings and each of `off`, `c1`, `c9`, `c10`, `c2c3`, `all`:** `PASS`: same positions, clock values, `go` lines and results, and `boards, bit for bit` with 0 different. At least 1,000 pictures per phone in total. The line comparing 1.3.0 on the PC with the phone is a note, not a mark.
A switch that fails here is not tried on that phone.

## Step 4. C1 on the phone (`battery_c1`)

1. `run_check_suite.py`. **Pass:** 20/20.
2. End 6 games: resignation, checkmate, draw by agreement, repetition, opponent out of time, own time out. Do each once with the switch off and once on.
   **Pass:** the Game Log has the same result and reason both times, within 5 s of each other after the result shows.
3. Measure: `python3 verification/battery_run.py --serial SERIAL --switch c1 --out c1_PHONE.json` (6 runs of about 9 minutes, off and on in turn: ABBAAB).
   **Pass:** `screen_skipped` is more than `screen_reads`, and every on-run's `app_cpu_s` is lower than every off-run's.

## Step 5. C9 (`battery_c9`)

1. `run_check_suite.py`. **Pass:** 20/20 (it reads the log while the app runs).
2. In one log with the switch on: times never go backwards by more than a few ms, and each `>>> go` has its `<<< info` lines and one `<<< bestmove`.
3. Measure: `battery_run.py --switch c9`.
   **Pass:** `log_writes` falls by at least half, and the median `app_cpu_s` is not higher.

## Step 6. C10 (`battery_c10`)

1. Same picture. On the local page without clocks, play `b1c3 e7e6 f2f3 d8h4`. White now has one legal move, so Moodfish always shows `g2g3`. Take `adb exec-out screencap -p > off.png`, then the same with the switch on (`on.png`).
   `python3 verification/compare_screens.py off.png on.png --board LEFT,TOP,RIGHT,BOTTOM`
   **Pass:** `PASS` (at most 2 shades, on the arrow's soft edges only). The arrow is masked out of board reading, so this can't change what Moodfish sees.
2. The window. With the arrow showing: `adb shell dumpsys window windows | grep -A 12 com.chess.overlay`, and `adb shell dumpsys SurfaceFlinger` in both states.
   **Pass:** one window has the board's width and is less than two thirds of the screen high; no `ARROW_WINDOW whole screen` in the log. Note the composition type (`CLIENT` or `DEVICE`) off and on.
3. The first arrow after starting the overlay, the arrow after a flipped board, and the arrow after moving to a page with the board in another place: each is on the right squares.
4. `test_arrows_and_dots.py` and `run_check_suite.py`. **Pass:** both pass.
5. Measure: `battery_run.py --switch c10`. **Pass:** the median `mA` is not higher than the highest off-run. A saving here may be too small to see; that is fine.

## Step 7. C2 and C3 (`battery_c2c3`)

1. `run_check_suite.py`. **Pass:** 20/20, and every `FRAME_STATS` line has `err=0` and `bmp_null=0`.
2. Stop the overlay 20 times during a game, and end the screen share from the notification 5 times. **Pass:** no crash and no leftover engine process.
3. Measure: `battery_run.py --switch c2c3`.
   **Pass:** every on-run's `app_cpu_s` is lower than every off-run's.
4. `adb shell dumpsys meminfo com.chess.overlay` in a game. **Pass:** not higher than off.

## Step 8. All that passed, together

1. Turn on every switch that passed on that phone. `run_check_suite.py`, `test_arrows_and_dots.py`, `levels_game.py`. **Pass:** 20/20, pass, 0 late.
2. Record one more game **with** the switches on and look through its log. **Pass:** each `go` line's clocks match what the screen showed.
3. Measure: `battery_run.py --switch all`. **Pass:** every on-run is below every off-run in both `app_cpu_s` and `mA`.
4. One run with the overlay stopped, same page and taps, as the floor for the numbers.

## Measuring

- Unplugged, adb over Wi-Fi, battery 40 to 90%, screen brightness fixed, auto-brightness and battery saver off, nothing else open, phone cooled to within 1 °C of the first run's start.
- `app_cpu_s` leaves the engine out and is the steadiest number, so it decides. `mA` includes the engine, the screen and Wi-Fi. The scripts wait for the charge counter to move, because the OnePlus 13 updates it only about every 35 s.
- Set `--board-top` as for the check suite.
- `battery_run.py` and `compare_screens.py` were tried here with a pretend phone only.

## Clean up

Remove `files/battery_*`, `files/replay_record` and `files/replay`, `adb reverse --remove-all`, put screen timeout, brightness and `stayon` back, install 1.3.0 again unless the owner wants the test build to stay.

## Results (agy fills in)

| | Xiaomi 17 | OnePlus 13 |
|---|---|---|
| Step 1 all off | | |
| Step 3 playback | | |
| C1: suite, results, reads skipped, `app_cpu_s`, `mA` | | |
| C9: suite, `log_writes`, `app_cpu_s` | | |
| C10: screenshots, window, suite, `mA` | | |
| C2+C3: suite, stops, `app_cpu_s`, `mA` | | |
| All that passed | | |

Then stop and report. Making a switch the default, the version number and the push to `main` wait for the owner.
