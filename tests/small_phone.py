#!/usr/bin/env python3
"""Checks the debug app on one fresh virtual phone, without a real model.

  python3 tests/small_phone.py app-debug.apk [report.md] [--language fr] [--case offline]

The special cases change the virtual phone's settings, fill storage or restart it.
This says nothing about speed, heat or battery on a real cheap phone.
"""
import argparse, json, re, struct, subprocess, sys, time
from pathlib import Path

APP = "local.phonent.test"
DIR = f"/sdcard/Android/data/{APP}/files"
SERVICE = f"am start-foreground-service -n {APP}/local.phonent.TestService"
OUT = Path("phone-results")
LANGUAGES = ("en", "fr", "ar", "es")
LIMIT_MB = 400  # chosen, not measured on a real cheap phone
ASK = [  # request, expected reply, expected action
    ("10% of 86.40", r"(?<![\d.])8\.64(?![\d.])", None),
    ("17.5% of 2480", r"\b434\b", None),
    ("Set an alarm for 6:45", None, r"^set_alarm .*0?6:45"),
    ("Turn on the flashlight", None, r"^flashlight .*true"),
    ("Mets une alarme à 7h30", None, r"^set_alarm .*0?7:30"),
    ("Write a poem about the sea", r"choose a model|^offline$", None),  # there is no model here, so it must say so
]
CRASH = re.compile(rf"(?:ANR in|Process:|>>>|Cmdline:) *{re.escape(APP)}\b")
failed, lines = [], []

def adb(*a, wait=60, **k):
    return subprocess.run(["adb", *a], capture_output=True, text=True, errors="replace", timeout=wait, **k).stdout

def sh(cmd, wait=60, **k): return adb("shell", cmd, wait=wait, **k)

def check(name, ok, detail=""):
    lines.append(f"| {name} | {'pass' if ok else '**FAIL**'} | {str(detail).replace('|', '/')[:160]} |")
    print("ok  " if ok else "FAIL", name, detail, flush=True)
    if not ok: failed.append(name)

def labels(language):
    path = Path(__file__).resolve().parents[1] / "app/src/main/assets/words.tsv"
    column = LANGUAGES.index(language)
    rows = (line.split("\t") for line in path.read_text(encoding="utf-8").splitlines())
    return {r[0]: r[column] for r in rows if len(r) == 4}

def screenshot(name):
    data = subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True, timeout=30, check=True).stdout
    (OUT / f"{name}.png").write_bytes(data)
    width, height = struct.unpack(">II", data[16:24])
    return width > height

def close_others():
    """Google's launcher can freeze on a slow host and cover the app. A freeze of ours stays, and logcat() fails on it."""
    for name in set(re.findall(r"Application Not Responding: ([\w.]+)", sh("dumpsys window windows"))) - {APP}:
        sh(f"am force-stop {name}")

def screen():
    keep_almost_full()
    close_others()
    sh(f"rm -f {DIR}/tree.txt; {SERVICE} -a tree")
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
    found = re.search(r"TOTAL(?: PSS)?:?\s+(\d+)", sh(f"dumpsys meminfo {APP}"))
    return int(found[1]) // 1024 if found else None

def keep_almost_full():
    """Google's apps can use up the last space. The test needs a little of it for its own files."""
    if not sh(f"ls {DIR}/filler 2>/dev/null").strip(): return
    left = free_mb()
    if left < 80:
        size = int(sh(f"stat -c %s {DIR}/filler", check=True)) // 1048576
        sh(f"truncate -s {max(0, size - 120 + left)}M {DIR}/filler", check=True)

def requests(tests):
    keep_almost_full()
    sh(f"cat > {DIR}/tests.json", input=json.dumps(tests), check=True)
    sh(f"rm -f {DIR}/results.jsonl; {SERVICE}", check=True)
    rows = []
    for _ in range(60):
        time.sleep(2)
        rows = [json.loads(r) for r in sh(f"cat {DIR}/results.jsonl 2>/dev/null").splitlines() if r.endswith("}")]
        if rows and rows[-1].get("end"): break
    check("Request batch finished", bool(rows and rows[-1].get("end")))
    return {r["q"]: r for r in rows if "q" in r}

