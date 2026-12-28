#!/usr/bin/env python3
"""Read-only manual sleep-diary ZIP/directory importer. Python 3.12 standard library only."""
from __future__ import annotations

import argparse
import csv
import datetime as dt
import hashlib
import io
import json
import re
import shutil
import sqlite3
import sys
import zipfile
from pathlib import Path
from typing import Any

DEFAULT_INPUT = Path(r"E:\桌面\Health\睡眠\健康数据分析\改善睡眠调查\睡眠日记\导入")
DEFAULT_OUTPUT = Path(r"E:\桌面\Health\睡眠\健康数据分析\改善睡眠调查\睡眠日记\电脑端")
META_SCHEMA_VERSION = 2
MAX_ARCHIVE_BYTES = 64 * 1024 * 1024
MAX_ENTRY_BYTES = 16 * 1024 * 1024
MAX_TOTAL_BYTES = 64 * 1024 * 1024
MAX_ENTRIES = 10_000
NIGHT_FIELDS = [
    "entry_no", "wake_date", "phase", "morning_requirement", "latest_out_of_bed",
    "planned_attempt_time", "first_sleepy_time", "postpone_reason", "postpone_detail",
    "work_stop_time", "phone_stop_time", "bed_time", "attempt_start_time",
    "sleep_latency_min", "night_awake_min", "restless", "final_wake_time",
    "final_wake_reason", "final_wake_reason_other", "want_sleep_more", "leave_bed_time",
    "morning_resleep_min", "sleepiness_0_10", "knee_pain", "med_change",
    "last_night_status", "last_night_detail", "case_a", "case_b",
    "caffeine_last_time", "daylight_first_time", "notes",
]
EXPERIENCE_FIELDS = ["bedtime_sleepiness", "mental_activity", "bedtime_reason", "prior_day_sleepiness", "prior_wake_date", "sleep_quality", "rested", "sleep_difficulties", "special_tags"]
EXPERIENCE_VALUES = {
    "bedtime_sleepiness": {"awake", "slight", "sleepy", "very", "dozing"},
    "mental_activity": {"relaxed", "calm", "active", "racing"},
    "bedtime_reason": {"usual", "not_sleepy", "phone", "work", "other"},
    "prior_day_sleepiness": {"alert", "sometimes", "often", "impaired"},
    "sleep_quality": {"awful", "poor", "fair", "good", "great"},
    "rested": {"exhausted", "tired", "fair", "fresh", "energized"},
    "sleep_difficulties": {"none", "onset", "resleep", "early", "unclear"},
    "special_tags": {"coffee", "tea", "alcohol", "snack", "anxious", "stress", "low", "excited", "knee", "pain", "ill", "medication", "noise", "hot", "cold", "away", "scroll", "deadline"},
}
MUTABLE_FIELDS = [x for x in NIGHT_FIELDS if x not in {"entry_no", "wake_date", "case_a", "case_b"}]
V2_FINAL_WAKE_REASONS = {"noise", "cold", "stomach_discomfort", "discomfort"}
ENUMS = {
    "phase": {"baseline", "trial02", "trial03", "observe", "review"},
    "morning_requirement": {"free", "must", "unclear"},
    "postpone_reason": {"none", "late_sleepy", "busy_but_sleepy", "other", "unclear"},
    "restless": {"none", "unclear", "pre_sleep", "night_wanted_sleep", "pre_sleep;night_wanted_sleep"},
    "final_wake_reason": {"alarm", "natural", "pain", "choking", "other", "unclear"},
    "want_sleep_more": {"yes", "no", "unclear"},
    "knee_pain": {"none", "mild", "moderate", "severe"},
    "last_night_status": {"as_usual", "done", "skipped"},
    "case_a": {"yes", "no", "unknown"},
    "case_b": {"yes", "no", "unknown"},
}
TIME_FIELDS = {
    "latest_out_of_bed", "planned_attempt_time", "first_sleepy_time", "work_stop_time",
    "phone_stop_time", "bed_time", "attempt_start_time", "final_wake_time", "leave_bed_time",
    "caffeine_last_time", "daylight_first_time",
}
TEXT_FIELDS = {"postpone_detail", "final_wake_reason_other", "med_change", "last_night_detail", "notes"}
INT_FIELDS = {"entry_no", "sleep_latency_min", "night_awake_min", "morning_resleep_min", "sleepiness_0_10"}
NULLABLE_STRINGS = set(NIGHT_FIELDS) - INT_FIELDS - {"case_a", "case_b"}
CAPTURE_KEYS = ["id", "session_id", "kind", "occurred_at", "occurred_epoch_ms", "offset_minutes", "zone_id", "local_wall", "recorded_at", "ref_capture_id"]
CAPTURE_KINDS = {"attempt_started", "attempt_updated", "wake_marked", "wake_updated", "wake_reverted", "wake_confirmed"}
REF_KINDS = {"wake_reverted", "wake_updated", "wake_confirmed"}
UUID4 = re.compile(r"^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-4[0-9a-fA-F]{3}-[89abAB][0-9a-fA-F]{3}-[0-9a-fA-F]{12}$")
HHMM = re.compile(r"^(?:[01]\d|2[0-3]):[0-5]\d$")
RFC3339 = re.compile(r"^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d+)?(?:Z|[+-]\d{2}:\d{2})$")
LOCAL_WALL = re.compile(r"^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d+)?$")
NIGHT_NAME = re.compile(r"^nights/(\d{4}-\d{2}-\d{2})\.json$")
EPOCH = dt.datetime(1970, 1, 1, tzinfo=dt.timezone.utc)


