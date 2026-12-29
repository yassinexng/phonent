# Phonent

An assistant that runs on an Android phone, without a cloud account. It handles alarms, reminders, tasks, music, settings, messages, documents and small apps.

The language model runs on the phone by default. Chats, memories and your profile are stored there. An optional connected service receives your messages when you use it.

<img src="docs/demo.gif" width="280" alt="Phonent is asked for an app that splits a dinner bill, builds it, and the finished app splits 86.40 between two people">

A real recording on Android. The build took about a minute and is sped up here.

## What it does

- **Acts on the phone**: opens apps, sets alarms, timers and reminders, controls music, volume and the flashlight, prepares calendar events, calls and texts.
- **Messages**: finds the closest WhatsApp contact and asks if several fit, shows who and what, and sends when you tap Send message. A planned WhatsApp message can ask again when it is due, or go out by itself if you approve it beforehand with your fingerprint, face or PIN. The approval covers one person, one text and one time. Email drafts open in your mail app for you to send.
- **Answers at once**: sums, percentages, dates and simple commands such as "flashlight on" work without waiting for the model, and show the working.
- **Reads long documents**: picks the pages that match your question, names them, and says when it left something out.
- **You decide what it may do**: set every tool to Allow, Ask or Off. Sending and deleting always ask.
- **Shows what it did**: a private list of actions, with undo for tasks, reminders, memories, apps, volume and flashlight.
- **Backup**: one encrypted file with your chats, memory, tasks and apps. API keys and models are left out.
- **Remembers**: a profile and facts you ask it to keep, all editable.
- **Sees and hears**: photos, videos and sound files. Speech appears as live text when the phone has offline recognition; otherwise the model writes it down.
- **Builds apps**: small offline HTML apps that can go on the home screen. It estimates the time first, usually about a minute, and gives every app the same monochrome design.
- **Documents**: makes PDF files, Word documents, slides and poster images, with a preview in the chat.
- **Runs code**: JavaScript in an offline sandbox, without internet or file access.
- **Searches the web**: weather, news and Wikipedia. It asks first by default.
- **Models and connections**: choose any LiteRT-LM model from the models folder, or use an optional OpenAI-compatible API. The API key is encrypted on the phone. The usage page shows tokens and estimated costs, with daily and monthly spending limits.
- **Your computer's model**: scan a code from Phonent for PC and the phone uses the bigger model on your own computer. See below.
- **MCP servers**: adds tools from connected servers. It asks before running tools that can change something.
- **Chat**: search chats, edit messages, answer again, improve answers and add reactions. A thinking panel shows thinking and steps. The layout adapts to wide screens.
- **Preferences**: tone, reply length and creativity. The interface supports English, French, Arabic and Spanish.
- **Looks**: glass interface with seven app themes in dark and light, drawn wallpapers or your own photo with lock and home previews, and widgets for clock, tasks, music and system.

## Status

Tested on one phone so far. This describes the code here, which is newer than the 1.0 download.

- Checked on the phone: alarms, reminders, tasks, music, memory, web answers, questions about a photo, a video and speech in four recordings, PDF files with preview, building small apps, chat search, answer again, improve, reactions, themes, the French interface, an API connection with a daily spending limit, and an MCP server (both against a small test server).
- Also checked on the phone: the settings for what Phonent may do, the list of what it did, long PDF questions with page numbers, and one WhatsApp message approved in Phonent and sent from WhatsApp.
- Phonent for PC was checked on Linux with llama.cpp. The phone reached it through a debugging link, not yet over Wi-Fi alone.
- Checked only on a computer: Word and slide files, and saving and restoring a backup.
- Not checked yet: planned WhatsApp messages sent without you, pressing Send in WhatsApp by itself, picking a model file from another folder, the Arabic and Spanish interface, tablets and landscape.

A 2.5 GB model makes mistakes. Read what it writes before you rely on it. The first answer after a pause takes about 4 seconds longer while the model loads.

## Requirements

- Android 13 or newer, 64-bit ARM, about 8 GB of memory and 4 GB of free storage
- To build: JDK 21 and Android SDK 36

## Install

