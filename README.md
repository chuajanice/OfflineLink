# OfflineLink

OfflineLink is an Android app for exchanging text, push-to-talk voice, and experimental live calls over Bluetooth. Phones pair in Android settings and use OfflineLink to open an authenticated connection. Phones relay encrypted traffic by default. Users can turn off Automatic relay in Devices.

## Build and install

1. Install Android Studio with JDK 17 and Android SDK Platform 35. Open the repository and let Gradle download its build dependencies.
2. Install the same 0.8.0 build on every phone used for the updated Walkie-Talkie protocol. Install the app on phones running Android 12 or later with Bluetooth Classic support. Select the `app` configuration in Android Studio and click **Run**, or build with `./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug`. On Windows, use `.\gradlew.bat` in place of `./gradlew`. The APK is at `app/build/outputs/apk/debug/app-debug.apk`.
3. Installing a new version over the same package with the same signing key preserves local profiles, contacts, messages, and call history.

## Connect two phones

1. Pair the phones in Android Bluetooth settings and open the same OfflineLink build on both. Stop the service in any older test app. For an offline test, leave Bluetooth on and turn off Wi-Fi and mobile data.
2. On both phones, open **Devices**, enable background connection, and grant **Nearby devices** access. Keep Devices open for the first connection, then select the paired phone from one side.
3. Open **Friend requests** from Devices or **Friends → Requests**. Send a request from **Add a friend**. The recipient can compare the fingerprint shown on the sender’s **Home** and accept under **Received**. A sent request is the sender’s consent. Both phones must recognize the friendship before they can exchange messages or voice.
4. Start a text conversation from **Friends**. After the first text, the conversation appears in **Chats** with a recent-message preview. Offline conversations remain readable.
5. For push-to-talk, open **Walkie-Talkie** from Home or Chats. Choose an online friend, grant microphone access, and hold **Hold to talk**. Release to send. The other phone plays the recording after all chunks arrive. **Voice history** groups nearby bursts with the same friend.
6. For a live call, open a friend’s text chat and tap the phone icon in the chat header. The recipient taps **Answer** or **Decline**. Both phones need microphone access, and both users can talk after acceptance. Tap **End call** to finish. The call can continue while the screen is locked or another app is open after starting or answering in OfflineLink. Use the ongoing call notification to return, or grant optional overlay permission for a floating card. Force-stopping the app, Android stopping its service, or losing the Bluetooth route can end a call. Use headphones for clearer audio.

**Settings → About** explains pairing, alerts, and relaying. OfflineLink remembers directly connected friends for reconnection. If an existing friend stays unavailable, connect once manually and check that the phones’ clocks agree within about two minutes.

## Appearance and navigation

Open **Settings → Appearance** to choose System, Light, or Dark mode, and an accent: Aura Orange (default), Sage, or Amber. The choice is saved on this phone and applies across the app. Home, Chats, Friends, and Devices are the four primary destinations. The Walkie-Talkie screen is reachable from Home, Chats, and Friends.

## Background delivery and alerts

- After the first permission grant, OfflineLink listens for Bluetooth connections while the app is in the background. It tries remembered paired friends with a delay between attempts. A friend must be within Bluetooth range and running OfflineLink's connection service before a connection can succeed. Turning Bluetooth off closes the links and stops attempts. Turning it back on resumes them while background connection is enabled.
- Enable **Message alerts** in **Settings**. New texts can show a banner when the display is on and appear on the lock screen when allowed. Android's notification settings, Do Not Disturb, and device settings control the banner, sound, and lock-screen visibility. Tap an alert to open the conversation.
- To test background delivery, return to the Android home screen on the receiver without force-stopping OfflineLink. Send a text and a voice burst, repeat with the screen locked, then repeat after turning Bluetooth off and back on. **Pause connection** on Home stops the service until it is enabled again.
- Android may resume the service after a restart and unlock. A phone that is powered off cannot receive. After force-stopping the app, reopen OfflineLink. Device battery restrictions can interrupt the service.

## Relay across three or more phones

1. Pair A with B and B with C in Android settings. Open Devices and enable the background connection on all three phones.
2. Create links A–B and B–C from within OfflineLink. **Automatic relay** is on by default. If B previously turned it off, its saved choice is preserved under **Devices**.
3. A and C should appear to each other as **2 hops** in **Friend requests → Add a friend**. Check that they cannot open a new chat before accepting the request. After acceptance, send a numbered text and a voice burst both ways. B can relay without becoming friends with either endpoint.
4. Turn off **Automatic relay** on B and confirm A and C move to **Friends → Offline** while B retains both direct links. Turn relay back on, confirm the endpoints return to **Online**, and send a fresh numbered text.
5. An optional four-phone test adds a C–D Bluetooth connection with relay enabled on C. A and D should then appear as **3 hops**. Compatible hardware must maintain each intermediate link concurrently.

## Transport and privacy

- The app uses secure Bluetooth Classic RFCOMM and authenticates peers using a signed challenge and Android Keystore identities. First-time contacts can compare fingerprints. Signed route announcements and end-to-end encryption protect message and voice content along relay paths.
- Route cost includes hops, estimated round-trip time, missed probes, and a low-battery penalty. Messages are limited to six links per route. Text delivery retries are bounded. A failed text can be sent again once a route is available.
- Walkie-Talkie recordings are limited to one minute and held in memory while protected chunks are acknowledged end to end. Missing acknowledgments trigger bounded retries. The receiver plays only a complete recording, and the app does not keep an audio file. Live calls still stream full-duplex audio in real time. SQLite stores local contact and message history, with encrypted message bodies, plus local call history.

## Physical testing

| Test | Record |
| --- | --- |
| Two-phone connection | Phone models, Android versions, time to connect, and any pairing or connection errors |
| Friendship and presence | No chat or voice before acceptance, then Online and Offline grouping as the route changes |
| Conversation inbox | Recent chats are ordered by latest text. Tapping a name opens the corresponding conversation |
| Walkie-talkie | Choose an online friend, hold to speak, and verify received audio and grouped history |
| Live calls | Try Answer, Decline, and End call. Confirm both voices play when speaking at the same time and microphone capture stops when leaving the app |
| Lock screen | Message and voice reception while the recipient is locked, with notifications enabled |
| Relaying | Hop count, delivery and voice intelligibility, and path removal and restoration when the relay is switched off and on |
| Range and stability | Device distance, obstructions, time connected, and interruptions |
| Battery | Battery change over comparable sessions while waiting, exchanging traffic, and relaying |
