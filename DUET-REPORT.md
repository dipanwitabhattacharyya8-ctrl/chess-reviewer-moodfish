# Report

17 faults repaired; each new test (D1 to D12, `AfterFreezeTest`) fails on bd21754.

**App down or game lost**
- `66fa5f9` D4: phone locked while clocks are read: app freezes.
- `b21a6ea` D2: engine dies as it is told something: app crashes.
- `3e44af8` D11: locked or left while looking back at earlier moves.
- `21e7b56` D12: same, opponent moved meanwhile.
- `066bff2` D6: something covers the board after a lock.

**Wrong play**
- `7948065` D3: illegal engine move was drawn.
- `be67c02` D1: engine failing twice in 20 moves played on.
- `c8655df` aNewGameWaits…: new game during an installation started the old engine.
- `d9ccf5d` D5: one memory shortage: results never read again.
- `6b19ece` D7, D8: finished game seen again got arrows.
- `6585a54` D9: slow engine heard "app resumed" before its new game.

**Installing**
- `0f8ebc3` killedBetween…, noSpace…: third strike cut off: bad engine stuck.
- `0d412cb` aDamagedManifest…: one changed byte: wrong name, date.
- `e7ab8ff` theTrialKeeps…: trial ignored `limits`.

**Wrong words**
- `4d26f0c` D10: after Stop, "Moodfish has a problem".
- `2d35ff0` anInstallation…: while installing, "engine didn't answer".
- `19f0c32` aDamagedFile…: damaged file called unreadable.

**Suspected, unproven:** dark mode switching on while installing may leave a dead progress window.

**Decided:** no arrows during an installation (LAST-APP section 4). No APK built, no phone used. About 400 random troubled games found only D12.

**Before**
```
Tests run: 146,  Failures: 1
PASS: 133 fix tests, 0 bad
FAIL: 120 games, 120 differences no fix explains, 0 games changed on purpose by a fix
```
**After**
```
Tests run: 153,  Failures: 1
PASS: 145 fix tests, 0 bad
FAIL: 120 games, 120 differences no fix explains, 0 games changed on purpose by a fix
```
The one failure comes from running as root (`canWrite`).
