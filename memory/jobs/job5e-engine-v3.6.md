# Job 5e — Moodfish engine v3.6 in the app as 1.3.0 (thinking-time Maia on the NPU)
- **Goal:** Put Moodfish engine v3.6 into the app as version **1.3.0**, after Job 5d (1.2.0 = engine v3.5). v3.6 bases its human-like waits on a second, small model: **thinking-time Maia** (`UofTCSSLab/Maia3-23M-ponder`), which predicts how long a real player of that rating would think in this position with this clock. agy runs it on the phones' NPU and owns its sidecar. Engine source: `dipanwitabhattacharyya8-ctrl/moodfish`, branch `duet/v3.6` (see `docs/android-release/V3.6.md`, `BUILD_BRIEF.md` Addendum AF and `docs/research/26-thinking-time-maia.md` there).
- **Status:** PLANNED (after Job 5d). Owner's decision, 21 Dec 2026 (moodfish BUILD_BRIEF AE7): build thinking-time Maia in, as engine v3.6, for app 1.3.0.
- **Owner:** agy.
- **Only the waits change.** Moves, levels, Board Delay, preparing and every UCI rule are as in 1.2.0. If thinking-time Maia is missing, fails to start or answers too slowly, the engine uses v3.5's waits (1.2.0's) for that move, so a broken sidecar can never stop play.

## What the engine needs from the app
Two new files in the engine folder (next to `libmaia_sidecar.so`), both named `lib*.so` like the rest:

