#!/bin/bash
O=/home/claude/fix/out2; W=/home/claude/fix/final; cd $W
f() { grep -v JAVA_TOOL; }
git fetch -q /home/claude/chess-reviewer-moodfish '+refs/remotes/origin/*:refs/remotes/up/*'
python3 verification/replay/run_replay.py --base HEAD --sets c1,c2c3,all --jobs 2 > $O/switches.raw 2>&1; f < $O/switches.raw > $O/switches.txt; echo "switches $(date +%T)" >> $O/progress.txt
python3 verification/replay/run_replay.py --sets off --jobs 2 > $O/vs130.raw 2>&1; f < $O/vs130.raw > $O/vs130.txt; echo "vs130 $(date +%T)" >> $O/progress.txt
python3 verification/replay/run_replay.py --base cec18a9 --sets off --jobs 2 > $O/vsold15.raw 2>&1; f < $O/vsold15.raw > $O/vsold15.txt; echo "vsold15 $(date +%T)" >> $O/progress.txt