class ArchiveError(Exception):
    """A rejection reason that deliberately never includes health field values."""


def _dict_no_duplicates(pairs: list[tuple[str, Any]]) -> dict[str, Any]:
    out: dict[str, Any] = {}
    for key, value in pairs:
        if key in out:
            raise ArchiveError("JSON duplicate key")
        out[key] = value
    return out


def parse_json(raw: bytes) -> Any:
    try:
        text = raw.decode("utf-8-sig")
        return json.loads(
            text,
            object_pairs_hook=_dict_no_duplicates,
            parse_constant=lambda _: (_ for _ in ()).throw(ArchiveError("non-finite JSON number")),
        )
    except ArchiveError:
        raise
    except (UnicodeDecodeError, json.JSONDecodeError, ValueError):
        raise ArchiveError("invalid JSON") from None


def canonical(obj: Any) -> str:
    return json.dumps(obj, ensure_ascii=False, sort_keys=True, separators=(",", ":"), allow_nan=False)


def is_int(value: Any) -> bool:
    return isinstance(value, int) and not isinstance(value, bool)


def date_text(value: Any, where: str) -> dt.date:
    if not isinstance(value, str) or len(value) != 10:
        raise ArchiveError(f"{where}: expected YYYY-MM-DD")
    try:
        parsed = dt.date.fromisoformat(value)
    except ValueError:
        raise ArchiveError(f"{where}: invalid date") from None
    if parsed.isoformat() != value:
        raise ArchiveError(f"{where}: non-canonical date")
    return parsed


def aware(value: Any, where: str) -> dt.datetime:
    if not isinstance(value, str) or not RFC3339.match(value):
        raise ArchiveError(f"{where}: expected RFC3339 with offset and seconds")
    try:
        parsed = dt.datetime.fromisoformat(value.replace("Z", "+00:00"))
    except ValueError:
        raise ArchiveError(f"{where}: invalid timestamp") from None
    if parsed.tzinfo is None or parsed.utcoffset() is None:
        raise ArchiveError(f"{where}: timestamp lacks offset")
    return parsed


def epoch_ms(value: dt.datetime) -> int:
    return (value.astimezone(dt.timezone.utc) - EPOCH) // dt.timedelta(milliseconds=1)


def case_a(data: dict[str, Any]) -> str:
    morning = data["morning_requirement"]
    if morning == "free":
        return "no"
    if morning != "must":
        return "unknown"
    reason = data["postpone_reason"]
    if reason in {"none", "late_sleepy", "other"}:
        return "no"
    if reason == "busy_but_sleepy":
        first = data["first_sleepy_time"]
        return "yes" if isinstance(first, str) and HHMM.match(first) else "unknown"
    return "unknown"


def case_b(data: dict[str, Any]) -> str:
    value = data["restless"]
    if value == "none":
        return "no"
    if value in {"pre_sleep", "night_wanted_sleep", "pre_sleep;night_wanted_sleep"}:
        return "yes"
    if value in {None, "unclear"}:
        return "unknown"
    raise ArchiveError("data.restless: invalid enum")


def expected_entry_no(wake: dt.date, start: dt.date) -> int:
    return (wake - start).days + 1


