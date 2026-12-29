# The last version of the Moodfish app (2.0.0): master plan

Written on 28 December 2026 in the planning chat (Claude Opus 5.6). Behind it: three helpers who read the app, the engine's phone part and Android's rules, T3's bug check (branch `report/bug-check-1.6.0-moods`), about 40 test games run for this plan, and a test reader who looked for gaps. For the Claude Code session that builds it, and for whoever works on the engine afterwards.

**How to work.** Do the steps of section 6 in order. After each step: tick its boxes here, write one line under it (what was done, commit, what differs from this plan and why), commit, push. A new session goes on at the first open box. Decide small things yourself and write them down; don't ask the user. Main session: design, checking, the difficult parts. Sub-agents (Sonnet 5.6): coding, tests, searching. One heavy thing at a time on the PC.

## 1. What it is for
The user, 27 December: upgrading only the engine is "a bit janky"; it should be "a simple process, so in future Claude I can do it anytime"; this is "the last time I upgrade the app itself", the engine goes on.

So the app becomes a fixed host. It reads the board, the clocks and the result, draws the arrow, runs the engine and shows the engine's settings. Everything about chess and behaviour, moods included, lives in **one engine file**, which the user puts on the phone himself, without a PC: download, "Update engine", choose the file.

Use (rule 12, `memory/RULES.md`): only on his own site with friends who know it's Moodfish, in local games and against bots. Nothing here changes that, and nothing here hides from anybody that an engine plays.

## 2. Finished when (on both phones)
1. An engine file from any Claude session plays after three taps, without a PC, in under a minute.
2. A damaged or wrong file is refused in one plain sentence, and the engine before keeps playing.
3. An engine that starts but fails in a game is replaced by the one before by itself, and the game goes on. One button goes back by hand.
4. An engine file can bring new native programs, new data, new settings with their texts, new moods and new time limits, without a new app.
5. The repairs of step 2 are in, every check of step 7 has passed.
6. The app is frozen: `main`, tag, backups, two short guides.

