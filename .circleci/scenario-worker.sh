#!/usr/bin/env bash
# Runs items of the scenario work list on one emulator until the list is empty.
#
# The scenarios of the pumps and CGMs with an emulator (@ShardD) mostly wait: for a driver timeout, a lost answer, a link that does not come.
# So they are spread over every emulator that has nothing else to do. The list is made once by
# `scenario-worker.sh --make-list <emulator>`, and each emulator then takes the next item under a lock. An item is
# one part of one scenario class (the runner's own numShards/shardIndex), or the two app restart runs of a class,
# which need the same emulator one after the other.
#
#   scenario-worker.sh --make-list <emulator>   list the classes and write the work list
#   scenario-worker.sh <emulator>               take items until the list is empty
#
# Each item writes its result to $Q/rc/<item> (0 passed, 1 failed) and one line to $Q/summary. The Collect step
# waits until there is a result for every item. A new scenario class needs no change here.
#
# An emulator whose system dies takes no more items, and the item it ran goes back to the list for another one.
# So an emulator with an empty list waits while items still run elsewhere.
set -u

Q=/tmp/scenarios
PKG=info.nightscout.androidaps
RUNNER=$PKG.test/app.aaps.runners.AapsTestRunner
# Parts per scenario class. More parts, more emulators can share one class.
PARTS=${SCENARIO_PARTS:-2}

# About how long one part of a class takes, in seconds, measured on CircleCI 42440 (2026-11-11), to put the long parts
# first. A class not listed counts as the longest, so a new one never comes last; add it here once it has run.
part_seconds() {
  case "${1##*.}" in
    # Measured on CircleCI 42484 (2026-12-14): 1476 and 1526 s, and 1131 and 1201 s. Each class got two scenarios more
    # after that run.
    O5ScenarioTest) echo 1500 ;;
    DashScenarioTest) echo 1165 ;;
    # Measured on CircleCI 43405 (2026-12-27): 1541 and 726 s.
    Libre2ScenarioTest) echo 1130 ;;
    # Measured on CircleCI 42463 (2026-11-12): 709 and 584 s.
    DiaconnScenarioTest) echo 650 ;;
    # Measured on CircleCI 43097 (2026-12-15): 795 and 771 s.
    DexcomG7ScenarioTest) echo 780 ;;
    # Measured on CircleCI 43577 (2027-01-01): 605 and 426 s.
    MedtrumScenarioTest) echo 515 ;;
    EquilScenarioTest) echo 470 ;;
    DanaRv2ScenarioTest) echo 445 ;;
    DanaRScenarioTest) echo 410 ;;
    CarelevoScenarioTest) echo 360 ;;
    DanaRKoreanScenarioTest) echo 295 ;;
    DanaRSScenarioTest) echo 240 ;;
    *) echo 999 ;;
  esac
}

if [ "${1:-}" = "--make-list" ]; then
  DEV=$2
  rm -rf "$Q"; mkdir -p "$Q/rc"
  # `-e log true` lists the tests without running them. A loaded emulator once gave no list, and with its answer thrown
  # away nobody could see why (CircleCI 43118, 2026-12-15): the answer is printed and the list is asked for again. Code -1
  # is the runner's "all done": without it the list can be cut, and the classes missing in it would not run at all.
  CLASSES=
  for try in 1 2 3; do
    adb -s "$DEV" shell am instrument -w -r -e log true -e annotation app.aaps.testcategories.ShardD $RUNNER > "$Q/listed" 2>&1
    tr -d '\r' < "$Q/listed" > "$Q/listed.txt"
    if grep -q '^INSTRUMENTATION_CODE: -1' "$Q/listed.txt"; then
      CLASSES=$(sed -n 's/^INSTRUMENTATION_STATUS: class=//p' "$Q/listed.txt" | sort -u)
      [ -n "$CLASSES" ] && break
    fi
    echo "$DEV: no complete list of the scenario classes, try $try. It answered:"
    tail -n 30 "$Q/listed.txt"
    sleep 15
  done
  [ -n "$CLASSES" ] || { echo "no scenario classes listed"; exit 1; }
  : > "$Q/list"
  # The long items first, so the short ones fill the gaps at the end. The classes come sorted by name, and the slowest
  # (Equil) was taken last: one emulator ran 4 minutes after the others were done (CircleCI 42428).
  for c in $CLASSES; do
    for p in $(seq 0 $((PARTS - 1))); do echo "$(part_seconds "$c") run $c $p"; done
  done | sort -s -k1,1nr | cut -d' ' -f2- >> "$Q/list"
  for c in $CLASSES; do echo "restart $c" >> "$Q/list"; done
  wc -l < "$Q/list" | tr -d ' ' > "$Q/count"
  echo "scenario work list, $(cat "$Q/count") items:"
  cat "$Q/list"
  exit 0
