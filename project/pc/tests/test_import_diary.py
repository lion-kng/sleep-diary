from __future__ import annotations

import hashlib
import io
import json
import os
import shutil
import sqlite3
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

PC_DIR = Path(__file__).resolve().parents[1]
PROJECT = PC_DIR.parent
sys.path.insert(0, str(PC_DIR))
import import_diary as importer  # noqa: E402

ARTIFACT = PROJECT / "samples" / "sleep_diary_export_20261222-232000-000_abc123.zip"
ACTIVE_SESSION = "3f5a7c2e-1b4d-4e6f-9a8b-7c1d2e3f4a5b"


class ImporterTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp_root = PROJECT / "pc" / ".test-tmp"
        cls.temp_root.mkdir(exist_ok=True)

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory(dir=self.temp_root)
        self.root = Path(self.tmp.name)
        self.input = self.root / "input"
        self.output = self.root / "output"
        self.input.mkdir()
        self._connections = []

    def tearDown(self):
        for conn in self._connections:
            conn.close()
        self.tmp.cleanup()

    def base_files(self):
        with zipfile.ZipFile(ARTIFACT) as zf:
            return {name: zf.read(name) for name in zf.namelist() if not name.endswith("/")}

    def make_zip(self, name, files):
        path = self.input / name
        with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as zf:
            for entry, data in files.items():
                zf.writestr(entry, data)
        return path

    def new_input(self, name):
        path = self.root / name
        path.mkdir()
        return path

    def db(self):
        conn = sqlite3.connect(self.output / "diary.db")
        self._connections.append(conn)
        return conn

    def import_base(self):
        shutil.copyfile(ARTIFACT, self.input / "base.zip")
        return importer.import_sources(self.input, self.output)

    def log(self):
        return (self.output / "import_log.txt").read_text(encoding="utf-8")

    def test_v2_daytime_reference_and_legacy_reexport(self):
        self.import_base()
        files = self.base_files()
        for name, buf in list(files.items()):
            if not name.endswith(".json"):
                continue
            obj = json.loads(buf)
            obj["schema_version"] = 2
            if name.startswith("nights/"):
                obj["data"].update(dict.fromkeys(importer.EXPERIENCE_FIELDS))
            files[name] = json.dumps(obj).encode()
        con = self.db()
        checked = importer.validate_archive(files)
        decision = importer.simulate_import(con, checked)
        self.assertIsNone(decision["conflict"])
        self.assertEqual(2, decision["same"])
        importer.apply_import(con, checked, decision)
        key = "nights/2026-12-23.json"
        e = json.loads(files[key])
        e["revision"] += 1
        e["data"].update(prior_wake_date="2026-12-22", prior_day_sleepiness="often",
                         sleep_difficulties="onset;resleep", final_wake_reason="noise", special_tags="coffee;knee")
        files[key] = json.dumps(e).encode()
        checked = importer.validate_archive(files)
        importer.apply_import(con, checked, importer.simulate_import(con, checked))
        self.assertEqual(("2026-12-22", "often", "2026-12-23"),
                         con.execute("SELECT * FROM daytime_reports").fetchone())
        self.assertIn(b"coffee;knee", importer.csv_bytes(con))
        e["data"]["sleep_difficulties"] = "none;early"
        files[key] = json.dumps(e).encode()
        with self.assertRaises(importer.ArchiveError):
            importer.validate_archive(files)

    def test_v2_wake_reasons_cold_stomach_discomfort_and_legacy_discomfort_compat(self):
        v1_files = self.base_files()
        key = "nights/2026-12-23.json"
        for v2_only in ("cold", "stomach_discomfort", "discomfort"):
            bad_v1 = dict(v1_files)
            e1 = json.loads(bad_v1[key])
            e1["data"]["final_wake_reason"] = v2_only
            bad_v1[key] = json.dumps(e1).encode()
            with self.assertRaises(importer.ArchiveError):
                importer.validate_archive(bad_v1)

        v2_files = {}
        for name, buf in v1_files.items():
            if not name.endswith(".json"):
                v2_files[name] = buf
                continue
            obj = json.loads(buf)
            obj["schema_version"] = 2
            if name.startswith("nights/"):
                obj["data"].update(dict.fromkeys(importer.EXPERIENCE_FIELDS))
            v2_files[name] = json.dumps(obj).encode()

        rev = json.loads(v2_files[key])["revision"]
        for idx, reason in enumerate(("discomfort", "cold", "stomach_discomfort"), start=1):
            cur = dict(v2_files)
            e2 = json.loads(cur[key])
            e2["revision"] = rev + idx
            e2["data"]["final_wake_reason"] = reason
            cur[key] = json.dumps(e2).encode()
            inp = self.new_input(f"wake_{reason}")
            with zipfile.ZipFile(inp / f"{reason}.zip", "w", zipfile.ZIP_DEFLATED) as zf:
                for entry, data in cur.items():
                    zf.writestr(entry, data)
            counts = importer.import_sources(inp, self.output)
            self.assertEqual({"archives": 1, "imported": 1, "quarantined": 0}, counts)
            conn = self.db()
            stored = conn.execute(
                "SELECT json_extract(data_json, '$.final_wake_reason') FROM nights WHERE wake_date='2026-12-23'"
            ).fetchone()[0]
            self.assertEqual(reason, stored)
            csv_text = (self.output / "sleep_diary.csv").read_bytes().decode("utf-8-sig")
            self.assertIn(f",{reason},", csv_text)

        invalid_v2 = dict(v2_files)
        e_bad = json.loads(invalid_v2[key])
        e_bad["data"]["final_wake_reason"] = "stomach"
        invalid_v2[key] = json.dumps(e_bad).encode()
        with self.assertRaises(importer.ArchiveError):
            importer.validate_archive(invalid_v2)

    def test_app_generated_zip_end_to_end_counts_tombstone_csv_log_and_readonly_input(self):
        source = self.input / "from-app.zip"
        shutil.copyfile(ARTIFACT, source)
        before = hashlib.sha256(source.read_bytes()).hexdigest()
        counts = importer.import_sources(self.input, self.output)
        self.assertEqual({"archives": 1, "imported": 1, "quarantined": 0}, counts)
        self.assertEqual(before, hashlib.sha256(source.read_bytes()).hexdigest())
        self.assertTrue((self.output / "diary.db").is_file())
        conn = self.db()
        rows = conn.execute("SELECT wake_date,revision,deleted_at FROM nights ORDER BY wake_date").fetchall()
        self.assertEqual([("2026-12-23", 3, None), ("2026-12-24", 2, "2026-12-24T09:00:00+08:00")], rows)
        self.assertEqual(6, conn.execute("SELECT count(*) FROM captures").fetchone()[0])
        self.assertEqual(1, conn.execute("SELECT count(*) FROM captures WHERE night_wake_date IS NULL").fetchone()[0])
        self.assertEqual(2, conn.execute("SELECT meta_revision FROM meta WHERE id=1").fetchone()[0])
        raw_csv = (self.output / "sleep_diary.csv").read_bytes()
        self.assertTrue(raw_csv.startswith(b"\xef\xbb\xbf"))
        text = raw_csv.decode("utf-8-sig")
        self.assertIn("\r\n", text)
        lines = text.split("\r\n")
        self.assertEqual(32, len(lines[0].split(",")))
        self.assertEqual(2, len([line for line in lines if line]))  # header + active only
        self.assertIn("2026-12-23", text)
        self.assertNotIn("2026-12-24", text)  # tombstone not in CSV
        self.assertIn("刷手机、回消息", text)  # CSV is data output
        log = self.log()
        self.assertIn("OK archive=from-app.zip new=2", log)
        for sensitive in ("刷手机", "回消息", "睡意", "困倦", "膝痛"):
            self.assertNotIn(sensitive, log)
        self.assertTrue((self.output / "quarantine").is_dir())

    def test_duplicate_import_is_idempotent(self):
        first = self.import_base()
        self.assertEqual(1, first["imported"])
        first_csv = (self.output / "sleep_diary.csv").read_bytes()
        second = importer.import_sources(self.input, self.output)
        self.assertEqual(1, second["imported"])
        self.assertEqual(0, second["quarantined"])
        conn = self.db()
        self.assertEqual(2, conn.execute("SELECT count(*) FROM nights").fetchone()[0])
        self.assertEqual(6, conn.execute("SELECT count(*) FROM captures").fetchone()[0])
        self.assertEqual(first_csv, (self.output / "sleep_diary.csv").read_bytes())
        self.assertEqual(2, conn.execute("SELECT meta_revision FROM meta WHERE id=1").fetchone()[0])
        self.assertEqual(2, self.log().count("OK archive=base.zip"))
        self.assertIn("same=2", self.log().splitlines()[-1])

    def test_newer_revision_updates_and_late_older_revision_never_regresses(self):
        base = self.base_files()
        newer = dict(base)
        active = json.loads(newer["nights/2026-12-23.json"])
        active["revision"] = 4
        active["updated_at"] = "2026-12-23T15:00:00+08:00"
        active["data"]["notes"] = "新修订"
        newer["nights/2026-12-23.json"] = json.dumps(active, ensure_ascii=False).encode()
        self.make_zip("a_new.zip", newer)
        first = importer.import_sources(self.input, self.output)
        self.assertEqual(1, first["imported"])
        conn = self.db()
        self.assertEqual((4, "新修订"), conn.execute("SELECT revision, json_extract(data_json,'$.notes') FROM nights WHERE wake_date='2026-12-23'").fetchone())
        old_input = self.new_input("old")
        shutil.copyfile(ARTIFACT, old_input / "b_old.zip")
        second = importer.import_sources(old_input, self.output)
        self.assertEqual(0, second["quarantined"])
        self.assertIn("oldSkipped=1", self.log().splitlines()[-1])
        self.assertEqual((4, "新修订"), conn.execute("SELECT revision, json_extract(data_json,'$.notes') FROM nights WHERE wake_date='2026-12-23'").fetchone())
        self.assertEqual("2026-12-23", conn.execute("SELECT max(wake_date) FROM nights WHERE deleted_at IS NULL").fetchone()[0])

    def test_same_revision_canonical_same_is_idempotent_but_different_content_quarantines(self):
        self.import_base()
        bad = self.base_files()
        active = json.loads(bad["nights/2026-12-23.json"])
        active["data"]["notes"] = "同修订不同正文"
        bad["nights/2026-12-23.json"] = json.dumps(active, ensure_ascii=False).encode()
        bad_input = self.new_input("conflict")
        with zipfile.ZipFile(bad_input / "conflict.zip", "w", zipfile.ZIP_DEFLATED) as zf:
            for name, data in bad.items():
                zf.writestr(name, data)
        result = importer.import_sources(bad_input, self.output)
        self.assertEqual(1, result["quarantined"])
        conn = self.db()
        self.assertEqual((3, None), conn.execute("SELECT revision, json_extract(data_json,'$.notes') FROM nights WHERE wake_date='2026-12-23'").fetchone())
        self.assertTrue((self.output / "quarantine" / "conflict.zip").is_file())
        log = self.log()
        self.assertIn("CONFLICT", log)
        self.assertNotIn("同修订不同正文", log)

    def test_corrupt_unknown_schema_bad_type_derived_epoch_and_ref_are_quarantined(self):
        corrupt_input = self.new_input("corrupt")
        (corrupt_input / "a_garbage.zip").write_bytes(b"not a zip")
        bad_schema = self.base_files()
        meta = json.loads(bad_schema["meta.json"])
        meta["schema_version"] = 2
        bad_schema["meta.json"] = json.dumps(meta).encode()
        with zipfile.ZipFile(corrupt_input / "b_schema.zip", "w") as zf:
            for name, data in bad_schema.items():
                zf.writestr(name, data)
        variants = []
        for label, mutate in (
            ("c_type", lambda e: e["data"].__setitem__("sleepiness_0_10", "7")),
            ("d_derived", lambda e: e["data"].__setitem__("case_a", "no")),
            ("e_epoch", lambda e: e["captures"][0].__setitem__("occurred_epoch_ms", e["captures"][0]["occurred_epoch_ms"] + 1)),
            ("f_ref", lambda e: e["captures"][2].__setitem__("ref_capture_id", "00000000-0000-4000-8000-000000000000")),
        ):
            files = self.base_files()
            env = json.loads(files["nights/2026-12-23.json"])
            mutate(env)
            files["nights/2026-12-23.json"] = json.dumps(env, ensure_ascii=False).encode()
            with zipfile.ZipFile(corrupt_input / f"{label}.zip", "w") as zf:
                for name, data in files.items():
                    zf.writestr(name, data)
            variants.append(label)
        result = importer.import_sources(corrupt_input, self.output)
        self.assertEqual({"archives": 6, "imported": 0, "quarantined": 6}, result)
        conn = self.db()
        self.assertEqual(0, conn.execute("SELECT count(*) FROM nights").fetchone()[0])
        self.assertEqual(0, conn.execute("SELECT count(*) FROM captures").fetchone()[0])
        log = self.log()
        self.assertEqual(6, log.count("QUARANTINED"))
        self.assertNotIn("同修订不同正文", log)
        self.assertNotIn("刷手机", log)

    def test_zip_traversal_duplicate_and_expansion_are_quarantined_before_extract(self):
        bad_input = self.new_input("unsafe")
        with zipfile.ZipFile(bad_input / "traversal.zip", "w") as zf:
            zf.writestr("meta.json", self.base_files()["meta.json"])
            zf.writestr("../outside.txt", b"must not be written")
        with zipfile.ZipFile(bad_input / "absolute.zip", "w") as zf:
            zf.writestr("meta.json", self.base_files()["meta.json"])
            zf.writestr("/tmp/outside.txt", b"must not be written")
        with zipfile.ZipFile(bad_input / "duplicate.zip", "w") as zf:
            zf.writestr("meta.json", self.base_files()["meta.json"])
            zf.writestr("meta.json", self.base_files()["meta.json"])
        with zipfile.ZipFile(bad_input / "bomb.zip", "w", zipfile.ZIP_DEFLATED) as zf:
            zf.writestr("meta.json", b"0" * (importer.MAX_ENTRY_BYTES + 1))
        result = importer.import_sources(bad_input, self.output)
        self.assertEqual({"archives": 4, "imported": 0, "quarantined": 4}, result)
        self.assertFalse((self.root / "outside.txt").exists())
        self.assertFalse(Path("/tmp/outside.txt").exists())
        self.assertFalse((self.output / "nights").exists())
        log = self.log()
        self.assertEqual(4, log.count("QUARANTINED"))
        self.assertIn("unsafe ZIP path", log)
        self.assertIn("too large", log)
        self.assertIn("duplicate ZIP entry", log)

    def test_tombstone_is_stored_and_higher_revision_can_explicitly_reactivate(self):
        self.import_base()
        files = self.base_files()
        tomb = json.loads(files["nights/2026-12-24.json"])
        self.assertEqual("2026-12-24T09:00:00+08:00", tomb["deleted_at"])
        tomb["revision"] = 3
        tomb["deleted_at"] = None
        tomb["updated_at"] = "2026-12-25T08:00:00+08:00"
        files["nights/2026-12-24.json"] = json.dumps(tomb, ensure_ascii=False).encode()
        reactivate = self.new_input("reactive")
        with zipfile.ZipFile(reactivate / "reactivated.zip", "w", zipfile.ZIP_DEFLATED) as zf:
            for name, data in files.items():
                zf.writestr(name, data)
        result = importer.import_sources(reactivate, self.output)
        self.assertEqual(1, result["imported"])
        conn = self.db()
        self.assertEqual((3, None), conn.execute("SELECT revision,deleted_at FROM nights WHERE wake_date='2026-12-24'").fetchone())
        csv = (self.output / "sleep_diary.csv").read_bytes().decode("utf-8-sig")
        self.assertIn("2026-12-24", csv)
        self.assertEqual(2, len([line for line in csv.split("\r\n") if line]) - 1)

    def test_v2_tombstone_then_revived_record_updates_cleanly_without_quarantine(self):
        v1 = self.base_files()
        v2 = {}
        for name, buf in v1.items():
            if not name.endswith(".json"):
                v2[name] = buf
                continue
            obj = json.loads(buf)
            obj["schema_version"] = 2
            if name.startswith("nights/"):
                obj["data"].update(dict.fromkeys(importer.EXPERIENCE_FIELDS))
            v2[name] = json.dumps(obj, ensure_ascii=False).encode()

        # Archive 1: 2026-12-24 is a tombstone at rev=2 with an old session capture,
        # plus an in-progress reviving session in work/in_progress.json.
        old_session = "11111111-1111-4111-8111-111111111111"
        new_session = "22222222-2222-4222-8222-222222222222"
        old_mark_id = "11111111-1111-4111-8111-aaaaaaaaaaa1"
        old_confirm_id = "11111111-1111-4111-8111-aaaaaaaaaaa2"
        new_start_id = "22222222-2222-4222-8222-bbbbbbbbbbb1"
        new_mark_id = "22222222-2222-4222-8222-bbbbbbbbbbb2"
        new_confirm_id = "22222222-2222-4222-8222-bbbbbbbbbbb3"

        def make_cap(cid, sid, kind, occurred, ms, ref=None):
            return {
                "id": cid,
                "session_id": sid,
                "kind": kind,
                "occurred_at": occurred,
                "occurred_epoch_ms": ms,
                "offset_minutes": 480,
                "zone_id": "Asia/Shanghai",
                "local_wall": occurred[:-6],
                "recorded_at": occurred,
                "ref_capture_id": ref,
            }

        old_caps = [
            make_cap(old_mark_id, old_session, "wake_marked", "2026-12-24T08:00:00+08:00", 1798070400000),
            make_cap(old_confirm_id, old_session, "wake_confirmed", "2026-12-24T08:00:00+08:00", 1798070400000, old_mark_id),
        ]
        new_start_cap = make_cap(new_start_id, new_session, "attempt_started", "2026-12-24T09:30:00+08:00", 1798075800000)

        tomb_files = dict(v2)
        tomb = json.loads(tomb_files["nights/2026-12-24.json"])
        tomb["revision"] = 2
        tomb["deleted_at"] = "2026-12-24T09:00:00+08:00"
        tomb["data"].update(notes="已删除旧记录", prior_wake_date="2026-12-23", prior_day_sleepiness="often")
        tomb["captures"] = old_caps
        tomb_files["nights/2026-12-24.json"] = json.dumps(tomb, ensure_ascii=False).encode()
        tomb_files["work/in_progress.json"] = json.dumps(
            {
                "schema_version": 2,
                "draft": None,
                "session": {
                    "session_id": new_session,
                    "attempt_started_at": "2026-12-24T09:30:00+08:00",
                    "target_wake_date": "2026-12-24",
                    "candidate_wake_at": None,
                    "work_fields": None,
                },
                "captures": [new_start_cap],
            },
            ensure_ascii=False,
        ).encode()

        in1 = self.new_input("tomb_v2")
        with zipfile.ZipFile(in1 / "01_tombstone.zip", "w", zipfile.ZIP_DEFLATED) as zf:
            for name, data in tomb_files.items():
                zf.writestr(name, data)
        res1 = importer.import_sources(in1, self.output)
        self.assertEqual({"archives": 1, "imported": 1, "quarantined": 0}, res1)
        conn = self.db()
        self.assertEqual(
            (2, "2026-12-24T09:00:00+08:00"),
            conn.execute("SELECT revision, deleted_at FROM nights WHERE wake_date='2026-12-24'").fetchone(),
        )
        self.assertEqual([], conn.execute("SELECT * FROM daytime_reports").fetchall())
        csv1 = (self.output / "sleep_diary.csv").read_bytes().decode("utf-8-sig")
        self.assertNotIn("2026-12-24", csv1)

        # Archive 2: same date revived at rev=3 with deleted_at=None, new answers, and both sessions' captures.
        revived_files = dict(tomb_files)
        revived = json.loads(revived_files["nights/2026-12-24.json"])
        revived["revision"] = 3
        revived["deleted_at"] = None
        revived["updated_at"] = "2026-12-24T11:30:00+08:00"
        revived["data"].update(
            attempt_start_time="09:30",
            final_wake_time="11:30",
            sleep_quality="good",
            rested="fresh",
            prior_wake_date="2026-12-23",
            prior_day_sleepiness="alert",
            notes="删除后重新记录",
        )
        revived["captures"] = old_caps + [
            new_start_cap,
            make_cap(new_mark_id, new_session, "wake_marked", "2026-12-24T11:30:00+08:00", 1798083000000),
            make_cap(new_confirm_id, new_session, "wake_confirmed", "2026-12-24T11:30:00+08:00", 1798083000000, new_mark_id),
        ]
        revived_files["nights/2026-12-24.json"] = json.dumps(revived, ensure_ascii=False).encode()
        revived_files.pop("work/in_progress.json", None)

        in2 = self.new_input("revived_v2")
        with zipfile.ZipFile(in2 / "02_revived.zip", "w", zipfile.ZIP_DEFLATED) as zf:
            for name, data in revived_files.items():
                zf.writestr(name, data)
        res2 = importer.import_sources(in2, self.output)
        self.assertEqual({"archives": 1, "imported": 1, "quarantined": 0}, res2)
        self.assertIn("updated=1", self.log().splitlines()[-1])
        self.assertEqual(
            (3, None, "删除后重新记录", "good"),
            conn.execute(
                "SELECT revision, deleted_at, json_extract(data_json,'$.notes'), json_extract(data_json,'$.sleep_quality') FROM nights WHERE wake_date='2026-12-24'"
            ).fetchone(),
        )
        self.assertEqual(
            5,
            conn.execute("SELECT count(*) FROM captures WHERE night_wake_date='2026-12-24'").fetchone()[0],
        )
        self.assertEqual(
            [("2026-12-23", "alert", "2026-12-24")],
            conn.execute("SELECT * FROM daytime_reports").fetchall(),
        )
        csv2 = (self.output / "sleep_diary.csv").read_bytes().decode("utf-8-sig")
        self.assertIn("2026-12-24", csv2)
        self.assertIn("删除后重新记录", csv2)

        # Re-importing the older tombstone archive afterward must not regress or clear capture linkage.
        res3 = importer.import_sources(in1, self.output)
        self.assertEqual({"archives": 1, "imported": 1, "quarantined": 0}, res3)
        self.assertIn("oldSkipped=1", self.log().splitlines()[-1])
        self.assertEqual(
            (3, None),
            conn.execute("SELECT revision, deleted_at FROM nights WHERE wake_date='2026-12-24'").fetchone(),
        )
        self.assertEqual(
            "2026-12-24",
            conn.execute("SELECT night_wake_date FROM captures WHERE id=?", (new_start_id,)).fetchone()[0],
        )

    def test_meta_and_plan_global_revisions_are_monotonic_and_conflicts_quarantine(self):
        files = self.base_files()
        plan = {"schema_version": 1, "plan_revision": 1, "scheme": "02"}
        files["trial_plan.json"] = json.dumps(plan).encode()
        self.make_zip("plan1.zip", files)
        self.assertEqual(1, importer.import_sources(self.input, self.output)["imported"])
        conn = self.db()
        self.assertEqual(1, conn.execute("SELECT plan_revision FROM trial_plan").fetchone()[0])

        higher = dict(files)
        higher["trial_plan.json"] = json.dumps({**plan, "plan_revision": 2, "scheme": "03"}).encode()
        higher["meta.json"] = json.dumps({**json.loads(files["meta.json"]), "meta_revision": 3}, ensure_ascii=False).encode()
        inp = self.new_input("higher")
        with zipfile.ZipFile(inp / "higher.zip", "w", zipfile.ZIP_DEFLATED) as zf:
            for name, data in higher.items():
                zf.writestr(name, data)
        self.assertEqual(1, importer.import_sources(inp, self.output)["imported"])
        self.assertEqual(3, conn.execute("SELECT meta_revision FROM meta").fetchone()[0])
        self.assertEqual(2, conn.execute("SELECT plan_revision FROM trial_plan").fetchone()[0])

        old_in = self.new_input("older")
        shutil.copyfile(self.input / "plan1.zip", old_in / "plan1.zip")
        self.assertEqual(1, importer.import_sources(old_in, self.output)["imported"])
        self.assertIn("meta=old_skipped", self.log().splitlines()[-1])
        self.assertIn("plan=old_skipped", self.log().splitlines()[-1])
        self.assertEqual(3, conn.execute("SELECT meta_revision FROM meta").fetchone()[0])
        self.assertEqual(2, conn.execute("SELECT plan_revision FROM trial_plan").fetchone()[0])

        diff_plan = dict(higher)
        diff_plan["trial_plan.json"] = json.dumps({**plan, "plan_revision": 2, "scheme": "different"}).encode()
        conflict_plan_in = self.new_input("plan_conflict")
        with zipfile.ZipFile(conflict_plan_in / "badplan.zip", "w", zipfile.ZIP_DEFLATED) as zf:
            for name, data in diff_plan.items():
                zf.writestr(name, data)
        result = importer.import_sources(conflict_plan_in, self.output)
        self.assertEqual(1, result["quarantined"])
        self.assertIn("same plan_revision", self.log())
        self.assertEqual(2, conn.execute("SELECT plan_revision FROM trial_plan").fetchone()[0])
        self.assertEqual("03", json.loads(conn.execute("SELECT plan_json FROM trial_plan").fetchone()[0])["scheme"])

        diff_meta = dict(higher)
        m = json.loads(diff_meta["meta.json"])
        m["app_version"] = "same-revision-different-metadata"
        diff_meta["meta.json"] = json.dumps(m).encode()
        conflict_meta_in = self.new_input("meta_conflict")
        with zipfile.ZipFile(conflict_meta_in / "badmeta.zip", "w", zipfile.ZIP_DEFLATED) as zf:
            for name, data in diff_meta.items():
                zf.writestr(name, data)
        self.assertEqual(1, importer.import_sources(conflict_meta_in, self.output)["quarantined"])
        self.assertIn("same meta_revision", self.log())
        self.assertEqual(3, conn.execute("SELECT meta_revision FROM meta").fetchone()[0])

    def test_extracted_directory_is_supported_and_matches_zip_counts(self):
        extracted = self.input / "extracted"
        with zipfile.ZipFile(ARTIFACT) as zf:
            zf.extractall(extracted)
        counts = importer.import_sources(self.input, self.output)
        self.assertEqual({"archives": 1, "imported": 1, "quarantined": 0}, counts)
        conn = self.db()
        self.assertEqual(2, conn.execute("SELECT count(*) FROM nights").fetchone()[0])
        self.assertEqual(6, conn.execute("SELECT count(*) FROM captures").fetchone()[0])
        self.assertTrue((self.output / "diary.db").exists())

    def test_repeated_quarantine_of_invalid_dir_and_zip_does_not_collide_or_abort(self):
        bad_dir = self.input / "bad_extract"
        bad_dir.mkdir()
        (bad_dir / "meta.json").write_text("{not valid json", encoding="utf-8")
        (self.input / "bad.zip").write_bytes(b"corrupt")
        shutil.copyfile(ARTIFACT, self.input / "z_valid.zip")

        for _ in range(3):
            counts = importer.import_sources(self.input, self.output)
            self.assertEqual({"archives": 3, "imported": 1, "quarantined": 2}, counts)

        q_items = sorted(p.name for p in (self.output / "quarantine").iterdir())
        self.assertEqual(3, sum(1 for name in q_items if name.startswith("bad_extract.dir")))
        self.assertEqual(3, sum(1 for name in q_items if name.startswith("bad.zip")))
        self.assertFalse((self.output / "sleep_diary.csv.tmp").exists())
        self.assertTrue((self.output / "sleep_diary.csv").is_file())


if __name__ == "__main__":
    unittest.main(verbosity=2)
