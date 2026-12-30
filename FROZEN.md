# The app is finished

Version 2.0.1 (30 December 2026) is the last version of this app: 2.0.0 with its brain and the newest engine inside, so that one download
is all there is (his wish of that day). New strength, style, moods, times and settings come as an
**engine file**, which the user installs himself with the button "Update engine". How one is made: `ENGINE-UPDATE.md` in the
repo `moodfish`, branch `engine`. If the job is "a new engine for my app", you are in the wrong repo.

## What it does
It looks at the chess board on the phone's screen, follows the game, asks the engine inside the app for Moodfish's move and
draws it as an arrow. A bubble shows the state (tap: arrow on/off, red "problem": ask again, red "new game": retry banner, hold: pause). It works without internet; the
app has no permission for it. It is used on the user's own site with friends who know it's Moodfish, in local games and
against bots, nowhere else. It keeps no game, name or move on disk, and forgets them when you stop the overlay (if Android stops it, game and mood stay in memory for 15 minutes).

- A game counts for the mood only when the app has seen its result on the screen for about two seconds. On his site the result box can
  lie below the lower edge (it does on the OnePlus 13): scroll down to it before the next game.
- Known and harmless: while Android's volume panel stands over the board for more than 3.5 s the app says it needs a new game; it goes on
  by itself when the panel is gone. A promotion on his site: drag the pawn (tapping does not open the choice of pieces there, a fault of the site).

- What an engine file is, how it is installed, tried and taken back: `LAST-APP.md` section 4.
- What app and engine say to each other: `LAST-APP.md` section 5 (`android/engine/APP-CONTRACT.md` in `moodfish`). Final.

## What only a new app could change
Reading the board, clocks and results; the arrow and the bubble; permissions; the AI chip (NPU); Android itself breaking
something. Before a new app: can the engine do it with a new setting, a status line or its own program? Then it's an engine file.
Known risks and what was left out on purpose: `LAST-APP.md` sections 7 and 9. If the look of the board on his site changes,
play a test game afterwards.

## Building and testing it again
The engines, weights and Android's build tools aren't in git. They are in the backup folder `~/Moodfish-app-2.0.0/` on the PC
(copy on the home server), with the signing key; `RESTORE.md` there has the steps. Without that key a build can't replace the app on
the phones, and Android would remove the brain with the old app.

    (cd overlay-reviewer && ./gradlew --offline assembleDebug)   # Java 21; certificate 812004c9..., no INTERNET permission
    python3 verification/replay/run_replay.py --unit          # unit tests
    python3 verification/replay/run_replay.py --what fixes    # one replayed game per repaired fault
    python3 verification/replay/run_replay.py --what random --base HEAD --sets on   # random games: your change against the last commit

`verification/replay/README.md` explains the replays, `verification/*.py` are the checks with a phone (except `test_*.py` and `app_events.py`). If the engine inside the
APK or a native part changes, record it again: `tools/make_engine_file.py --record-app APKDIR` in `moodfish`.

`no_traces_check.py` leaves an installed `engine.zip` out only while it is byte for byte the one its `manifest.json` lists (the
engine's opening books and python-chess hold moves of their own). Any hit is a real one.
