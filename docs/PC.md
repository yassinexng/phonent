# Phonent for PC

Run a local model on a computer and chat in its browser window. Sharing with the Android app is optional and starts **off**. Phonent does not include a model. Start Ollama, LM Studio or llama.cpp with a model available through its local OpenAI-compatible server. Keep that server local to the computer.

## Install and check the download

In GitHub Actions, choose a successful **PC connection** run for a commit you trust on `main`. Download the Windows or Linux x64 artifact within seven days and extract it. These are **unsigned** test builds. The run summary and `SHA256SUMS` give the SHA-256 for each extracted file, not the enclosing ZIP. Compare all 64 digits with the trusted run before opening anything. A checksum checks the bytes, not the publisher. Stop if the source is uncertain or a digest differs.

* **Windows 10/11:** In PowerShell in the extracted folder run `Get-FileHash .\Phonent.exe -Algorithm SHA256`. After checking, run `.\Phonent.exe`. Microsoft Defender SmartScreen may show **Windows protected your PC**, an unrecognized app and **Unknown publisher**. There is no signing certificate. If blocked, close the prompt and use a trusted source build or ask your administrator. Keep protection enabled.
* **Linux:** In the extracted folder run `sha256sum -c SHA256SUMS` and compare with the run summary. Run `chmod u+x Phonent` and `./Phonent`. The PNG is the launcher icon. The binary targets recent glibc Linux; use source if your system libraries are older.
* **macOS (not tested):** No prebuilt download. From a trusted source checkout with Python 3.13 installed, run the commands below in Terminal. They work on Linux too.

```sh
python3 -m venv .venv
.venv/bin/python -m pip install -r pc/requirements.txt
.venv/bin/python pc/phonent_pc.py
```

To make the Windows or Linux executable from the repository root, use a fresh x64 Python 3.13 virtual environment on the target system. Run `python -m pip install --only-binary=:all: --require-hashes -r pc/build-requirements.txt`, then `python -m PyInstaller pc/phonent.spec`. The output is in `dist`. On Windows use a private NTFS folder. If supplying `--config`, use a dedicated folder: Phonent restricts its permissions.

## Connect and disconnect

1. Leave the terminal open. Phonent opens Edge or Chrome in an app window, or the default browser. If necessary, open the local address printed in the terminal on that same computer. Each address opens the window once, so that other users and programs on the computer cannot get in; start Phonent again, or press Enter in its terminal, for a new one. Reloading the page works. Select the server and model. Try a question there first.
2. Put both devices on the same trusted home network. Open **Connect a phone**, choose the home network if there are several, then select how long to share and **Start sharing**. Sharing turns itself off after that time. Never forward the port on the router. Guest networks may isolate devices.
3. Scan the QR code with the phone's camera, open the link in Phonent, check the computer address and model, then tap **Connect**. Without a camera choose **Copy link**, get the link to the phone privately and use **Settings → Your computer → Paste a link**. Start a new chat and ask a question. The app checks the scanned certificate and encrypts the connection. The computer can read what you send. Anyone with the code can use the model while sharing is on; keep the code and screenshots private.
4. For a temporary pause, turn sharing off. Turning it back on with the same settings accepts the same pairing. To revoke old codes, choose **New code** and scan again. If the certificate changes unexpectedly, stop and verify the computer before scanning again. To return to local answers use **Settings → Your computer → Use this phone's model** in the app.
5. **Closing the browser does not stop sharing.** Turn it off and press Ctrl+C in the terminal to quit.

## Firewall

Local use needs no inbound rule. For sharing, allow only the selected home interface, the phone as source where possible, and **TCP 8765** (or your chosen `--port`). Never expose the control window (default port 8766) or the model server. Keep sharing off on public networks.

* **Windows:** Windows may ask about Phonent when sharing first starts, and its answer creates broad rules. Delete any automatic `Phonent.exe` or Python rules under Inbound Rules first, because a Block rule wins over yours. In Windows Defender Firewall with Advanced Security create an inbound **Custom** rule for the full path to `Phonent.exe`, TCP, specified local port, scoped to the phone's current private address, **Private** profile only. Use this instead of a blanket app exception. If you run from source, use the full path to `.venv\Scripts\python.exe` in the Phonent folder instead. Delete the rule under Inbound Rules when finished.
* **Linux:** With UFW, set `LAN` to the home interface and `PHONE` to the phone's current private address. Use `sudo ufw allow in on "$LAN" from "$PHONE" to any port 8765 proto tcp`. Remove it with the same command replacing `allow` with `delete allow`. UFW filters traffic, not executable paths; remove this rule when done. On other firewalls use the equivalent narrow rule for the home network only.
* **macOS:** System Settings → Network → Firewall → Options can allow incoming connections for an application, but cannot restrict them to a private network or one port. The source version uses Python; avoid a general Python exception. If blocked, use a dedicated interpreter and have the firewall administrator restrict access to that interpreter and the home interface, phone and TCP port above. Remove the application entry and matching network rule after use. Otherwise use local chat only.

## Remove

Stop Phonent, remove its firewall rule and delete the extracted files or the dedicated virtual environment. To forget the pairing key and certificate too, delete **only** the `phonent` configuration folder: `%APPDATA%\phonent` on Windows or `phonent` under `$XDG_CONFIG_HOME` (default `.config`) on Linux and macOS. If you chose a different folder, use that one. A fresh identity requires a new scan. Model servers and their models are separate.

## What the checks cover

Check the result for the exact commit. The workflow runs desktop unit tests and starts both packaged programs with a loopback Ollama stub. ZXing reads the pixels of the served QR image and the test compares the decoded link with the offer. Linux uses an Android emulator, the debug app, a camera-style link intent, taps and visible chat replies. Windows runs the app's `Computer` and `Api` code under Robolectric on the JVM. It checks the connection failure dialog there. Both paths check a wrong certificate, key revocation, re-pairing, sharing off and recovery.

These checks do not establish physical camera or device behavior, real inference, macOS compatibility, Windows 10/11 desktop behavior, browser launch, firewall prompts or SmartScreen behavior. A Windows runner is not a test of each Windows desktop version.