| File | What it is | Notes |
|---|---|---|
| `libmaia3_23m_ponder.so` | the model weights, `maia3-23m-ponder.pt` byte for byte | Hugging Face `UofTCSSLab/Maia3-23M-ponder`, revision `34ec2be9d651102e4ad0e9eda3d838acd69f5f9a`, file `maia3-23m-ponder.pt`, 108,644,919 bytes, SHA-256 `0ac9fb74256f9be7d74808404364b90130c4d193f999c45b01e9b5ef64281bd1`. A `torch.save` zip, same layout as `maia3-23m.pt`. Licence as Maia-3 (AGPL-3.0, already in the app's licences). |
| `libmaia_ponder.so` | **your** sidecar program for it (an executable named like a library, like `libmaia_sidecar.so`) | Any build you like: a copy of the native sidecar with the ponder graph, or a shim to an in-app QNN server (as `maia_shim.c` does for 79M). It must not disturb the 79M move sidecar. |

The engine (`android/engine/python/moodfish_engine.py`, `build_config`) uses thinking-time Maia only when **both** files are there; otherwise it starts nothing and keeps 1.2.0's waits. It never starts `libmaia_sidecar.so` for it.

## How the engine starts it and asks it
Command line (same argv shape as `libmaia_sidecar.so`; the working directory is not guaranteed):

    <engine dir>/libmaia_ponder.so --checkpoint <engine dir>/libmaia3_23m_ponder.so --model maia3-23m-ponder --device cpu --threads 1

`--device cpu` is what the engine always sends; your program decides where it runs (NPU, GPU or CPU). It is started once per engine copy, in the background when the engine loads its config (so it never delays the handshake), and closed with `{"quit": true}` or end of input when the engine quits; the engine's child sweep kills it if it hangs.

Protocol: JSON lines on stdin/stdout, exactly like the move sidecar (`android/maia/INTERFACE.md` in the moodfish repo), with one difference in the request and the answer:

    out  {"event": "ready", "model": "maia3-23m-ponder", ...}          once, after loading (and one warm-up position)
    in   {"id": 7, "fen": "<position up to 7 moves earlier>", "moves": ["e2e4", ...], "self_elo": 1500, "oppo_elo": 1500,
          "clock": {"base": 300.0, "inc": 0.0, "left": 287.0}}
    out  {"id": 7, "ponder": [30 floats], "ms": 5.1}                     the 30 raw outputs, in order, no softmax
    out  {"id": 7, "error": "..."}                                        on a bad request
    in   {"quit": true}

- `fen` + `moves` work as for the move sidecar: the position to judge is `fen` with `moves` played (up to 7, for the 8-position history). The side to move in that position is the one thinking.
- `self_elo` is the thinking side's Maia Elo (the same number the engine sends the move model for that move), `oppo_elo` the other side's.
- `clock`: seconds, floats: `base` = the game's starting clock, `inc` = increment, `left` = the thinking side's clock before this move.
- `probs` may be left out of the answer (the engine doesn't read it from this sidecar). Answer requests in order; answer each with its `id`.
- Right after `ready` the engine asks one position (start position, Elo 1500/1500, clock 300/0/300). A sidecar that doesn't answer with 30 numbers there is treated as missing.
- When: once per own move in 5+0 and 10+0 games (no increment), outside time trouble, for ordinary moves only (not book, not an only move, not a mate in one or a started mate), **after** the move is chosen and before the wait. Never while preparing on the opponent's turn, never in Full power or games without a clock. So at most one request at a time, about one every few seconds.
- Time limit: the engine waits up to 1,500 ms for the answer (`timeout_ms` in `[tempo.ponder]`); later, that move gets 1.2.0's wait and the late answer is dropped. Aim for well under 50 ms; the 23M graph ran in 5.5 ms on the OnePlus 13's HTP (NPU.md §8).

## The network: inputs and output
Graph: `android/maia/model/maia3-23m-ponder.graph` in the moodfish repo (branch `duet/v3.6`), ONNX opset 17, weights left out (every initializer is named as in the checkpoint and marked "supplied-by-sidecar", exactly like `maia3-23m.graph`). Made from `maia3-23m.graph` by `android/maia/tools/make_ponder_graph.py` (no PyTorch), the way you derived `maia3-79m.graph` (NPU.md §8): 157 initializers; a host check filled them from `maia3-23m-ponder.pt` (0 missing, 0 shape mismatches) and matched NumPy Maia-3 to 1.8e-5.

| | Name | Type | Shape | Content |
|---|---|---|---|---|
| input | `tokens` | float32 | (1, 64, 100) | per square (a1 = 0 ... h8 = 63, from the side to move: the board is mirrored when Black is to move, as for the 23M/79M graphs): 8 positions x 12 piece planes, oldest first (padded at the start with copies of the oldest when there are fewer than 8), then `base/100`, `inc/100`, `left/100` (seconds), then `0` |
| input | `self_elo` | int64 | (1,) | as the request |
| input | `oppo_elo` | int64 | (1,) | as the request |
| output | `ponder` | float32 | (1, 30) | the 30 raw outputs (logits of 30 time classes, quick to slow) |

- The only differences from the 23M move graph: `tokens` has 100 columns instead of 97 (the three clock values come before the last, unused column), `token_projection.weight` is [512, 355] instead of [512, 352], and the output is the thinking-time head (mean over squares, `last_ln`, `fc_ponder_hid`, ReLU, `fc_ponder`) instead of the move logits. The transformer blocks are the 23M's, so your `split` and `nopow` rewrites should apply unchanged (rebuild them on this graph and re-check).
- `fc_ponder` has 30 outputs. The class boundaries aren't published; the engine uses the expected class index (`sum(k x softmax_k)`, k = 0..29) and calibrates it on real games itself (`[tempo.ponder]` in `config.toml`). Your sidecar only returns the 30 numbers.

## Accuracy gate (500 positions)
Reference file: `android/maia/model/ponder_ref_500.jsonl` in the moodfish repo (`duet/v3.6`), made by `android/maia/tools/make_ponder_ref.py`. 500 positions from games played by Maia-3 23M itself (no real games), Elo 800-2300, made-up 5+0 and 10+0 clocks. Each line: the request fields (`fen`, `moves`, `self_elo`, `oppo_elo`, `clock`), `ponder` (the 30 reference outputs, NumPy fp32), `value` (the expected class index the engine computes from them); the first 3 lines also carry `tokens` (64 x 100) so you can check the token layout directly.

- Send every line's request to your sidecar exactly as the engine would and compare:
  - **value** (`sum(k x softmax(ponder)_k)`): max |difference| <= 0.05 on all 500, median <= 0.01. (One class step is about a factor of e^0.2 = 1.2-1.3 in seconds, so 0.05 is about 1-1.5% of a wait.)
  - report the max |difference| of the 30 outputs too (no bar: classes far below the others don't matter).
- Report ms (median, p95), load time and PSS, as in NPU.md §8, for NPU (`qnn-htp-fp16`, your best graph) and the CPU fallback.

## Steps
1. Start from 1.2.0 (Job 5d). New local branch of `repo-v3.3` for the engine build (never touch `duet/v3.3-phone`; never push `repo-v3.3`).
2. Build the arm64 engine folder from `duet/v3.6` with `android/engine/package.py`, then add `libmaia3_23m_ponder.so` and `libmaia_ponder.so` (package.py doesn't add them; SHA256SUMS: add their lines).
3. Build `libmaia_ponder.so` and its graph (NPU first, CPU fallback), pass the accuracy gate on both phones.
4. In clock games (5+0 and 10+0, local test pages / DroidFish vs AI only), with Debug on, check the engine's `info string moodfish ... wait N ponder ... pmaia V` lines: ordinary moves say `ponder`, mates in one and started mates say `obvious`, other clocks and time trouble keep `opp`/`ordinary`.
5. Keep every rule from 1.2.0 (Board Delay, `ucinewgame` once per real game, no `wtime 0`, no `go movetime < 2600`, `stop` only mid-search, nothing shown on the opponent's turn).

## Pass/fail checks
- [ ] Accuracy gate above, both phones, NPU and CPU fallback (say plainly which fail).
- [ ] `verification/run_check_suite.py` passes on both phones.
- [ ] `levels_game.py`: `0 late` on both phones, human levels and engine mode.
- [ ] Sidecar timing in real games: ms per request (median, max) from the sidecar's `ms`; no request over 1,500 ms (count fallbacks: Debug lines with `opp` instead of `ponder` on ordinary 5+0/10+0 moves outside time trouble).
- [ ] Fallback: with `libmaia_ponder.so` removed (debug build), the engine plays as 1.2.0 (Debug lines show `opp`, no extra process). With a sidecar that exits at once, the same.
- [ ] Pace at 10+0 and 5+0, levels 800, 1500 and 2300, with the private `think_time` data (as Job 5d): mean wait over own moves 2-30 inside real players' range (10+0 about 4.5-14 s, 5+0 about 3.3-9 s). Report the medians too: v3.6 is calibrated to real players' median move (10+0 about 5-6 s, 5+0 about 3-5 s by band on the host, V3.6.md).
- [ ] No engine output between `bestmove` and the next `position`/`go`; engine CPU back to ~0 within 2 s after preparing (as Job 5d). Memory: total PSS of the engine tree with the extra sidecar.
- [ ] Battery and heat: 1.3.0 against 1.2.0, 3 alternating 10-minute runs per phone (charge counter); no pass bar.
- [ ] Update `memory/STATE.md` and `memory/DECISIONS.md` in the same push. No binaries pushed (the graph and the reference file stay in the moodfish repo).

## For reference (the engine applies these itself)
- `config.toml` `[tempo.ponder]` on `duet/v3.6` holds, per clock (5+0, 10+0) and band (600-2500): `a`, `b`, `early`, `F` (5 opponent-time bins), `right`/`wrong` (guess factors) and `resid` (21 points of the residual table). Wait in seconds = exp(a + b x value + early (own moves 2-5) + log F + log guess factor + residual draw). `b` is 0.19-0.29 a class at every band, so one class step is about 1.2-1.3 times the wait.
- Real players' median move that the bands are calibrated to (calm moves, own move 2+, clock at least 10% left): 10+0 4-6 s, 5+0 3-4 s (research 26).
- On held-out real games v3.6 predicts players' times better than v3.5 at 800, 1500 and 2300, both clocks (typical error 14-27% smaller in log terms; research 26).
