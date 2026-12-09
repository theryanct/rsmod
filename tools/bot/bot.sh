#!/usr/bin/env bash
# The bug-hunting bot (2026-12-06). An in-process game world (BotServerTest / BotSession: the strict
# playthrough scope, every live script, the real map) driven one command at a time over loopback.
#
#   bot.sh start            fetch the bot dist for the LIVE sha (CI artifact "bot-dist-<sha>", no
#                           local gradle), refresh ~/code/rsmod-bot (a detached worktree at that sha +
#                           a copy of .data WITHOUT saves), launch, wait for READY
#   bot.sh mirror           copy the live game.db + -wal + -shm into ~/code/rsmod-bot/mirror (read
#                           only on the live side), integrity-check the copy; then `bot.sh login mirror`
#   bot.sh stop | status | log
#   bot.sh <command...>     anything else is sent to the bot: help, login mirror, quest <name> [set n],
#                           tele x z [lvl], walk x z [lvl], look [r], npc <name> <op> [opts], talk ...,
#                           loc <name> <op>, use <obj> npc|loc <name>, close, give <obj> [n], inv, tick, state
#
# Safety: the bot never binds the game port (43594) and never opens the live save (BotSession refuses
# a mirror path outside ~/code/rsmod-bot). Start refuses below 1.5 GB free RAM or while the build lock
# is held. It exits by itself after 20 idle minutes.
set -u
LIVE=${RSMOD_LIVE:-$HOME/code/rsmod}
BOT=${RSMOD_BOT_HOME:-$HOME/code/rsmod-bot}
PORT=${RSMOD_BOT_PORT:-43700}
REPO=theryanct/rsmod
DIST="$HOME/code/rsmod-bot-dist"

die() { echo "bot: $*" >&2; exit 1; }
send() { # args with spaces are re-quoted so multi-word labels survive
  local line="" a; for a in "$@"; do case "$a" in *" "*) a="\"$a\"";; esac; line="$line${line:+ }$a"; done
  curl -s --max-time 1900 --data-binary "$line" "http://127.0.0.1:$PORT/cmd"
}
running() { curl -s --max-time 3 --data-binary "state" "http://127.0.0.1:$PORT/cmd" >/dev/null 2>&1; }

free_mb() {
  powershell.exe -NoProfile -Command "[int]((Get-CimInstance Win32_OperatingSystem).FreePhysicalMemory/1024)" 2>/dev/null | tr -d '\r'
}

