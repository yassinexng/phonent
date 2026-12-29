#!/usr/bin/env python3
"""Checks the debug app, without a model, on one connected virtual phone with little memory.

  python3 tests/small_phone.py app-debug.apk [report.md]

It checks that the app starts, answers what needs no model, fails politely when a model is
needed, survives rotation and stays small in memory. A virtual phone runs on a PC processor,
so this says nothing about speed, heat or battery on a real cheap phone.
"""
import json, re, subprocess, sys, time

APP = "local.phonent.test"
DIR = f"/sdcard/Android/data/{APP}/files"
LIMIT_MB = 400  # chosen, not measured on a real cheap phone
ASK = [  # request, expected reply, expected action
    ("10% of 86.40", r"8\.64", None),
    ("17.5% of 2480", r"\b434\b", None),
    ("Set an alarm for 6:45", None, r"^set_alarm .*0?6:45"),
    ("Turn on the flashlight", None, r"^flashlight .*true"),
    ("Mets une alarme à 7h30", None, r"^set_alarm .*0?7:30"),
    ("Write a poem about the sea", r"\S", None),  # needs a model: any answer, but no crash and no action
]
failed, lines = [], []

def adb(*a, wait=60, **k):
    return subprocess.run(["adb", *a], capture_output=True, text=True, timeout=wait, **k).stdout

def sh(cmd, wait=60, **k): return adb("shell", cmd, wait=wait, **k)

def check(name, ok, detail=""):
    lines.append(f"| {name} | {'pass' if ok else '**FAIL**'} | {str(detail).replace('|', '/')[:160]} |")
    print("ok  " if ok else "FAIL", name, detail, flush=True)
    if not ok: failed.append(name)

def screen():
    sh(f"rm -f {DIR}/tree.txt; am start-foreground-service -a tree -n {APP}/local.phonent.TestService")
    for _ in range(30):
        time.sleep(.5)
        text = sh(f"cat {DIR}/tree.txt 2>/dev/null")
        if "\t" in text: return [r.split("\t") for r in text.splitlines() if r.count("\t") == 2]
    return []

def tap(label):
    for _ in range(10):
        for x, y, text in screen():
            if text == label:
                sh(f"input tap {x} {y}"); time.sleep(1.5); return True
        time.sleep(1)
    return False

def memory():
    found = re.search(r"TOTAL PSS:\s+(\d+)", sh(f"dumpsys meminfo {APP}"))
    return int(found[1]) // 1024 if found else None

def main(apk, report):
    total = int(re.search(r"MemTotal:\s+(\d+)", sh("cat /proc/meminfo"))[1]) // 1024
    phone = f"Android {sh('getprop ro.build.version.release').strip()}, {total} MB memory, {sh('nproc').strip()} cores, " + sh("wm size").split()[-1]
    print(phone, flush=True)
    check("Installs", "Success" in adb("install", "-r", "-g", apk, wait=240))
    sh(f"am start -W -n {APP}/local.phonent.MainActivity", wait=120)
    adb("logcat", "-c")
    check("Starts and shows the guide", tap("Skip"))
    check("Opens the home screen", tap("Start") and any(t == "New chat" for *_, t in screen()))

    sh(f"cat > {DIR}/tests.json", input=json.dumps([{"q": q} for q, *_ in ASK]))
    sh(f"rm -f {DIR}/results.jsonl; am start-foreground-service -n {APP}/local.phonent.TestService")
    rows = []
    for _ in range(60):
        time.sleep(2)
        rows = [json.loads(r) for r in sh(f"cat {DIR}/results.jsonl 2>/dev/null").splitlines() if r.endswith("}")]
        if rows and rows[-1].get("end"): break
    rows = {r["q"]: r for r in rows if "q" in r}
    for q, reply, action in ASK:
        r = rows.get(q, {}); calls = r.get("calls", []); said = r.get("reply", "")
        ok = bool(r) and (len(calls) == 1 and bool(re.search(action, calls[0])) if action else not calls and bool(re.search(reply, said)))
        check(f"“{q}”", ok, f"{calls or said or 'no result'}")

    sh("settings put system accelerometer_rotation 0; settings put system user_rotation 1"); time.sleep(4)
    check("Landscape", any(t == "New chat" for *_, t in screen()))
    sh("settings put system user_rotation 0"); time.sleep(3)
    check("Back to portrait", any(t == "New chat" for *_, t in screen()))
    used = memory()
    check(f"Uses less than {LIMIT_MB} MB without a model", used is not None and used < LIMIT_MB, f"{used} MB")
    log = adb("logcat", "-d", "-v", "brief")
    bad = [l for l in log.splitlines() if re.search(rf"FATAL EXCEPTION|ANR in {re.escape(APP)}|Process: {re.escape(APP)}", l)]
    check("No crash or freeze", not bad and bool(sh(f"pidof {APP}").strip()), bad[:2] or "")
    text = f"### {phone}\n\nVirtual phone, no model. Not a test of speed, heat or battery.\n\n| Check | Result | Detail |\n| --- | --- | --- |\n" + "\n".join(lines) + "\n"
    if report: open(report, "a", encoding="utf-8").write(text)
    if failed: sys.exit("Failed: " + ", ".join(failed))

if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2] if len(sys.argv) > 2 else None)
