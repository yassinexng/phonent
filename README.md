<div align="center">

<img src="docs/logo.svg" width="96" alt="Phonent logo">

# Phonent

**Your phone, with its own agent. Offline, free and open source.**

[![Latest release](https://img.shields.io/github/v/release/yassinexng/phonent)](https://github.com/yassinexng/phonent/releases/latest)
[![Build and test](https://github.com/yassinexng/phonent/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/yassinexng/phonent/actions/workflows/ci.yml)
[![Virtual phones](https://github.com/yassinexng/phonent/actions/workflows/phones.yml/badge.svg?branch=main)](docs/TESTING.md)

[Features](#features) •
[Install](#install) •
[Connect your computer](#connect-your-computer) •
[Guide](docs/GUIDE.md) •
[Support me](#support-me)

</div>

An Android assistant that runs its model on the phone, with no account. It can also borrow a bigger model from your Linux or Windows computer.

<table>
<tr>
<td width="33%"><img src="docs/demo.gif" width="100%" alt="Phonent is asked for an app that splits a dinner bill. It builds the app, and the app splits 86.40 between 4 people: 21.60 each"></td>
<td width="33%"><img src="docs/ask.png" width="100%" alt="Phonent asks before it searches the web: Search, Always search on Wi-Fi, or Not now"></td>
<td width="33%"><img src="docs/plan.png" width="100%" alt="A weekly dinner plan written by the model on a PC and shown in the chat on the phone"></td>
</tr>
<tr>
<td align="center">Builds small apps (sped up)</td>
<td align="center">Asks before going online</td>
<td align="center">Makes documents (model on a PC)</td>
</tr>
</table>

<table>
<tr>
<td width="50%"><img src="docs/pc-chat-dark.png" width="100%" alt="Phonent for PC in dark mode: a chat with a model running on the computer"></td>
<td width="50%"><img src="docs/pc-connect-light.png" width="100%" alt="The Connect a phone panel in light mode, with sharing on and a code to scan"></td>
</tr>
<tr>
<td align="center">Chat with your computer's model</td>
<td align="center">Scan to share it with your phone</td>
</tr>
</table>

## Features

- **Gets things done.** Alarms, reminders, calendar, messages, music and more.
- **Builds small apps.** Ask for a bill splitter and keep it on your home screen.
- **Makes documents.** PDFs, Word documents, slides and posters.
- **Sees, hears and reads.** Photos, voice, video and long documents.
- **You stay in charge.** Choose what each tool may do.
- **Private.** Chats and files stay on the phone unless you send them or turn on web search, your computer or an API. [Details](docs/GUIDE.md#privacy)

It chose the right action in [196 of 200 tries](docs/GUIDE.md#how-reliable-is-it). A small model still makes mistakes, so check what matters.

> [!NOTE]
> This page describes 1.2, which is still being tested. The download is 1.1. [See what is new](docs/GUIDE.md#everything-it-does)

## Install

You need Android 13 or newer on a 64-bit ARM phone, about 8 GB of memory and 4 GB free.

1. **Install the app.** Download [phonent.apk](https://github.com/yassinexng/phonent/releases/latest/download/phonent.apk) and open it.
2. **Get the model.** Download `gemma-4-E2B-it.litertlm` (2.5 GB) from [Hugging Face](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm).
3. **Add it.** In Phonent, open **Settings**, **Model on this phone**, **Choose a model file**.

Step 3 is not fully tested yet. If it fails, [copy the model with a cable](docs/GUIDE.md#install).

> [!WARNING]
> Coming from 1.0? You have to uninstall it first, which deletes its chats and apps. [Read this before updating](docs/GUIDE.md#install).

## Connect your computer

1. **Start your model** in Ollama, LM Studio or llama.cpp.
2. **Start Phonent for PC** on [Linux or Windows](docs/GUIDE.md#start-it).
3. **Share it.** Choose **Connect a phone**, then **Start sharing**.
4. **Scan the code** with the phone's camera and tap **Connect**. Both devices must be on the same home network.

> [!TIP]
> Can't connect? Your firewall may be blocking TCP port 8765. [How to open it safely](docs/PC.md#firewall)

## Contributing

[Bug reports](https://github.com/yassinexng/phonent/issues/new/choose), ideas and translations are welcome. [CONTRIBUTING.md](CONTRIBUTING.md) covers the code. See also [how it is tested](docs/TESTING.md), [what is not checked yet](docs/GUIDE.md#not-checked-yet) and [security](docs/SECURITY.md).

## Support me

Phonent is a personal project, free and without ads. If it is useful to you, you can support the work:

[![Donate through PayPal](https://img.shields.io/badge/Donate-PayPal-0070ba?style=for-the-badge&logo=paypal&logoColor=white)](https://paypal.me/Yassinenmd)

A star helps too. [Other ways to help](docs/SUPPORT.md)

## License

[Apache License 2.0](LICENSE).
