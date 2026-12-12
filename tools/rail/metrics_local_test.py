#!/usr/bin/env python3
"""Fixtures for tools/rail/metrics_local.py. Made-up ledger rows only (the real ledger stays off the repo).
Prints METRICS-LOCAL-FIXTURES cases=N ok=M; exit 1 if any case fails."""
import os
import sys
from datetime import date, datetime, timedelta, timezone

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import metrics_local as ml  # noqa: E402

NOW = datetime(2026, 12, 12, 12, 0, tzinfo=timezone.utc)


def row(i, date, cluster="X widget", status="open", **kw):
    return dict({"id": f"ESC-{i}", "date": date, "status": status, "cluster": cluster}, **kw)


def case_audit_flag():
    """must-fail: 3 in one cluster within 7 days is AUDIT; 2, or 3 spread past the window, is not."""
    rows = [row(1, "12-10"), row(2, "12-11"), row(3, "12-12"),
            row(4, "12-11", "Y gadget"), row(5, "12-12", "Y gadget"), row(6, "12-01", "Y gadget")]
    e = ml.escapes(rows, NOW)
    return e["audit"] == ["X widget"] and e["recent"] == {"X widget": 3, "Y gadget": 2}


def case_rolling_window():
    """Rolling 7 days, not calendar weeks: on 12-12 the window is 12-06..12-12 (7 day-dated days)."""
    rows = [row(1, "12-06"), row(2, "12-05"), row(3, "2026-12-12"), row(4, "12-13")]
    e = ml.escapes(rows, NOW)
    return sum(e["recent"].values()) == 2


def case_undated_counted():
    rows = [row(1, ""), row(2, "  "), row(3, "garbage"), row(4, "12-12"), {"id": "", "date": "12-12"}]
    e = ml.escapes(rows, NOW)
    return e["undated"] == 3 and e["total"] == 4 and sum(e["recent"].values()) == 1


def case_year_rollover():
    """A January run reads 12-30 as last year; a later day this month (a typo) is undated, not last year."""
    jan = date(2027, 1, 2)
    return (ml.row_date("12-30", jan) == date(2026, 12, 30) and ml.row_date("01-01", jan) == date(2027, 1, 1)
            and ml.row_date("01-05", jan) is None and ml.row_date("2027-02-01", jan) is None)


def case_test_share():
    """Manager rule: yes / (yes + no) over fixed rows; blank is unknown, never 'no'."""
    rows = [row(1, "", status="fixed", closed_by_test="yes"), row(2, "", status="fixed", closed_by_test="no"),
            row(3, "", status="fixed", closed_by_test=""), row(4, "", status="fixed", closed_by_test="  "),
            row(5, "", status="open", closed_by_test="yes")]
    e = ml.escapes(rows, NOW)
    all_blank = ml.escapes([row(1, "", status="fixed", closed_by_test="")], NOW)
    no_col = ml.escapes([row(1, "", status="fixed")], NOW)
    return (e["test_share"] == 0.5 and e["test_unknown"] == 2
            and all_blank["test_share"] is None and all_blank["test_unknown"] == 1
            and no_col["test_share"] is None and "test_share=unknown" in ml.summary_line(all_blank, None, None))


def case_ct_day_window():
    """Ledger days are CT: at 03:00 UTC on 12-13 it is still 12-12 in Central Time."""
    late = datetime(2026, 12, 13, 3, 0, tzinfo=timezone.utc)
    e = ml.escapes([row(1, "12-13"), row(2, "12-12"), row(3, "12-06"), row(4, "12-05")], late)
    return ml.ledger_today(late) == date(2026, 12, 12) and sum(e["recent"].values()) == 2 and e["undated"] == 1


def case_unknown_age_not_zero():
    """r1 #8: a pending merge whose age cannot be read is deploy=unknown, not 0, and does not crash."""
    line = ml.summary_line(None, (1, "c" * 40, None), None)
    return "deploy=unknown" in line and "oldest_age_h=-" in line and "deploy=0" in ml.summary_line(None, (0, None, None), None)