def validate_data(data: Any, start: dt.date, version: int = 1) -> None:
    fields = NIGHT_FIELDS + (EXPERIENCE_FIELDS if version == 2 else [])
    if not isinstance(data, dict) or set(data) != set(fields):
        raise ArchiveError(f"data: expected exactly {len(fields)} keys")
    if version == 2:
        for key, allowed in EXPERIENCE_VALUES.items():
            raw = data[key]
            if raw is None:
                continue
            if not isinstance(raw, str):
                raise ArchiveError(f"data.{key}: expected text")
            parts = raw.split(";") if key in {"sleep_difficulties", "special_tags"} else [raw]
            if not set(parts) <= allowed or len(parts) != len(set(parts)) or (
                len(parts) > 1 and {"none", "unclear"}.intersection(parts)
            ):
                raise ArchiveError(f"data.{key}: invalid experience")
        if (data["prior_wake_date"] is None) != (data["prior_day_sleepiness"] is None):
            raise ArchiveError("data: daytime answer missing its reference date")
        if data["prior_wake_date"] is not None:
            date_text(data["prior_wake_date"], "data.prior_wake_date")
    wake = date_text(data["wake_date"], "data.wake_date")
    if not is_int(data["entry_no"]) or data["entry_no"] < 1:
        raise ArchiveError("data.entry_no: expected positive integer")
    expected = expected_entry_no(wake, start)
    if expected < 1:
        raise ArchiveError("data.wake_date: before diary_start_date")
    if data["entry_no"] != expected:
        raise ArchiveError("data.entry_no: derived mismatch")
    for name, allowed in ENUMS.items():
        value = data[name]
        if name == "final_wake_reason" and version == 2:
            allowed = allowed | V2_FINAL_WAKE_REASONS
        if value is not None and (not isinstance(value, str) or value not in allowed):
            raise ArchiveError(f"data.{name}: invalid enum")
    for name in TIME_FIELDS:
        value = data[name]
        if value is None:
            continue
        if name == "first_sleepy_time":
            if value == "unclear":
                continue
        if not isinstance(value, str) or not HHMM.match(value):
            raise ArchiveError(f"data.{name}: expected HH:MM or allowed null/unclear")
    for name in INT_FIELDS - {"entry_no"}:
        value = data[name]
        if value is not None and (not is_int(value) or value < 0):
            raise ArchiveError(f"data.{name}: expected non-negative integer or null")
    if data["sleepiness_0_10"] is not None and data["sleepiness_0_10"] not in range(0, 11):
        raise ArchiveError("data.sleepiness_0_10: expected 0..10 or null")
    for name in NULLABLE_STRINGS - TIME_FIELDS - TEXT_FIELDS:
        value = data[name]
        if value is not None and not isinstance(value, str):
            raise ArchiveError(f"data.{name}: expected string or null")
    for name in TEXT_FIELDS:
        value = data[name]
        if value is not None and (not isinstance(value, str) or value == "" or value != value.strip()):
            raise ArchiveError(f"data.{name}: expected null or trimmed non-empty text")
    if data["case_a"] != case_a(data):
        raise ArchiveError("data.case_a: derived mismatch")
    if data["case_b"] != case_b(data):
        raise ArchiveError("data.case_b: derived mismatch")


def validate_capture(cap: Any, where: str) -> None:
    if not isinstance(cap, dict) or set(cap) != set(CAPTURE_KEYS) or len(cap) != 10:
        raise ArchiveError(f"{where}: expected complete capture schema")
    if not isinstance(cap["id"], str) or not UUID4.match(cap["id"]):
        raise ArchiveError(f"{where}.id: expected UUID v4")
    if not isinstance(cap["session_id"], str) or not UUID4.match(cap["session_id"]):
        raise ArchiveError(f"{where}.session_id: expected UUID v4")
    if cap["kind"] not in CAPTURE_KINDS:
        raise ArchiveError(f"{where}.kind: unknown kind")
    if cap["zone_id"] != "Asia/Shanghai":
        raise ArchiveError(f"{where}.zone_id: expected Asia/Shanghai")
    occurred = aware(cap["occurred_at"], f"{where}.occurred_at")
    if not is_int(cap["occurred_epoch_ms"]) or cap["occurred_epoch_ms"] != epoch_ms(occurred):
        raise ArchiveError(f"{where}.occurred_epoch_ms: inconsistent with occurred_at")
    if not is_int(cap["offset_minutes"]) or cap["offset_minutes"] * 60 != int(occurred.utcoffset().total_seconds()):
        raise ArchiveError(f"{where}.offset_minutes: inconsistent with occurred_at")
    if not isinstance(cap["local_wall"], str) or not LOCAL_WALL.match(cap["local_wall"]):
        raise ArchiveError(f"{where}.local_wall: seconds required")
    try:
        local = dt.datetime.fromisoformat(cap["local_wall"])
    except ValueError:
        raise ArchiveError(f"{where}.local_wall: invalid local wall time") from None
    if local != occurred.replace(tzinfo=None):
        raise ArchiveError(f"{where}.local_wall: inconsistent with occurred_at")
    aware(cap["recorded_at"], f"{where}.recorded_at")
    ref = cap["ref_capture_id"]
    if cap["kind"] in REF_KINDS:
        if not isinstance(ref, str) or not UUID4.match(ref):
            raise ArchiveError(f"{where}.ref_capture_id: required UUID v4")
    elif ref is not None:
        raise ArchiveError(f"{where}.ref_capture_id: must be null for this kind")


