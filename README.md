# Workbench of the phone app
From Claude's workspace, kept so that nothing is lost. Nothing here is needed to build the app.
- `patches/`: uncommitted changes of helpers' working copies, each named after the commit it applies to: extra replay tests of the reviewers of 1.5 (`fable-*`, `fix-old`), and a first version of fix F34 (`fix-dev-b`); the version that was taken is in 1.5.0.
- `pretend-phone/`: stand-ins for `adb`, to try `verification/settings_check.py` and `tools/push_engine.py` without a phone (`adb-settings.py`: MODE=ok, dead or noweights), a script that takes pictures of Cheat Check's report page, and the rehearsal of Cheat Check's night script.
- `proposals/`: the reviewers' own suggestions for 1.5 (an order for F33, a recheck before confirming, three more fixes, their probes). What was taken from them is in 1.5.0 as F20 to F34; the rest was judged not worth its risk.
- `scripts/`: the big comparison runs before 1.5.0 (`bigcheck.sh`, `final*.sh`, `sweepsum.py`), one-off test helpers and the draft of job 9. The check that counts is `verification/replay/run_replay.py`.
