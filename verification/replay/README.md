# Replay check (SILICON-MAP.md M6)

Question it answers: with the battery savings on or off, does the app still read the same positions and clocks, ask Moodfish
the same questions and log the same results as 1.3.0?

It compiles 1.3.0's own source (from git, commit `722d203`) and the source in this checkout, and runs both through the same
games on a stand-in phone. Coroutines, main-thread posts, text reads and engine replies run one at a time on a virtual
clock, so two runs take the same path unless the code differs. After every 200 ms tick it compares the move list, position,
clock values, increment, status, arrow and message; at the end every command sent to the engine, every picture sent to be
read as text (by checksum; with C10 the arrow may round one shade differently), the log and the Game Log.

Since the moods version the app writes no log file: the check takes the log lines from memory, through `UciLogger.tap`.
Against 1.3.0 the `ENGINE_UPDATE` / `NEW_BRAIN` start lines and the raw OCR text are left out. Two fix tests changed with
the wanted behaviour: F2 `after-restart` and F24 `glimpse-before-saved-game` are now MEM `restart-forgets-the-game` and
MEM `no-game-in-any-file`.

## On a computer, no phone

```sh
python3 verification/replay/run_replay.py               # every drawn game, every switch
python3 verification/replay/run_replay.py --what quick  # about a minute
python3 verification/replay/run_replay.py --unit        # the app's unit tests, without Gradle
python3 verification/replay/run_replay.py --self-test   # record a drawn game with the app's recorder, play it back
```

Needs Python 3, git, a JDK 17+ and a Gradle 8.x folder with Kotlin 2 (its `lib/` holds `kotlin-compiler-embeddable-2*.jar`). It downloads nothing.
Set `GRADLE_HOME` if it does not find one.

What is real here: all of the app's own code. What is a stand-in: Android's classes, ML Kit (drawn text carries its own
answer in its pixels), the engine (answers depend only on the question) and time. So this check cannot see real ML Kit
misreads, real timing, or what the phone's graphics chip draws. Recordings from the phones cover the first; `job6` the rest.

## With a recording from a phone

Debug builds have a recorder. It is off unless, when the overlay starts, the file `files/replay_record` exists and the debug
mode is on. The debug mode can only be switched while the overlay runs, and lasts as long as the app's process.

```sh
adb shell run-as com.chess.overlay touch files/replay_record      # or: echo 3000 > files/replay_record  (size limit in MB)
# start the overlay, switch the debug mode on, stop the overlay:
adb shell dumpsys activity service com.chess.overlay/.OverlayService debug on
# start the overlay again, play a bot or local game, stop the overlay
adb shell run-as com.chess.overlay ls files/replay
adb exec-out run-as com.chess.overlay tar -C files/replay -cf - 20261224-101500 | tar -xf - -C recordings/
adb shell run-as com.chess.overlay rm files/replay_record
python3 verification/replay/run_replay.py --recording recordings/20261224-101500
```

Record with the battery savings off (`files/battery_off`), so all of 1.3.0's text reads are in the recording. The playback answers each text read
with what ML Kit read on the phone from the very same picture (matched by checksum), and each question to the engine with
what Moodfish answered. It reports:

- `1.3.0 on this computer against the phone`: a note only. Small differences come from real timing.
- `new code, switches ..., against 1.3.0`: differs since 2.0.0, which says other things on purpose, so `--recording` and
  `--self-test` end in FAIL.
- `boards, bit for bit`: every number the phone worked out for every square, against this computer. Must be the same.

Recordings hold pictures of the whole screen. Keep them out of git.
