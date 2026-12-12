#!/usr/bin/env bash
# CI headless boot test: start the server from the installDist output and wait for
# "Bound to ports" (success) or a startup exception / early exit (failure). Run from the repo root
# after `./gradlew install` (cache + rsa) and `./gradlew :server:app:installDist`.
# QUESTCHECK=1: also pass -Drsmod.questcheck=true and wait (QUESTCHECK_TIMEOUT, default 180 s) for the
# checker's one-line summary "questcheck: E errors, W warns" (report-only; never fails the boot yet).
set -u
log=${1:-boot.log}
timeout=${BOOT_TIMEOUT:-600}
mkdir -p .data/logs .data/saves  # the -Xlog:gc file target must exist
# Only when the checker exists in this tree (no 180 s wait before it lands).
git grep -q "rsmod.questcheck" -- api content server 2>/dev/null || QUESTCHECK=0
if [ "${QUESTCHECK:-0}" = 1 ]; then export JAVA_OPTS="${JAVA_OPTS:-} -Drsmod.questcheck=true"; fi
# Lazy Js5Store self-check (eager vs lazy bytes for every group) when the code supports it.
JS5VERIFY=0; git grep -q "rsmod.js5.verify" -- api 2>/dev/null && JS5VERIFY=1
if [ "$JS5VERIFY" = 1 ]; then export JAVA_OPTS="${JAVA_OPTS:-} -Drsmod.js5.verify=true"; fi
# UNBOUNDOPS=1 (C1 op coverage, v8): once booted, ask the server for its ::unboundops dump through
# the control-file path (ServerControlFiles: rsmod-server.cmd in -Drsmod.control.dir) and wait
# (UNBOUNDOPS_TIMEOUT, default 300 s) for .data/logs/unbound-ops-c1.tsv. Read by
# tools/quest-check/op_coverage.py. Not part of S1 (needs a boot).
CONTROL_DIR="$PWD/.data/control"
if [ "${UNBOUNDOPS:-0}" = 1 ]; then
  mkdir -p "$CONTROL_DIR"; rm -f .data/logs/unbound-ops-c1.tsv .data/logs/unbound-ops-squares.tsv
  # C1BootFixture: spawns an unbound and a bound loc in Lumbridge square 12850 (checked below).
  export JAVA_OPTS="${JAVA_OPTS:-} -Drsmod.control.dir=$CONTROL_DIR -Drsmod.c1fixture=true"
fi
# C2DUMP=1 (C2 interface lint, v8 item 12): C2InterfaceDump writes .data/logs/interface-components.tsv
# on the first cycle (checked below, read by tools/quest-check/interface_lint.py). Needs a boot.
if [ "${C2DUMP:-0}" = 1 ]; then
  rm -f .data/logs/interface-components.tsv
  export JAVA_OPTS="${JAVA_OPTS:-} -Drsmod.c2dump=true"
