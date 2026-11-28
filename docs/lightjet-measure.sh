#!/bin/zsh
# Measures LightJet startup time, idle CPU and idle memory.
# The method and the meaning of each column are in docs/lightjet-measurements.md.
#
# Usage: docs/lightjet-measure.sh <runs> <out-dir>
#   LIGHTJET_APP picks the app (default /Applications/LightJet.app; "/Applications/LightJet Dev.app" for Dev).
#   Run 1 is the warm-up run. Leave it out of the median.
#   To change the max heap, write a user vmoptions file before running (see the doc).
set -u
RUNS=${1:-6}
OUT=${2:-.}
APP=${LIGHTJET_APP:-/Applications/LightJet.app}
PROJ=${LIGHTJET_PROJECT:-$HOME/IdeaProjects/yometeku}
if [[ $APP == *"LightJet Dev.app" ]]; then SELECTOR=LightJetDev2026.2; else SELECTOR=IdeaIC2026.2; fi
LOG=$HOME/Library/Logs/JetBrains/$SELECTOR/idea.log
JCMD=$APP/Contents/jbr/Contents/Home/bin/jcmd
SETTLE=${LIGHTJET_SETTLE:-60}  # seconds to wait after the startup notification
SAMPLE=${LIGHTJET_SAMPLE:-60}  # seconds of idle CPU sampling (quick check: LIGHTJET_SETTLE=10 LIGHTJET_SAMPLE=5)
TIMEOUT=180   # seconds to wait for the startup notification
mkdir -p "$OUT"
RES=$OUT/results.tsv
print "run\tstartup_s\tjvm_to_project_open_s\tmax_heap_mb\tfootprint_mb\trss_mb\theap_used_mb\theap_committed_mb\tidle_cpu_pct" > "$RES"

ms_now() { python3 -I -c 'import time;print(int(time.time()*1000))'; }
idea_pid() { pgrep -f "$APP/Contents/MacOS/idea" | head -1; }
# CPU time of the process in centiseconds (ps prints [hh:]mm:ss.cc)
# idea.log rolls over to idea.1.log at about 10 MB, also in the middle of a run.
# log_since prints the log from the line where the run started, across a roll-over.
log_inode() { stat -f %i "$LOG" 2>/dev/null || echo 0; }
log_since() {
  if [[ $(log_inode) == $start_inode ]]; then
    tail -n +$start_line "$LOG" 2>/dev/null
  else
    tail -n +$start_line "${LOG%.log}.1.log" 2>/dev/null; cat "$LOG" 2>/dev/null
  fi
}
cpu_cs() { ps -o time= -p $1 | awk -F'[:.]' '{ if (NF==4) print ($1*3600+$2*60+$3)*100+$4; else print ($1*60+$2)*100+$3 }'; }

if [[ -n $(idea_pid) ]]; then print "LightJet is already running; quit it first"; exit 1; fi

for r in $(seq 1 $RUNS); do
  print "== run $r"
  start_line=$(( $([[ -f $LOG ]] && wc -l < "$LOG" || echo 0) + 1 ))
  start_inode=$(log_inode)
  open -na "$APP" --args "$PROJ"

  timer_line=""
  for i in $(seq 1 $((TIMEOUT*2))); do
    timer_line=$(log_since | grep -m1 "LightJet startup time:")
    [[ -n $timer_line ]] && break
    /bin/sleep 0.5
  done
  if [[ -z $timer_line ]]; then print "no startup notification within ${TIMEOUT}s"; exit 1; fi
  pid=$(idea_pid)
  chunk=$(log_since)
  startup=$(print -r -- "$timer_line" | sed -E 's/.*LightJet startup time: ([0-9.]+)s.*/\1/')
  proj_line=$(print -r -- "$chunk" | grep -m1 "was added to the list of open projects")
  proj_ms=$(print -r -- "$proj_line" | sed -E 's/^[^[]*\[ *([0-9]+)\].*/\1/')
  proj_s=$(python3 -I -c "print(f'{$proj_ms/1000:.3f}')")
  maxheap=$("$JCMD" $pid VM.flags 2>/dev/null | grep -oE '[^a-zA-Z]MaxHeapSize=[0-9]+' | head -1 | grep -oE '[0-9]+')
  maxheap_mb=$(( ${maxheap:-0} / 1048576 ))
  print "pid=$pid startup=${startup}s project_open=${proj_s}s max_heap=${maxheap_mb}MB"

  /bin/sleep $SETTLE
  c1=$(cpu_cs $pid); w1=$(ms_now)
  /bin/sleep $SAMPLE
  c2=$(cpu_cs $pid); w2=$(ms_now)
  cpu=$(python3 -I -c "print(round(($c2-$c1)*10/($w2-$w1)*100,2))")
  fp=$(footprint -p $pid 2>/dev/null | awk '/phys_footprint:/ {print $2, $3; exit}')
  fp_mb=$(print -r -- "$fp" | awk '{ v=$1; if ($2 ~ /GB/) v*=1024; else if ($2 ~ /KB/) v/=1024; printf "%.0f", v }')
  rss=$(ps -o rss= -p $pid | awk '{printf "%.0f", $1/1024}')
  heap=$("$JCMD" $pid GC.heap_info 2>/dev/null | head -3)
  print -r -- "$heap" > "$OUT/heap-run$r.txt"
  used=$(print -r -- "$heap" | grep -oE 'used [0-9]+K' | head -1 | grep -oE '[0-9]+')
  comm=$(print -r -- "$heap" | grep -oE 'committed [0-9]+K' | head -1 | grep -oE '[0-9]+')
  print "$r\t$startup\t$proj_s\t$maxheap_mb\t$fp_mb\t$rss\t$((${used:-0}/1024))\t$((${comm:-0}/1024))\t$cpu" >> "$RES"
  log_since > "$OUT/idea-run$r.log"

  osascript -e 'tell application "LightJet" to quit' >/dev/null 2>&1
  for i in $(seq 1 60); do [[ -z $(idea_pid) ]] && break; /bin/sleep 1; done
  [[ -n $(idea_pid) ]] && { print "force kill"; kill $(idea_pid); /bin/sleep 5; }
  /bin/sleep 5
done

print "== done"
column -t -s $'\t' "$RES"
python3 -I - "$RES" <<'EOF'
import csv, statistics, sys
rows = list(csv.DictReader(open(sys.argv[1]), delimiter='\t'))[1:]  # skip warm-up
if rows:
  print('median of runs 2-%d:' % (len(rows) + 1))
  for k in rows[0]:
    if k != 'run':
      print(f'  {k}: {statistics.median(float(r[k]) for r in rows)}')
EOF
