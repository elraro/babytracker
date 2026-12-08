#!/usr/bin/env python3
"""Writes the *inputs* of the next-sleep backtest fixtures (deterministic).

Expected outputs are added by `UPDATE_FIXTURES=1 go test ./internal/predict/` after the
hand-checked Go tests pass; the Kotlin engine must reproduce them exactly. The events
are the sleeps of ../stats/month_30d.json.
"""
import json
import os

HERE = os.path.dirname(os.path.abspath(__file__))
EVENTS = json.load(open(os.path.join(HERE, "..", "stats", "month_30d.json")))["input"]["events"]
SLEEPS = [e for e in EVENTS if e["type"] == "sleep"]


def write(name, now, days, events, tz="Europe/Madrid"):
    path = os.path.join(HERE, name + ".json")
    new_input = {"timezone": tz, "now": now, "days": days, "events": events}
    expected = None
    if os.path.exists(path):
        old = json.load(open(path))
        if old.get("input") == new_input:
            expected = old.get("expected")
    with open(path, "w") as f:
        json.dump({"input": new_input, "expected": expected}, f, indent=1)
        f.write("\n")


def main():
    now = max(e["ended_at"] or e["started_at"] for e in SLEEPS)
    write("last_14_days", now, 14, SLEEPS)
    write("last_7_days", now, 7, SLEEPS)
    # The whole month: the first replays have too little history and give no estimate.
    write("whole_month", now, 31, SLEEPS)
    write("last_14_days_new_york", now, 14, SLEEPS, tz="America/New_York")
    write("empty", now, 14, [])


if __name__ == "__main__":
    main()