**The 1.0 download is older than this page.** It has no computer connection, Allow/Ask/Off settings, action list or backup. For those, [build it yourself](#build-it-yourself) until the next release.

Download [phonent.apk](https://github.com/yassinexng/phonent/releases/latest/download/phonent.apk) on the phone and open it. Android asks you to allow installs from unknown sources for your browser or file manager. The APK has no model inside, so add one as shown below.

Or use a computer with `adb` and `curl`. Turn on USB debugging, connect the phone and run:

```sh
curl -fsSL https://raw.githubusercontent.com/yassinexng/phonent/main/install.sh | sh
```

This installs the app. If the phone has no model yet, it also downloads [Gemma 4 E2B](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm) (2.5 GB, Apache-2.0) and copies it over. The computer needs the same free space during the download.

Limits: Android 13 or newer, 64-bit ARM only, and only models in the LiteRT-LM format. GGUF and other formats do not work.

## Use the model on your computer

Phonent for PC is a small window for a model you already run with Ollama, LM Studio or llama.cpp. You can chat with it there and share it with your phone. It needs Python 3.10 or newer and nothing else.

```sh
python3 pc/phonent_pc.py
```

1. Choose the model and turn on sharing.
2. Scan the code with the phone's camera and tap Connect.

If the phone can't connect, the computer's firewall is probably blocking port 8765. With firewalld, `sudo firewall-cmd --add-port=8765/tcp` opens it until the next restart.

Sharing is off until you turn it on, works only on private network addresses and needs the key in the code. The connection is not encrypted, so use it only on a home network you trust. Anyone with the code can use the model but can't reach your files. When the computer can't be reached, Phonent says so and offers to answer on the phone.

## Use another model

Give the script a `.litertlm` file or an https link to one:

```sh
curl -fsSL https://raw.githubusercontent.com/yassinexng/phonent/main/install.sh | sh -s -- /path/to/any-model.litertlm
```

Or download a model on the phone and pick it in Settings, Model on this phone, Choose a model file. You can also copy it over yourself after opening the app once:

```sh
adb push any-model.litertlm /sdcard/Android/data/local.phonent/files/
```

Then pick it in Settings under Model on this phone. Larger models need more memory. Only Gemma 4 E2B was tested, SHA-256 `3bbd6af6e175fec302cf1a0ebbbf13a0dd15a446215e20abec980042d9f27415`.

## Build it yourself

You need JDK 21 and the Android SDK. Gradle comes with the project.

```sh
./gradlew test assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Create `local.properties` with `sdk.dir=/path/to/Android/Sdk` if Gradle can't find the SDK.

A release needs your own key, kept outside the repository. Put these in `~/.gradle/gradle.properties` or the environment, then run `./gradlew assembleRelease`:

```properties
PHONENT_KEY_FILE=/path/to/phonent.p12
PHONENT_KEY_PASSWORD=...
PHONENT_KEY_ALIAS=...
```

Android will not install a build over one signed with another key. Uninstall that one first, which deletes its data.

## Permissions

| Permission | Used for |
| --- | --- |
| Microphone | Speaking to Phonent |
| Contacts | Finding names, phone numbers and email addresses |
| Photos, video, audio | Looking up your newest file when you ask |
| Set alarms | Alarms and timers in the clock app |
| Notifications, exact alarms | Reminders and planned WhatsApp messages |
| Receive boot completed | Restoring reminders after a restart |
| Set wallpaper | Changing the home and lock screen wallpaper |
| Internet, network state | Web searches you allow, optional API connections and MCP servers |
| Accessibility (optional) | Pressing Send in WhatsApp after you approve. It is limited to WhatsApp. |
| Biometrics | Approving a planned message. Android checks your lock; Phonent never sees it. |
| Notification access (optional) | The music widget's controls |

## Code

The phone app is in `app/src/main/java/local/phonent`, Phonent for PC in `pc`.

| File | Part |
| --- | --- |
| `Brain.kt` | Loads the model and runs the agent loop |
| `Tools.kt`, `Checks.kt` | What the agent can do, and the check before each action |
| `Access.kt` | Allow, Ask or Off for every tool |
| `ActionLog.kt` | The list of actions, and undo |
| `Instant.kt`, `Exact.kt` | Answers without the model |
| `Pages.kt` | Finding the right pages in a document |
| `Backup.kt` | The encrypted backup |
| `Api.kt` | OpenAI-compatible API, encrypted key storage and usage tracking |
| `Computer.kt` | The link to the model on your computer |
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
| `Look.kt`, `Ui.kt` | Themes, glass and shared parts |
| `Widgets.kt`, `Vibe.kt`, `MiniApps.kt` | Widgets, wallpapers, built apps |

The debug build installs beside the real app as "Phonent test" and holds the on-phone test runner.

## Wallpapers

Phonent draws its own gradients in `Vibe.kt`, or uses a photo you choose. No pictures are bundled.

## Support

Phonent is free and stays free. If it is useful to you, you can [donate through PayPal](https://paypal.me/Yassinenmd) or help in [other ways](docs/SUPPORT.md).