def validate_captures(captures: Any, where: str, session_id: str | None = None) -> None:
    if not isinstance(captures, list):
        raise ArchiveError(f"{where}: expected array")
    ids: set[str] = set()
    by_id: dict[str, dict[str, Any]] = {}
    for i, cap in enumerate(captures):
        validate_capture(cap, f"{where}[{i}]")
        if cap["id"] in ids:
            raise ArchiveError(f"{where}: duplicate capture id")
        ids.add(cap["id"])
        by_id[cap["id"]] = cap
        if session_id is not None and cap["session_id"] != session_id:
            raise ArchiveError(f"{where}[{i}].session_id: not the active session")
    for i, cap in enumerate(captures):
        ref = cap["ref_capture_id"]
        if ref is None:
            continue
        target = by_id.get(ref)
        if target is None:
            raise ArchiveError(f"{where}[{i}].ref_capture_id: missing reference")
        if target["session_id"] != cap["session_id"]:
            raise ArchiveError(f"{where}[{i}].ref_capture_id: other session")
        if target["kind"] != "wake_marked":
            raise ArchiveError(f"{where}[{i}].ref_capture_id: target must be wake_marked")


def validate_night(envelope: Any, filename_date: str, start: dt.date, ids: set[str]) -> None:
    where = f"nights/{filename_date}.json"
    if not isinstance(envelope, dict) or set(envelope) != {"schema_version", "record_type", "revision", "deleted_at", "data", "captures", "created_at", "updated_at"}:
        raise ArchiveError(f"{where}: expected exact outer envelope keys")
    if envelope["schema_version"] not in (1, 2) or not is_int(envelope["schema_version"]):
        raise ArchiveError(f"{where}: unsupported schema_version")
    if envelope["record_type"] != "night":
        raise ArchiveError(f"{where}: record_type must be night")
    if not is_int(envelope["revision"]) or envelope["revision"] < 1:
        raise ArchiveError(f"{where}: revision must be >=1")
    validate_data(envelope["data"], start, envelope["schema_version"])
    if envelope["data"]["wake_date"] != filename_date:
        raise ArchiveError(f"{where}: filename != data.wake_date")
    created = aware(envelope["created_at"], f"{where}.created_at")
    updated = aware(envelope["updated_at"], f"{where}.updated_at")
    if updated < created:
        raise ArchiveError(f"{where}: updated_at before created_at")
    if envelope["deleted_at"] is not None:
        aware(envelope["deleted_at"], f"{where}.deleted_at")
    validate_captures(envelope["captures"], f"{where}.captures")
    for cap in envelope["captures"]:
        if cap["id"] in ids:
            raise ArchiveError(f"{where}: capture id repeated across archive")
        ids.add(cap["id"])


def validate_work(work: Any, ids: set[str]) -> None:
    if not isinstance(work, dict) or set(work) != {"schema_version", "draft", "session", "captures"}:
        raise ArchiveError("work/in_progress.json: expected exact minimal schema")
    if work["schema_version"] not in (1, 2) or not is_int(work["schema_version"]):
        raise ArchiveError("work/in_progress.json: unsupported schema_version")
    draft = work["draft"]
    if draft is not None:
        if not isinstance(draft, dict) or set(draft) != {"target_wake_date", "phase", "morning_requirement", "latest_out_of_bed", "planned_attempt_time"}:
            raise ArchiveError("work.draft: expected exact A-field keys")
        date_text(draft["target_wake_date"], "work.draft.target_wake_date")
        for name in ("phase", "morning_requirement", "latest_out_of_bed", "planned_attempt_time"):
            value = draft[name]
            if value is not None and not isinstance(value, str):
                raise ArchiveError(f"work.draft.{name}: expected string or null")
    session = work["session"]
    if session is not None:
        if not isinstance(session, dict) or set(session) != {"session_id", "attempt_started_at", "target_wake_date", "candidate_wake_at", "work_fields"}:
            raise ArchiveError("work.session: expected exact session keys")
        if not isinstance(session["session_id"], str) or not UUID4.match(session["session_id"]):
            raise ArchiveError("work.session.session_id: expected UUID v4")
        date_text(session["target_wake_date"], "work.session.target_wake_date")
        for name in ("attempt_started_at", "candidate_wake_at"):
            if session[name] is not None:
                aware(session[name], f"work.session.{name}")
        if session["work_fields"] is not None and not isinstance(session["work_fields"], dict):
            raise ArchiveError("work.session.work_fields: expected object or null")
        if session["candidate_wake_at"] is None and session["attempt_started_at"] is None:
            raise ArchiveError("work.session: sleeping session needs at least one anchor")
    if session is None and work["captures"]:
        raise ArchiveError("work.captures: present without session")
    validate_captures(work["captures"], "work.captures", session["session_id"] if session else None)
    for cap in work["captures"]:
        if cap["id"] in ids:
            raise ArchiveError("work.captures: capture id repeated across archive")
        ids.add(cap["id"])


