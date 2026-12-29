# Contributing to Phonent

Phonent is an offline assistant for Android. See `README.md` for what it does.

## Build and test

See [Testing Phonent](docs/TESTING.md) for setup, virtual phone tests, GitHub checks and how the reliability table is measured.

You need JDK 21 and Android SDK 36. Gradle comes with the project.

Test and build the Android app:

```sh
./gradlew test assembleDebug
```

Test Phonent for PC:

```sh
python3 -m unittest pc/test_pc.py
```

## Code

- Make small, focused changes.
- Use Kotlin and plain Android views.
- Phonent has one runtime dependency, LiteRT-LM.
- Do not add a new runtime dependency without discussion.
- Do not add a new permission without discussion.

## Interface text

- New interface text needs English, French, Arabic and Spanish.
- Put it in `app/src/main/assets/words.tsv`.
- List any new text in your pull request.

## Test on a phone

- The debug build installs beside the real app as “Phonent test”.
- It holds the on-phone test runner.
- Install it with:

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

- Run the tests there. A successful build is not a phone test.

## Issues and privacy

- Never put private data in an issue.
- Remove names, phone numbers and private messages before you post.
- Do not post API keys or other secrets.

## Security problems

- Do not open a public issue for a security problem.
- Report it privately through GitHub's private vulnerability reporting, if it is turned on.
