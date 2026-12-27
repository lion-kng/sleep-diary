#!/usr/bin/env python3
"""Binary-safe snapshot pull of only this debug app's Room DB for smoke evidence."""
import pathlib
import subprocess
import sys

out = pathlib.Path(sys.argv[1])
out.mkdir(parents=True, exist_ok=False)
for name in ("sleep_diary.db", "sleep_diary.db-wal", "sleep_diary.db-shm"):
    target = out / name
    with open(target, "wb") as destination:
        result = subprocess.run(
            ["adb", "exec-out", "run-as", "com.sleepdiary.app", "cat", "databases/" + name],
            stdout=destination,
            stderr=subprocess.DEVNULL,
        )
    if result.returncode != 0:
        if name == "sleep_diary.db":
            raise SystemExit("cannot pull app database")
        target.unlink(missing_ok=True)
    elif name != "sleep_diary.db" and target.stat().st_size == 0:
        target.unlink(missing_ok=True)
print(str(out / "sleep_diary.db"))
