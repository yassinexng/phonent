# Phonent

**Your phone, with its own agent. Offline, free and open source.**

Phonent is an Android assistant that runs its model on the phone. Phonent for PC, for Linux and Windows, lets it borrow a bigger model from your computer.

[![Build and test](https://github.com/yassinexng/phonent/actions/workflows/ci.yml/badge.svg)](https://github.com/yassinexng/phonent/actions/workflows/ci.yml) [![Virtual phones](https://github.com/yassinexng/phonent/actions/workflows/phones.yml/badge.svg)](docs/TESTING.md)

<img src="docs/demo.gif" width="400" alt="Phonent is asked for an app that splits a dinner bill. It builds the app, and the app splits 86.40 between 4 people: 21.60 each">

A real recording on an Android phone. Building the app is sped up.

[Install](#install) · [Phonent for PC](#phonent-for-pc) · [Reliability](#how-reliable-is-it) · [Everything it does](#everything-it-does) · [Tests](#how-it-is-tested) · [Privacy](#privacy) · [Support me](#support-me)

## Why Phonent

Most assistants send what you say to someone else's server. Phonent works without internet and needs no account.

- **It builds small apps on the phone.** Ask for a bill splitter and use it a few minutes later. Keep it on your home screen.
- **It does things, not just chat.** Alarms, reminders, tasks, calendar, messages, documents, photos and voice.
- **You decide what it may do.** Most tools offer Allow, Ask or Off. Tools that send or delete offer only Ask or Off.
- **It shows its results.** In the test below it chose the right action 196 times out of 200. The [table](#how-reliable-is-it) includes every miss.

<img src="docs/ask.png" width="260" alt="Phonent asks before it searches the web: Search, Always search on Wi-Fi, or Not now"> <img src="docs/plan.png" width="260" alt="A weekly dinner plan written by the model on a PC and shown in the chat on the phone">

Left: it asks before going online. Right: a plan written by the model on a PC.

If you like where this is going, star the project or [support it](#support-me).

## Install

**You need** Android 13 or newer on a 64-bit ARM phone, about 8 GB of memory, and 4 GB of free storage. The model is a separate 2.5 GB download.

1. On the phone, download [phonent.apk](https://github.com/yassinexng/phonent/releases/latest/download/phonent.apk) and open it. Android asks you to allow installs from your browser or file manager.
2. Download `gemma-4-E2B-it.litertlm` from the [Gemma 4 E2B page](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm) (2.5 GB, Apache-2.0).
3. In Phonent, open Settings, Model on this phone, Choose a model file, and pick it. This way is [not checked yet](#not-checked-yet); the cable below also works.

To check the app on a computer first, save `phonent.apk.sha256` from the [same release](https://github.com/yassinexng/phonent/releases/latest) beside `phonent.apk`. On Linux, run `sha256sum -c phonent.apk.sha256` and look for `phonent.apk: OK`. On Windows, run `Get-FileHash .\phonent.apk` in PowerShell and compare the result with the text in that file.

**With a cable, from Linux or Windows.** You need `adb` and USB debugging turned on. Download both files to the computer, install the app, open it once on the phone, then copy the model:

```sh
adb install phonent.apk
adb push gemma-4-E2B-it.litertlm /sdcard/Android/data/local.phonent/files/
```

On Linux, one command does all of this. It also needs `curl` and 2.5 GB of free space, and keeps a model that is already on the phone:

```sh
curl -fsSL https://raw.githubusercontent.com/yassinexng/phonent/main/install.sh | sh
```

**Coming from 1.0?** 1.1 is signed with a new key, so Android can't update over 1.0. You have to uninstall 1.0 first, which deletes its chats and apps. The [release notes](https://github.com/yassinexng/phonent/releases/latest) explain how to keep the model file.

### Use another model

Phonent opens models in the LiteRT-LM format (`.litertlm`). Add one in the same ways, or give the Linux script a file or an https link:

```sh
curl -fsSL https://raw.githubusercontent.com/yassinexng/phonent/main/install.sh | sh -s -- /path/to/any-model.litertlm
```

With several models, choose one in Settings, Model on this phone. Larger models need more memory. Only Gemma 4 E2B was tested, SHA-256 `3bbd6af6e175fec302cf1a0ebbbf13a0dd15a446215e20abec980042d9f27415`.

## Phonent for PC

A window for a model you already run on Linux or Windows with Ollama, LM Studio or llama.cpp. Chat with it there, attach a text file, and share the model with your phone. It has the phone app's look, dark and light, in English, French, Arabic and Spanish. It does not include a model.

<img src="docs/pc-chat-dark.png" width="800" alt="Phonent for PC in dark mode: a chat with a model running on the computer">

### Start it

You need Git and Python: 3.10 or newer on Linux, 3.12 or newer on Windows. Start your model server first, then run these lines. Phonent opens in Edge, Chrome or your default browser. Keep the terminal open; Ctrl+C stops it.

**Linux**, in a terminal:

```sh
git clone https://github.com/yassinexng/phonent.git
cd phonent
python3 -m venv .venv
.venv/bin/python -m pip install -r pc/requirements.txt
.venv/bin/python pc/phonent_pc.py
```

**Windows**, in PowerShell:

```powershell
git clone https://github.com/yassinexng/phonent.git
cd phonent
py -m venv .venv
.venv\Scripts\python -m pip install -r pc\requirements.txt
.venv\Scripts\python pc\phonent_pc.py
```

Next time, only the last line is needed, from the same folder.

**Without Python:** GitHub builds a single program for each system and keeps it for seven days as a test file. Open a successful [PC connection](https://github.com/yassinexng/phonent/actions/workflows/pc.yml) run on `main`, download the file for your system and extract it. GitHub asks you to sign in for this.

| | Linux (x64) | Windows (x64) |
| --- | --- | --- |
| Download | `Phonent-Linux-x64` | `Phonent-Windows-x64` |
| Check | `sha256sum -c SHA256SUMS` | `Get-FileHash .\Phonent.exe`, then compare with `SHA256SUMS` |
| Start | `chmod u+x Phonent`, then `./Phonent` | `.\Phonent.exe` |

Compare the checksum with the one in the run's summary too. The programs are not signed, so Windows may show "Windows protected your PC" and "Unknown publisher". If you would rather not trust an unsigned program, run it from source as above. The Linux program needs a recent distribution.

<!-- after release: replace the "Without Python" paragraph and table with this, and put it before the source steps.
     Attach the files under these exact names first, with one SHA256SUMS that covers both programs.

**Download** the program for your system and `SHA256SUMS` from the [latest release](https://github.com/yassinexng/phonent/releases/latest) into one folder.

| | Linux (x64) | Windows (x64) |
| :-: | :-: | :-: |
| Download | `Phonent` | `Phonent.exe` |
| Check | `sha256sum -c SHA256SUMS --ignore-missing` | `Get-FileHash .\Phonent.exe`, then compare with `SHA256SUMS` |
| Start | `chmod u+x Phonent`, then `./Phonent` | `.\Phonent.exe` |
-->

<img src="docs/pc-guide-dark.png" width="640" alt="The short guide in Phonent for PC, in dark mode: choose a model, try a question, connect a phone">

### Connect your phone

1. Put the phone and the computer on the same home network, and choose a model in Phonent for PC.
2. Open **Connect a phone** and select **Start sharing**.
3. Scan the code with the phone's camera, open the link in Phonent and tap **Connect**. No camera? Select **Copy link** on the computer, send it to yourself, and use Settings, Your computer, **Paste a link**. Delete the message afterwards: the link contains the key.

<img src="docs/pc-connect-light.png" width="640" alt="The Connect a phone panel in light mode, with sharing on and a code to scan">

To go back, open Settings, Your computer, Use this phone's model. Sharing turns itself off after 1, 4 or 24 hours, as you choose. Closing the browser window does not stop it: select **Stop sharing** or press Ctrl+C in the terminal. To open the window again, start Phonent for PC once more.

**Can't connect?** The computer's firewall is probably blocking TCP port 8765. Open it for your home network only. The [PC guide](docs/PC.md#firewall) has the steps for Linux and Windows, and how to undo them.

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

## Everything it does

This page describes version 1.2, which is still being tested. The download is 1.1 until then; the guide, the app lock, the Privacy page and pasting a link are new in 1.2.

- **Acts on the phone**: opens apps, sets alarms, timers and reminders, controls music, volume and the flashlight, prepares calendar events, calls and texts.
- **Messages**: finds the closest WhatsApp contact and asks if several fit, shows who and what, and sends when you tap Send message. A planned WhatsApp message can ask again when it is due, or go out by itself if you approve it beforehand with your fingerprint, face or PIN. The approval covers one person, one text and one time. Going out by itself needs the optional accessibility setting and an unlocked phone. Email drafts open in your mail app for you to send.
- **Answers at once**: sums, percentages, dates and simple commands such as "flashlight on" work without waiting for the model, and show the working.
- **Reads long documents**: picks the pages that match your question, names them, and says when it left something out.
- **Shows what it did**: a private list of actions, with undo for tasks, reminders, memories, apps, volume and flashlight.
- **Remembers**: a profile and facts you ask it to keep, all editable.
- **Sees and hears**: photos, videos and sound files. Speech appears as live text when the phone has offline recognition; otherwise the model writes it down.
- **Builds apps**: small offline HTML apps that can go on the home screen. It estimates the time first, and gives new apps the same monochrome design.
- **Makes documents**: PDF files, Word documents, slides and poster images. The chat shows a preview of images and PDFs.
- **Runs code**: JavaScript in a sandbox, without internet or file access.
- **Searches the web**: weather, news and Wikipedia. It asks first by default.
- **Other models**: [your computer's](#phonent-for-pc), any LiteRT-LM file, or an optional OpenAI-compatible API. The usage page shows tokens and estimated costs, with daily and monthly spending limits. A limit is checked before each request, so one request can go a little over.
- **MCP servers**: adds tools from connected servers, and asks before each use.
- **Chat**: search chats, edit messages, answer again, improve answers and add reactions. A thinking panel shows thinking and steps.
- **Preferences**: tone, reply length and creativity, in English, French, Arabic and Spanish.
- **Looks**: glass interface with seven app themes in dark and light, wallpapers it draws itself or your own photo, and widgets for clock, tasks, music and system.
- **Guide**: five short pages on first start, and again in Settings, Help. You can try a sum there before adding a model.
- **App lock** (optional): asks for your fingerprint, face or PIN, hides reminders and tasks outside the app, and blocks screenshots.
- **Backup**: one encrypted file with your chats, memory, tasks, reminders, apps and settings. API keys and models are left out.

## How it is tested

- **Virtual phones**: every change on GitHub runs the app on eight kinds of virtual phone, from small phones to tablets, in four languages. A scripted stand-in answers in place of the model.
- **Phone to computer, on Linux**: a virtual phone opens the link from the code, connects to the packaged Linux program and chats with it.
- **Phone to computer, on Windows**: the app's own connection code talks to the packaged `Phonent.exe`. This runs on the computer; it is not a phone.
- Both computer tests also try a wrong certificate, a replaced code and sharing turned off. They use a stand-in for the model.
- **A real phone with the real model**: only the reliability table above.

[Testing Phonent](docs/TESTING.md) has the commands and the limits of each test.

## Not checked yet

- WhatsApp messages sent by themselves, planned or not
- Landscape and tablets on a real device (only virtual phones)
- The app lock with a real fingerprint, face or PIN
- Most screens in French, Arabic and Spanish. The home and profile screens were checked: French and Spanish look right. In Arabic the settings rows were not mirrored and some labels touched their values; that was changed since and has automated tests, but was not looked at again on a phone
- Backup and restore on a real phone (only automated tests)
- Picking a model file from another folder
- More than one phone model: yours may be faster, slower or behave differently
- The signed 1.1 download itself: the same code was tested as a test build
- The packaged Linux and Windows programs with a real phone, its camera and a real model
- Everyday Linux and Windows desktops: opening the browser, firewall questions and the Windows warning
- Phonent for PC on macOS

## Privacy

- **See and change it in one place**: Settings, Privacy lists what can leave the phone, with a switch for each. **Delete everything** clears all of Phonent's data from the phone.
- **On the phone**: the model runs there, and your chats, memory and files stay there unless you send them or use an option below. API keys are stored encrypted.
- **Web search**: the search words go to Open-Meteo, Google News or Wikipedia. It asks first unless you change that.
- **Your computer**: sharing is off until you turn it on and works only on private network addresses. The link is encrypted, and the phone refuses a computer whose certificate doesn't match the code. The computer's owner can read what you send. Anyone with the code can use the model, but not your files. **New code** makes the old one stop working. The control window opens only through a one-time address, so other users of the computer can't open it.
- **API and MCP servers**: off until you add one. They receive what you send to them, and may cost money.

### Permissions

| Permission | Used for |
| --- | --- |
| Microphone | Speaking to Phonent |
| Contacts | Finding names, phone numbers and email addresses |
| Photos, video, audio | Looking up your newest file when you ask |
| Set alarms | Alarms and timers in the clock app |
| Notifications, exact alarms | Reminders and planned WhatsApp messages |
| Receive boot completed | Restoring reminders after a restart |
| Set wallpaper | Changing the home and lock screen wallpaper |
| Internet, network state | Web searches you allow, your computer's model, optional API connections and MCP servers |
| Accessibility (optional) | Pressing Send in WhatsApp after you approve. It is limited to WhatsApp. |
| Biometrics | The app lock, and approving a planned message. Android checks your lock; Phonent never sees it. |
| Notification access (optional) | The music widget's controls |

## Build it yourself

You need JDK 21 and Android SDK 36. Gradle comes with the project.

```sh
./gradlew test assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

On Windows, use `.\gradlew.bat` instead of `./gradlew`. If Gradle can't find the SDK, create `local.properties` with `sdk.dir=/path/to/Android/Sdk`. The debug build installs beside the real app as "Phonent test".

The [PC guide](docs/PC.md#install-and-check-the-download) shows how to build the Linux and Windows programs. [CONTRIBUTING.md](CONTRIBUTING.md) has a map of the code and the steps for a signed release.

## Help

Found a security problem? [Report it privately](docs/SECURITY.md). Something went wrong? [Report a problem](https://github.com/yassinexng/phonent/issues/new/choose). Want to change something? Read [CONTRIBUTING.md](CONTRIBUTING.md).

## What's next

- A lighter mode for phones with less memory. It is being built and is not ready yet.
- Phonent for PC as a normal download for Linux and Windows.
- Tests on more phones.
- More requests answered at once, without waiting for the model.

## Support me

Phonent is a personal project. It is free, has no ads, and everything in it stays free. If it is useful to you, or you want to see it reach more phones, you can support the work:

**[Donate through PayPal](https://paypal.me/Yassinenmd)**

Donations go to test phones and development time. No money? A star, a bug report or a better translation helps too: see [other ways to help](docs/SUPPORT.md).