start() {
  running && { echo "bot already running on $PORT"; return 0; }
  [ -d "$HOME/code/rsmod-build.lock" ] && die "build lock held (~/code/rsmod-build.lock): a heavy job is running"
  local free; free=$(free_mb); [ -n "$free" ] && [ "$free" -lt 1536 ] && die "only ${free} MB free (< 1.5 GB)"
  local sha; sha=$(git -C "$LIVE" rev-parse HEAD) || die "no live checkout at $LIVE"
  local dist="${RSMOD_BOT_DIST:-$DIST/$sha}" # RSMOD_BOT_DIST: a local build/bot (testing the bot itself)
  if [ ! -f "$dist/classpath.txt" ]; then
    local run
    run=$(gh run list -R $REPO --workflow bot-dist.yml --commit "$sha" -L 1 --json databaseId,conclusion \
      -q '.[] | select(.conclusion=="success") | .databaseId')
    local artifact="bot-dist-$sha"
    if [ -z "$run" ]; then
      # No dist for the live sha (built before bot-dist.yml existed, or still building): the newest
      # green main dist. Its code may be newer than live; the cache copy stays live's.
      local row; row=$(gh run list -R $REPO --workflow bot-dist.yml --branch main -L 10 --json databaseId,conclusion,headSha         -q '[.[] | select(.conclusion=="success")][0] | "\(.databaseId) \(.headSha)"')
      [ -n "$row" ] || die "no green bot-dist run (gh workflow run bot-dist.yml -R $REPO --ref main)"
      run=${row% *}; artifact="bot-dist-${row#* }"
      echo "bot: WARN no dist for live ${sha:0:9}; using main ${row#* }" | cut -c1-80 >&2
    fi
    rm -rf "$dist"; mkdir -p "$dist"
    gh run download "$run" -R $REPO -n "$artifact" -D "$dist" >/dev/null || die "download failed (run $run)"
  fi
  # Source tree at the live sha (the harness reads content/**.toml spawns from the repo root).
  if [ -d "$BOT/.git" ] || [ -f "$BOT/.git" ]; then
    git -C "$BOT" checkout -q --detach "$sha" || die "cannot move $BOT to $sha"
  else
    git -C "$LIVE" worktree add -q --detach "$BOT" "$sha" || die "cannot create worktree $BOT"
  fi
  # .data copy, never saves/logs (refreshed when the live sha changed).
  if [ "$(cat "$BOT/.data/.bot-sha" 2>/dev/null)" != "$sha" ]; then
    mkdir -p "$BOT/.data"
    for item in cache symbols client.key game.key server.toml; do
      [ -e "$LIVE/.data/$item" ] || continue
      rm -rf "${BOT:?}/.data/$item"; cp -r "$LIVE/.data/$item" "$BOT/.data/$item"
    done
    echo "$sha" > "$BOT/.data/.bot-sha"
  fi
  [ -e "$BOT/.data/saves" ] && die "$BOT/.data/saves exists: refusing (the bot never has saves)"
  # A java @argfile (forward-slash paths: backslashes are escapes in argfiles).
  local mdist line cp=""; mdist=$(cygpath -m "$dist")
  while read -r line; do [ -n "$line" ] && cp="$cp${cp:+;}$mdist/$line"; done < "$dist/classpath.txt"
  {
    echo "-Xmx1g"
    echo "-cp"
    echo "\"$cp;$mdist/junit-console.jar\""
    echo "org.junit.platform.console.ConsoleLauncher"
    echo "execute"
    echo "--select-class=org.rsmod.content.quests.playthrough.BotServerTest"
    echo "--config=junit.jupiter.extensions.autodetection.enabled=true"
    echo "--details=none"
  } > "$BOT/bot.args"
  # Start-Process with PowerShell's own stdio on NUL: a child inherits the launcher's handles, and
  # an inherited pipe kept the caller (bot.sh's caller) waiting until the bot exited.
  local java; java=$(cygpath -w "$(command -v java)")
  RSMOD_BOT=1 RSMOD_BOT_DIR="$(cygpath -m "$BOT")" RSMOD_BOT_PORT=$PORT powershell.exe -NoProfile -Command "\$p = Start-Process -FilePath '$java' -ArgumentList '@$(cygpath -m "$BOT/bot.args")' -WorkingDirectory '$(cygpath -w "$BOT")' -RedirectStandardOutput '$(cygpath -w "$BOT/bot.log")' -RedirectStandardError '$(cygpath -w "$BOT/bot.err")' -WindowStyle Hidden -PassThru; Set-Content -Encoding ascii -Path '$(cygpath -w "$BOT/bot.pid")' -Value \$p.Id" </dev/null >/dev/null 2>&1
  local i
  for i in $(seq 1 120); do
    grep -q "BOT READY" "$BOT/bot.log" 2>/dev/null && break
    grep -qE "BOT STOPPED|tests failed|Exception in thread" "$BOT/bot.log" 2>/dev/null && { tail -30 "$BOT/bot.log"; die "bot failed to start"; }
    sleep 2
  done
  grep -q "BOT READY" "$BOT/bot.log" || { tail -20 "$BOT/bot.log"; die "not ready after 240 s (see $BOT/bot.log)"; }
  # The bot must not own the game port.
  if netstat -ano 2>/dev/null | grep -E ":43594 .*LISTENING" | awk '{print $NF}' | grep -qx "$(winpid)"; then
    stop; die "the bot bound 43594: stopped it"
  fi
  echo "bot READY on 127.0.0.1:$PORT (live ${sha:0:9}); log $BOT/bot.log"
}

winpid() { # the Windows pid of the bot's java (for the port check)
  netstat -ano 2>/dev/null | awk -v p=":$PORT" '$2 ~ p"$" && /LISTENING/ {print $NF; exit}'
}

mirror() {
  local src="$LIVE/.data/saves" dst="$BOT/mirror" try
  [ -f "$src/game.db" ] || die "no live save at $src/game.db"
  mkdir -p "$dst"
  for try in 1 2 3; do
    rm -f "$dst"/game.db*
    # The three files together (a bare game.db copy misses what is still in the WAL).
    for f in game.db game.db-wal game.db-shm; do [ -f "$src/$f" ] && cp "$src/$f" "$dst/$f"; done
    if py -3 -I -c "import sqlite3,sys; c=sqlite3.connect(sys.argv[1]); r=c.execute('PRAGMA integrity_check').fetchone()[0]; c.execute('PRAGMA wal_checkpoint(TRUNCATE)'); c.close(); sys.exit(0 if r=='ok' else 1)" "$(cygpath -w "$dst/game.db")"; then
      echo "mirror copy ok: $dst/game.db (then: bot.sh login mirror)"; return 0
    fi
    sleep 1
  done
  die "mirror copy failed its integrity check 3 times"
}

stop() { # graceful: the bot finishes its command and exits; never touches any other java
  running && send stop
  rm -f "$BOT/bot.pid"; echo stopped
}

case "${1:-help}" in
  start) start ;;
  stop) stop ;;
  mirror) mirror ;;
  status) running && echo "running on $PORT" || echo "not running" ;;
  log) tail -n "${2:-40}" "$BOT/bot.log" ;;
  *) running || die "not running (bot.sh start)"; send "$@" ;;
esac
