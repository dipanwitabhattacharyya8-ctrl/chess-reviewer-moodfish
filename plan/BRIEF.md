# Brief for the phone app's plan (27 December 2026)

**The user's words (voice-typed, 19:15):** "Have a few agents find how much the app could be improved. Make up a real plan on the improvement and milestones and what could be possibly made, without going into the very marginal returns, and then show me the plan. First, develop the app as much as the agreed plan. I want my engine thing to be ready as fast as possible while maintaining quality development."
He is a hobbyist, no programmer and no chess player, mostly on the phone. He wants a finished app that simply works, not a list of numbers.

**The app.** Android overlay "Moodfish" (package com.chess.overlay). It captures the phone's screen, finds the chess board, follows the moves, reads clocks and result, asks its own engine on the phone for a move on his turn, and draws an arrow over the board. He uses it on his own website, which he built to look like the chess sites he knows, with friends who know it is Moodfish, in local games and against bots, mostly 10+0 and 5+0 (rule 12 in `memory/RULES.md`). He has answered this several times: don't ask it again.

**Where things are**
- This folder: the app's newest code and results (branch `plan/app`, made from `t3/f04-results`, which contains `release/1.6.0`). Code: `overlay-reviewer/app/src/main/java/com/chess/overlay`. Notes: `memory/` (STATE, DECISIONS, RULES, jobs, reports). Results from both phones: `verification/results`. Tests without a phone: `verification/replay/README.md`.
- The engine: `/home/amitava/projects/moodfish/project` (branch `engine`, 229f27c), read only. Its phone part: `android/`.
- Background, rules and what was tried and dropped: `git -C ~/.t3/mirror/moodfish show claude/jobs:T3.md` (sections 2, 3, 5, 7, 9).

**State.** 1.6.0 passed on both phones on 27 December (22 of 22 checks, whole games, about half a second a move). The plan he agreed on 26 December is done: 1.6.0 on both phones, engine updates without a new app, one background update for the PC and the phones. A Fable agent hunts for faults in the app from tonight on (`~/.t3/fable/08-moodfish-phone-app.md`), so nobody else needs to.

**Fixed**
- Offline: no INTERNET permission, no accounts, nothing leaves the phone. No binaries on GitHub.
- The moves and their timing on the same screen don't change through app work, except where a fix says so.
- Nothing for other chess sites or against people who don't know, nothing that hides from anybody that an engine plays, nothing about getting past a site's checks.
- Dropped by agreement: draw offers, endings at 2600, the AI chip for the new brain, 1.5.0 as its own release.

**What counts as an improvement.** He would notice it in everyday use, or it prevents a failure he would notice. Not: a few per cent on a number nobody sees, or work whose only gain is tidier code, unless a later milestone needs it.

**What it costs.** Gemini builds in jobs of at most about 400 changed lines, a stronger model checks. A test round on the OnePlus takes about an hour and needs nobody. The Xiaomi is his own phone: only when he says so.

**What each finder writes:** one file in this folder, at most 100 lines: a table of at most 12 candidates, best first, with: what he would notice | the evidence (file and line, measured number, or link) | the gain | cost in changed lines and phone rounds | risk | build it or leave it, and why. Below it: what you looked at and found fine, and what you couldn't find out. Every number comes from a file, a run or a page you opened. Guesses are marked as guesses.
