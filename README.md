# OfflineLink

OfflineLink is an Android app for exchanging text and push-to-talk voice between nearby phones without internet, mobile data, or a conventional Wi-Fi router. It uses Bluetooth LE for discovery, Wi-Fi Direct for primary transport, and optional paired Bluetooth links to connect separate Wi-Fi Direct groups. A phone forwards private traffic only when its user opts in to relay.

## Build and install

1. Install Android Studio with JDK 17 and Android SDK Platform 35. Open the repository and let Gradle sync while online.
2. Connect an Android 12 or newer phone over USB with USB debugging enabled. Select the `app` run configuration and click **Run**. Install the same build on every test phone.
3. For a terminal build, run `./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug` on macOS or Linux, or `.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug` in Windows PowerShell. The APK is at `app/build/outputs/apk/debug/app-debug.apk`.
4. Upgrade an earlier local debug installation using the same signing key to retain its profiles, contacts, and messages. The database migration from 0.1.0 adds call history. Use the same version on the test phones.

Wi-Fi Direct and Bluetooth LE coverage varies by handset. Bluetooth advertising support varies independently of scanning. Android requires the `INTERNET` manifest permission for local Wi-Fi Direct sockets. OfflineLink binds those sockets to the Wi-Fi Direct interface and does not contact an internet service.

## Direct messaging and voice

1. Create an offline identity on each phone. Users can choose the same display name. The profile shows the first 16 hex digits of its cryptographic fingerprint.
2. Turn off mobile data and disconnect from the usual Wi-Fi network. Keep both Wi-Fi and Bluetooth radios enabled. Tap **Start discovery** and grant nearby access. Android 12 additionally requests precise location for Wi-Fi Direct. If discovery is empty, turn on Android's Location setting. Keep the test phones' clocks within two minutes of one another so stale network traffic can be rejected.
3. On one phone, select the other under **Nearby devices** and tap **Connect**. Approve the Android Wi-Fi Direct invitation if prompted. **Host a group** is available when one phone should act as the group owner and accept several clients.
4. Under **Reachable people**, send a friend request. On the recipient, compare the displayed fingerprint with the sender's profile fingerprint, then accept. Open the conversation under **Friends**.
5. Send a message in both directions. **Delivered** appears after the recipient stores the message. If a text remains unacknowledged, attempts are limited to the current send window. Offline conversations remain readable, and the composer stays disabled until a route exists. After five minutes without successful text exchange, the conversation can show inactivity while the friend is still online.
6. Select **Enable push-to-talk** and grant microphone access. Then hold **Hold to talk** until the status says **Talking**, speak, and release. The recipient hears incoming audio automatically if their voice channel is free. Check **Call history** for start time, audio duration, and the incoming and outgoing burst counts. Bursts with the same friend are grouped when the gap is 60 seconds or less. A tap that ends before any audio is captured is omitted. Voice recordings are not stored.
7. Select **Enable message and voice alerts** if available to receive background alerts. Lock the receiving phone or switch apps while discovery is active, then send a text and a voice burst from the other handset. An ongoing Android notification offers **Stop**. Leaving the app releases the outgoing microphone. Force-stopping the app, stopping the service, losing radio permissions, or Android terminating the process ends the session.

## Relays and route recovery

### Three phones in one Wi-Fi Direct group

1. On B, tap **Host a group** and enable **Relay for nearby phones**.
2. Connect A and C to B. Wait until A and C can see each other as **2 hops**. The endpoints do not need to be friends with B.
3. From A, send C a friend request and compare fingerprints using the original devices before acceptance. Send a text and a push-to-talk burst in each direction. Confirm B shows no conversation or voice history for traffic between A and C.
4. Disable relay participation on B. A and C should lose their relayed path while B retains its own direct links. Re-enable it and wait for route announcements to restore the path.

### Four phones across two groups