fi
./server/app/build/install/app/bin/app >"$log" 2>&1 &
pid=$!
for ((t = 0; t < timeout; t += 3)); do
  if grep -q 'Bound to ports' "$log"; then
    echo "BOOT OK after ${t}s: $(grep -oE 'Loaded [0-9]+ scripts' "$log" | head -1)"
    if [ "$JS5VERIFY" = 1 ] && ! grep -qE 'js5verify: [0-9]+ groups, 0 mismatches' "$log"; then
      echo "JS5VERIFY FAILED: $(grep -m1 -oE 'js5verify: .*' "$log" || echo 'no summary line (Js5Store not built at boot?)')"
      kill "$pid" 2>/dev/null; exit 1
    fi
    grep -m1 -oE 'js5verify: .*' "$log" || true
    if [ "${QUESTCHECK:-0}" = 1 ]; then
      for ((q = 0; q < ${QUESTCHECK_TIMEOUT:-180}; q += 3)); do
        grep -q 'questcheck:' "$log" && break
        kill -0 "$pid" 2>/dev/null || break
        sleep 3
      done
      grep -m1 -oE 'questcheck: .*' "$log" || echo "questcheck: no summary line (checker not present or timed out)"
      # 8-oplabel: label binds that found no op, i.e. content that silently does nothing. A ratchet:
      # the boot fails when the unallowed count exceeds tools/quest-check/oplabel_max.txt (lower that
      # file as misses are fixed; at 0 any new miss fails). By-design misses: oplabel_allow.tsv.
      grep -oE 'oplabel-miss: .*' "$log" | sort | uniq | head -400 || true
      OPLABEL=$(grep -oE 'oplabel-miss: [0-9]+ unallowed' "$log" | grep -oE '[0-9]+' | head -1)
      OPLABEL_MAX=$(head -1 tools/quest-check/oplabel_max.txt 2>/dev/null | tr -dc '0-9')
      if [ -n "$OPLABEL" ] && [ -n "$OPLABEL_MAX" ] && [ "$OPLABEL" -gt "$OPLABEL_MAX" ]; then
        echo "OPLABEL FAILED: $OPLABEL unallowed op-label misses > $OPLABEL_MAX (tools/quest-check/oplabel_max.txt); new ones:"
        grep -oE 'oplabel-miss: ERROR .*' "$log" | head -40
        kill "$pid" 2>/dev/null; exit 1
      fi
    fi
    if [ "${UNBOUNDOPS:-0}" = 1 ]; then
      # Write then rename: the server polls the file and must never read it half-written.
      printf 'unboundops' >"$CONTROL_DIR/rsmod-server.cmd.tmp" && mv -f "$CONTROL_DIR/rsmod-server.cmd.tmp" "$CONTROL_DIR/rsmod-server.cmd"
      for ((u = 0; u < ${UNBOUNDOPS_TIMEOUT:-300}; u += 3)); do
        grep -q 'unboundops via' "$log" && break
        kill -0 "$pid" 2>/dev/null || break
        sleep 3
      done
      grep -m1 -oE 'unboundops via .*' "$log" || echo "UNBOUNDOPS: no dump (timed out or the server stopped)"
      # Boot-level C1 fixture: the unbound loc (8870 op1) must be listed in its square, the bound one
      # (3195 op1) must not. A missing dump fails here too.
      c1=.data/logs/unbound-ops-c1.tsv
      # Both fixture locs must really be placed, or the "bound not listed" half passes by default.
      if ! grep -q 'c1fixture: spawned unbound=true bound=true' "$log"; then
        echo "C1 FIXTURE FAILED: fixture locs not both spawned ($(grep -m1 -oE 'c1fixture: .*' "$log" || echo 'no c1fixture line'))"
        kill "$pid" 2>/dev/null; exit 1
      fi
      if ! awk -F'\t' '$1=="loc" && $2=="8870" && $4=="op1" && $6=="12850" {f=1} END {exit !f}' "$c1" 2>/dev/null; then
        echo "C1 FIXTURE FAILED: unbound fixture loc 8870 op1 not in $c1 at square 12850"
        kill "$pid" 2>/dev/null; exit 1
      fi
      if awk -F'\t' '$1=="loc" && $2=="3195" && $4=="op1" {f=1} END {exit !f}' "$c1"; then
        echo "C1 FIXTURE FAILED: bound fixture loc 3195 op1 listed in $c1"
        kill "$pid" 2>/dev/null; exit 1
      fi
      echo "C1 FIXTURE OK: both spawned, 8870 op1 listed, 3195 op1 not"
    fi
    if [ "${C2DUMP:-0}" = 1 ]; then
      for ((u = 0; u < ${C2DUMP_TIMEOUT:-120}; u += 3)); do
        grep -q 'c2dump: ' "$log" && break
        kill -0 "$pid" 2>/dev/null || break
        sleep 3
      done
      if ! grep -q 'c2dump: ok ' "$log"; then
        echo "C2 FIXTURE FAILED: no dump ($(grep -m1 -oE 'c2dump: .*' "$log" || echo 'no c2dump line'))"
        kill "$pid" 2>/dev/null; exit 1
      fi
      grep -m1 -oE 'c2dump: .*' "$log"
      # Boot-level C2 fixture: the bound component shows a handler, the unbound one is listed without.
      c2=.data/logs/interface-components.tsv
      if ! awk -F'\t' '$3=="rangingguild_ticketexchange:value" && $8=="1" {f=1} END {exit !f}' "$c2"; then
        echo "C2 FIXTURE FAILED: bound fixture rangingguild_ticketexchange:value not bound in $c2"
        kill "$pid" 2>/dev/null; exit 1
      fi
      if ! awk -F'\t' '$3=="rangingguild_ticketexchange:1" && $6!="" && $8=="0" && $9=="0" {f=1} END {exit !f}' "$c2"; then
        echo "C2 FIXTURE FAILED: unbound fixture rangingguild_ticketexchange:1 not listed unbound in $c2"
        kill "$pid" 2>/dev/null; exit 1
      fi
      echo "C2 FIXTURE OK: rangingguild_ticketexchange:value bound, :1 unbound"
    fi
    kill "$pid" 2>/dev/null; wait "$pid" 2>/dev/null
    # Boot audits that must fail CI (binders that found nothing to bind).
    if grep -q 'BOOTCHECK ERROR' "$log"; then
      echo "BOOT CHECK FAILED:"; grep -m20 'BOOTCHECK ERROR' "$log"
      exit 1
    fi
    exit 0
  fi
  if grep -qE 'Exception in thread|already registered|verifyTypeResolver|could not be resolved' "$log" \
    || ! kill -0 "$pid" 2>/dev/null; then
    echo "BOOT FAILED after ${t}s"
    grep -nE 'Exception|Caused by|already registered|at org\.rsmod\.content' "$log" | head -40
    echo "--- tail ---"; tail -25 "$log"
    kill "$pid" 2>/dev/null
    exit 1
  fi
  sleep 3
done
echo "BOOT TIMEOUT after ${timeout}s"; tail -30 "$log"; kill "$pid" 2>/dev/null; exit 1
