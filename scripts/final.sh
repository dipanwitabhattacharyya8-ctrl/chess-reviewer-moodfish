#!/bin/bash
O=/home/claude/fix/out2; mkdir -p $O; rm -f $O/*; W=/home/claude/fix/final; rm -rf $W; git clone -q /home/claude/fix/dev $W; cd $W; git rev-parse --short HEAD > $O/head.txt
f() { grep -v JAVA_TOOL; }
python3 verification/replay/run_replay.py --unit 2>&1 | f | tail -3 > $O/unit.txt
python3 verification/replay/run_replay.py --what fixes --jobs 2 2>&1 | f > $O/fixes.txt; echo "fixes $(date +%T)" >> $O/progress.txt
python3 verification/replay/run_replay.py --base HEAD --jobs 2 2>&1 | f > $O/switches.txt; echo "switches $(date +%T)" >> $O/progress.txt
python3 verification/replay/run_replay.py --sets off,all --jobs 2 2>&1 | f > $O/vs130.txt; echo "vs130 $(date +%T)" >> $O/progress.txt
git fetch -q /home/claude/chess-reviewer-moodfish '+refs/remotes/origin/*:refs/remotes/up/*'
python3 verification/replay/run_replay.py --base cec18a9 --sets off --jobs 2 2>&1 | f > $O/vsold15.txt; echo "vsold15 $(date +%T)" >> $O/progress.txt
