#!/bin/bash
O=/home/claude/fix/out; R=/home/claude/fix/repo
f() { grep -v JAVA_TOOL; }
for c in 18a3c07 ebfa413 aee753a; do
  rm -rf /home/claude/fix/at_$c; git clone -q $R /home/claude/fix/at_$c; cd /home/claude/fix/at_$c; git checkout -q $c
  echo "== commit $c: $(timeout 500 python3 verification/replay/run_replay.py --what fixes 2>&1 | f | grep -E 'BAD$|<-- BAD|^PASS|^FAIL' | cut -c1-200 | tr '\n' ' ')" >> $O/commits.txt
  rm -rf /home/claude/fix/at_$c
done
cd $R
timeout 3000 python3 verification/replay/run_replay.py --base cec18a9 --sets off,all 2>&1 | f > $O/old_vs_new.txt; echo "done old_vs_new $(date +%T)" >> $O/commits.txt
timeout 4000 python3 verification/replay/run_replay.py --base HEAD 2>&1 | f > $O/switches.txt; echo "done switches $(date +%T)" >> $O/commits.txt
