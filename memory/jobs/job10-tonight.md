# Job 10 — Tonight (Autonomous 1.5.0 Final Verification on Both Phones)

Read AGENTS.md and memory/ again, then carry on with job 8. The build changes once more: my planning chat fixed both C1 bugs you found (false texts, time-outs) and 13 others. They are on branch claude/1.5-more-fixes.

Save this message as memory/jobs/job10-tonight.md. Then follow memory/jobs/job9-more-fixes-1.5.md on that branch from top to bottom. For tonight, these lines win over it:

1. Both phones stay plugged in all night: the OnePlus as now, the Xiaomi by USB and unlocked. I'm asleep, so don't wait for me. Do the OnePlus first, then start the Xiaomi by yourself.
2. No battery run tonight. Write in STATE.md that it is still to do. It doesn't hold the release back.
3. Keep C1 on. Turn it off only if it fails again on the new build.
4. If a timing test fails while the PC is busy, repeat it with on-phone timings before you call it a fail.
5. If every fix passes on both phones: leave 1.5.0 on both with the switches on, put the phones' settings back, merge to main, push and tag v1.5.0.
6. If a fix fails on a phone: put 1.3.0 back on that phone, leave main alone and finish the other tests.
7. Never change a test to get a pass. Don't touch my other projects.

Push release/1.5.0 with all results, bad ones too. End with at most 8 lines in plain words: what passed, what failed, and which version is on each phone now.