def _safe_name(name: str) -> None:
    if not isinstance(name, str) or not name or len(name) > 240 or name.startswith("/") or name.startswith("\\") or "\\" in name or "\x00" in name or re.match(r"^[A-Za-z]:", name):
        raise ArchiveError("unsafe ZIP path")
    if any(part in {"", ".", ".."} for part in name.split("/")):
        raise ArchiveError("unsafe ZIP path segment")


def read_zip(path: Path) -> dict[str, bytes]:
    try:
        size = path.stat().st_size
        if size > MAX_ARCHIVE_BYTES:
            raise ArchiveError("archive too large")
        files: dict[str, bytes] = {}
        total = 0
        with zipfile.ZipFile(path) as zf:
            infos = zf.infolist()
            if len(infos) > MAX_ENTRIES:
                raise ArchiveError("too many ZIP entries")
            seen: set[str] = set()
            for info in infos:
                name = info.filename
                if info.flag_bits & 0x1:
                    raise ArchiveError("encrypted ZIP entry")
                if ((info.external_attr >> 16) & 0o170000) == 0o120000:
                    raise ArchiveError("symlink ZIP entry")
                if info.is_dir():
                    _safe_name(name.rstrip("/"))
                    continue
                _safe_name(name)
                if name in seen:
                    raise ArchiveError("duplicate ZIP entry")
                seen.add(name)
                if not (name in {"meta.json", "exports/sleep_diary.csv", "trial_plan.json", "work/in_progress.json"} or NIGHT_NAME.match(name)):
                    raise ArchiveError("unexpected ZIP entry")
                if info.file_size > MAX_ENTRY_BYTES:
                    raise ArchiveError("ZIP entry too large")
                if info.compress_size > 0 and info.file_size / info.compress_size > 1000 and info.file_size > 1024 * 1024:
                    raise ArchiveError("suspicious ZIP compression ratio")
                if info.compress_type not in {zipfile.ZIP_STORED, zipfile.ZIP_DEFLATED}:
                    raise ArchiveError("unsupported ZIP compression")
                total += info.file_size
                if total > MAX_TOTAL_BYTES:
                    raise ArchiveError("uncompressed archive too large")
                data = io.BytesIO()
                with zf.open(info) as source:
                    actual = 0
                    while True:
                        chunk = source.read(8192)
                        if not chunk:
                            break
                        actual += len(chunk)
                        if actual > MAX_ENTRY_BYTES or actual > MAX_TOTAL_BYTES:
                            raise ArchiveError("ZIP expands beyond limit")
                        data.write(chunk)
                files[name] = data.getvalue()
        return files
    except ArchiveError:
        raise
    except (OSError, zipfile.BadZipFile, RuntimeError, EOFError):
        raise ArchiveError("invalid/corrupt ZIP") from None


def read_extracted_dir(path: Path) -> dict[str, bytes]:
    files: dict[str, bytes] = {}
    total = 0
    root = path.resolve()
    for item in sorted(path.rglob("*")):
        if item.is_symlink():
            raise ArchiveError("symlink in extracted archive")
        if not item.is_file():
            continue
        try:
            rel = item.relative_to(path).as_posix()
        except ValueError:
            raise ArchiveError("unsafe extracted path") from None
        _safe_name(rel)
        if not (rel in {"meta.json", "exports/sleep_diary.csv", "trial_plan.json", "work/in_progress.json"} or NIGHT_NAME.match(rel)):
            raise ArchiveError("unexpected entry in extracted archive")
        if item.resolve().parent != root and root not in item.resolve().parents:
            raise ArchiveError("unsafe extracted path")
        data = item.read_bytes()
        if len(data) > MAX_ENTRY_BYTES:
            raise ArchiveError("entry too large")
        total += len(data)
        if total > MAX_TOTAL_BYTES:
            raise ArchiveError("extracted archive too large")
        files[rel] = data
    return files


