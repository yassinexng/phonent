#!/usr/bin/env python3
import json
from pathlib import Path


root = Path(__file__).resolve().parents[1]
baseline = json.loads((root / "tests/size.json").read_text())["debug_apk_bytes"]
apk = root / "app/build/outputs/apk/debug/app-debug.apk"
if not apk.is_file():
    raise SystemExit("Missing debug APK. Run assembleDebug first.")
size = apk.stat().st_size
print(f"Debug APK: {size} bytes (baseline: {baseline})")
if size * 10 > baseline * 11:
    raise SystemExit("Debug APK grew by more than 10%.")
