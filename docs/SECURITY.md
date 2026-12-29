# Security and privacy

## Report a problem

Use **Report a vulnerability** under the repository's **Security** tab. GitHub keeps the report private. If the button is missing, open an issue that only asks for a private contact and leaves out the details. Never include keys, codes or private chats.

## What is protected

**On the phone**

- The model on the phone works offline. **Settings → Privacy** shows what can leave the phone and links to each switch.
- Keys for connected services are encrypted with the phone's key store. Android's own backups leave out all app data. Phonent's backup file is encrypted with your password and leaves out keys and models.
- Text from pages, files, pictures and other apps is treated as information. After reading it, Phonent asks before it acts. A model on your computer or a service always asks before it can see your latest photo, video or recording.
- Links and codes only open a question. Nothing is contacted or saved before you tap **Connect**.
- Mini apps and code run without internet, files or access to the rest of the app.
- Screenshots are blocked on pages with a password or key, and everywhere while **App lock** is on. Copied messages are marked as sensitive and notifications stay off the lock screen. **App lock** is optional and off at first.
- Plain HTTP works only for addresses on the home network that you enter yourself.

**On the computer**

- Sharing is off at first and turns itself off after the time you choose. It accepts only the address of your home network that you select.
- The phone checks the certificate from the code and uses TLS 1.3. Without the key nobody can use the model. **New code** replaces the key at once.
- Size, time, number of connections and wrong keys are limited for each address.
- The control window opens only with an address that works once. Another user of the computer cannot open it or read the key, though they could keep it busy.
- The key and certificate are readable only by your account.

## What is not protected

- The owner of a connected computer or service can read what you send to it.
- Anyone who has the code can use the model while sharing is on.
- Someone who holds the unlocked phone can read the chats, unless App lock is on.
- Programs that run under your own account on the computer can read your files, including the key and the chats kept in the browser.
- Someone on the same network can see that the phone and the computer talk, and can disturb the connection.
- A changed phone system or computer can get around all of this.
- Models make mistakes. Check important answers and every message before you send it.