def validate_archive(files: dict[str, bytes]) -> dict[str, Any]:
    if "meta.json" not in files:
        raise ArchiveError("missing meta.json")
    if "exports/sleep_diary.csv" not in files:
        raise ArchiveError("missing exports/sleep_diary.csv")
    meta = parse_json(files["meta.json"])
    if not isinstance(meta, dict) or set(meta) != {"schema_version", "meta_revision", "diary_start_date", "timezone", "app_version", "exported_at"}:
        raise ArchiveError("meta.json: expected exact keys")
    if meta["schema_version"] not in (1, META_SCHEMA_VERSION) or not is_int(meta["schema_version"]):
        raise ArchiveError("meta.json: unsupported schema_version")
    if not is_int(meta["meta_revision"]) or meta["meta_revision"] < 0:
        raise ArchiveError("meta.json: invalid meta_revision")
    if meta["timezone"] != "Asia/Shanghai":
        raise ArchiveError("meta.json: timezone must be Asia/Shanghai")
    if not isinstance(meta["app_version"], str) or not meta["app_version"]:
        raise ArchiveError("meta.json: app_version missing")
    aware(meta["exported_at"], "meta.exported_at")
    start = None
    if meta["diary_start_date"] is not None:
        start = date_text(meta["diary_start_date"], "meta.diary_start_date")
    ids: set[str] = set()
    nights: dict[str, Any] = {}
    for name, raw in files.items():
        match = NIGHT_NAME.match(name)
        if not match:
            continue
        if start is None:
            raise ArchiveError(f"{name}: diary_start_date missing")
        env = parse_json(raw)
        validate_night(env, match.group(1), start, ids)
        if env["schema_version"] != meta["schema_version"]:
            raise ArchiveError("night schema differs from metadata")
        nights[env["data"]["wake_date"]] = env
    if nights and start is None:
        raise ArchiveError("nights present without diary_start_date")
    work = None
    if "work/in_progress.json" in files:
        work = parse_json(files["work/in_progress.json"])
        validate_work(work, ids)
        if work["schema_version"] != meta["schema_version"]:
            raise ArchiveError("work schema differs from metadata")
    plan = None
    if "trial_plan.json" in files:
        plan = parse_json(files["trial_plan.json"])
        if not isinstance(plan, dict) or plan.get("schema_version") != 1 or not is_int(plan.get("plan_revision")) or plan["plan_revision"] < 0:
            raise ArchiveError("trial_plan.json: invalid version fields")
    return {"meta": meta, "nights": nights, "work": work, "plan": plan}


def init_db(conn: sqlite3.Connection) -> None:
    conn.executescript(
        """
        CREATE TABLE IF NOT EXISTS meta (id INTEGER PRIMARY KEY CHECK(id=1), meta_revision INTEGER NOT NULL, meta_json TEXT NOT NULL);
        CREATE TABLE IF NOT EXISTS trial_plan (id INTEGER PRIMARY KEY CHECK(id=1), plan_revision INTEGER NOT NULL, plan_json TEXT NOT NULL);
        CREATE TABLE IF NOT EXISTS nights (
          wake_date TEXT PRIMARY KEY, revision INTEGER NOT NULL, deleted_at TEXT, updated_at TEXT NOT NULL,
          data_json TEXT NOT NULL, envelope_json TEXT NOT NULL
        );
        CREATE TABLE IF NOT EXISTS captures (
          id TEXT PRIMARY KEY, night_wake_date TEXT, session_id TEXT NOT NULL, kind TEXT NOT NULL,
          occurred_at TEXT NOT NULL, occurred_epoch_ms INTEGER NOT NULL, offset_minutes INTEGER NOT NULL,
          zone_id TEXT NOT NULL, local_wall TEXT NOT NULL, recorded_at TEXT NOT NULL, ref_capture_id TEXT
        );
        CREATE VIEW IF NOT EXISTS daytime_reports AS
        SELECT json_extract(data_json, '$.prior_wake_date') AS wake_date,
               json_extract(data_json, '$.prior_day_sleepiness') AS daytime_sleepiness,
               wake_date AS reported_in_night
        FROM nights WHERE deleted_at IS NULL AND json_extract(data_json, '$.prior_day_sleepiness') IS NOT NULL;
        """
    )


def comparable_night(env: dict[str, Any]) -> str:
    # A v1 night exported again by v2 has the same revision and nine null additions.
    return canonical({**env, "schema_version": 2,
                      "data": {**dict.fromkeys(EXPERIENCE_FIELDS), **env["data"]}})


