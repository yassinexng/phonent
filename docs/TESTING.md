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

Use Python 3.10 or newer. The tests use a fake model server.

```sh
python3 -m pip install cryptography
python3 -m unittest pc/test_pc.py
```

These tests check access to the PC window, pairing codes, encrypted connections, replies
that arrive in parts and what happens when a connection breaks.

## Small virtual phone

Start one fresh Android emulator in English, without a model. Make sure `adb` is
on your path and no other device is connected. The test looks for the first-run
guide and taps English labels.

To match GitHub, use a Google APIs x86_64 image (API 33 or 36), two cores and
2048 MB of memory. Turn off animations. Build with `-PvirtualPhone` to include
x86_64, then set the screen size and run the test:

```sh
./gradlew assembleDebug -PvirtualPhone
adb shell wm size 720x1600
adb shell wm density 320
python3 tests/small_phone.py app/build/outputs/apk/debug/app-debug.apk
```

The script installs the APK and opens the guide and home screen. It checks two
percentage answers, two alarm requests and the flashlight request. For a poem,
any nonempty reply with no action passes. It turns the screen sideways and back, checks
that the app uses less than 400 MB and looks for crashes or freezes. Add `report.md`
after the APK path to append the results to a file.

## What GitHub checks

[Build and test](../.github/workflows/test.yml) runs on pull requests and pushes
to `main`. It has three jobs:

- `app` runs the app tests, builds the debug APK and saves it for seven days.
- `pc` runs the PC tests with Python 3.10 and 3.13.
- `small-phone` runs the virtual phone test on both API 33 and 36 and adds the
  results to the job summary.

No model runs on GitHub. A virtual phone uses the computer's processor and can't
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
