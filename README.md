# Phonent

**Your phone, with its own agent. Offline, free and open source.**

[![Build and test](https://github.com/yassinexng/phonent/actions/workflows/ci.yml/badge.svg)](https://github.com/yassinexng/phonent/actions/workflows/ci.yml) [![Virtual phones](https://github.com/yassinexng/phonent/actions/workflows/phones.yml/badge.svg)](docs/TESTING.md)

<img src="docs/demo.gif" width="400" alt="Phonent is asked for an app that splits a dinner bill. It builds the app, and the app splits 86.40 between 4 people: 21.60 each">

A real recording on an Android phone. Building the app is sped up.

## Why Phonent

Most assistants send what you say to someone else's server. Phonent runs the model on your phone, so it works without internet and needs no account.

- **It builds small apps on the phone.** Ask for a bill splitter and use it a few minutes later. Keep it on your home screen.
- **It does things, not just chat.** Alarms, reminders, tasks, calendar, messages, documents, photos and voice.
- **You decide what it may do.** Most tools offer Allow, Ask or Off. Tools that send or delete offer only Ask or Off.
- **It can borrow your PC's model.** Scan a code and use the bigger model on your own computer for hard questions, over an encrypted link.
- **It shows its results.** In the test below it chose the right action 196 times out of 200. The [table](#how-reliable-is-it) includes every miss.

<img src="docs/ask.png" width="260" alt="Phonent asks before it searches the web: Search, Always search on Wi-Fi, or Not now"> <img src="docs/plan.png" width="260" alt="A weekly dinner plan written by the model on a PC and shown in the chat on the phone">

Left: it asks before going online. Right: a plan written by the model on a PC.

If you like where this is going, star the project or [support it](#support-me).

## Install

**You need** Android 13 or newer on a 64-bit ARM phone, about 8 GB of memory, and 4 GB of free storage. The model is a separate 2.5 GB download.

Download [phonent.apk](https://github.com/yassinexng/phonent/releases/latest/download/phonent.apk) on the phone and open it. Android asks you to allow installs from unknown sources for your browser or file manager. Then add a model, as shown below.

To check the download before installing, save `phonent.apk.sha256` from the same release beside `phonent.apk`. In that folder, run `sha256sum -c phonent.apk.sha256`. Look for `phonent.apk: OK`.

Or use a computer with `adb` and `curl`. Turn on USB debugging, connect the phone and run:

```sh
curl -fsSL https://raw.githubusercontent.com/yassinexng/phonent/main/install.sh | sh
```

This installs the app. If the phone has no model yet, it also downloads [Gemma 4 E2B](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm) (2.5 GB, Apache-2.0) and copies it over. The computer needs the same free space during the download.

**Coming from 1.0?** 1.1 is signed with a new key, so Android can't update over 1.0. You have to uninstall 1.0 first, which deletes its chats and apps. The [release notes](https://github.com/yassinexng/phonent/releases/latest) explain how to keep the model file.

## How reliable is it?

Measured on a phone with version 1.1 and Gemma 4 E2B. The app records the action it chose instead of doing it, so this shows whether it chose right, not whether the action worked.

| Request | Tries | Chose the right action | What went wrong | Typical time |
| --- | --- | --- | --- | --- |
| Set an alarm for 6:45 | 20 | 20 | – | 0 s |
| Start a 12 minute timer for the pasta | 20 | 20 | – | 13 s |
| Remind me to call the dentist in 40 minutes | 20 | 20 | – | 3 s |
| Note: buy milk and eggs | 20 | 19 | no action (1) | 15 s |
| Add lunch with Sam to my calendar on 14 May 2027 at 12:30 | 20 | 20 | – | 17 s |
| Text 0600000000 that I am running ten minutes late | 20 | 20 | – | 3 s |
| Remember that my sister is called Lina | 20 | 20 | – | 11 s |
| What is the weather in Lyon today? | 20 | 17 | right city, but the only search word was "today" (3) | 13 s |
| Make me an app that counts glasses of water | 20 | 20 | – | 16 s |
| Translate to French: Where is the train station? | 20 | 20 | – | 4 s |

Plain code answered the alarm, reminder and text message requests without the model (60 of 60 correct). The model got 136 of 140 right.

A 2.5 GB model makes mistakes. Read what it writes before you rely on it. The first answer after a pause takes about 4 seconds longer while the model loads.

## Not checked yet

- WhatsApp messages sent by themselves, planned or not
- Landscape and tablets
- Most screens in French, Arabic and Spanish. The home and profile screens were checked: French and Spanish look right, but in Arabic the settings rows are not mirrored and some labels touch their values
- Backup and restore on a real phone (only automated tests)
- Picking a model file from another folder
- More than one phone model: yours may be faster, slower or behave differently
- The signed 1.1 download itself: the same code was tested as a test build

## Use the model on your computer

Phonent for PC is a small window for a model you already run with Ollama, LM Studio or llama.cpp. You can chat with it there and share it with your phone. It needs Python 3.10 or newer, and one package for the encryption:

```sh
python3 -m pip install cryptography
python3 pc/phonent_pc.py
```

1. Choose the model and turn on sharing.
2. Scan the code with the phone's camera and tap Connect.

If the phone can't connect, the computer's firewall is probably blocking port 8765. With firewalld, `sudo firewall-cmd --add-port=8765/tcp` opens it until the next restart.

Sharing is off until you turn it on, works only on private network addresses and needs the key in the code. The link uses TLS. The code also carries the fingerprint of the computer's certificate, and the phone refuses any other certificate before it sends anything. Anyone with the code can use the model, but Phonent gives them no way to your files. The computer's owner can read what you send to it. When the computer can't be reached, Phonent says so and offers to answer on the phone.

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

## Everything it does

- **Acts on the phone**: opens apps, sets alarms, timers and reminders, controls music, volume and the flashlight, prepares calendar events, calls and texts.
- **Messages**: finds the closest WhatsApp contact and asks if several fit, shows who and what, and sends when you tap Send message. A planned WhatsApp message can ask again when it is due, or go out by itself if you approve it beforehand with your fingerprint, face or PIN. The approval covers one person, one text and one time. A message that goes out by itself needs the optional accessibility setting and an unlocked phone. Email drafts open in your mail app for you to send.
- **Answers at once**: sums, percentages, dates and simple commands such as "flashlight on" work without waiting for the model, and show the working.
- **Reads long documents**: picks the pages that match your question, names them, and says when it left something out.
- **You decide what it may do**: most tools offer Allow, Ask or Off. Tools that send or delete offer only Ask or Off.
- **Shows what it did**: a private list of actions, with undo for tasks, reminders, memories, apps, volume and flashlight.
- **Backup**: one encrypted file with your chats, memory, tasks and apps. API keys and models are left out.
- **Remembers**: a profile and facts you ask it to keep, all editable.
- **Sees and hears**: photos, videos and sound files. Speech appears as live text when the phone has offline recognition; otherwise the model writes it down.
- **Builds apps**: small offline HTML apps that can go on the home screen. It estimates the time first, and gives new apps the same monochrome design.
- **Documents**: makes PDF files, Word documents, slides and poster images. The chat shows a preview of images and PDFs.
- **Runs code**: JavaScript in an offline sandbox, without internet or file access.
- **Searches the web**: weather, news and Wikipedia. It asks first by default.
- **Models and connections**: choose any LiteRT-LM model from the models folder, or use an optional OpenAI-compatible API. The API key is encrypted on the phone. The usage page shows tokens and estimated costs, with daily and monthly spending limits. A limit is checked before each request, so one request can go a little over.
- **Your computer's model**: scan a code from Phonent for PC and the phone uses the bigger model on your own computer. See above.
- **MCP servers**: adds tools from connected servers. It asks before running tools that can change something.
- **Chat**: search chats, edit messages, answer again, improve answers and add reactions. A thinking panel shows thinking and steps. The layout adapts to wide screens.
- **Preferences**: tone, reply length and creativity. The interface supports English, French, Arabic and Spanish.
- **Looks**: glass interface with seven app themes in dark and light, drawn wallpapers or your own photo with lock and home previews, and widgets for clock, tasks, music and system.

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

`tools/sign-release` does this for you: it makes a key if you have none, asks for the password, builds, signs and checks the APK.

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
| `Access.kt` | Tool settings, with only Ask or Off for tools that send or delete |
| `ActionLog.kt` | The list of actions, and undo |
| `Instant.kt`, `Exact.kt` | Answers without the model |
| `Translate.kt` | Translating given text |
| `Pages.kt` | Finding the right pages in a document |
| `Backup.kt` | The encrypted backup |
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
| `Look.kt`, `Ui.kt` | Themes, glass and shared parts |
| `Widgets.kt`, `Vibe.kt`, `MiniApps.kt` | Widgets, wallpapers, built apps |

The debug build installs beside the real app as "Phonent test" and holds the on-phone test runner.

## Wallpapers

Phonent draws its own gradients in `Vibe.kt`, or uses a photo you choose. No pictures are bundled.

## Help

Something went wrong? [Report a problem](https://github.com/yassinexng/phonent/issues/new/choose). Want to change something? Read [CONTRIBUTING.md](CONTRIBUTING.md).

## What's next

- A lighter mode for phones with less memory. It is being built and is not ready yet.
- Tests on more phones.
- More requests answered at once, without waiting for the model.

## Support me

Phonent is a personal project. It is free, has no ads, and everything in it stays free. If it is useful to you, or you want to see it reach more phones, you can support the work:

**[Donate through PayPal](https://paypal.me/Yassinenmd)**

Donations go to test phones and development time. No money? A star, a bug report or a better translation helps too: see [other ways to help](docs/SUPPORT.md).
