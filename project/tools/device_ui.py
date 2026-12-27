#!/usr/bin/env python3
"""Small adb/uiautomator smoke-test helper (not part of the app runtime)."""
from __future__ import annotations
import argparse
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

sys.stdout.reconfigure(encoding="utf-8")


def adb(*args: str, text: bool = True):
    return subprocess.run(["adb", *args], check=True, capture_output=True, text=text)


def dump(path: str | None = None):
    for attempt in range(4):
        r = subprocess.run(["adb", "shell", "uiautomator", "dump", "/sdcard/smoke_ui.xml"], capture_output=True, text=True, encoding="utf-8", errors="replace")
        if r.returncode == 0 and "dumped" in (r.stdout + r.stderr).lower():
            break
        time.sleep(0.5)
    raw = adb("exec-out", "cat", "/sdcard/smoke_ui.xml", text=False).stdout.decode("utf-8", errors="replace")
    start = raw.find("<?xml")
    if start >= 0:
        raw = raw[start:]
    if path:
        Path(path).write_text(raw, encoding="utf-8")
    try:
        return ET.fromstring(raw)
    except ET.ParseError:
        print(raw[:1000], file=sys.stderr)
        raise


def nodes(root):
    for node in root.iter("node"):
        b = [int(x) for x in re.findall(r"-?\d+", node.attrib.get("bounds", ""))]
        if len(b) == 4:
            x1, y1, x2, y2 = b
            yield node, b, ((x1 + x2) // 2, (y1 + y2) // 2), (x2 - x1) * (y2 - y1)


def cmd_dump(args):
    root = dump(args.file)
    for i, (n, b, c, area) in enumerate(nodes(root)):
        attrs = n.attrib
        text = attrs.get("text", "")
        desc = attrs.get("content-desc", "")
        cls = attrs.get("class", "").split(".")[-1]
        interesting = bool(text or desc or attrs.get("clickable") == "true" or attrs.get("checkable") == "true" or cls in {"EditText", "Switch", "CheckBox", "Button", "RadioButton", "SeekBar"})
        if args.all or (interesting and (not args.text or args.text in text or args.text in desc)):
            flags = []
            for k in ("clickable", "checkable", "checked", "enabled", "focused", "selected", "scrollable", "long-clickable"):
                if attrs.get(k) == "true":
                    flags.append(k)
            value = f"{attrs.get('resource-id','')}|{text}|{desc}|{cls}|{b}|c={c}|area={area}|{','.join(flags)}|hint={attrs.get('hint','')}"
            if args.all or len(value):
                print(f"{i:03d} {value}")
    return 0


def cmd_tap(args):
    root = dump(None)
    matches = []
    for i, (n, b, c, area) in enumerate(nodes(root)):
        a = n.attrib
        text = a.get("text", "")
        desc = a.get("content-desc", "")
        hay = text + "\n" + desc
        ok = (args.exact and (text == args.query or desc == args.query)) or (not args.exact and args.query in hay)
        if ok and a.get("enabled", "true") == "true":
            matches.append((i, n, b, c, area, hay))
    if args.index is not None:
        if args.index >= len(matches):
            print(f"Only {len(matches)} matches", file=sys.stderr)
            return 2
        chosen = matches[args.index]
    elif not matches:
        print(f"No node matching: {args.query}", file=sys.stderr)
        return 2
    else:
        # Prefer a clickable node or the smallest visible matching node.
        clickable = [m for m in matches if m[1].attrib.get("clickable") == "true"]
        chosen = min(clickable or matches, key=lambda m: m[4])
    i, n, b, c, area, hay = chosen
    print(f"tap {c} {hay.replace(chr(10),' / ')[:140]} bounds={b}")
    adb("shell", "input", "tap", str(c[0]), str(c[1]))
    return 0


def cmd_key(args):
    adb("shell", "input", "keyevent", args.key)
    return 0


def cmd_text(args):
    escaped = args.text.replace(" ", "%s")
    adb("shell", "input", "text", escaped)
    return 0


def cmd_swipe(args):
    adb("shell", "input", "swipe", str(args.x1), str(args.y1), str(args.x2), str(args.y2), str(args.duration))
    return 0


def main():
    p = argparse.ArgumentParser()
    sub = p.add_subparsers(dest="cmd", required=True)
    d = sub.add_parser("dump")
    d.add_argument("--file")
    d.add_argument("--all", action="store_true")
    d.add_argument("--text", default="")
    d.set_defaults(func=cmd_dump)
    t = sub.add_parser("tap")
    t.add_argument("query")
    t.add_argument("--index", type=int)
    t.add_argument("--exact", action="store_true")
    t.set_defaults(func=cmd_tap)
    k = sub.add_parser("key")
    k.add_argument("key")
    k.set_defaults(func=cmd_key)
    x = sub.add_parser("text")
    x.add_argument("text")
    x.set_defaults(func=cmd_text)
    s = sub.add_parser("swipe")
    s.add_argument("x1", type=int); s.add_argument("y1", type=int); s.add_argument("x2", type=int); s.add_argument("y2", type=int); s.add_argument("--duration", type=int, default=400)
    s.set_defaults(func=cmd_swipe)
    args = p.parse_args()
    raise SystemExit(args.func(args))


if __name__ == "__main__":
    raise SystemExit(main())