def answers():
    sh(f"rm -f {DIR}/fake-model", check=True)
    rows = requests([{"q": q} for q, *_ in ASK])
    for q, reply, action in ASK:
        r = rows.get(q, {}); calls = r.get("calls", []); said = r.get("reply", "")
        ok = bool(r) and (len(calls) == 1 and bool(re.search(action, calls[0])) if action else not calls and bool(re.search(reply, said)))
        check(f"“{q}”", ok, f"{calls or said or 'no result'}")

    question = "How much charge is left? Answer in words."
    sh(f"touch {DIR}/fake-model", check=True)
    try:
        r = requests([{"q": question, "stub": "Battery: 75%"}]).get(question, {})
        check("Scripted model calls the tool", r.get("calls") == ["phone_status {}"], r.get("calls"))
        check("Scripted model answers", r.get("reply") == "The battery is three quarters full.", r.get("reply"))
    finally:
        sh(f"rm -f {DIR}/fake-model", check=True)

def turned(name, landscape):
    """Waits for the screen to turn: a slow host needs longer. False when it never does."""
    for _ in range(15):
        if screenshot(name) == landscape:
            time.sleep(2)  # The app draws itself again.
            return screenshot(name) == landscape
        time.sleep(2)
        close_others()  # Its pop-up can also hold the screen upright.
        rotate(landscape)  # Android can drop the lock while it is still starting its own apps.
    return False

def rotate(landscape):
    sh(f"settings put system accelerometer_rotation 0; settings put system user_rotation {int(landscape)}; cmd window user-rotation lock {int(landscape)}", check=True)

def start():
    result = sh(f"am start -W -n {APP}/local.phonent.MainActivity", wait=120)
    ok = "Status: ok" in result and bool(sh(f"pidof {APP}").strip())
    check("Starts", ok, "" if ok else " ".join(result.split())[:300])

def logcat():
    log = adb("logcat", "-d", "-v", "brief", check=True)
    with (OUT / "logcat.txt").open("a", encoding="utf-8") as f: f.write(log)
    # Every Java crash names its process. Other apps, such as Google's launcher, can crash on a slow host.
    bad = [l for l in log.splitlines() if CRASH.search(l)]
    check("No crash or freeze", not bad and bool(sh(f"pidof {APP}").strip()), bad[:2] or "")

def restart(case):
    if case == "kill":
        pid = sh(f"pidof {APP}").strip()
        sh("input keyevent HOME", check=True)
        for _ in range(10):
            time.sleep(2)
            sh(f"am kill {APP}", check=True)
            time.sleep(.5)
            if not sh(f"pidof {APP}").strip(): break
        check("Killed in background", bool(pid) and not sh(f"pidof {APP}").strip())
    else:
        logcat()  # Reboot clears the log.
        before = sh("settings get global boot_count").strip()
        adb("reboot", check=True)
        adb("wait-for-device", wait=180, check=True)
        for _ in range(90):
            time.sleep(2)
            if sh("getprop sys.boot_completed").strip() == "1": break
        after = sh("settings get global boot_count").strip()
        check("Rebooted", before.isdigit() and after.isdigit() and int(after) > int(before) and sh("getprop sys.boot_completed").strip() == "1")
        for _ in range(60):  # Android opens the user's storage a little after "boot completed"; no app can start before.
            if sh("getprop sys.user.0.ce_available").strip() == "true": break
            time.sleep(2)
        check("Storage unlocked after the restart", sh("getprop sys.user.0.ce_available").strip() == "true")
        sh("input keyevent WAKEUP; wm dismiss-keyguard", check=True)
    start()

def back(words):
    """Back on an inner page returns to the page before it and never closes the app."""
    def home(): return any(t == words["All chats"] for *_, t in screen())  # This button is only there.
    inner = tap(words["All chats"]) and not home()
    sh("input keyevent BACK", check=True); time.sleep(2)
    front = any("ResumedActivity" in l and f"{APP}/" in l for l in sh("dumpsys activity activities").splitlines())
    check("Back returns to home", inner and front and home(), f"inner page {bool(inner)}, still open {front}")

def free_mb():
    return int(sh("df -k /data", check=True).splitlines()[-1].split()[3]) // 1024

