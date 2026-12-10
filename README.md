# OfflineLink

OfflineLink is an Android app for exchanging text between nearby phones without a Wi-Fi router, cellular service, or mobile data. The first development batch covers project foundation, nearby discovery, Wi-Fi Direct, friends, and direct messaging (original phases 1–4).

## Build and install

1. Install Android Studio with JDK 17 and Android SDK Platform 35.
2. Clone this repository and open it in Android Studio. Sync Gradle while online to download build dependencies.
3. Connect an Android 12 or newer handset by USB with USB debugging enabled. Select the `app` configuration and click **Run**. Install the same build on a second handset.
4. For a command-line build, run `./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug` on macOS or Linux, or `.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug` in Windows PowerShell. The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

This development build needs Bluetooth LE and Wi-Fi Direct hardware for the complete nearby flow. BLE advertising support can differ by handset. OfflineLink requests Android's `INTERNET` permission to open local Wi-Fi Direct sockets. The app uses the Wi-Fi Direct group interface and does not contact an internet service.

## Try it on two phones

1. Create a display name on each phone. The profile shows the first 16 hex digits of the handset's OfflineLink identity fingerprint.
2. Turn off cellular data and disconnect both phones from their regular Wi-Fi networks. Keep the Bluetooth and Wi-Fi radios enabled. If Wi-Fi Direct discovery is empty, verify Android's Location setting is on.
3. Open OfflineLink on both phones, tap **Start discovery**, and allow the nearby device permissions. Android 12 also requests precise location for Wi-Fi Direct discovery.
4. On one phone, find the other under **Nearby devices**, tap **Connect**, and approve the Android Wi-Fi Direct invitation if prompted. The app reports **Connected** after authenticating the direct link. A device can appear in discovery before it is reachable.
5. Send a friend request. On the other phone, compare the displayed fingerprint with the profile fingerprint shown on the first phone, then accept. Duplicate display names are allowed.
6. Open the conversation and send a message in each direction. The sender records **Delivered** after the recipient stores the message. Disconnect one phone and verify its friend becomes unavailable, the composer is disabled, and history remains visible. Reconnect and confirm the original friendship still works.
7. Leave the connected conversation open without sending anything for five minutes. The inactivity label should appear while the connection can still show **Online**. For a failure check, interrupt the radio link while sending and verify any unacknowledged message becomes **Failed**. Failed texts are not automatically resent.
8. Remove the friend from a conversation. Verify the local composer becomes unavailable immediately. If a direct link is down, the removal is sent to the peer when the phones reconnect. Past conversations remain available in history.

## Implementation

- Bluetooth LE advertises and scans for an OfflineLink signature and a short identity fingerprint. Wi-Fi Direct DNS-SD supplies the display name, full fingerprint, and the device address needed to request a direct connection. Nearby phones with Wi-Fi Direct service discovery can still be listed when BLE advertising is unavailable.
- Android Keystore generates the device's signing key. The SHA-256 public-key fingerprint distinguishes people with the same display name. Direct sockets use mutual TLS 1.3. When selecting a discovered device, the app checks the certificate against that device's full advertised fingerprint. First contact relies on the two users comparing fingerprints. Friend permissions are tied to the full cryptographic identity.
- SQLite stores profiles, friendships, contact actions, and message history on the phone. Message bodies are encrypted locally with an AES-GCM key held in Android Keystore. Contact decisions can retry after reconnection. Texts are sent only to a connected friend and are not queued for future delivery.
- This build uses one active peer connection at a time. It closes discovery and direct links when the app goes into the background. The next batch covers relay routing, push-to-talk voice, foreground service operation, and evaluation on multiple phones.

Protocol tests cover message framing, Unicode text, and malformed packet rejection. Physical phones are required to measure discovery time, delivery reliability, range, and reconnection behavior. Repeat the device checks above on each handset pair and record the model, Android version, discovery time, delivery count, and reconnection result.
