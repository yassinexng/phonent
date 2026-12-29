#!/usr/bin/env python3
"""Runs tests/everyday.json many times on a connected phone and writes a table.

Needs the debug build ("Phonent test") and a model at /data/local/tmp/phonent/model.litertlm.
Actions are recorded, not carried out, so this measures "chose the right action", never "did it".

  tools/reliability.py run --runs 20      continue until every request has 20 tries
  tools/reliability.py table              print the table from the saved results
"""
import argparse, json, pathlib, re, statistics, subprocess, sys, time
from datetime import datetime, timedelta

ROOT = pathlib.Path(__file__).resolve().parent.parent
TESTS = json.loads((ROOT / "tests/everyday.json").read_text())
APP = "local.phonent.test"
DIR = f"/sdcard/Android/data/{APP}/files"

def phone(*a, wait=30):
    return subprocess.run(["adb", *a], capture_output=True, text=True, timeout=wait).stdout

def judge(test, r):
    """'' when right, otherwise the reason it is wrong."""
    want, calls = test["want"], [c.split(" ", 1) for c in r.get("calls", [])]
    if not want["tool"]:
        if calls: return "used " + calls[0][0] + " instead of answering"
        return "" if re.search(want["reply"], r.get("reply", "")) else "wrong answer"
    if not calls: return "no action"
    if len(calls) > 1: return "extra action: " + ", ".join(c[0] for c in calls)
    name, args = calls[0][0], json.loads(calls[0][1])
    if name != want["tool"]: return "chose " + name
    for key, pattern in want.get("args", {}).items():
        if not re.search(pattern, str(args.get(key, ""))): return "wrong " + key
    if "minutes_from_now" in want:  # Either field is a right way to say it.
        if args.get("in_minutes") not in (None, ""): got = float(args["in_minutes"])
        elif args.get("time"): got = (datetime.fromisoformat(args["time"][:16]) - datetime.fromisoformat(r["at"][:16])) / timedelta(minutes=1)
        else: return "no time"
        if abs(got - want["minutes_from_now"]) > 1: return "wrong time"
    return ""

def battery():
    d = dict(re.findall(r"^  ([\w ]+): (\S+)", phone("shell", "dumpsys battery"), re.M))
    return int(d["level"]), int(d["temperature"]) / 10, d.get("AC powered") == "true" or d.get("USB powered") == "true"

def run(runs, out):
    rows = [json.loads(x) for x in out.read_text().splitlines()] if out.exists() else []
    while True:
        left = [t for t in TESTS if sum(r["id"] == t["id"] for r in rows) < runs]
        if not left: return
        level, heat, power = battery()
        if heat >= 40 or level < (20 if power else 40):
            print(f"resting: {level}%, {heat} C", flush=True); time.sleep(120); continue
        phone("shell", f"rm -f {DIR}/results.jsonl")
        subprocess.run(["adb", "shell", f"cat > {DIR}/tests.json"], input=json.dumps([{"q": t["q"]} for t in left]), text=True, timeout=30)
        begin = phone("shell", "date +%Y-%m-%dT%H:%M:%S").strip()
        phone("shell", f"am start-foreground-service -n {APP}/local.phonent.TestService")
        got, stop = [], time.time() + 90 * len(left) + 120
        while time.time() < stop and not (got and got[-1].get("end")):
            time.sleep(5)
            got = [json.loads(x) for x in phone("shell", f"cat {DIR}/results.jsonl 2>/dev/null").splitlines() if x.endswith("}")]
        clock = datetime.fromisoformat(begin)
        for t, r in zip(left, [g for g in got if "q" in g]):
            r.update(id=t["id"], at=clock.isoformat()); clock += timedelta(milliseconds=r["ms"])
            r["wrong"] = judge(t, r); rows.append(r)
            with out.open("a") as f: f.write(json.dumps(r, ensure_ascii=False) + "\n")
        print(f"{len(rows)} of {runs * len(TESTS)}, {sum(bool(r['wrong']) for r in rows)} wrong, {heat} C", flush=True)
        if not (got and got[-1].get("end")): sys.exit("the phone stopped answering; run again to continue")

def table(out):
    rows = [json.loads(x) for x in out.read_text().splitlines()]
    print("| Request | Tries | Chose the right action | What went wrong | Typical time |\n| --- | --- | --- | --- | --- |")
    for t in TESTS:
        r = [x for x in rows if x["id"] == t["id"]]
        if not r: continue
        why = {}
        for x in r: why[x["wrong"]] = why.get(x["wrong"], 0) + 1
        bad = "; ".join(f"{k} ({v})" for k, v in why.items() if k) or "–"
        print(f"| {t['q']} | {len(r)} | {why.get('', 0)} | {bad} | {statistics.median(x['ms'] for x in r) / 1000:.0f} s |")

p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
p.add_argument("what", choices=["run", "table"]); p.add_argument("--runs", type=int, default=20)
p.add_argument("--out", type=pathlib.Path, default=ROOT / "build/reliability.jsonl")
if __name__ == "__main__":
    a = p.parse_args(); a.out.parent.mkdir(exist_ok=True)
    run(a.runs, a.out) if a.what == "run" else table(a.out)