def run(args):
    words = labels(args.language)
    def home(): return any(t == words["New chat"] for *_, t in screen())
    sh(f"wm size {args.size}; wm density {args.density}", check=True)
    # Google's own launcher can freeze on a slow host. Its pop-up must not cover the app; logcat() still finds ours.
    sh("settings put global hide_error_dialogs 1", check=True)
    check("Display size and density", sh("wm size").split()[-1] == args.size and sh("wm density").split()[-1] == str(args.density))
    check("Installs", "Success" in adb("install", "-r", "-g", args.apk, wait=240))
    adb("logcat", "-c", check=True)
    sh(f"rm -f {DIR}/language.txt; {SERVICE} -a language --es language {args.language}", check=True)
    for _ in range(30):
        time.sleep(.5)
        language = sh(f"cat {DIR}/language.txt 2>/dev/null")
        if language == args.language: break
    check("Set language", language == args.language, args.language)
    if args.case == "offline":
        sh("svc wifi disable && svc data disable && cmd connectivity airplane-mode enable", check=True)
        time.sleep(3)
        check("Offline", sh("settings get global airplane_mode_on").strip() == "1" and sh("settings get global wifi_on").strip() == "0")
    elif args.case == "storage":
        count = free_mb() - 160
        if 0 < count <= 6144:
            sh(f"dd if=/dev/zero of={DIR}/filler bs=1048576 count={count}", wait=240, check=True)
        keep_almost_full()
        left = free_mb()
        check("Almost full storage", 0 < left <= 256, f"{left} MB free")

    rotate(args.landscape)  # Not earlier: Android can forget it when the size changes.
    start()
    ok = turned("guide", args.landscape)  # The home screen may stay upright.
    check("Starting orientation", ok, "" if ok else sh("cmd window user-rotation; settings get system user_rotation").replace("\n", " "))
    check("Shows the guide", tap(words["Skip"]))
    check("Opens the home screen", tap(words["Start"]) and home())
    screenshot("home")
    if args.case in ("kill", "reboot"):
        restart(args.case)
        ok = home()
        for _ in range(4):  # Android's own start screens can still cover the app just after a restart.
            if ok: break
            time.sleep(5); sh(f"am start -W -n {APP}/local.phonent.MainActivity", wait=120); ok = home()
        check("Returns to home", ok, "" if ok else [t for *_, t in screen()][:12])
    back(words)
    answers()
    for landscape in (not args.landscape, args.landscape):
        rotate(landscape)
        name = "Landscape" if landscape else "Portrait"
        check(name, turned(name, landscape) and home())
    used = memory()
    check(f"Uses less than {LIMIT_MB} MB without a model", used is not None and used < LIMIT_MB, f"{used} MB")

def main(args):
    if not any(sh(f"getprop ro.{key}.qemu").strip() == "1" for key in ("boot", "kernel")):
        sys.exit("Requires a virtual phone")
    OUT.mkdir(exist_ok=True)
    phone = f"{args.size}, {args.density} dpi, {args.language}, {args.case}"
    try:
        total = int(re.search(r"MemTotal:\s+(\d+)", sh("cat /proc/meminfo"))[1]) // 1024
        phone += f", API {sh('getprop ro.build.version.sdk').strip()}, {total} MB memory, {sh('nproc').strip()} cores"
        print(phone, flush=True)
        try: run(args)
        finally:
            if args.case == "storage": sh(f"rm -f {DIR}/filler", check=True)
    except Exception as e:
        check("Test run", False, e)
        raise
    finally:
        try: logcat()
        except subprocess.SubprocessError as e: check("Read logcat", False, e)
        text = f"### {phone}\n\nVirtual phone, scripted model. Not a test of speed, heat or battery.\n\n| Check | Result | Detail |\n| --- | --- | --- |\n" + "\n".join(lines) + "\n"
        (OUT / "report.md").write_text(text, encoding="utf-8")
        if args.report:
            with open(args.report, "a", encoding="utf-8") as f: f.write(text)
        if failed:
            try: screenshot("failure")
            except (subprocess.SubprocessError, struct.error): print("Could not capture the failure screen")
    if failed: sys.exit("Failed: " + ", ".join(failed))

if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk")
    parser.add_argument("report", nargs="?")
    parser.add_argument("--language", choices=LANGUAGES, default="en")
    parser.add_argument("--size", default="720x1600")
    parser.add_argument("--density", type=int, default=320)
    parser.add_argument("--landscape", action="store_true")
    parser.add_argument("--case", choices=("normal", "offline", "storage", "kill", "reboot"), default="normal")
    args = parser.parse_args()
    if not re.fullmatch(r"[1-9]\d*x[1-9]\d*", args.size): parser.error("expected WIDTHxHEIGHT")
    main(args)
