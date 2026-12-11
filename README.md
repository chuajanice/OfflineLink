# OfflineLink

OfflineLink is an Android app for exchanging text and push-to-talk voice over Bluetooth. Phones pair in Android settings and use OfflineLink to open an authenticated connection. Users can opt in to forward encrypted traffic between other phones.

## Build and install

1. Install Android Studio with JDK 17 and Android SDK Platform 35. Open the repository and let Gradle download its build dependencies.
2. Install the app on phones running Android 12 or later with Bluetooth Classic support. Select the `app` configuration in Android Studio and click **Run**, or build with `./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug`. On Windows, use `.\gradlew.bat` in place of `./gradlew`. The APK is at `app/build/outputs/apk/debug/app-debug.apk`.
3. Installing a new version over the same package with the same signing key preserves local profiles, contacts, messages, and call history.

## Connect two phones

1. Pair the phones in Android **Bluetooth settings**. Install and open the same OfflineLink build on both phones. If an older test app is installed, stop its offline service before starting the current build.
2. Create an offline profile on each phone. Keep Bluetooth on. For an offline test, turn off mobile data and Wi-Fi.
3. On both phones, open **Devices**, enable the background connection, and grant **Nearby devices** access. For the first connection, keep **Devices** open on both phones, then select the other phone under **Paired devices** from one side.
4. Under **Reachable people**, send a friend request. The recipient can compare fingerprints and accept it under **Chats**. OfflineLink remembers the Bluetooth address after authenticating the accepted friend. Existing friends may need one manual connection after upgrading. If a connected friend stays unavailable, check that both clocks are within about two minutes of each other.
5. Open the conversation under **Friends** and send a numbered text in each direction. **Delivered** appears when the recipient stores the message. While a friend is offline, history stays readable and the composer is disabled.
6. Select **Enable push-to-talk** and grant microphone access. Hold **Hold to talk**, wait for **Talking**, speak, and release. Headphones can improve the listening experience. **Chats → Call history** groups bursts with the same friend when the gap is 60 seconds or less.

## Background delivery and alerts

- After the first permission grant, OfflineLink listens for Bluetooth connections while the app is in the background. It tries remembered paired friends with a delay between attempts. A friend must be within Bluetooth range and running OfflineLink's connection service before a connection can succeed. Turning Bluetooth off closes the links and stops attempts. Turning it back on resumes them while background connection is enabled.
- Enable **Message alerts** on Home. New texts can show a banner when the display is on and appear on the lock screen when allowed. Android's notification settings, Do Not Disturb, and device settings control the banner, sound, and lock-screen visibility. Tap an alert to open the conversation.
- To test background delivery, return to the Android home screen on the receiver without force-stopping OfflineLink. Send a text and a voice burst, repeat with the screen locked, then repeat after turning Bluetooth off and back on. **Pause background connection** stops the service until it is enabled again.
- Android may resume the service after a restart and unlock. A phone that is powered off cannot receive. After force-stopping the app, reopen OfflineLink. Device battery restrictions can interrupt the service.

## Relay across three or more phones

1. Pair A with B and B with C in Android settings. Open Devices and enable the background connection on all three phones.
2. Create links A–B and B–C from within OfflineLink. On B, turn on **Relay for nearby phones**.
3. A and C should appear to each other as **2 hops**. Add A and C as friends and exchange a numbered text and a voice burst in each direction. B does not need to be friends with either endpoint.
4. Turn the relay switch off on B and confirm A and C lose the route while B retains its direct links. Turn relay back on, confirm **2 hops** returns, and send a fresh numbered text.
5. An optional four-phone test adds a C–D Bluetooth connection and enables relay on C as well. A and D should then appear as **3 hops**. Compatible hardware must maintain each intermediate link concurrently.

## Transport and privacy

- The app uses secure Bluetooth Classic RFCOMM and authenticates peers using a signed challenge and Android Keystore identities. First-time contacts can compare fingerprints. Signed route announcements and end-to-end encryption protect message and voice content along relay paths.
- Route cost includes hops, estimated round-trip time, missed probes, and a low-battery penalty. Messages are limited to six links per route. Text delivery retries are bounded. A failed text can be sent again once a route is available.
- Each voice burst is half-duplex and limited to one minute. Voice recordings are not stored. SQLite stores local contact and message history, with encrypted message bodies, plus local call history.

## Physical testing

| Test | Record |
| --- | --- |
| Two-phone connection | Phone models, Android versions, time to connect, and any pairing or connection errors |
| Offline text and voice | Numbered delivery in both directions, intelligibility, clipping at the end of a burst, and grouped call history |
| Lock screen | Message and voice reception while the recipient is locked, with notifications enabled |
| Relaying | Hop count, delivery and voice intelligibility, and path removal and restoration when the relay is switched off and on |
| Range and stability | Device distance, obstructions, time connected, and interruptions |
| Battery | Battery change over comparable sessions while waiting, exchanging traffic, and relaying |
