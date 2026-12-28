# Phonent

An assistant that runs on an Android phone, without a cloud account. Tell it what to do and it does it: alarms, reminders, tasks, music, settings, messages and small apps it writes itself.

The language model runs on the phone. Chats, memories and your profile stay there.

## What it does

- **Acts on the phone**: opens apps, sets alarms, timers and reminders, controls music, volume and the flashlight, prepares calendar events, calls and texts.
- **WhatsApp**: finds the contact, shows who and what, and sends only after you approve.
- **Remembers**: a profile and facts you ask it to keep, all editable.
- **Sees and hears**: photos, videos and sound files. Speech appears as live text when the phone has offline recognition; otherwise the model writes it down.
- **Builds apps**: small offline HTML apps that can go on the home screen.
- **Searches the web**: weather, news and Wikipedia. It asks first by default.
- **Looks**: glass interface with seven app themes in dark and light, 17 wallpapers with lock and home previews, and widgets for clock, tasks, music and system.

## Status

In development. Commands, reminders and memory are being tested on a phone. Photo, video, sound and voice input, app building, widgets and WhatsApp sending are written but not yet tested on the phone. The plan is in [smalltasks.md](smalltasks.md).

## Requirements

- Android 13 or newer, 64-bit ARM, about 8 GB of memory and 3 GB of free storage
- To build: JDK 17 or newer, Android SDK 36, Gradle 9.9

## Build and install

```sh
gradle assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

Create `local.properties` with `sdk.dir=/path/to/Android/Sdk` if Gradle can't find the SDK. The build is signed with your local debug key, so sign it yourself before giving it to others.

## Add the model

The model is not in this repository (2.5 GB). Phonent uses Gemma 4 E2B in the LiteRT-LM format, `gemma-4-E2B-it.litertlm`. Open the app once, then:

```sh
adb push gemma-4-E2B-it.litertlm /sdcard/Android/data/local.phonent/files/model.litertlm
```

Tested file, SHA-256: `3bbd6af6e175fec302cf1a0ebbbf13a0dd15a446215e20abec980042d9f27415`

## Permissions

| Permission | Used for |
| --- | --- |
| Microphone | Speaking to Phonent |
| Contacts | Finding the person you name |
| Photos, video, audio | Looking up your newest file when you ask |
| Notifications, exact alarms | Reminders |
| Internet | Web searches you allow |
| Accessibility (optional) | Pressing Send in WhatsApp after you approve. It is limited to WhatsApp. |
| Notification access (optional) | The music widget's controls |

## Code

Everything is in `app/src/main/java/local/phonent`.

| File | Part |
| --- | --- |
| `Brain.kt` | Loads the model and runs the agent loop |
| `Tools.kt` | What the agent can do |
| `Memory.kt`, `Reminders.kt` | Profile, facts, saved chats, reminders |
| `Web.kt`, `Media.kt`, `People.kt` | Search, attachments, contacts and WhatsApp |
| `Voice.kt`, `Listen.kt` | Recording and live speech |
| `MainActivity.kt`, `Screens.kt`, `ChatScreen.kt`, `VoiceSheet.kt` | Interface |
| `Look.kt`, `Ui.kt` | Themes, glass and shared parts |
| `Widgets.kt`, `Vibe.kt`, `MiniApps.kt` | Widgets, wallpapers, built apps |

The debug build installs beside the real app as "Phonent test" and holds the on-phone test runner.

## Wallpapers

They come from Wallhaven and belong to their artists; links are in [SOURCES.md](SOURCES.md). Check their rights before making this repository public.