fi

DEV=$1
COVDIR=app/build/outputs/code_coverage/fullDebugAndroidTest/connected; mkdir -p "$COVDIR"
adb -s "$DEV" logcat -G 16M || true

# The next item, taken off the list under the lock. Empty when the list is done.
take() {
  (
    flock 9
    head -n 1 "$Q/list"
    sed -i '1d' "$Q/list"
  ) 9> "$Q/lock"
}

# Puts [item] back at the head of the list, for another emulator.
give_back() {
  (
    flock 9
    { echo "$1"; cat "$Q/list"; } > "$Q/list.new"
    mv "$Q/list.new" "$Q/list"
  ) 9> "$Q/lock"
}

# The emulator answers: its system is booted and its package manager runs. An emulator whose system has died answers
# "Can't connect to activity manager" to every command. In CircleCI 42439 one died in a test, then took the 11 items
# left and failed each in 1 s, while the other emulators had nothing to do.
alive() {
  [ "$(timeout 20 adb -s "$DEV" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] &&
    timeout 20 adb -s "$DEV" shell pm path android > /dev/null 2>&1
}

# Waits until the box is calm before a retry, as the app shards do: a retry into the same load spike crashed again.
settle() {
  nc=$(nproc 2>/dev/null || echo 8)
  for _ in $(seq 1 30); do
    la=$(cut -d' ' -f1 /proc/loadavg | cut -d. -f1)
    [ "${la:-99}" -lt "$((nc / 2))" ] && break
    # A line now and then: CircleCI stops a step after 10 minutes with no output.
    echo "$DEV: waiting for the load ($la) to drop before a retry"
    sleep 10
  done
}

# Runs the command after [out] and [label] with its output in [out], and prints a line each minute while it runs.
# CircleCI stops a step after 10 minutes with no output, and one part of a scenario class can take longer: a Diaconn
# part took 709 s in CircleCI 42463, and in 42477 the step of emulator-5554 was stopped in the middle of one.
run_with_heartbeat() {
  local out=$1 label=$2 pid secs=0
  shift 2
  "$@" > "$out" 2>&1 &
  pid=$!
  while kill -0 "$pid" 2>/dev/null; do
    sleep 5
    secs=$((secs + 5))
    [ $((secs % 60)) = 0 ] && echo "$DEV: $label still runs after $secs s"
  done
  wait "$pid" || true
}

# What the driver, the queue and the database did during each failed test of [out], from the logcat of this emulator.
# A scenario failure names only the check that failed; these lines say why.
dump_failed_tests() {
  local out=$1
  for t in $(sed -n 's/^[0-9]*) \([A-Za-z0-9_]*\)(.*/\1/p' "$out" | sort -u); do
    echo "--- what happened in $t ---"
    # Without the radio chatter of each packet (Dana logs four lines a packet), which pushed the command itself out.
    # Only BLEComm's: the history records the driver reads are logged from a processMessage too, and they are the cause.
    # The history packets stay: their order says whether a record came after the "done" and was lost.
    # Of the errors only those of AAPS, with their stack traces: its log tags are all capitals, as "E/CORE    ( 1234): ...".
    adb -s "$DEV" logcat -d -v time \
      | sed -n "/TestRunner.*started: $t(/,/TestRunner.*finished: $t(/p" \
      | grep -E "PUMP|BGSOURCE|DEXCOM_G7|LIBRE2|DATABASE|TestRunner|AndroidRuntime| E/[A-Z][A-Z0-9_]+ *\(" \
      | sed -E -e "/(>>>>>|<<<<<) [A-Z_]*HISTORY/b" \
        -e "/BLEComm.processMessage|no wait needed|notifyAll|handleMessage done|writeCharacteristic|onCharacteristic|>>>>> |<<<<< /d" \
      | tail -n 400 || true
  done
}

# One part of a scenario class, with the retry and coverage rules of the app shards. 2 when the emulator is lost.
run_part() {
  local cls=$1 part=$2 id=$3 rc=1
  for attempt in 1 2 3; do
    [ "$attempt" -gt 1 ] && settle
    adb -s "$DEV" logcat -c || true
    run_with_heartbeat "$Q/out-$id-$attempt.txt" "$id attempt $attempt" \
      adb -s "$DEV" shell am instrument -w -r -e class "$cls" -e numShards "$PARTS" -e shardIndex "$part" \
      -e coverage true -e coverageFile /data/data/$PKG/cov-$id.ec $RUNNER
    tail -n 120 "$Q/out-$id-$attempt.txt"
    alive || return 2
    echo "--- $id attempt $attempt on $DEV: retries and failure dumps from logcat ---"
    adb -s "$DEV" logcat -d -v time | grep -E "RetryRule: |E2E_" || true
    adb -s "$DEV" exec-out run-as $PKG cat cov-$id.ec > "$COVDIR/cov-$id.ec" 2>/dev/null || true
    sz=$(wc -c < "$COVDIR/cov-$id.ec" 2>/dev/null || echo 0)
    echo "$id attempt $attempt coverage: ${sz:-0} bytes"
    if grep -qE "Process crashed|INSTRUMENTATION_FAILED" "$Q/out-$id-$attempt.txt" || [ "${sz:-0}" -lt 50000 ]; then
      echo "$id attempt $attempt: process crash or missing coverage - retry with a fresh process"
      echo "--- $id attempt $attempt: what crashed ---"
      adb -s "$DEV" logcat -d -v time | grep -E -A 40 "FATAL EXCEPTION|ANR in " | head -n 120 || true
      continue
    fi
    if grep -qE "FAILURES!!!" "$Q/out-$id-$attempt.txt"; then
      rc=1
      dump_failed_tests "$Q/out-$id-$attempt.txt"
    else
      rc=0
    fi
    break
  done
  return $rc
}

# The app restart of a class, its one test with @AppRestart: run 1 ends with its process, run 2 is a new one on the same
# emulator.
# See .claude/skills/pump-emulator-scenarios/SKILL.md. The restart runs collect no coverage. 2 when the emulator is lost.
run_restart() {
  local cls=$1 id=$2
  for part in 1 2; do
    adb -s "$DEV" logcat -c || true
    run_with_heartbeat "$Q/out-$id-$part.txt" "$id run $part" \
      adb -s "$DEV" shell am instrument -w -r -e killRestart $part -e class "$cls" \
      -e annotation app.aaps.testcategories.AppRestart $RUNNER
    echo "--- $cls app restart, run $part on $DEV ---"
    tail -n 40 "$Q/out-$id-$part.txt"
    alive || return 2
    if ! grep -q "^OK (1 test)" "$Q/out-$id-$part.txt"; then
      echo "app restart run $part of $cls FAILED"
      adb -s "$DEV" logcat -d -v time | grep -E "RetryRule: |E2E_|PUMPCOMM|PUMPQUEUE|BGSOURCE" | tail -n 120 || true
      return 1
    fi
  done
  return 0
}

# The items that run now, one file per emulator: an item a lost emulator gives back must still find one to run it.
mkdir -p "$Q/busy"
while :; do
  if ! alive; then
    echo "$DEV: the emulator does not answer, it takes no more items"
    break
  fi
  item=$(take)
  if [ -z "$item" ]; then
    [ -n "$(ls "$Q/busy" 2>/dev/null)" ] || break
    echo "$DEV: the list is empty, waiting while items run on other emulators (one could come back)"
    sleep 15
    continue
  fi
  echo "$item" > "$Q/busy/$DEV"
  set -- $item
  kind=$1; cls=$2; part=${3:-}
  id=$(echo "${cls##*.}-$kind${part:+-$part}" | tr -c 'A-Za-z0-9\n-' '_')
  echo "=== $DEV takes $item ==="
  start=$(date +%s)
  if [ "$kind" = run ]; then run_part "$cls" "$part" "$id"; else run_restart "$cls" "$id"; fi
  rc=$?
  if [ $rc = 2 ]; then
    # Back on the list before this emulator stops counting as busy, so the others still wait for it.
    give_back "$item"
    rm -f "$Q/busy/$DEV"
    echo "$id on $DEV: the emulator is lost after $(( $(date +%s) - start )) s, the item goes back to the list" | tee -a "$Q/summary"
    break
  fi
  rm -f "$Q/busy/$DEV"
  echo $rc > "$Q/rc/$id"
  echo "$id on $DEV: rc=$rc in $(( $(date +%s) - start )) s" | tee -a "$Q/summary"
done
echo "$DEV: scenario work list done"
