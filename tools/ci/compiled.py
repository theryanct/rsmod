#!/usr/bin/env python3
"""The classes a whole-suite run compiles once, for its six parts (2026-12-20; each part compiled the same 150 modules again).
base.yml's unit job compiles them anyway, while the server starts next to it; it hands on what it added to Gradle's build cache.
A part that finds them there takes them; one that doesn't compiles as before. Gradle itself decides by the hash of every input
whether an entry fits, so a wrong one can't be used.

  compiled.py before <list> [cache]        remember which entries are there
  compiled.py pack <list> <out> [cache]    copy the Kotlin compiler's new entries to <out>, and nothing else

Only results of compile...Kotlin tasks, by the entry's own record: the artifact is public, and these hold our code and no game data.
"""
import os
import re
import shutil
import sys
import tarfile

CACHE = os.path.join(os.path.expanduser("~"), ".gradle", "caches", "build-cache-1")
ENTRY = re.compile(r"^[0-9a-f]{32}$")
TASK = re.compile(r"^identity=((?:\\?:[\w.-]+)*\\?:compile\w*Kotlin)\s*$", re.M)


def entries(cache):
    return {x for x in os.listdir(cache) if ENTRY.match(x)} if os.path.isdir(cache) else set()


def compiled_by(path):
    """The Kotlin compile task an entry is the result of, or None for anything else, unreadable ones too."""
    try:
        with tarfile.open(path, "r:gz") as t:
            first = t.next()  # Gradle writes METADATA first
            if first is None or first.name != "METADATA" or not first.isfile():
                return None
            m = TASK.search(t.extractfile(first).read().decode("utf-8", "replace"))
    except (OSError, EOFError, tarfile.TarError):
        return None
    return m.group(1).replace("\\", "") if m else None


def pack(before, out, cache):
    """-> (the tasks whose results were copied, how many other new entries stayed)."""
    os.makedirs(out, exist_ok=True)
    tasks, others = [], 0
    for name in sorted(entries(cache) - before):
        task = compiled_by(os.path.join(cache, name))
        if task:
            shutil.copyfile(os.path.join(cache, name), os.path.join(out, name))
            tasks.append(task)
        else:
            others += 1
    return tasks, others


def main(argv):
    if argv[:1] == ["before"] and len(argv) in (2, 3):
        got = entries(argv[2] if len(argv) == 3 else CACHE)
        os.makedirs(os.path.dirname(argv[1]) or ".", exist_ok=True)
        with open(argv[1], "w", encoding="utf-8", newline="\n") as f:
            f.writelines(x + "\n" for x in sorted(got))
        print(f"COMPILED {len(got)} entries before")
        return 0
    if argv[:1] == ["pack"] and len(argv) in (3, 4):
        with open(argv[1], encoding="utf-8") as f:
            before = {x.strip() for x in f if x.strip()}
        tasks, others = pack(before, argv[2], argv[3] if len(argv) == 4 else CACHE)
        size = sum(os.path.getsize(os.path.join(argv[2], x)) for x in os.listdir(argv[2]))
        print(f"COMPILED {len(tasks)} compile results handed on, {size / 1e6:.0f} MB; {others} other new entries stay here")
        # The step's output `handed` (base.yml unit -> the six parts): 0 = nothing was uploaded, so a part does not try
        # to download it (an error marker for nothing); any other value, or none at all, and the part downloads.
        if os.environ.get("GITHUB_OUTPUT"):
            with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as f:
                f.write(f"handed={len(tasks)}\n")
        return 0
    print(__doc__)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
