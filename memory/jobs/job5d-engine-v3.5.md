# Job 5d — Moodfish engine v3.5 in the app as 1.2.0 (after Job 5c)
- **Goal:** Put Moodfish engine v3.5 into the app as version **1.2.0**, after Job 5c (Maia-3 79M, which became 1.1). v3.5 is v3.4 (obvious moves at real players' speed, preparing on the opponent's turn, Calm finishing the mates it starts) plus waits that follow how long the opponent just took. Engine source: `dipanwitabhattacharyya8-ctrl/moodfish`, branch `duet/v3.5` (see `docs/android-release/V3.5.md`, `V3.4.md` and `BUILD_BRIEF.md` Addenda AD and AE there). Owner's decision, 21 Dec 2026 (AE7): 1.2.0 uses v3.5, so the phones are tested once.
- **Changed from the v3.4 version of this brief:** engine branch `duet/v3.5`; one more engine behaviour (opponent's time, below); one more check (opponent-time readings). Everything else is as before.
- **Status:** PLANNED (after Job 5c).
- **Owner:** agy.

## What changes in the engine (what the app sees)
- New UCI option **`Board Delay`** (spin, ms, default `0`, max `5000`): how long it takes from the engine's `bestmove` until that move is on the board. The engine subtracts it from its human-like wait only, never from search time.
- In clock games (`go wtime/btime`), after `bestmove` the engine keeps working quietly on the opponent's turn: it guesses one reply and prepares for it, then goes idle. It sends **no output** while preparing, and any command (`position`, `stop`, `isready`, `ucinewgame`, `quit`, a `setoption`) stops it at once. No change for `go movetime` games or Full power.
- **v3.5: opponent's time.** In clock games an ordinary move's wait follows how long the opponent just took: quick replies to quick moves, slower after slow ones. The engine reads it from the change in the opponent's clock between its last `go` and this one (plus their increment), only when the position is exactly two plies on. So the app must keep sending the true `wtime`/`btime` (and `winc`/`binc`) on every `go`, as it does now; no new option and no new command. With Debug on, the engine's `info string moodfish ... wait` line ends `opp <ms>` when it had a reading.
- Two new Python files in the engine package: `moodfish/obvious.py` and `moodfish/tempo.py` (package.py's `RUNTIME_MOODFISH` already lists them). `config.toml` gains a `[tempo]` block (public numbers from Lichess, research 24 and 25; `[tempo.opp_time]` in v3.5). The private `libmf_book.so`, `libmf_style.so`, `libmf_think_time.so` are unchanged and stay local only.
- Calm only: once Moodfish starts a forced mate it finishes it. Persistent keeps toying as in v3.3.

## Steps
1. Start from the 1.1 app (Job 5c). Work on a new local branch of `repo-v3.3` for the engine build (never touch `duet/v3.3-phone`; never push `repo-v3.3` upstream).
2. Build the arm64 engine folder from `duet/v3.5` with `android/engine/package.py` (same Maia model as 1.1: Maia-3 79M, Hexagon NPU by default with the CPU fallback, as Job 5c settled; v3.5 doesn't touch the Maia sidecar or model loading). Check `obvious.py` and `tempo.py` are inside `libmfpy_engine.so`.
3. **Measure Board Delay from real game logs, on both phones (OnePlus 13 and Xiaomi 17), offline only (local test pages, DroidFish vs AI, analysis boards; no live human games).**
   - For each of the user's own moves in clock games: time from the `UciLogger` line with `<<< bestmove` (or `SHOW_MOVE`) to the matching `MOVE_USER` line, minus the detection lag (about half the capture period plus processing; measure it once with a scripted move on a local page and note the number).
   - At least 40 own moves per phone, from at least 3 games, at 10+0 and 5+0 if the test page allows.
   - Set `Board Delay` to the median for that phone, rounded to 50 ms, clamped to 0–5000. Store it per phone (app setting or a per-device default); send `setoption name Board Delay value N` with the other options before `isready`.
   - Report median, quartiles and p90 per phone in the job report.
4. **Show nothing during the opponent's turn.** The overlay must show no arrow, hint or engine line between the engine's `bestmove` (after the user's move is shown) and the next `position` + `go` for the user's turn. Check the app doesn't read or display anything the engine might send then (it should send nothing; the check below proves it).
5. Keep the app's existing rules: `ucinewgame` once per real new game, never `wtime 0` / `btime 0`, never `go movetime < 2600`, `stop` only mid-search with its `bestmove` discarded and `isready` → `readyok` drained before the next `go`. Preparing is not a search from the app's point of view: the app must not send `stop` because of it (a stray `stop` is harmless, but there is nothing to discard).

## Pass/fail checks
- [ ] `verification/run_check_suite.py` passes on both phones (same bar as 1.0/1.1; say plainly which fail and why).
- [ ] `levels_game.py`: `0 late` on both phones, human levels and engine mode.
- [ ] No engine output between `bestmove` and the next `position`/`go` in the clock games of step 3 (count stray lines in the UCI log: must be 0).
- [ ] Engine CPU drops to ~0 within 2 s after preparing ends (sample `/proc/<pid>/stat` of the engine process tree for 20 s after the engine goes idle on the opponent's turn: ≤ 2% average).
- [ ] Average pace at 10+0 and 5+0 with the private `think_time` data, levels 800, 1500 and 2300 (wait per move from the engine's `info string moodfish ... wait` lines with Debug on, or `SHOW_MOVE` minus `position` time): inside real players' range from research 24 (mean think over own moves 2–30: 10+0 about 4.5–14 s, median 8–10 s; 5+0 about 3.3–9 s, median 5–7 s). On the host twin v3.5 was inside it with think times refitted from Lichess (V3.5.md: 10+0 10.8-12.2 s, 5+0 6.4-6.9 s); the phone, with the private data, is the real check.
- [ ] Obvious moves (recaptures, free queen/rook, mate in one, finishing a started mate) get short waits in a few real games (Debug line shows `obvious <kind>`).
- [ ] Opponent's time: in the clock games of step 3, Debug lines show `opp <ms>` on own moves after the first, and the value is close to the opponent's real time on that move (within about 0.5 s plus Board Delay). Count the moves with and without a reading; report a few examples. No pass bar on the waits themselves (the owner kept them as built, AE7).
- [ ] Battery and heat with preparing on vs off (`setoption name` can't turn it off; use a debug build with `[tempo] prep = false` in the preset `config.toml`): charge counter over 3 alternating 10-minute runs per phone. Report the difference; no pass bar (owner decides).
- [ ] Update `memory/STATE.md` and `memory/DECISIONS.md` in the same push. No binaries pushed.