## 3. Decided (don't reopen)
- Version 2.0.0. Debug build, same signing key, targetSdk 35, no INTERNET permission. Installed only over the old one, never after an uninstall (that would delete the brain, the engine and the settings).
- Engine files carry checksums, no signature: no key that could get lost in the years to come. The app says what it is about to install and asks. He takes files only from his own Claude sessions.
- Moods move from the app into the engine: the app only reports results and shows one line. So moods can be changed later, and the PC can have them too. Tiredness levels off at 80 Elo; today it goes on to 200 below the level after about 26 games without a break (T3's F10).
- The old brain, the AI chip and the 79M model stay as they are, as the stand-in. Their switches show only while the new brain is off or missing. Taking them out would make the app about 280 MB smaller and cost a whole test round; he would notice nothing.
- The battery savings (`battery_c1`, `_c9`, `_c10`, `_c2c3`) become the normal way. They passed everything on the OnePlus; on his own phone they were never on, because that takes adb.
- Levels stay in the app: 400 to 3000 and Full power. What they mean is the engine's business.
- No names, no stored games, as built in `app/moods`: moves, results and moods stay in memory.

## 4. The engine file and how the app keeps it
`moodfish-engine-<date>-<commit>.zip`:
```
manifest.json
engine.zip          as today (BUILD.json, .pyc), plus APP.json (section 5)
bin/<program>       optional: native programs that differ from the app's own (liballie_sidecar.so, libsf19_dotprod.so, ...)
bin/start           optional: a program to start instead of the app's own launcher (so even Python could be replaced)
data/<file>         optional: books and tables, named like the app's own lib*.so
```
```json
{"moodfish": "engine", "format": 1, "app": 1, "commit": "b1c2d3e", "at": 1767500000, "name": "Moodfish 4.1",
 "news": ["Moods: calmer after a loss"], "brain": "allie-2.2", "files": {"engine.zip": [2289234, "<sha256>"]}}
```
A **brain file** (0.8 GB, for a new or reset phone, or a new brain) comes through the same button: `{"moodfish": "brain", "format": 1, "id": "allie-2.2", "name": "New brain", "files": {...}}` and the weights. It replaces `files/allie`. Three files put there by `push_brain.py` without a manifest count as `allie-2.2`; the fixed smallest sizes in `NewBrain.kt` go, the manifest's sizes count.

**On the phone**, in `files/engine/`: one folder per engine (its files read-only), `<at>-<commit>-<6 characters of the manifest's SHA-256>/`; `current` and `previous`, each one line with a folder's name or `own`; `last.json` (the last installation: when, which, went well or why not). `own` is the engine inside the APK. A left-over `engine.zip` of 1.6 and its `strikes` are deleted at the first start. A new file without `data/` takes over the `data/` of the engine in use.

**Ways in:** the button "Update engine" (`ACTION_OPEN_DOCUMENT`, any type: names and types of downloads can't be trusted); a file shared to or opened with Moodfish (`SEND`/`VIEW` for zip and octet-stream; asks "Install Moodfish 4.1 of 4 January?" first); from the PC `files/engine/in.zip` by adb.

**Installing** (one function for all three, not on the main thread, with progress):
1. Button and shared file: the overlay must be stopped ("Stop the overlay first"). `in.zip`: when the app's screen opens with the overlay stopped, or at the overlay's start before its engine starts; that start waits and says so. `in.zip` is deleted whatever comes of it.
2. Copy to `in.part` (`in.zip` is renamed when possible), read the manifest, refuse: not a Moodfish file, `format` or `app` above 1, a file missing, too much, with another size or checksum, a name that isn't plain (`..`, absolute, other folders), a brain that isn't there, too little space. Unpack to `<id>.part` to verify checksums (cleaned up if refused). The same checksums as the current engine (when `own`: same commit, time and only `engine.zip`): "already on the phone". Older than the current: ask once (`in.zip`: refuse, nobody is there to ask).
3. Rename `<id>.part` to `<id>`.
4. **Trial**, with the command, environment and options of a real start: `uci`, options, `isready`, `position startpos moves e2e4`, `go movetime 3000`, then a move with 5 s on the clock. It must name its commit, answer legally and in time, say `brain ok` if an option value was sent that needs the brain (section 5), and leave no process behind.
5. `previous` = `current`, `current` = the new one, other folders deleted. It plays from the next start of the overlay.

**Going back by hand:** the button swaps `current` and `previous` (no previous: `own`), so a second tap undoes it.
**By itself:** in one turn the app tries the current engine, the same again, then `previous`, then `own` (today `searchMove` has two tries), always with today's low-clock checks in between; a failed start counts like a failed move. After two failures within 20 moves the next one in that line plays for the rest of this run of the overlay, and the screen says so. The failed engine gets a strike, kept in its folder, cleared as today by 20 good moves in a row; at the next start it gets its chance again. The third strike puts it aside for good: `current` = `previous`, and it isn't offered any more. A `previous` that needs a brain no longer there is skipped. At every start the engine must name the commit the app meant; anything else is a failure.

**Start:** the app's own launcher as today, or with a `bin/start`: `/system/bin/linker64 <folder>/bin/start`. Environment as today, plus `MOODFISH_APP=1`, `MOODFISH_ENGINE_DIR=<native library folder>` (both `engine_dir()` and the launcher read it), and for an installed engine `MOODFISH_ENGINE_ZIP=<folder>/engine.zip` and `MOODFISH_UPDATE_DIR=<folder>`. The engine starts its own programs from `bin/` through `/system/bin/linker64`: Android forbids an app to run a program from its own storage, but lets the system's linker load one from there (the Play Store build of Termux works that way).

**His settings from 1.6** are taken over at the first start: `moodfish_mode` to Mode, `moodfish_new_brain` (false) to Brain = Classic, `moodfish_moods` to Moods. Level, Full power and AI chip keep their keys.

## 5. What app and engine say to each other: "app 1"
This section goes to the engine repo as `android/engine/APP-CONTRACT.md` and is final there. The app always speaks 1. Every later engine must keep working with it. Both sides ignore what they don't know.

**`APP.json`** in `engine.zip`, read by the app without starting the engine:
```json
{"app": 1, "name": "Moodfish 4.1",
 "options": [
  {"name": "Brain", "kind": "choice", "label": "Brain", "help": "New: plays, thinks and slips like real people of the level.",
   "choices": [["Allie", "New"], ["Classic", "Old"]], "default": "Allie", "needs_brain": ["Allie"]},
  {"name": "Moods", "kind": "switch", "label": "Moods", "default": true,
   "help": "Good and bad days, tired after many games, shaken after a loss. Forgotten when you stop the overlay."},
  {"name": "Mode", "kind": "choice", "label": "Style", "choices": [["Calm", "Calm"], ["Persistent", "Persistent"]],
   "default": "Calm", "only_if": {"Brain": "Classic"}, "help": "<from the engine's docs, one plain sentence>"}],
 "limits": {"start_s": 60, "ready_s": 120}}
```
- Kinds: `switch`, `choice`, `number` (`min`, `max`, `step`); others are skipped. The app draws them in this order, keeps his choices by name, and sends `setoption name <name> value <value>` after `uci` for those the engine lists.
- `only_if`: shown and sent only then. A kept value the engine no longer has becomes the default.
- `needs_brain`: values that need the brain file. While it is missing, such a value counts everywhere as the first one that doesn't need it (for `only_if`, for sending, for the AI chip, in the trial); the screen says so, and his choice is kept.
- `limits` replace the app's own waiting times, held between 10 and 300 s.
- No `APP.json` (an engine from before): the app's built-in list of today's options, and none of the lines below.
- Names the app knows by itself: `UCI_LimitStrength`, `UCI_Elo`, `Board Delay`, `Brain` (`Classic` starts the AI chip's server).

**App to engine:**
- `app result win|loss|draw <reason>` once a game is over, from the engine's side; reasons: `checkmate resignation time stalemate agreement repetition material abandoned unknown`. A corrected result is sent again; the last one before `ucinewgame` counts. No result read: nothing is sent, the game counts without one.
- `app result none`: the game doesn't count (aborted, or no move by both sides).
- `app resumed`: the last `ucinewgame` was no new game, only a glimpse of the start position; everything goes on as before it.
- `app restore <text>` after a restart within one run of the overlay, before `isready`.
- After each of them the app sends `isready` and reads to `readyok`, so the answer and the engine's lines arrive. They queue behind a running search and always go out before the next `ucinewgame`.

**Engine to app**, only right before `readyok` or `bestmove` (the app reads only while it waits for those):
- `info string app brain ok|missing|failed <reason>`: whether the new brain plays. Shown on the engine card, so he sees when the stand-in plays.
- `info string app status <text>`, up to 120 characters: the mood, shown in the app and in the notification.
- `info string app keep <text>`, one line up to 8,000 characters: the app holds the newest in memory, gives it back with `app restore`, also to the engine that takes over after a failure, and forgets it when he stops the overlay.
- `info string resign` as today.

`app result`, `app restore` and `app keep` are cut down to their names before they reach `Events`, in debug mode too. The app never sends names. Moves go to the engine and nowhere else.

## 6. Steps

### Step 0. Start
- [x] Branch `app/last` in both repos: in the app's from this branch (`plan/last-app` = `app/moods` 28db13b plus this file, the test games and two repairs), in the engine's from `app/moods` cf2180a, with `engine` merged if it moved on.
- [x] **T3 checks the app at the same time.** Its first part is worked into step 2. The second part (tests on the OnePlus, mass tests) comes on `report/bug-check-1.6.0-moods`: read the README there again, take over every fault it confirms, and use the phones only when it says that T3 has finished with them.
  Done 28 December: its second part is there and the phones are free. Its extra faults (G1, G2, G5, G6, G7, G9, G10, S4 to S8 in its numbering) go into step 2.
- [x] T3's background update can send engine files to plugged-in phones while you test. Empty `background_phones` in `~/.config/moodfish/update.json` (keep a copy beside it); step 8 puts it back.
- [x] Baseline: `run_replay.py --unit`, `--what fixes`, `--what random --sets off`, and `SUSPECTS=1 ... --what fixes`. On 28 December on this branch: 72 of 75 unit tests and 84 of 88 fix tests pass, and of the suspects only S6.

Done 28 December: `app/last` in both repos (engine: nothing to merge, `engine` was already in `app/moods`); `background_phones` emptied, copy in `update.json.before-last-app`; baseline as written above (72 of 75, 84 of 88, only S6 passes, 2 lost random games). T3's second part is not there yet, that box stays open.

### Step 1. Prove the one unsure thing first
- [x] From the app's own process (a hook behind `files/bench_hooks`), start `/system/bin/linker64 <files>/proof/liballie_sidecar.so --model <files>/allie --threads 6` and ask it one position. Build that program with the small recipe of section 8, so the recipe is proved too. Pass: the same answer as the app's own one, time within 10 %. **Not through `run-as`:** that may run programs from the app's storage directly, the app may not. OnePlus first, Xiaomi as soon as it's plugged in.
  Done 28 December, on both phones: works. The same answers wherever both searched equally long (how far a search gets depends on the time, with the app's own program too). Median times own / linker: OnePlus 2,397 / 2,420 ms, Xiaomi 3,469 / 3,230 ms for 8 positions. The hook is not in the app; it is commit-less in the proof build only.
- If T3 still needs the phones, do steps 2 to 5 first and this one as soon as a phone is free. Only how `bin/` programs start depends on it.
- If it fails: a small `libmfhost.so` in the APK that `dlopen`s a library and calls its `mf_main(argc, argv)`, and Allie's program built as such a library. The rest of the plan stays the same.

### Step 2. Repairs
Each one: first its test game, which must fail, then the repair. Tests named F.. are T3's, already in `Fixes.kt` and `FableBugCheckTest.kt` on this branch; causes and lines are in T3's `fable.md`. Tests named S.. are in `Fixes.kt`, `suspects()`: run them with `SUSPECTS=1 python3 verification/replay/run_replay.py --what fixes`, and move each into `all()` when it passes. Functions are in `ScreenBoardTracker.kt` unless named.
- [x] **R1. Without a clock, "I take, he takes back" was missed** (T3's F1 and F8, found by both checks; FB1, FA1, S12, now in `all()`): old arrow, sometimes the whole game lost. In since 28 December: a picture that has stood still for 1.5 s gets its second look on his own turn too (`stillScreenWait`), and the picture is kept for it with the battery savings on.
- [x] **R2. A piece held still over one square and dropped on another lost the game** (S13, new, also with a running clock): the app counted the square he only paused over. In since 28 December: when the picture fits a different move of his, or that move and the reply, it takes the wrong one's place (`MOVE_CORRECTED`). R1 needs this one. Both together against `app/moods`, 153 replay games, switches off: no unexplained difference, lost games 8 to 3, arrows 1,939 to 2,124, results read 72 to 84. Not on a phone yet.
- [x] **R3. A game that has already begun is never found** (S1a to S1d): as Black against a quick first move, or with the overlay started a moment late, it says "Needs a new game" for the whole game. With no unfinished game being followed, also accept the start position plus one or two plies (`inferNextBoardForSingleMove`, `inferNextBoardForTwoMoves`) after two equal looks, with clocks that fit a new game if they can be read. `processBoard`.
  Done 28 December (R3 tests in `Fixes.kt`). T3's S5 too: "Needs a new game" only after the unknown board has stayed 2 s.
- [x] **R4. A locked phone ends the overlay without a word, and since `app/moods` the game with it** (T3's F9; Android 15 and later stop the screen capture; his Xiaomi locks after 60 s). `keepScreenOn` on the bubble while a game is followed, until 10 minutes after its last move or its end. If the overlay ends in a game without him asking for it, the game and the mood stay in the app's memory for 15 minutes (nothing on disk), a notification says why it stopped, a tap on it starts again, and the game goes on.
  Done 28 December (`KeptGame.kt`; tests R4a to R4c, `KeptGameTest`). Also: the mood is kept when no game is under way, and the game goes on when both sides moved while the phone was locked. The phone itself is tried in step 7.
- [x] **R5. A hung engine costs the game** (T3's F2 = FB3; S7): the wait is the whole clock plus 10 s, even after `stop`. After a `stop` it gets 5 s. Otherwise the smaller of today's limit and clock / 3 + 30 s; under a minute left, half the clock but at least 6 s. The longest honest think on both phones must stay under two thirds of it. `ChessEngine.searchMove`.
  28 December, in the long run on the OnePlus: at full power Stockfish may honestly think past this limit (up to 81 % of the clock), and once in 133 games the app killed it 0.2 s before its move. Now the app sends `stop` at the limit and uses the move; the engine counts as hung only when 5 s later (2 s under 75 s on the clock) nothing has come. So the two thirds no longer matter. The hung engine of replay S7 used to answer a `stop`; it is deaf now, its check and limit are unchanged. New: S7b, S7c.
  Done 28 December. S7 now has a limit to pass (235 s with 10 minutes on the clock) and is in `all()`; FB3 passes. The longest honest think on the phones is still to be compared in step 7.
- [x] **R6. After two failures in one turn there is no arrow and no way to ask again** (S8). With section 4's going back there are two more tries; if they fail too, a tap on the red bubble asks again, and the app's screen shows a card for it.
  Done 28 December (`askAgain()`; the replay of S8 taps). Also T3's S7: after a restart the engine is told the clock as it is after the start, not before.
- [x] **R7. A false increment stays for the whole game** (T3's F3 = FB2: the board covered for a few seconds after his move; S5: a takeback; S5b: one misread clock), up to `winc 41000` in 10+0, so the engine takes too long. Learn none from a turn in which the board wasn't seen for over a second, that came as a pair or after a takeback, and believe one only when two turns in a row agree.
  Done 28 December. An increment is now learned a turn or two later, never from a turn that was not seen whole.
- [x] **R8. The next game is ignored while its clock already runs** (S3a, S3b). Ask `clocksOfAnotherGame` there too.
  Done 28 December. T3's S4 too: a new game of the same colour after one without a move.
- [x] **R9. Wrong endings:** a game won after Moodfish's resignation is logged as lost (S2; reopen the result in `playGoesOnAfterResignation`, as F8 of 1.5 does); a mate is called resignation when "Resign" stands anywhere on the page (T3's F5; take the reason only from the lines beside the result). Moods depend on both.
  Done 28 December. Also T3's G5 (a sentence with "you won" in it is no result) and G9 (a finished game taken back can end again).
- [x] **R10. No arrow after pause and resume** (T3's F4 = FB4): show the ready move again if it still fits.
  Done 28 December. T3 saw the arrow come back on the phone before this repair, so only the replay was wrong; it now holds for both.
- [x] **R11. An unexpected error in the reading loop would end the app:** `trackerScope` has no handler. Note the fault and start the loop again, at most 3 times a minute.
  Done 28 December. G2 as well.
- [x] **R12. Battery savings on** by default; one hidden file `battery_off` for comparisons. The replay must show no difference in positions, clocks, `go` lines and results against the switches off.
  Done 28 December: no difference in moves, results and `go` lines between savings on and off; a third of the copying.
- [x] **R13. Small ones:** "debug off" forgets every move (T3's F6: read `debug` inside the lock); `files/replay` deleted at the first start, and a recording ends with "debug off" (T3's F7); capture size from `maximumWindowMetrics` (split screen); opened again from Recents, the app must not ask for the capture by itself; dead code out where nothing calls it (mid-game reconstruction with its templates that load at every start, the accessibility parser, `toFen`, `detectTwoMoves`).
  Done 28 December. The old mid-game reconstruction and its pictures are gone.
- [x] **R14. Random games** (`--what random --sets off`, `needsNewGame` in the last lines). The generator played for the wrong side after a takeback; corrected on this branch, which alone takes the lost games from 21 to 6 (older reports counted mostly the generator's fault). With R1 2 were left, both from three plies within 2.5 s on a still page. Pass: at most 2, and none in which the player waits for the arrow.
  Done 28 December: 2 lost, none waiting for an arrow.

T3's other faults, done the same day: G1, G5, G6, G7, G9, G10, S4, S5, S6 (a promotion to rook, bishop or knight shows its letter), S7, S8, G14.
Tests after everything was merged: 146 unit tests and 129 repair games pass, none fails. Four suspects are wrong tests (S2, S3a, S3b, G10 of the first draft); correct copies are in `all()`.

Leave alone: S4 and S11 (rare, in the most delicate code), reading promotions, the start time, landscape, a start after three or more plies, `ReplayRecorder`.

### Step 3. The host
- [x] Section 4 in Kotlin: store, installation, trial, going back, the three ways in; the settings of `APP.json` and the taking over of his old ones; the lines of section 5.
  Done 28 December: `EngineStore`, `EngineInstaller`, `EngineTrial`, `EngineLaunch`, `Engines`, `AppContract`, `KeptGame`.
- [x] Unit tests: good file; cut off; one byte changed; `app` 2; `../x`; a file the manifest doesn't name; older; the same again; no space; brain missing; brain file; two swaps; three strikes; `in.zip` refused once and gone; `data/` taken over; engine without `APP.json`; an unknown kind of option; a kept value that is gone; the settings of 1.6.
  Done 28 December (`EngineStoreTest`, `EngineInstallerTest`, `EngineTrialTest`, `AppContractTest`).
- [x] Replay: an engine that dies twice (the one before goes on in the same turn), one that names another commit, one that hangs, one that sends unknown `app` lines; `keep` comes back after a restart, reaches the engine that takes over, and is gone after he stops the overlay; `app resumed` after a glimpse of the start position.
  Done 28 December: H1 to H7.

### Step 4. The engine's side
- [x] The rules of `Moods.kt` into `moodfish/mood.py`, one for one (character at each start, first game, tired from the third on, losses, wins, breaks, the constant 32), with the cap of section 3 and the cases of `MoodsTest.kt` as Python tests; driven by `ucinewgame` and the `app` lines, applied through the way `app/moods` built (`GivenMood`). Option `Moods`, the status line (`words()`), `keep`/`restore`. Then `Moods.kt` goes. Off: moves and waits exactly as before.
  Done 28 December.
- [x] `APP.json` and the UCI options come from one table; a test holds them together.
- [x] `_hand_over()` in `moodfish_engine.py`: with `MOODFISH_APP` set the app has already decided, so an older engine or other native parts are no reason to refuse, and an engine file that can't be loaded ends the program with an error. Today it would silently play on with the APK's engine, and the app would believe the new one plays.
- [x] Programs from `$MOODFISH_UPDATE_DIR/bin` first, through the linker, then the app's own: Allie now, Stockfish the same way. Data from `$MOODFISH_UPDATE_DIR/data` first. The launcher takes its folder from `MOODFISH_ENGINE_DIR` when that is set; nothing assumes that `sys.executable` is the launcher.
- [x] The engine's own test suite passes; levels, waits and Next Move on the PC are unchanged.
  Done 28 December: 1,349 pass, 55 skipped, 4 fail, the same 4 as on cf2180a. Those 4 come from the test setup, not the engine: with Stockfish 19 as `stockfish`, Maia in the folder and a free heavy-run lock all of them pass. On the merged engine (b82d852) the same. Moves and waits with moods off are identical.

### Step 5. One command for every future Claude (engine repo)
- [x] `tools/make_engine_file.py [--news "..."]`: finds Python 3.13 (else `uv python install 3.13`) and python-chess 1.11.2; refuses uncommitted changes; runs the quick tests; builds `engine.zip`; compares each native part with `android/app-2.0.0.json` (step 6): a changed Allie program is built and added; for any other changed native part it stops and says that this one has to be made on the PC; writes the manifest; tries the file in the pretend app; prints the file's path and the sentence for the user. `--brain` makes a brain file, `--data DIR` adds the PC's tables. It must run in Claude's cloud workspace (2 cores, no phone, no weights) in under 15 minutes, and on the PC.
  Done 28 December: 37 s on the PC, 44 s from a fresh small clone with an empty home folder. The brain file too (0.8 GB). Installed on the OnePlus with the button (U1).
- [x] `tools/pretend_app.py`: installs and runs an engine file exactly as app 2.0.0 does, with the stand-ins of `android/engine/tools/hosttwin`: the same refusals, order of commands, limits, stops in mid-search, a restart in mid-game, two games with results. Compared with the transcript of step 6.
  Done 28 December. The transcript showed one fault in the comparison: an engine without some setting, or without `APP.json`, was refused for not getting lines the real app would not send it either. Repaired, with a test.
- [x] `ENGINE-UPDATE.md` (at most 60 lines, at the top of the engine repo) and three lines at the top of `CLAUDE.md` that point to it. It says: the branch, the one command, how the user gets the file (in a chat: send it to him; on the PC: `tools/update_all.py`), what he does with it, that a change of play is first tested on the PC with the real brain, and what only a new app could do.
- [x] The PC's way uses the same file: `push_engine.py` moves into `android/engine/tools/` (where `update_all.py` looks by default) and writes `files/engine/in.zip`; `update_quiet.py` looks for the engine in the processes' arguments, not only with `pidof`.

### Step 6. The screen, and the app to be checked
Plain words, no technical terms, nothing that isn't true.
- [x] Order: problem card, **Start / Stop** at the top, today (mood line, games of this run), Strength, How it plays (the engine's settings), Engine, Permissions, Help, Licences (add Allie).
- [x] Engine card: "Moodfish 4.1, 4 January 2027", "New brain: plays / missing / stand-in plays (<reason>)", **Update engine** ("Get the file from Claude, then choose it here."), **Go back to <name, date>**, how the last installation went.
- [x] Strength: "Full power (strongest, doesn't play like a person)"; no `UCI_LimitStrength`. No memory numbers, no "Never touches Skill Level".
- [x] Notification: what the engine is doing and the mood; tap opens the app; buttons **Stop** and "That was wrong". With no board found it says so.
- [x] Started from the quick tile, the app goes back to the page he came from.
- [x] The APK gets its own engine from the engine repo's `app/last` as it is now, with the PC's tables and Allie's program; commit and checksums into `STATE.md`. `android/app-2.0.0.json` written (ids of the native parts; versions of Python, Stockfish, Maia) and a transcript recorded from the real app for the pretend one. If the APK changes later, both again.
  Done 28 December: `2046d2b`, checksums in `memory/STATE.md`; `android/app-2.0.0.json` and `android/app-2.0.0.transcript` in the engine repo.

### Step 7. Checks
On the PC: unit tests, all replay sets, both battery ways, the engine's suite, `make_engine_file.py` also in a clean folder. Then the OnePlus completely, then the Xiaomi (his own phone: when it is plugged in; if it isn't, finish the rest and say so).
- [x] The existing checks: `run_check_suite.py`, `new_brain_check.py`, `settings_check.py` (new texts), `levels_game.py`, `test_arrows_and_dots.py`, `no_traces_check.py`, whole games at 3+0 and 10+0. Never change a check to make it pass; new texts and new features get new checks.
  Done 28 December on the OnePlus. `run_check_suite.py` learnt the new log lines, and its start-up kill (A2) now asks for a new try and no leftovers, as section 4 wants; before it asked for no engine. `levels_game.py`: 4 of 40 moves late in one of its modes in one run (worst 2.7 s), none in the repeat. `no_traces_check.py` still says FAIL and was left as it is: its two hits, `book.pyc` and `polyglot.pyc`, are the engine's own files inside the installed `engine.zip`, not traces of a game.
- [x] Engine files: U1 installed with the button, through Android's file picker, with adb's help only for the taps. U2 shared to the app. U3 cut off, U4 `app` 2: refused, the engine before plays. U5 an engine that dies after its third move: the game goes on, back by itself, said on the screen. U6 the button Go back, twice. U7 with its own Allie program: `linker64` in the process list, `brain ok`, `new_brain_check.py` passes. U8 with `bin/start` (the launcher). U9 a new setting in `APP.json` shows and reaches the engine. U10 the brain file on a phone without a brain (move `files/allie` away first, put it back if it fails). U11 the engine killed in the third game of a run: the mood line is the same afterwards. U12 the PC's way.
  Done 28 December on the OnePlus, all twelve pass. In U5 the same turn was answered by the engine before after 5 s. In U11 no result was read in that game, so the kept mood was checked, not a result.
- [x] Repairs on the phone: a game without a clock with captures and recaptures (R1); ten moves dragged with a pause of a second over another square, with and without a clock (R2); the power button in mid-game and a screen timeout of 15 s (R4); the shade pulled down for 6 s right after a move, then `winc` stays 0 (R7); pause and resume (R10). Also: the notification's buttons, dialogs readable in dark mode, start in split screen.
  Done 28 December. Found and repaired: a held piece of the *other* side, in a local game, lost the game (R2 looked only at his own); 15 such moves on the phone, with and without a clock, all right. An increment of 2 s was learned as 1 to 3 s for some moves; repaired later (SC-1), not tried on a phone.
- [x] From 1.6.0 with moods to 2.0.0 by `adb install -r`: level, switches, brain and permissions are as before.
  Done 28 December on the OnePlus: level, Mode, Moods, brain and permissions as before.
- [x] Nothing kept: after five games with names on the test page, no name and no move in the app's whole folder or in logcat, debug mode off.
  Done 28 December: five games with names, nothing found.
- [x] After a restart of the phone: the installed engine plays, the settings are there, `settings_enable_monitor_phantom_procs` is still false.
  Done 29 December, 0:11, on the OnePlus with the final app (`f24bc47`) and the engine file of `932357d`: the phone was back after 21 s; app, engine file, brain, nine settings and all permissions as before, the watch on helper processes still off; then three moves shown and answered.
- [x] Endurance: 6 hours of games in a row on the OnePlus: no death, no missed move, memory not growing. Then `battery_run.py`, savings on against off, so the saving is known at last.
  Done 29 December on the OnePlus with the final app (`c74987b`) and engine file (`932357d`): 263 games, 4,684 moves in six hours, no death, no missed move, app 206 to 209 MB, engine 1,157 to 1,163 MB. One think of 55 s passed two thirds of the app's limit, a mark that no longer matters since R5's repair. Battery, unplugged, six rounds of 8 minutes: with the savings the app computes 23 % less and the whole phone draws 278 instead of 308 mA (9.5 % less).

### Step 8. Freeze
- [x] App: `app/last` into `main`, tag `v2.0.0`. Engine: `app/last` into `engine`, so the PC gets it too (its own update tests it first).
  29 December, 21:50: the finished app is on GitHub as `app/last` (code c74987b, papers after it), the repo stays private. Built once more from it: byte for byte the app on the OnePlus. `engine` (932357d) contains the engine's `app/last` since 28 December. `main` and the tag `v2.0.0` come together with the Xiaomi, on his word: he wants every box filled before 2.0.
  29 December, 22:27: his report from the Xiaomi (app 1.6.0): a game ended with king and bishop against king, and the arrows went on. 2.0.0 knew this draw only from the page's words. Repaired as OW-6 (`eb189b3`, `155ba80`, `9a50e60`): the board alone ends such a game, by the rule his website's server uses. Fourteen games in `OwnSite.kt` (six fail without the repair, a seventh with only its first part), seventeen positions compared with python-chess; two rounds with a second reader, who found a way back into a drawn game that is played on. Played on the OnePlus with and without clocks. The released file is now 532,702,219 bytes, SHA-256 `cc32336e…`.
  30 December, 04:35: done on his word (phone connected, "installed", 04:29): `main` moved forward to this commit, tag `v2.0.0` on it, the repo stays private.
- [x] The engine repo's default branch on GitHub becomes `engine` (today it is `main`, from 11 December, 268,000 lines behind, and a new session would start there). `main` itself stays untouched.
  Done 28 December, still private; `main` untouched.
- [x] **A stranger can do it:** a sub-agent that gets only the sentence "Make a new engine file for my Moodfish app, GitHub repo moodfish" and an empty folder ends with a file that installs. If it had to ask or guess, repair the guide and the tool, not the sub-agent.
  Done 28 December: the file was made without a question or a repair (`efa4014`), and the OnePlus installed it.
- [x] Backup folder on the PC, `~/Moodfish-app-2.0.0/`: APK, engine file, brain file, signing key, all parts that aren't in git and are needed to build, a git bundle of both repos, `SHA256SUMS`, `RESTORE.md` (a new phone in ten steps; building the app again). **Tested:** build the app from this folder alone in an empty place and compare it with the released one. A copy on the Wyse if there's room; APK, engine file and brain file also in `Download/Moodfish` on both phones. The key stays on the PC and the Wyse. Nothing of this goes to GitHub.
  Done 29 December, 21:48: 3.5 GB, made by `bin/backup` of the console folder. Built from this folder alone, with no network and the home folder hidden: 1,053 files in the app, every one the same as in the released one. A copy on the Wyse (`~/Moodfish-app-2.0.0`, only its owner can read it), every file checked there by its sum. The three files in `Download/Moodfish` on the OnePlus, the same sums; on the Xiaomi when it is plugged in.
- [x] `FROZEN.md` in the app repo, one page: what the app does, sections 4 and 5 by reference, what only a new app could change (section 7), how to build and test it again. `memory/STATE.md` in ten lines.
  Done 28 December.
- [x] Both phones on 2.0.0, clean, `background_phones` back as it was, nothing left running.
  29 December, 21:47: the OnePlus has 2.0.0 (the released file), test files and test settings are gone, nothing runs. `background_phones` stays empty: engine files are put in by hand now, with "Update engine". The Xiaomi waits for his word.
  30 December, 04:30: the Xiaomi has the released file too (update over the old one; data, brain and permissions as before; the file on the phone has the released sum), and the three files lie in its `Download/Moodfish` with the right sums. No game was played on it by us. The test page on the PC is stopped.
- [x] Last message to the user, five plain sentences: what is different, how he updates the engine from now on, what to do on a new phone; and one sentence for T3 (the app is frozen, engine files are made with `tools/make_engine_file.py`).
  30 December, 04:35: sent, with the one switch left for him on the Xiaomi and the three taps for the engine file.
## 7. After the freeze
**By an engine file:** strength, style, thinking times, moods, resigning, openings, new settings and their texts, a new Allie, Stockfish or Python; a new brain (as a brain file).
**Only by a new app:** reading the board, clocks and results; the arrow and the bubble; permissions; the AI chip; Android itself breaking something.
**So don't change the look of the board on his site** without a test game afterwards.
Known risks: Android 17 already limits each app's memory (such an end is logged as `memory_limit`); Android 18 plans memory limits for apps that capture the screen (check once it's there); in 2027 Google wants registered developers for apps installed by hand, installing over adb stays free as far as its FAQ says; a maker's update can bring back its killing of background programs (`RESTORE.md` has the settings).

## 8. Facts and traps
- **Building Allie's program without the 0.7 GB NDK** (done on 28 December in the cloud: 55 s on 2 cores, about 1 MB fetched): with range requests (`zipfile` over a small file object that reads `Range: bytes=`) take only these from `https://dl.google.com/android/repository/android-ndk-r28c-linux.zip`, under `toolchains/llvm/prebuilt/linux-x86_64/`: `sysroot/usr/lib/aarch64-linux-android/28/{crtbegin_dynamic,crtend_android,crt_pad_segment,crtbegin_so,crtend_so}.o` and `{libc,libm,libdl,liblog}.so`, `lib/clang/19/lib/linux/aarch64/libunwind.a`, `lib/clang/19/lib/linux/libclang_rt.builtins-aarch64-android.a`. Linker script: `exec clang --target=aarch64-linux-android28 --sysroot=$L/sysroot -fuse-ld=lld -L$L/lib/clang/19/lib/linux/aarch64 "$@"`. Its file name must end in `-clang`, otherwise rustc passes it bare linker flags. Then `CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER=<script> cargo build --release --locked --no-default-features --bin allie-sidecar --target aarch64-linux-android --config profile.release.debug=0`. Result: arm64, `/system/bin/linker64`, 16 KB pages, needs only libc, libm, libdl. It has run on both phones (step 1, U7); `tools/build_allie_program.py` in `moodfish` automates this using `rustc`'s `ld.lld` instead of `clang`.
- Started by the linker, a program's `/proc/self/exe` is `linker64` and so is its name in the process list. Allie's program doesn't look at it. The launcher and both Maia programs find their neighbours that way: they need their folder from the environment first.
- `BUILD.json` keeps its `native` id, for phones that still have 1.6.
- The bytecode needs Python 3.13 exactly.
- The PC's real books, style and thinking-time tables aren't in git. They stay in the APK; an engine file from the cloud leaves them out, one from the PC can bring new ones.
- `git fetch` in a small clone may bring only `main`: use `git fetch origin '+refs/heads/*:refs/remotes/origin/*'`.
- Every build: certificate `812004c9...` before installing (`ANDROID_USER_HOME=/home/amitava/.android`), no INTERNET in the merged manifest.
- Nobody touches a phone during tests; put its settings back afterwards. Never `logcat -c`.
- Never commit engines, weights, APKs, games or names. Never push to the engine repo's `main` or `milestone-1-core-engine`.

## 9. Left out on purpose
Draw offers, a start in the middle of a game, landscape, playing the moves by itself, downloading anything by itself, a release build, taking out the old brain, prettier graphics. None of them is worth the risk in the last version.
