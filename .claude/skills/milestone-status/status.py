#!/usr/bin/env python3
"""Read and update yeahbuddy milestone status (docs/status/).

Usage (from the repo root):
  status.py show                     board summary
  status.py next                     next milestone: "<id> resume" | "<id> start" | "<id> blocked" | "none"
  status.py set <id> <status> [note] in-progress | done | blocked | deferred | not-started
  status.py sync                     recount ticked checklist items into the board's Progress column
"""
import datetime
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parents[3]
STATUS_DIR = ROOT / "docs" / "status"
BOARD = STATUS_DIR / "README.md"

LABELS = {
    "not-started": "⚪ Not started",
    "in-progress": "🟡 In progress",
    "done": "🟢 Done",
    "blocked": "🔴 Blocked",
    "deferred": "⏸ Deferred",
}
FINISHED = {"done", "deferred"}
ACTIVE = {"in-progress"}
ROW = re.compile(r"^\| (M\d\d) \| (.+?) \| (.+?) \| (.+?) \| (\d+) / (\d+) \| \[(.+?)\]\((.+?)\) \|$")


def key_for(label: str) -> str:
    for key, value in LABELS.items():
        if label.strip() == value:
            return key
    raise SystemExit(f"Unknown status label on the board: {label!r}")


def rows():
    for line in BOARD.read_text().splitlines():
        match = ROW.match(line)
        if match:
            mid, title, launch, label, done, total, _, file = match.groups()
            yield {"id": mid, "title": title, "status": key_for(label), "done": int(done),
                   "total": int(total), "file": STATUS_DIR / file, "line": line}


def find(mid: str):
    for row in rows():
        if row["id"] == mid.upper():
            return row
    raise SystemExit(f"No milestone {mid} on the board")


def checklist_counts(path: pathlib.Path):
    text = path.read_text()
    return len(re.findall(r"^- \[x\]", text, re.M)), len(re.findall(r"^- \[[ x]\]", text, re.M))


def replace_row(row, label=None):
    label = label or LABELS[row["status"]]
    done, total = checklist_counts(row["file"])  # always recount from the milestone file
    new = re.sub(r"\| [^|]+ \| \d+ / \d+ \| \[", f"| {label} | {done} / {total} | [", row["line"], count=1)
    BOARD.write_text(BOARD.read_text().replace(row["line"], new, 1))


def cmd_next():
    # Strict order: the first unfinished milestone decides. A blocked one stops the queue.
    for row in rows():
        if row["status"] in FINISHED:
            continue
        action = {"in-progress": "resume", "not-started": "start", "blocked": "blocked"}[row["status"]]
        print(f"{row['id']} {action}")
        return
    print("none")


def cmd_set(mid, status, note=""):
    if status not in LABELS:
        raise SystemExit(f"Status must be one of: {', '.join(LABELS)}")
    row = find(mid)
    ticked, total = checklist_counts(row["file"])
    if status == "done" and ticked < total:
        raise SystemExit(f"{row['id']} has {total - ticked} unticked checklist items — finish them, or set blocked with the reason")
    today = datetime.date.today().isoformat()
    text = row["file"].read_text()
    text = re.sub(r"\*\*Status:\*\* [^·]+·", f"**Status:** {LABELS[status]} ·", text, count=1)
    if status in ACTIVE:
        text = text.replace("**Started:** —", f"**Started:** {today}", 1)
    if status == "done":
        text = re.sub(r"\*\*Done:\*\* [^\n]+", f"**Done:** {today}", text, count=1)
    text = text.rstrip() + f"\n- {today} — {LABELS[status]}{(': ' + note) if note else ''}\n"
    row["file"].write_text(text)
    replace_row(row, label=LABELS[status])
    done, total = checklist_counts(row["file"])
    print(f"{row['id']} → {LABELS[status]} ({done} / {total})")


def cmd_sync():
    for row in rows():
        done, total = checklist_counts(row["file"])
        if (done, total) != (row["done"], row["total"]):
            replace_row(row)
            print(f"{row['id']}: {row['done']}/{row['total']} → {done}/{total}")


def cmd_show():
    for row in rows():
        print(f"{row['id']}  {LABELS[row['status']]:<16} {row['done']:>2}/{row['total']:<2}  {row['title']}")


if __name__ == "__main__":
    args = sys.argv[1:]
    if not args or args[0] == "show":
        cmd_show()
    elif args[0] == "next":
        cmd_next()
    elif args[0] == "set" and len(args) >= 3:
        cmd_set(args[1], args[2], " ".join(args[3:]))
    elif args[0] == "sync":
        cmd_sync()
    else:
        print(__doc__)
        sys.exit(1)
