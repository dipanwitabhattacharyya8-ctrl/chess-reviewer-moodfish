# Job 8 — Release 1.5.0

New session on my PC (Bazzite). Read AGENTS.md and memory/ first. Make app 1.5.0, the last version. It has both the battery work and the bug fixes, so there's no separate 1.4. Save this message as memory/jobs/job8-release-1.5.0.md first. If an earlier session already started this job (a local release/1.5.0 branch, a job8 file or results), continue from there.

Other projects run on this PC (kolkata-sim, moodfish-human). Don't touch their files or processes.

BUILD
1. Make branch release/1.5.0 from duet/1.5-fixes and merge main into it. If STATE.md or DECISIONS.md conflict, keep both sides' notes.
2. Set versionCode 7 and versionName 1.5.0. Change nothing else in the app.
3. Do step 0 of memory/jobs/job7-fixes-1.5.md, with 1.3.0's engine files unchanged.

TEST
Follow memory/jobs/job7-fixes-1.5.md and memory/jobs/job6-battery-1.4.md, except:
4. Do everything on the OnePlus first. Then tell me, and I'll plug in the Xiaomi at bedtime.
5. Keep all four battery switches on for every test, instead of one at a time. Turn them off only where a step compares on with off. If a test fails, repeat it with them off. If it then passes, find the switch at fault and leave that one off.
6. Play the recordings back against this branch (--base HEAD), not 1.3.0, because the fixes change some things on purpose.
7. Battery run: only "--switch all", and only on the OnePlus. Ask me to unplug it, and run only while it's unplugged with the battery between 40% and 90%. The script turns the switches off at the end, so turn them back on. If the battery falls below 30%, pause and ask me to plug it in.
8. If a timing check fails while the PC is busy, re-check it with timings taken on the phone before calling it a failure. Never change a test to get a pass.

FINISH
9. Push release/1.5.0 whenever you have results, even bad ones.
10. If every fix passes on both phones: leave 1.5.0 on both with the switches that passed, put the phones' settings back, merge to main, push and tag v1.5.0. A battery switch that failed just stays off. Write in STATE.md how to turn the switches on again after a clean install. Tell me in plain words how much battery it saves, then stop.
11. If a fix fails, don't touch main. Put 1.3.0 back on that phone, finish the other tests, and tell me in plain words what failed.

---

Follow-up note (2026-12-25):
You may be running outside the moodfish distrobox container. Check, and if so, run every build, Python and adb command through "distrobox enter moodfish -- ..." so the tools and signing key from STATE.md are used. If the app's sandbox blocks adb, distrobox or the phones, tell me which setting you need instead of working around it.
