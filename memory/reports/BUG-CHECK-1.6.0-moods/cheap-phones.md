# Cheap phones (28 December 2026)

Does the app work on a cheap phone, and would the graphics chip (GPU) make it faster there?
Tested on a Motorola moto g54 5G (MediaTek Dimensity 7020: 2 strong and 6 weak processor cores, 8 GB of memory, Android 15) with
app `28db13b` and engine `cf2180a`, and compared with the OnePlus 13 and the Xiaomi 17.

## Result

- **It works.** All checks passed: new brain, old brain, arrows, clocks, stopping. The new brain took 1.15 GB of memory, 3.9 GB were still free.
- **It is much slower only from about level 2300 up.** Below that a move takes under 0.2 s.
- **The GPU doesn't help.** It would make the app slower on this phone.
- **There is one cheap gain, not built in:** the patch below. Level 3000 then takes 1.5 s instead of 2.2 s.

## Time per move with the new brain, in seconds

`new_brain_check.py`, 16 moves per game, middle value. All three phones: ALL PASS.

| | Motorola g54 | OnePlus 13 | Xiaomi 17 |
|---|---|---|---|
| Start of the engine | 5.7 | 2.5 | 2.4 |
| Level 800 | 0.13 | 0.06 | 0.06 |
| Level 1500 | 0.16 | 0.09 | 0.07 |
| Level 2300 | 2.3 | 0.45 | 0.48 |
| Level 3000 | 3.3 | 0.63 | 0.48 |

## Suggestion: two threads there instead of six

`fast_cores()` in `moodfish_engine.py` picks the cores by their top speed. On this Motorola all eight have almost the same one (2.0 and
2.2 GHz), though two are far stronger. So the new brain ran on 2 strong and 4 weak cores and waited for the weak ones.
[cheap-phones-engine.patch](cheap-phones-engine.patch) goes by how strong each core is (`cpu_capacity`). Measured on the Motorola:

- 128 positions: 1 thread 2.88 s, **2 threads 1.44 s**, 4 threads 2.72 s, 6 threads (today) 2.22 s, 8 threads 1.80 s.
- The same games, middle time per move (other games than in the table above):

| Level | Today, 6 threads | With the patch, 2 threads |
|---|---|---|
| 1500 | 0.17 s | 0.13 s |
| 2300 | 1.74 s for 848 positions | 1.51 s for 1,088 positions |
| 3000 | 2.24 s for 1,040 positions | 1.50 s for 1,120 positions |

The OnePlus 13 and the Xiaomi 17 keep their 6 threads. The engine with the patch passed the arrow and clock test on the Motorola.
On the PC, `tests/test_phone_allie.py` passes completely with and without the patch, 39 of 39. (`MOODFISH_ALLIE_PYTHON` must be the Python
in `moodfish/project/.venv-allie`; with another one the six `test_whole_games_as_on_the_pc` fail.)

It fits the engine repository at `cf2180a`: `git apply cheap-phones-engine.patch`. It is in no branch there.

## GPU

Gemini measured this on the Motorola. I read the report and didn't repeat the measurement.

- The heavy calculations of one move take 5.1 times as long as on the two strong cores, those of a 128-position search 8.6 times.
  Copying to the GPU and back is not even counted in that. For the whole search Gemini estimates 3.3 times as long.
- Why: this GPU has no fast instruction for small whole numbers (int8), which the brain is made of, and it reads memory no faster
  than the processor (12.8 against 15.4 GB/s). Even with perfect GPU code the gain would be 14 % at most.
- This says nothing about other GPUs.

## Older phones

The new brain's program needs an instruction (`asimddp`) that phone processors have had since about 2018. Without it the program stops
as it starts. Tried on the PC with a stand-in that dies the same way: the old brain plays, all moves are legal, and the next game
doesn't try again. Not tried on a real phone of that kind.

## Not tested

A real chess site on the Motorola, phones with 4 or 6 GB of memory, and heat over a long evening (it was 29 °C after the short tests).
