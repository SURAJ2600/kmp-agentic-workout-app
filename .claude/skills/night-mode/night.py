#!/usr/bin/env python3
"""Night-mode helpers: usage gate and work lock.

Usage (from the repo root):
  night.py usage                      -> "ok …" | "pause …" | "stop …" | "unknown …"
  night.py lock                       -> "free" | "busy <Mxx> <phase> <age>m" | "stale <Mxx> <phase> <age>m"
  night.py take <Mxx> <phase>         take the lock (refuses if busy)
  night.py beat <phase>               refresh the heartbeat and record the current phase
  night.py release                    drop the lock
Thresholds: 5-hour window >= PAUSE_AT -> pause this tick; weekly >= STOP_AT -> stop night mode.
"""
import json
import pathlib
import sys
import time

ROOT = pathlib.Path(__file__).resolve().parents[3]
STATE = ROOT / ".claude" / "night-mode"
LOCK = STATE / "lock.json"
USAGE = pathlib.Path.home() / ".claude" / "usage-latest.json"   # written by ~/.claude/statusline.sh
PAUSE_AT = 80        # % of the 5-hour window (the owner, 2026-11-17: keep 20% for his own work)
STOP_AT = 80         # % of the weekly limit
USAGE_MAX_AGE = 2 * 3600
STALE_AFTER = 45 * 60  # a lock without a heartbeat for 45 min is considered abandoned


def pct(block):
    if not isinstance(block, dict):
        return None
    value = block.get("used_percentage")
    return float(value) if isinstance(value, (int, float)) else None


def cmd_usage():
    if not USAGE.exists():
        print("unknown: no usage file yet (statusline has not rendered)")
        return
    try:
        data = json.loads(USAGE.read_text())
    except (OSError, ValueError) as error:
        print(f"unknown: unreadable usage file ({error})")
        return
    age = time.time() - data.get("captured_at", 0)
    limits = data.get("rate_limits") or {}
    five, week = pct(limits.get("five_hour")), pct(limits.get("seven_day"))
    if age > USAGE_MAX_AGE or (five is None and week is None):
        print(f"unknown: usage data missing or {int(age // 60)}m old")
    elif week is not None and week >= STOP_AT:
        print(f"stop: weekly {week:.0f}% >= {STOP_AT}%")
    elif five is not None and five >= PAUSE_AT:
        print(f"pause: 5-hour window {five:.0f}% >= {PAUSE_AT}%")
    else:
        print(f"ok: 5-hour {five if five is not None else '?'}% · weekly {week if week is not None else '?'}%")


def read_lock():
    return json.loads(LOCK.read_text()) if LOCK.exists() else None


def cmd_lock():
    lock = read_lock()
    if not lock:
        print("free")
        return
    age = int((time.time() - lock["heartbeat_at"]) // 60)
    state = "stale" if age * 60 > STALE_AFTER else "busy"
    print(f"{state} {lock['milestone']} {lock['phase']} {age}m")


def write_lock(lock):
    STATE.mkdir(parents=True, exist_ok=True)
    LOCK.write_text(json.dumps(lock, indent=2))


def cmd_take(milestone, phase):
    lock = read_lock()
    if lock and time.time() - lock["heartbeat_at"] <= STALE_AFTER:
        raise SystemExit(f"busy: {lock['milestone']} is being worked on")
    now = time.time()
    write_lock({"milestone": milestone.upper(), "phase": phase, "started_at": now, "heartbeat_at": now})
    print(f"taken {milestone.upper()} {phase}")


def cmd_beat(phase):
    lock = read_lock() or sys.exit("no lock to refresh")
    lock.update(phase=phase, heartbeat_at=time.time())
    write_lock(lock)
    print(f"beat {lock['milestone']} {phase}")


def cmd_release():
    LOCK.unlink(missing_ok=True)
    print("released")


if __name__ == "__main__":
    a = sys.argv[1:]
    commands = {"usage": (cmd_usage, 0), "lock": (cmd_lock, 0), "take": (cmd_take, 2),
                "beat": (cmd_beat, 1), "release": (cmd_release, 0)}
    if not a or a[0] not in commands or len(a) - 1 < commands[a[0]][1]:
        print(__doc__)
        sys.exit(1)
    fn, n = commands[a[0]]
    fn(*a[1:1 + n])
