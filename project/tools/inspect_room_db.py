#!/usr/bin/env python3
"""Read-only local inspection of a pulled Room DB copy (not app code)."""
import json
import sqlite3
import sys
from pathlib import Path

sys.stdout.reconfigure(encoding="utf-8")
path = Path(sys.argv[1])
conn = sqlite3.connect(path)
conn.row_factory = sqlite3.Row
tables = [r[0] for r in conn.execute("SELECT name FROM sqlite_master WHERE type='table' ORDER BY name")]
print("tables:", tables)
for table in tables:
    try:
        count = conn.execute(f'SELECT count(*) FROM "{table}"').fetchone()[0]
    except sqlite3.Error:
        continue
    print(f"{table}: {count} rows")
print("\ndrafts:")
for r in conn.execute("SELECT * FROM night_drafts ORDER BY target_wake_date"):
    print(json.dumps(dict(r), ensure_ascii=False))
print("\nsessions:")
for r in conn.execute("SELECT * FROM sleep_sessions ORDER BY rowid"):
    d = dict(r)
    if isinstance(d.get("work_fields_json"), str) and len(d["work_fields_json"]) > 500:
        obj = json.loads(d["work_fields_json"])
        d["work_fields_json"] = {k: obj.get(k) for k in ("first_sleepy_time", "postpone_reason", "postpone_detail", "sleep_latency_min", "night_awake_min", "restless", "final_wake_time", "final_wake_reason", "want_sleep_more") if k in obj}
    print(json.dumps(d, ensure_ascii=False))
print("\nnights:")
for r in conn.execute("SELECT * FROM nights ORDER BY wake_date"):
    d = dict(r)
    keys = (
        "entry_no", "phase", "morning_requirement", "latest_out_of_bed", "planned_attempt_time",
        "first_sleepy_time", "postpone_reason", "sleep_latency_min", "night_awake_min", "restless",
        "final_wake_time", "final_wake_reason", "want_sleep_more", "sleepiness_0_10", "knee_pain",
        "last_night_status", "last_night_detail", "case_a", "case_b", "notes",
        "bedtime_sleepiness", "mental_activity", "bedtime_reason", "prior_day_sleepiness",
        "prior_wake_date", "sleep_quality", "rested", "sleep_difficulties", "special_tags",
    )
    if "data_json" in d:
        data = json.loads(d.pop("data_json"))
        d["data_subset"] = {k: data.get(k) for k in keys}
    else:
        d = {k: v for k, v in d.items() if k in {"session_id", "revision", "deleted_at", "created_at", "updated_at", "id", *keys}}
    print(json.dumps(d, ensure_ascii=False))
print("\ncaptures:")
for r in conn.execute("SELECT * FROM captures ORDER BY rowid"):
    print(json.dumps(dict(r), ensure_ascii=False))
print("\nmeta:")
for r in conn.execute("SELECT * FROM app_meta"):
    print(json.dumps(dict(r), ensure_ascii=False))
conn.close()
