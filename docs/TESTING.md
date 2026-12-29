# Testing Phonent

Run these commands from the top of the project.

## Android app

Use JDK 21, Android SDK 36 and Android build tools 36.0.0. The project includes Gradle.

```sh
./gradlew test assembleDebug
```

This runs the app's unit tests on your computer and builds the debug APK. They cover
things like tool permissions, quick answers, undo and backup. You don't need a phone.

## Phonent for PC

Use Python 3.10 or newer on Linux, or 3.12 or newer on Windows. The tests use a fake model server.

Linux:

```sh
python3 -m venv .venv
.venv/bin/python -m pip install -r pc/requirements.txt
.venv/bin/python -m unittest pc.test_pc
```

Windows, in PowerShell:

```powershell
py -m venv .venv
.venv\Scripts\python -m pip install -r pc\requirements.txt
.venv\Scripts\python -m unittest pc.test_pc
```

These tests check access to the PC window, pairing codes, encrypted connections, replies
that arrive in parts and what happens when a connection breaks.

## Phone to computer

[PC connection](../.github/workflows/pc.yml) runs on every pull request and every push to
`main` or a `work` branch, on Linux and on Windows. On each system it runs the PC tests,
builds the program and starts it with a stand-in for Ollama. A separate reader, ZXing,
reads the picture of the code, and the test compares it with the link the program offers.
Then the two systems differ:

- **Linux**: an Android 15 virtual phone with the debug app opens the link, taps Connect,
  asks questions and waits for the replies on its screen. The link is opened directly;
  no camera is used.
- **Windows**: the app's own connection code runs on the computer under Robolectric and
  talks to `Phonent.exe`. It also checks the message shown when the computer can't be
  reached. This is not a phone, not even a virtual one.

Both check that a wrong certificate is refused, that a replaced code stops working, that
turning sharing off cuts the phone off, and that it works again afterwards.

To check the code and the program on your own computer, [build the program](PC.md#install-and-check-the-download)
with Python 3.13, close Ollama (the stand-in uses its port), and run this in the same environment:

```sh
python -m pip install --only-binary=:all: --require-hashes -r tests/qr-requirements.txt
python tests/pc_connection.py dist/Phonent
```

On Windows, use `dist/Phonent.exe`. The full phone test needs a virtual phone and is meant for GitHub.

These tests don't cover a real phone or its camera, a real model, macOS, everyday Windows
and Linux desktops, firewall questions or the Windows warning about unsigned programs.

## Small virtual phone

Start one fresh Android emulator in English, without a model. Make sure `adb` is
on your path and no other device is connected. The test looks for the first-run
guide and taps English labels.

To match one of the phones on GitHub, use a Google APIs x86_64 image (API 33), two
cores and 2048 MB of memory. Turn off animations. Build with `-PvirtualPhone` to include
x86_64, then set the screen size and run the test:

```sh
./gradlew assembleDebug -PvirtualPhone
adb shell wm size 720x1600
adb shell wm density 320
python3 tests/small_phone.py app/build/outputs/apk/debug/app-debug.apk
```

The script installs the APK and opens the guide and home screen. It checks two
percentage answers, two alarm requests and the flashlight request. For a poem,
it must say that there is no model. A scripted stand-in then calls one tool and answers.
The script opens an inner page and goes Back, turns the screen sideways and back, checks
that the app uses less than 400 MB and looks for crashes or freezes. Add `report.md`
after the APK path to append the results to a file.

## Checks that need you

`tools/phone-check` walks you through the checks only a phone's owner can do, on a real
phone with the test app. It explains each one and waits for a yes.

## What GitHub checks

[Build and test](../.github/workflows/ci.yml) runs on every pull request and every
push to `main` or a `work` branch:

- `app` runs the app tests, builds the debug APK and fails if it grew by more than 10%.
- `pc` runs the PC tests with Python 3.10 and 3.13.
- `lint` runs Android's own code checks.
- `words` checks that every sentence of the app exists in all four languages.
- `privacy` looks for keys, addresses, phone numbers and personal paths.

[Virtual phones](../.github/workflows/phones.yml) also runs on every pull request to `main` and
every push to `main` or a `work` branch. It starts eight kinds of virtual phone with 2 to 8 GB of memory, from
small phones to tablets, in English, French, Arabic and Spanish. Some are offline, almost
full, restarted, or have the app closed in the background. A scripted stand-in answers in
place of the model.

[PC connection](../.github/workflows/pc.yml) is described under [Phone to computer](#phone-to-computer).

[Check draft release](../.github/workflows/release.yml) runs for version tags. It checks
the signature, checksum and version of the draft APK, and never publishes it.

[Firebase low-memory phones](../.github/workflows/realphones.yml) is started by hand and
skips itself until an account is connected. [Nightly small models](../.github/workflows/nightly.yml)
runs the ten requests of `tests/everyday.json` three times with a 0.6B model on GitHub's processor. It is not a
phone, so the time says nothing; it shows how often a very small model chooses the right action.

The virtual phones have no real model. A virtual phone uses the computer's processor and can't
show how the app will run on a real phone. These checks don't measure phone
speed, heat or battery use.

## How the README table is measured

The [reliability table](../README.md#how-reliable-is-it) comes from a separate
test on a phone with the debug app and a model. [The script](../tools/reliability.py)
tries each of the [10 requests](../tests/everyday.json) 20 times, for 200 tries.

The app records the chosen action instead of carrying it out. The script checks
the action and the details listed for that request. For the translation it checks
the reply and expects no action. It counts misses by reason. Typical time is the
median of the 20 times, rounded to the nearest second. Choosing the right action
doesn't show that it would work.
