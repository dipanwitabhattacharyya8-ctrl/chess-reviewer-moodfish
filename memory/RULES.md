# RULES.md — Standing Rules

Mirror of workspace startup rules (`AGENTS.md`). Read `memory/` at the start of every job; update `memory/STATE.md` and `memory/DECISIONS.md` in the same push at the end of every job.

1. **Privacy & secrets:** Never put passwords, keys, or tokens in `memory/`, reports, code, or commits.
2. **Repos & binaries:** Never push to `Harshvdev/chess-guide` or `dipanwitabhattacharyya8-ctrl/moodfish`. Push only source, reports, `SWAP.diff`, and `memory/` to private `dipanwitabhattacharyya8-ctrl/chess-reviewer-moodfish` — zero binaries (`.so`, `.apk`, `.onnx`, `.pt`, `.bin`, `.jar`, images). Private files `libmf_book.so`, `libmf_style.so`, `libmf_think_time.so` remain local only.
3. **Engine boundary:** Never touch `duet/v3.3-phone` in `repo-v3.3`; keep engine code unchanged unless explicitly assigned. Use a separate local branch (e.g., `npu-maia`) for accelerator work.
4. **Offline only:** App must never have `INTERNET` or `ACCESS_NETWORK_STATE` permissions (`tools:node="remove"`). Engine runs on the phone.
5. **No live human games / no sign-ins:** Use only local test pages (`clock_test.html`), offline chess apps (e.g., DroidFish vs AI), or analysis boards.
6. **Sandbox & logs:** Run bundled engines only via `run-as com.chess.overlay`, never as `adb shell`. Never run `logcat -c`; use `adb logcat -d -T "MM-DD HH:MM:SS.000"`.
7. **Testing discipline:** Run one heavy job at a time. Every timed test aborts if Moodfish makes 0 moves within 3 minutes of starting. Run `verification/run_check_suite.py` after every job; must pass before any push. Never alter a test to make it pass without telling the user.
8. **Device hygiene:** Keep phone unplugged for heat/battery runs and tell the user when to plug back in. Prefer `settings put global settings_enable_monitor_phantom_procs false` over `set_sync_disabled_for_tests`, verify reboot persistence, and provide undo steps for every setting changed. Restore `screen_off_timeout` (`1800000` ms) at session end.
9. **Play identity:** Only evaluate/show moves on user's side to move (M1). Track from move 1 (`position startpos moves ...`); `ucinewgame` once per real new game (never on resume/restart/repetition). Never send `wtime 0` / `btime 0` or `go movetime < 2600`. Send `stop` only mid-search (discard its `bestmove` if the board changed; keep it if sent at the time limit), and drain `isready` -> `readyok` before the next `go`.
10. **Honest reporting:** Never overstate partial fixes as "Fixed". Keep core pinning off unless cooler AND `0 late` in `levels_game.py`.
11. **Tooling:** Use file tools (`read_file`) instead of shell `cat`/`grep`/`ls` where possible, and run one simple command at a time.
12. **Intended use:** Moodfish is only used on my own site with friends who know it's Moodfish, in local games and against bots.