| Direct link | Transport |
| --- | --- |
| A to B | Wi-Fi Direct |
| B to C | Paired Bluetooth |
| C to D | Wi-Fi Direct |

1. Form separate Wi-Fi Direct groups for A–B and C–D. Enable **Relay for nearby phones** on B and C.
2. Enable **Paired Bluetooth bridge** on B and C. Pair the two phones in Android Bluetooth settings, return to OfflineLink, and connect from only one of B or C using the paired phone's name.
3. A and D should appear as **3 hops** once all links are active. Add the endpoints as friends and repeat the text and voice checks.
4. To test alternate-route recovery, add a second usable path before interrupting the first. For example, add a paired Bluetooth link between A and D when they are temporarily within range. Disable that bridge on A or move the endpoints out of each other's Bluetooth range while keeping the three-link path intact. Record whether A and D move back to the relayed path and resume delivery. If every path is broken, confirm the endpoints show offline and later recover after a path is restored.

A phone normally participates in one Wi-Fi Direct group at a time. Routes longer than two wireless links require bridge phones and compatible devices. The Bluetooth bridge uses standard Android pairing and a separate authenticated app session. Bluetooth-only routes can carry both text and voice, with the same end-to-end protection.

## Routing and privacy

- Wi-Fi Direct links use mutually authenticated TLS 1.3. The Bluetooth bridge adds a signed challenge to a secure paired RFCOMM connection. OfflineLink identities are Keystore-backed signing keys. Friend permissions use full fingerprints, and users compare a short fingerprint on first contact.
- Signed topology announcements bind each identity to its ephemeral key and advertised neighbors. Peers require two-sided adjacency for relayed traffic. The path cost includes a per-hop baseline, smoothed probe round-trip time, missed probes, a Bluetooth link penalty, and a low-battery penalty. A lower-cost path can replace a degraded or disconnected path. A node can be an endpoint regardless of whether it opts in to relay.
- Encrypted payloads are addressed to the intended recipient, limited to six wireless links, and protected by per-session sequence checks and authenticated headers. Relay devices see routing metadata such as peer IDs and hop limits. They do not receive the keys needed to read forwarded text or voice.
- Voice uses 20 ms, 8 kHz G.711 μ-law frames with a small receive buffer. It runs half-duplex and limits each push to one minute. Late queued frames are dropped. Android playback, radio quality, and relay count affect speech quality.
- SQLite stores local profiles, contacts, text history, and call history. Message bodies are encrypted at rest. The **Relay for nearby phones** and **Paired Bluetooth bridge** settings are off by default and can be disabled independently. The active connection service can keep the CPU awake while a link is active for screen-off reception.

## Evaluation

Automated tests cover Unicode text framing, malformed packets, relay consent, two-sided topology, hop bounds, alternate-route selection, replay rejection, encrypted payload tampering, and voice framing and companding. In the route test, the receiver is first reached through the path with simulated cost 255 and then through the alternate with cost 450 after the preferred link is removed. These are algorithm costs, without physical units.

| Physical test | Record |
| --- | --- |
| Device discovery | Handset models, Android versions, radio modes, number of discoveries and time to first result |
| Range and stability | Maximum repeatable distance, environment and obstructions, link duration, and interruptions |
| Direct and relayed text | Send 30 numbered messages in each direction, compare endpoint delivery counts and duplicates, and record latency |
| Push-to-talk | Send the same spoken phrases over direct, two-hop, and three-hop paths. Count intelligible phrases and measure audio delay with an external recording device |
| Route recovery | Interrupt one link with a replacement path already available. Record time until the new hop count and first delivered message |
| Screen lock and app switching | Repeat text and voice while the recipient is locked and while another app is visible. Check alerts with notification permission granted |
| Battery | Record battery percentage before and after equal-length sessions for idle discovery, endpoint use, and relaying. Keep handset settings and test duration consistent |

Physical-device results remain to be collected. Use handsets from different vendors and run indoor and outdoor trials before drawing conclusions about campus coverage or battery use.