def case_undeployed_oldest_passing_code():
    """Only passing steps touching api/ content/ engine/ server/ count; the oldest of them is reported."""
    steps = [{"commit": "a" * 40, "ok": True}, {"commit": "b" * 40, "ok": False},
             {"commit": "c" * 40, "ok": True}, {"commit": "d" * 40, "ok": True}]
    paths = {"a" * 40: ["tools/ci/x.py"], "b" * 40: ["content/x.kt"], "c" * 40: ["content/y.kt"],
             "d" * 40: ["engine/z.kt", "docs/a.md"]}
    times = {"c" * 40: NOW - timedelta(hours=3), "d" * 40: NOW - timedelta(hours=1)}
    n, oldest, age = ml.oldest_undeployed(steps, paths.get, times.get, NOW)
    return n == 2 and oldest == "c" * 40 and abs(age - 3) < 1e-9


def case_deploy_flag():
    """must-fail: over 2 h flags DEPLOY; 2 h exactly, none, or unknown do not."""
    return ml.deploy_flag(2.01) is True and ml.deploy_flag(2.0) is False and ml.deploy_flag(None) is None


def case_nothing_undeployed():
    return ml.oldest_undeployed([], lambda c: [], lambda c: None, NOW) == (0, None, None)


def case_summary_unknowns():
    line = ml.summary_line(None, None, None)
    e = ml.escapes([row(1, "12-12")], NOW)
    line2 = ml.summary_line(e, (1, "c" * 40, 3.0), 3.0)
    e3 = ml.escapes([row(i, "12-12", "4 widget built wrong") for i in range(3)]
                    + [row(9 + i, "12-12", "no number here") for i in range(3)], NOW)
    line3 = ml.summary_line(e3, None, None)
    tokens_ok = all("=" in t for t in line3.split()[1:])
    return ("escapes_7d=unknown" in line and "deploy=unknown" in line and "test_share=unknown" in line
            and "escapes_7d=1" in line2 and "deploy=1" in line2 and "oldest_age_h=3.0" in line2
            and "audit=4,no_number_here" in line3 and tokens_ok)


def case_main_without_inputs():
    """No RSMOD_* set: every metric is unknown and the run still reports (exit 0)."""
    import contextlib
    import io
    saved = {k: os.environ.pop(k) for k in ("RSMOD_ESCAPES", "RSMOD_LIVE", "RSMOD_REPO") if k in os.environ}
    buf = io.StringIO()
    try:
        with contextlib.redirect_stdout(buf):
            rc = ml.main([])
    finally:
        os.environ.update(saved)
    out = buf.getvalue()
    return rc == 0 and "escapes_7d=unknown" in out and "deploy=unknown" in out


CASES = [
    ("fail: 3 escapes in one cluster in 7 days is AUDIT", case_audit_flag),
    ("rolling 7 days, not calendar weeks", case_rolling_window),
    ("undated rows counted apart, never dropped; blank ids skipped", case_undated_counted),
    ("MM-DD dates across the new year", case_year_rollover),
    ("share closed with a test: yes/(yes+no), blank is unknown", case_test_share),
    ("window in CT days (the ledger's)", case_ct_day_window),
    ("unknown age of a pending merge: deploy=unknown, no crash", case_unknown_age_not_zero),
    ("undeployed: oldest passing merge touching code dirs", case_undeployed_oldest_passing_code),
    ("fail: undeployed passing merge over 2 h flags DEPLOY", case_deploy_flag),
    ("undeployed: nothing past live", case_nothing_undeployed),
    ("summary line: unknown inputs print unknown", case_summary_unknowns),
    ("main with no inputs reports unknown, exit 0", case_main_without_inputs),
]


def main():
    ok = 0
    for name, fn in CASES:
        try:
            res = bool(fn())
        except Exception as ex:  # a crash is a failed case
            res = False
            name += f"  [{type(ex).__name__}: {ex}]"
        ok += res
        print(f"{'ok  ' if res else 'FAIL'} {name}")
    print(f"METRICS-LOCAL-FIXTURES cases={len(CASES)} ok={ok}")
    return 0 if ok == len(CASES) else 1


if __name__ == "__main__":
    sys.exit(main())