def simulate_import(conn: sqlite3.Connection, checked: dict[str, Any]) -> dict[str, Any]:
    """Compare archive against DB; any conflict makes the whole archive quarantined."""
    meta = checked["meta"]
    nights = checked["nights"]
    plan = checked["plan"]
    result = {"new": 0, "updated": 0, "same": 0, "old_skipped": 0, "meta": "none", "plan": "none", "conflict": None}
    row = conn.execute("SELECT meta_revision, meta_json FROM meta WHERE id=1").fetchone()
    if row is None:
        result["meta"] = "insert"
    elif meta["meta_revision"] > row[0]:
        result["meta"] = "update"
    elif meta["meta_revision"] == row[0]:
        old_meta = json.loads(row[1])
        changing_version = old_meta["schema_version"] != meta["schema_version"]
        stable = ("diary_start_date", "timezone", "meta_revision")
        if any(old_meta[k] != meta[k] for k in stable) or (
            not changing_version and old_meta["app_version"] != meta["app_version"]
        ):
            result["conflict"] = "same meta_revision with different canonical content"
            return result
        result["meta"] = "update" if meta["schema_version"] > old_meta["schema_version"] else "same"
    else:
        result["meta"] = "old_skipped"
    if plan is not None:
        prow = conn.execute("SELECT plan_revision, plan_json FROM trial_plan WHERE id=1").fetchone()
        if prow is None:
            result["plan"] = "insert"
        elif plan["plan_revision"] > prow[0]:
            result["plan"] = "update"
        elif plan["plan_revision"] == prow[0]:
            if canonical(plan) != prow[1]:
                result["conflict"] = "same plan_revision with different canonical content"
                return result
            result["plan"] = "same"
        else:
            result["plan"] = "old_skipped"
    accepted: list[tuple[str, str]] = []
    for wake, env in nights.items():
        row = conn.execute("SELECT revision, envelope_json FROM nights WHERE wake_date=?", (wake,)).fetchone()
        if row is None:
            result["new"] += 1
            accepted.append((wake, "new"))
        elif env["revision"] > row[0]:
            result["updated"] += 1
            accepted.append((wake, "update"))
        elif env["revision"] == row[0]:
            if comparable_night(env) != comparable_night(json.loads(row[1])):
                result["conflict"] = f"same wake_date/revision with different canonical content: {wake}"
                return result
            result["same"] += 1
        else:
            result["old_skipped"] += 1
    result["accepted"] = accepted
    return result


def _insert_capture(conn: sqlite3.Connection, cap: dict[str, Any], wake_date: str | None) -> None:
    sql = (
        "INSERT OR IGNORE INTO captures(id,night_wake_date,session_id,kind,occurred_at,occurred_epoch_ms,offset_minutes,zone_id,local_wall,recorded_at,ref_capture_id) VALUES(?,?,?,?,?,?,?,?,?,?,?)"
        if wake_date is None
        else "INSERT OR REPLACE INTO captures(id,night_wake_date,session_id,kind,occurred_at,occurred_epoch_ms,offset_minutes,zone_id,local_wall,recorded_at,ref_capture_id) VALUES(?,?,?,?,?,?,?,?,?,?,?)"
    )
    conn.execute(
        sql,
        (cap["id"], wake_date, cap["session_id"], cap["kind"], cap["occurred_at"], cap["occurred_epoch_ms"], cap["offset_minutes"], cap["zone_id"], cap["local_wall"], cap["recorded_at"], cap["ref_capture_id"]),
    )


def apply_import(conn: sqlite3.Connection, checked: dict[str, Any], decision: dict[str, Any]) -> None:
    meta = checked["meta"]
    if decision["meta"] in {"insert", "update"}:
        conn.execute("INSERT OR REPLACE INTO meta(id,meta_revision,meta_json) VALUES(1,?,?)", (meta["meta_revision"], canonical(meta)))
    plan = checked["plan"]
    if plan is not None and decision["plan"] in {"insert", "update"}:
        conn.execute("INSERT OR REPLACE INTO trial_plan(id,plan_revision,plan_json) VALUES(1,?,?)", (plan["plan_revision"], canonical(plan)))
    for wake, action in decision["accepted"]:
        if action not in {"new", "update"}:
            continue
        env = checked["nights"][wake]
        conn.execute("DELETE FROM captures WHERE night_wake_date=?", (wake,))
        conn.execute(
            "INSERT OR REPLACE INTO nights(wake_date,revision,deleted_at,updated_at,data_json,envelope_json) VALUES(?,?,?,?,?,?)",
            (wake, env["revision"], env["deleted_at"], env["updated_at"], canonical(env["data"]), canonical(env)),
        )
        for cap in env["captures"]:
            _insert_capture(conn, cap, wake)
    if checked["work"] is not None:
        for cap in checked["work"]["captures"]:
            _insert_capture(conn, cap, None)


