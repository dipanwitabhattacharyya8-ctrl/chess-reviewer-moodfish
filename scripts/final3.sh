#!/bin/bash
O=/home/claude/fix/out3; cd /home/claude/fix/final3 || exit 1
echo "start $(date +%T)" > $O/progress.txt
python3 verification/replay/run_replay.py --unit 2>&1 | grep -v JAVA_TOOL | tail -3 > $O/unit.txt
python3 verification/replay/run_replay.py --base HEAD --sets c1,c2c3,all --jobs 2 > $O/switches.raw 2>&1; echo "switches $(date +%T)" >> $O/progress.txt
python3 verification/replay/run_replay.py --sets off --jobs 2 > $O/vs130.raw 2>&1; echo "vs130 $(date +%T)" >> $O/progress.txt
python3 verification/replay/run_replay.py --base cec18a9 --sets off --jobs 2 > $O/vsold15.raw 2>&1; echo "vsold15 $(date +%T)" >> $O/progress.txt
