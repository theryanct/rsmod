#!/usr/bin/env python3
"""The independent SHIP as a commit status (release-events design, item 2), so a workflow can read it.

    python -I tools/ci/ship_status.py write <sha>   on the laptop, after record_ship.py: posts "ship/independent" on the sha
    python3 -I tools/ci/ship_status.py read <sha>   anywhere: exit 0 only for a trusted SHIP status on exactly that sha

write  reads the SHIP record record_ship.py wrote (~/.claude/checks/theryanct_rsmod/<sha>.json) and posts the status
       only when the record is a SHIP whose text still hashes to its recorded sha256 and whose header names this very sha.
       The description carries the scope and the text's hash: "SHIP full sha256 <12>" or "SHIP delta <base 9> sha256 <12>".
read   trusts the status only when the NEWEST "ship/independent" status on the sha was created by the repository's owner
       (read from the API, a User, never a bot), is success, and its description has that form. A newer status from
       anyone else, or a newer failure, wins: nothing is trusted (fails closed).
Its cases: python3 -I tools/ci/ship_status_test.py (a fake gh).
"""
import hashlib
import json
import os
import re
import subprocess
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import bundle_check  # noqa: E402  (the SHIP header: one parser for every reader)

REPO = "theryanct/rsmod"
CONTEXT = "ship/independent"
DESC_RX = re.compile(r"^SHIP (full|delta [0-9a-f]{9}) sha256 [0-9a-f]{12}$")
RECORDS = os.path.join(os.path.expanduser("~"), ".claude", "checks", "theryanct_rsmod")


class GhError(Exception):
    pass


def status_body(record, sha):
    """(payload, None) for a record that may be posted on `sha`, else (None, why)."""
    if not re.fullmatch(r"[0-9a-f]{40}", sha or ""):
        return None, "not a full sha"
    review = (record or {}).get("review") or {}
    if review.get("verdict") != "SHIP":
        return None, f"the record's verdict is {review.get('verdict')!r}, not SHIP"
    text = review.get("ship_text")
    if not isinstance(text, str) or not text.strip():
        return None, "the record has no SHIP text"
    digest = hashlib.sha256(text.encode("utf-8")).hexdigest()
    if digest != review.get("ship_sha256"):
        return None, "the SHIP text no longer matches its recorded sha256"
    head, why = bundle_check.ship_header(text)
    if not head:
        return None, why
    if head["sha"] != sha:
        return None, f"the SHIP header names {head['sha'][:9]}, not {sha[:9]}"
    scope = "full" if head["scope"] == "full" else f"delta {head['base'][:9]}"
    return {"state": "success", "context": CONTEXT, "description": f"SHIP {scope} sha256 {digest[:12]}"}, None


def judge(statuses, owner):
    """(ok, why) over the sha's statuses as the API lists them (newest first)."""
    mine = [s for s in statuses or [] if s.get("context") == CONTEXT]
    if not mine:
        return False, f"no {CONTEXT} status"
    mine.sort(key=lambda s: (s.get("created_at") or "", s.get("id") or 0), reverse=True)
    s = mine[0]
    who = s.get("creator") or {}
    if not owner or who.get("login") != owner or who.get("type") != "User":
        return False, f"the newest {CONTEXT} status is from {who.get('login')!r} ({who.get('type')}), not the owner {owner!r}"
    if s.get("state") != "success":
        return False, f"the newest {CONTEXT} status is {s.get('state')}"
    if not DESC_RX.match(s.get("description") or ""):
        return False, f"the status text {s.get('description')!r} is not 'SHIP <scope> sha256 <12>'"
    return True, f"trusted: {s['description']} by {owner}"


class Gh:
    def __init__(self, repo=REPO):
        self.repo = repo

    def _api(self, *args):
        p = subprocess.run(["gh", "api", *args], capture_output=True, text=True)
        if p.returncode:
            raise GhError((p.stderr or p.stdout).strip()[:300])
        return json.loads(p.stdout or "null")

    def owner(self):
        return self._api(f"repos/{self.repo}")["owner"]["login"]

    def statuses(self, sha):
        return [s for page in self._api("--paginate", "--slurp", f"repos/{self.repo}/commits/{sha}/statuses?per_page=100")
                for s in page]

    def post(self, sha, body):
        return self._api("-X", "POST", f"repos/{self.repo}/statuses/{sha}",
                         *[x for k, v in body.items() for x in ("-f", f"{k}={v}")])


def load_record(sha, root=RECORDS):
    try:
        with open(os.path.join(root, sha + ".json"), encoding="utf-8") as f:
            return json.load(f)
    except (OSError, ValueError):
        return None


def write(sha, gh, record):
    body, why = status_body(record, sha)
    if not body:
        print(f"SHIP-STATUS not written: {why}")
        return 2
    try:
        gh.post(sha, body)
        statuses = gh.statuses(sha)
        ok, why = judge(statuses, gh.owner())
    except (GhError, ValueError, KeyError) as e:
        print(f"SHIP-STATUS red: {e}")
        return 1
    print(f"SHIP-STATUS {'written' if ok else 'red, read back'}: {why}")  # the read back is the proof, not the POST
    return 0 if ok else 1


def read(sha, gh):
    try:
        ok, why = judge(gh.statuses(sha), gh.owner())
    except (GhError, ValueError, KeyError) as e:
        ok, why = False, f"could not read: {e}"
    print(f"SHIP-STATUS {'ok' if ok else 'red'} {sha[:9]}: {why}")
    return 0 if ok else 1


def main(argv, gh=None, records=RECORDS):
    if len(argv) != 2 or argv[0] not in ("write", "read") or not re.fullmatch(r"[0-9a-f]{40}", argv[1]):
        print(__doc__)
        return 2
    gh = gh or Gh()
    if argv[0] == "write":
        return write(argv[1], gh, load_record(argv[1], records))
    return read(argv[1], gh)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
