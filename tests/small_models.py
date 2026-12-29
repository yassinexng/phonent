#!/usr/bin/env python3
"""Nightly CPU test of the first reply or tool choice. Never execute a tool."""
import hashlib, json, os, re, shutil, sys, time
from datetime import datetime
from pathlib import Path
from urllib.request import urlopen

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))
from tools.reliability import TESTS, judge

APP = ROOT / "app/src/main/java/local/phonent"
MODEL = json.loads((ROOT / "tests/small_model.json").read_text())
BUILD = ROOT / "build"
RUNS = 3
LIMIT = 35 * 60  # Seconds. The workflow stops at 45 minutes and would lose everything.

def verified(path):
    if not path.is_file() or path.stat().st_size != MODEL["bytes"]: return False
    digest = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""): digest.update(chunk)
    return digest.hexdigest() == MODEL["sha256"]

def download():
    BUILD.mkdir(exist_ok=True)
    path = BUILD / "small-model.litertlm"
    if verified(path): return path
    temp = path.with_suffix(".part")
    try:
        with urlopen(MODEL["url"], timeout=120) as source, temp.open("wb") as out:
            shutil.copyfileobj(source, out)
        if not verified(temp):
            sys.exit("Wrong model size or SHA-256. Check the pinned revision in tests/small_model.json.")
        return temp.replace(path)
    finally:
        temp.unlink(missing_ok=True)

def specs():
    # Mirror Spec.json(): the first map is parameters, later maps are choices.
    source = (APP / "Tools.kt").read_text()
    block = source.split("private val specs = listOf(", 1)[1].split("\n    )", 1)[0]
    for spec in block.split("Spec(")[1:]:
        # The description comes last. A short name and the words that pick the tool stand before it.
        match = re.match(r'"(\w+)",\s*(?:"[^"]*",\s*)*?"([^"]*)",\s*(?:mapOf|emptyMap)\(((?:"[^"]*"|[^")])*)\)', spec, re.S)
        if not match: raise ValueError("Cannot read a tool in Tools.kt")
        name, about, params = match.groups()
        props = {}
        for key, kind, text in re.findall(r'"(\w+)"\s+to\s+"(\w+)\|([^"]*)"', params):
            props[key] = {"type": kind, "description": re.sub(r'\$\{.*\}', 'the available choices', text.split('|')[0])}
        optional = re.search(r'setOf\((.*?)\)', spec, re.S)
        keys = re.findall(r'"(\w+)"', optional[1]) if optional else []
        if len(props) != len(re.findall(r'"\s+to\s+"', params)) or not set(keys) <= props.keys():
            raise ValueError(f"Cannot read parameters for {name} in Tools.kt")
        yield {"name": name, "description": about, "parameters": {
            "type": "object", "properties": props, "required": [k for k in props if k not in keys]}}

def rules():
    block = (APP / "Brain.kt").read_text().split("private const val RULES = ", 1)[1].split("\n\n", 1)[0]
    return "".join(json.loads(line.strip().removesuffix(" +")) for line in block.splitlines())

def verdict(test, message, at):
    if any(not re.fullmatch(r"\w+", c.name or "") for c in message.tool_calls): return "invalid tool"
    try:
        calls = [f"{c.name} {json.dumps(c.arguments, allow_nan=False)}" for c in message.tool_calls]
        return judge(test, {"at": at, "calls": calls, "reply": str(message)})
    except (ValueError, TypeError, OverflowError):  # e.g. an invalid reminder time
        return "invalid arguments"

def evaluate(ask):
    rows, start = [], time.monotonic()
    for run in range(1, RUNS + 1):  # Every request once before any request twice.
        for test in TESTS:
            if run > 1 and time.monotonic() - start > LIMIT: return rows
            now = datetime.now()
            message = ask(f"[Now: {now:%A %Y-%m-%d %H:%M}]\n{test['q']}", run)
            wrong = verdict(test, message, now.isoformat())
            rows.append({"id": test["id"], "run": run, "wrong": wrong, "calls": [str((c.name, c.arguments)) for c in message.tool_calls], "said": str(message)[:300]})
            print(f"{time.monotonic() - start:.0f} s", json.dumps(rows[-1], ensure_ascii=False), flush=True)
    return rows

def run_model():
    # https://github.com/google-ai-edge/LiteRT-LM/tree/v0.21.0/python/litert_lm
    import litert_lm as lm

    class Offered(lm.Tool):
        def __init__(self, spec): self.spec = spec
        def get_tool_description(self): return {"type": "function", "function": self.spec}
        def execute(self, param): raise AssertionError("Tools are for scoring only")

    tools = [Offered(spec) for spec in specs()]
    system = lm.Message.system(rules())
    with lm.Engine(str(download()), backend=lm.Backend.CPU()) as engine:
        def ask(prompt, seed):
            with engine.create_conversation(
                messages=[system], tools=tools, automatic_tool_calling=False,
                sampler_config=lm.SamplerConfig(top_k=20, top_p=0.9, temperature=0.2, seed=seed),
                thinking_config=lm.ThinkingConfig(True, 220), max_output_tokens=512,
            ) as chat:
                return chat.send_message(prompt)
        return evaluate(ask)

def score(rows):
    return 100 * sum(not row["wrong"] for row in rows) / len(rows)

def regressed(current, accepted):
    return accepted is not None and current + 2 < accepted

def report(rows, summary):
    current, accepted = score(rows), MODEL["accepted_score"]
    failed = regressed(current, accepted)
    result = {"model": MODEL, "backend": "CPU", "score": current, "regressed": failed, "results": rows}
    (BUILD / "small-model-results.json").write_text(json.dumps(result, indent=2) + "\n")
    baseline = "report only (no accepted score)" if accepted is None else f"accepted: {accepted}%"
    with summary.open("a") as out:
        print(f"## {MODEL['name']} — {current:.2f}% of {len(rows)} tries ({baseline})\n", file=out)
        print("| Request | Correct on GitHub's processor, not a phone | What went wrong |", file=out)
        print("| --- | --- | --- |", file=out)
        for test in TESTS:
            reasons = [r["wrong"] for r in rows if r["id"] == test["id"]]
            bad = "; ".join(filter(None, reasons)) or "–"
            print(f"| {test['id']} | {reasons.count('')}/{len(reasons)} | {bad} |", file=out)
    if failed: sys.exit("Score fell more than 2 percentage points below the accepted score.")

if __name__ == "__main__":
    summary = Path(os.environ["GITHUB_STEP_SUMMARY"])
    report(run_model(), summary)