def csv_bytes(conn: sqlite3.Connection) -> bytes:
    row = conn.execute("SELECT meta_json FROM meta WHERE id=1").fetchone()
    start = None
    if row is not None:
        meta = json.loads(row[0])
        if meta.get("diary_start_date"):
            start = dt.date.fromisoformat(meta["diary_start_date"])
    out = io.StringIO(newline="")
    writer = csv.writer(out, lineterminator="\r\n")
    extended = (row is not None and meta["schema_version"] == 2) or conn.execute(
        "SELECT 1 FROM nights WHERE json_extract(envelope_json, '$.schema_version')=2 LIMIT 1"
    ).fetchone() is not None
    fields = NIGHT_FIELDS + (EXPERIENCE_FIELDS if extended else [])
    writer.writerow(fields)
    for wake, raw in conn.execute("SELECT wake_date, data_json FROM nights WHERE deleted_at IS NULL ORDER BY wake_date"):
        data = json.loads(raw)
        wake_date = dt.date.fromisoformat(wake)
        if start is not None:
            data["entry_no"] = expected_entry_no(wake_date, start)
        data["case_a"] = case_a(data)
        data["case_b"] = case_b(data)
        writer.writerow(["" if data.get(field) is None else str(data.get(field)) for field in fields])
    return ("\ufeff" + out.getvalue()).encode("utf-8")


def _quarantine_name(source: Path, quarantine: Path) -> Path:
    stem = source.name if source.is_file() else source.name + ".dir"
    candidate = quarantine / stem
    if not candidate.exists():
        return candidate
    digest = hashlib.sha256(str(source).encode("utf-8")).hexdigest()[:8]
    candidate = quarantine / f"{stem}.{digest}"
    counter = 1
    while candidate.exists():
        candidate = quarantine / f"{stem}.{digest}.{counter}"
        counter += 1
    return candidate


def quarantine_source(source: Path, quarantine: Path) -> str:
    quarantine.mkdir(parents=True, exist_ok=True)
    target = _quarantine_name(source, quarantine)
    if source.is_file():
        shutil.copyfile(source, target)
    else:
        shutil.copytree(source, target)
    return target.name


def import_sources(input_path: Path, output_path: Path) -> dict[str, int]:
    if not input_path.exists():
        raise FileNotFoundError(f"input does not exist: {input_path}")
    output_path.mkdir(parents=True, exist_ok=True)
    quarantine = output_path / "quarantine"
    quarantine.mkdir(exist_ok=True)
    counts = {"archives": 0, "imported": 0, "quarantined": 0}
    conn = sqlite3.connect(output_path / "diary.db")
    try:
        init_db(conn)
        if input_path.is_file():
            sources = [input_path]
        elif (input_path / "meta.json").is_file():
            sources = [input_path]
        else:
            sources = sorted([p for p in input_path.iterdir() if p.is_file() and p.suffix.lower() == ".zip"] + [p for p in input_path.iterdir() if p.is_dir() and (p / "meta.json").is_file()], key=lambda p: p.name)
        log_lines: list[str] = []
        for source in sources:
            counts["archives"] += 1
            stamp = dt.datetime.now(dt.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
            try:
                files = read_zip(source) if source.is_file() else read_extracted_dir(source)
                checked = validate_archive(files)
                decision = simulate_import(conn, checked)
                if decision["conflict"]:
                    raise ArchiveError("CONFLICT: " + str(decision["conflict"]))
                with conn:
                    apply_import(conn, checked, decision)
                counts["imported"] += 1
                log_lines.append(
                    f"{stamp} OK archive={source.name} new={decision['new']} updated={decision['updated']} same={decision['same']} oldSkipped={decision['old_skipped']} meta={decision['meta']} plan={decision['plan']} nights={len(checked['nights'])}"
                )
            except ArchiveError as error:
                qname = quarantine_source(source, quarantine)
                counts["quarantined"] += 1
                log_lines.append(f"{stamp} QUARANTINED archive={source.name} copy={qname} reason={error}")
            except Exception as error:  # never include record values in the log
                qname = quarantine_source(source, quarantine)
                counts["quarantined"] += 1
                log_lines.append(f"{stamp} QUARANTINED archive={source.name} copy={qname} reason=unexpected:{type(error).__name__}")
        csv_target = output_path / "sleep_diary.csv"
        csv_tmp = output_path / "sleep_diary.csv.tmp"
        csv_tmp.write_bytes(csv_bytes(conn))
        csv_tmp.replace(csv_target)
        with (output_path / "import_log.txt").open("a", encoding="utf-8", newline="\n") as log:
            for line in log_lines:
                log.write(line + "\n")
        return counts
    finally:
        conn.close()


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Import sleep diary ZIP snapshots (read-only input).")
    parser.add_argument("--input", type=Path, default=DEFAULT_INPUT)
    parser.add_argument("--output", type=Path, default=DEFAULT_OUTPUT)
    args = parser.parse_args(argv)
    try:
        counts = import_sources(args.input, args.output)
    except Exception as e:
        print(f"import failed: {type(e).__name__}: {e}", file=sys.stderr)
        return 2
    print(f"archives={counts['archives']} imported={counts['imported']} quarantined={counts['quarantined']}")
    return 0 if counts["quarantined"] == 0 else 1


if __name__ == "__main__":
    raise SystemExit(main())
