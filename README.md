# Nook

A private, end-to-end encrypted chat for exactly two Android phones. It has no accounts, phone numbers, servers of your own, or Google services.

## How it works

- **Pairing:** You sit together, and each phone scans the other's QR code. The code holds only a public key. Both phones then show the same 24-digit safety code. If the codes match, nobody swapped keys.
- **Encryption:** X25519 key agreement and HKDF-SHA256 set up two chains, one per direction. A hash ratchet gives every message a fresh key and deletes old keys (forward secrecy). Each message is encrypted with AES-256-GCM and padded to 256-byte blocks so its length is hidden. Duplicates, replays, tampering, and junk from strangers are rejected.
- **Delivery:** Encrypted messages are posted to [ntfy](https://ntfy.sh), on two random-looking topics derived from the shared secret. The relay sees ciphertext, IP addresses, and timing, but never content. `Firebase: no` is sent, so nothing reaches Google. A background service keeps one connection open in place of push notifications.
- **Storage:** Messages are stored only on the two phones, in a SQLCipher-encrypted database. Its key is wrapped by the Android Keystore. Backups and device transfer are disabled.

## Features

- **Pairing with one code:** One person taps **Invite someone** and gets a 12-character code, like `K7QF-29XM-TRB4`. The other taps **I have a code** and types it, and the phones connect. The code works once and expires after 10 minutes. It is never sent anywhere: each phone uses it to seal its public key on a one-time relay topic, so only someone who knows the code can join. QR scanning and copy-paste are still available under **Other ways**.
- **Photos:** Tap **+** in the message box to send a photo from the gallery or take one with the camera, with an optional caption. Photos are shrunk to 1600 px and stripped of location and other metadata. Each photo is encrypted with its own key before upload, and the relay holds only the encrypted file. The key travels inside the normal encrypted message. On the phone, photos stay encrypted in Nook's private folder and are decoded only while on screen. **Save** puts a normal, unencrypted copy in Pictures/Nook. After taking a photo or video with Nook's camera, the download button on the preview saves it to the phone (videos go to Movies/Nook) before you send it.
- **View-once photos:** Turn on **View once** before sending. The other person can open it one time, with screenshots blocked. It is destroyed when they close it, and you see **Opened**. Your own copy is deleted as soon as it's sent.

- **Chat:** Reply by swiping a message right (or long-press, then Reply). React with an emoji. Edit or delete your own messages for both of you. Star messages to keep them in one list. Search everything, on the phone.
- **Scheduled messages:** Tap the calendar icon in the message box to pick a date and time. Scheduled messages wait, unencrypted, on your phone only, until they're due. You can send them early or cancel them from the bar above the message box.
- **Typing indicator:** Off by default, because each signal uses relay quota. Turn on **Send typing indicator** in Settings to share yours. You always see theirs.
- **Disappearing messages:** Set in Settings for both phones. New messages are removed from both phones after 1 hour, 24 hours, 7 days or 30 days. A notice in the chat shows who changed it.
- **Voice notes:** Hold the mic button to record. Slide left to cancel, or slide up to lock and keep recording hands-free. Voice notes are compressed AAC, encrypted like photos, and show a waveform.
- **Videos and files:** Pick a video from **+**. It's compressed to 720p, or smaller if it has to fit the relay, and cut to the first 60 seconds before sending. Any other file can be sent with **+ > File**. The size limit depends on the connection: 49 MB on a direct link, about 14 MB through your own relay, about 1.9 MB through ntfy.sh. Files open in your usual apps through a temporary copy, which is deleted afterwards.
- **Voice and video calls:** Tap the phone icon in the chat. The icon appears once the laptop relay is set up, and calls work only while the laptop is on and both phones are connected to it. Each call makes fresh keys on the two phones (WebRTC, DTLS-SRTP), and their fingerprints are swapped inside the encrypted chat, so nobody in between can listen in. The phones connect directly when the network allows it. Otherwise the call goes through a small TURN server on the laptop, which only sees encrypted packets, with smaller video. Calls use no Google STUN server. The microphone turns on when you call or answer. The camera turns on only if you choose video, and pauses while Nook isn't on the screen.
- **Notifications:** Reply straight from the notification, or mark the chat as read. Messages, photos and files, voice notes, reels and reactions each vibrate differently. The app icon shows a badge with the number of unread messages.
- **Select several messages:** Long-press a message, then tap others. Copy, star, share to another app, or delete them (for you, or for both if they're all yours).
- **Message info:** Long-press a message, then tap Info, to see when it was sent, delivered and read.
- **Links:** Web links, email addresses and phone numbers in a message open with a tap. The message itself is sent and stored exactly as typed.
- **Report a problem:** Nook keeps its last 5 crashes in a file on the phone, with links and keys left out. **Settings > Report a problem** shows the log and lets you share it. Nothing is sent automatically.
- **Updates:** Tap **Update** once and Nook downloads the new version in the background, picking up where it stopped if the connection drops. From Android 12 it then installs itself once you leave Nook. If Android wants a confirmation, a notification brings you back for it.
- **Chat pets:** Each of you can pick a pixel pet in **Settings > Customize**: a cat, dog, frog, slime, mushroom, ghost, dragon, bunny, penguin, axolotl, robot, panda, koala or cloud. Both live on top of the message box on both phones. They wander, nap, notice new messages and each have a trick, like the dragon's fire or the little mushrooms that other pets eat.
- **Look and feel:** A short welcome on first launch, animated screen changes, grouped messages with delivery ticks, a floating date while scrolling, a jump-to-latest button with a count of new messages, and settings grouped with icons.

## Install (Windows)

1. Same prerequisites as Sculpt: JDK 17+, the Android SDK, and `ANDROID_HOME` if the SDK isn't in the default location.
2. Run `setup.bat`, then follow the wireless-debugging prompts for the first phone.
3. For the second phone, delete `.last-device.txt` (or plug that phone in by USB) and run `setup.bat` again.

You can also run `gradlew.bat assembleDebug` and send `app\build\outputs\apk\debug\app-debug.apk` to the other phone to install directly. Build both phones' copies from this laptop: updates must be signed with the same key.

## First run on each phone

1. Open Nook. Your code is shown.
2. Tap **Scan their code** and scan the other phone. Then let them scan yours.
3. Check that the safety codes match, enter their name, and start chatting.
4. Allow notifications and **unrestricted battery**, or messages only arrive when the app is open.

## Commands

```
gradlew.bat installDebug
gradlew.bat testDebugUnitTest      # crypto unit tests, runs on the laptop
adb shell am start -n com.arnav.nook/.MainActivity
adb logcat -s NookRelay NookStartup
```

## Upgrading from the first test build

The first update replaces the version 1 database. On first launch, each phone shows the pairing screen again, so pair once more. Later updates keep your chats.

## Limits worth knowing

- The free ntfy.sh relay keeps photo, video, voice and file uploads for only a few hours. A phone downloads photos as soon as the message arrives, so this only matters if it's offline that long. In that case the photo shows **expired**, and a tap asks the other phone to send it again.

- ntfy.sh keeps undelivered messages for about **12 hours**. Each phone confirms what it received, and messages still unconfirmed after 11 hours are posted again, for up to 14 days. This needs a version with receipts on both phones.
- The free ntfy.sh tier has a daily message limit per IP (roughly 250). Read receipts are sent once per batch to save quota. If you hit the limit, messages wait and retry automatically. To remove the limit, run your own ntfy server and enter its address (and optional token) under **Settings > Connection > Relay server** on both phones.
- One message holds up to about 2,800 bytes of text. Longer texts are sent as several messages, up to 10.
- This is a personal, unaudited app built on standard primitives. There's no break-in recovery: someone who gets the decrypted app data from an unlocked phone can read messages sent afterwards. Pairing again fixes that.

## Stack

Kotlin, Jetpack Compose (Material 3), Room with SQLCipher, Tink (X25519), OkHttp, CameraX with ZXing (on-device QR scanning), and androidx.biometric. minSdk 29, targetSdk 35, single `app` module, package `com.arnav.nook`.

```
app/src/main/java/com/arnav/nook/
  MainActivity.kt, NookApp.kt, NookApplication.kt (AppContainer)
  crypto/     Primitives, Identity + PairingCode, Pairing, Session (ratchet), Invite + MediaCrypto, KeyVault
  data/       ChatRepository, PhotoStore, SettingsStore, db/ (entities, DAOs, encrypted database)
  transport/  NtfyClient, RelayService (background), BootReceiver, ScheduleReceiver, Notifications
  pairing/    PairingScreen, InviteSession, QrCode, QrScanner
  chat/       ChatScreen, Bubble, Composer, PhotoScreens, FindScreens (search + starred), Pets
  settings/   SettingsScreen, MyCodeScreen
  lock/       LockScreen
  ui/theme/   Theme
  util/       Format
```
