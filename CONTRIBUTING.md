# Contributing to Phonent

Phonent is an offline assistant for Android, with a program for Linux and Windows computers. See `README.md` for what it does.

## Build and test

See [Testing Phonent](docs/TESTING.md) for setup, virtual phone tests, GitHub checks and how the reliability table is measured.

You need JDK 21 and Android SDK 36. Gradle comes with the project.

Test and build the Android app:

```sh
./gradlew test assembleDebug
```

Test Phonent for PC with Python 3.10 or newer on Linux, or 3.12 or newer on Windows: see [Phonent for PC](docs/TESTING.md#phonent-for-pc).

### Signed release

`tools/sign-release` makes a key if you have none, asks for the password, builds, signs and checks the APK. It needs Bash, Git and JDK 21.

To do it by hand, keep your own key outside the repository. Put these in Gradle's own `gradle.properties` in your user folder, or in the environment, then run `./gradlew assembleRelease`:

```properties
PHONENT_KEY_FILE=/path/to/phonent.p12
PHONENT_KEY_PASSWORD=...
PHONENT_KEY_ALIAS=...
```

Android will not install a build over one signed with another key. Uninstall that one first, which deletes its data.

## Code

- Make small, focused changes.
- Use Kotlin and plain Android views.
- The app has one runtime dependency, LiteRT-LM. Phonent for PC has one, cryptography.
- Do not add a new runtime dependency without discussion.
- Do not add a new permission without discussion.
- Phonent for PC must keep working on both Linux and Windows.

The phone app is in `app/src/main/java/local/phonent`:

| File | Part |
| --- | --- |
| `Brain.kt` | Loads the model and runs the agent loop |
| `Tools.kt`, `Checks.kt` | What the agent can do, and the check before each action |
| `Access.kt` | Tool settings, with only Ask or Off for tools that send or delete |
| `ActionLog.kt` | The list of actions, and undo |
| `Instant.kt`, `Exact.kt` | Answers without the model |
| `Translate.kt` | Translating given text |
| `Pages.kt` | Finding the right pages in a document |
| `Backup.kt` | The encrypted backup |
| `PrivateActivity.kt` | The app lock, for every screen |
| `Api.kt` | OpenAI-compatible API, encrypted key storage and usage tracking |
| `Computer.kt` | The encrypted link to the model on your computer |
| `Mcp.kt` | MCP server connections and tools |
| `Documents.kt`, `PdfPages.kt` | Document files and PDF page previews |
| `Sandbox.kt` | Offline JavaScript sandbox |
| `Shared.kt` | File storage and sharing |
| `Options.kt`, `Settings.kt` | Preferences, models, connections and usage page |
| `Words.kt` | Interface translations |
| `Memory.kt`, `Reminders.kt` | Profile, facts, saved chats, reminders |
| `Web.kt`, `Media.kt`, `People.kt` | Search, attachments, contacts and WhatsApp |
| `Voice.kt`, `Listen.kt` | Recording and live speech |
| `MainActivity.kt`, `Screens.kt`, `ChatScreen.kt`, `VoiceSheet.kt` | Interface |
| `Look.kt`, `Tone.kt`, `Ui.kt` | Themes, colours, glass and shared parts |
| `Widgets.kt`, `Vibe.kt`, `MiniApps.kt` | Widgets, wallpapers, built apps |

Phonent for PC is in `pc`:

| File | Part |
| --- | --- |
| `phonent_pc.py` | The local window's server and the encrypted sharing |
| `ui.html` | The window itself, with its texts in four languages |
| `desktop.py` | Private files and opening the browser on each system |
| `qr.py` | Draws the code to scan |
| `phonent.spec` | Builds the Linux and Windows programs |

## Interface text

- New interface text needs English, French, Arabic and Spanish.
- For the app, put it in `app/src/main/assets/words.tsv`. For the PC window, put it in `words` in `pc/ui.html`.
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
