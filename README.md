# Workbench of the phone app
From Claude's workspace, kept so that nothing is lost. Nothing here is needed to build the app.
- `patches/`: uncommitted changes of helpers' working copies, each named after the commit it applies to: extra replay tests of the reviewers of 1.5 (`fable-*`, `fix-old`), and a first version of fix F34 (`fix-dev-b`); the version that was taken is in 1.5.0.
- `pretend-phone/`: stand-ins for `adb`, to try `verification/settings_check.py` and `tools/push_engine.py` without a phone (`adb-settings.py`: MODE=ok, dead or noweights), a script that takes pictures of Cheat Check's report page, and the rehearsal of Cheat Check's night script.
