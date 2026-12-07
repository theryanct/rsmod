#!/usr/bin/env bash
# probe/mem only: every 2 s, "<epoch> <used MB> <top 5 processes as MB:name>" to $1.
out=$1
while true; do
  used=$(free -m | awk '/Mem:/ {print $3}')
  top=$(ps -eo rss=,args= --sort=-rss | head -5 | awk '{
    name = $2
    for (i = 2; i <= NF; i++) if ($i ~ /GradleDaemon|GradleWorkerMain|KotlinCompileDaemon|org\.rsmod|Gradle Test Executor|junit/) { name = $i; break }
    printf "%d:%s ", $1 / 1024, name
  }')
  echo "$(date +%s) $used $top" >> "$out"
  sleep 2
done
