#!/usr/bin/env bash
# Gives a retry of an app shard the state its first attempt had: no settings, no database, no permissions.
#
#   clear-app-data.sh <emulator>
#
# The first attempt can die in the middle of a test, and then nothing puts back what that test had set. A pump screen
# test left its unpaired pump active, and LoopTest, which had passed before, got no profile in the retry (CircleCI 43127,
# 2026-12-16). The tests give themselves the permissions they need, as the shards install the app without any.
set -u

DEV=$1
PKG=info.nightscout.androidaps

# When the whole system of the emulator died, its package manager needs some time to come back. At most 3 minutes:
# an adb that hangs must not hold the step, which CircleCI stops after 10 minutes with no output.
out=
while [ $SECONDS -lt 180 ]; do
  out=$(timeout 20 adb -s "$DEV" shell pm clear $PKG 2>&1)
  case "$out" in *Success*) echo "$DEV: app data cleared for the retry"; exit 0 ;; esac
  sleep 5
done
# No reason to stop: the retry can pass with the old data too, and it says what is wrong when the emulator is dead.
echo "$DEV: the app data could NOT be cleared, the retry starts with the old data: $out"
