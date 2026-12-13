# OfflineLink UI redesign notes

## Build status
Build the side-by-side test app with `./gradlew -PofflineLinkRedesignTest :app:assembleDebug :app:testDebugUnitTest :app:lintDebug`. It has its own local profile, friends, and history. Use the same test app on both phones, and pause any earlier OfflineLink test app during the test.

## Structure
- Theme.kt: semantic tokens (OLColors), palettes, accents (Aura Orange, Sage, Amber),
  System/Light/Dark preference saved in SharedPreferences, color crossfade (220 ms; snaps when
  animator duration scale is 0). Colors are animated in place, so screens and drafts are not rebuilt.
- Components.kt: app bar, panels (soft shadow + glass edge), avatars, presence labels, empty states.
- Dashboard.kt: Home, Devices, Friends, Friend requests. Bottom bar: Home, Chats, Friends, Devices.
- CommunicationScreens.kt: Chats, New chat, Walkie-Talkie (talk stages, waves, accessible alternatives).
- Conversation.kt: text conversation, delivery labels, live call bar, full-screen incoming call.
- Settings.kt: Settings, Appearance (live preview), About.
- VoiceHistory.kt: call and walkie history lists.
- MainActivity.kt: navigation, theme wiring, system bars, permissions.
- Voice.kt: status strings are now named constants so the UI reads real voice state.
- OfflineLinkModel.kt: "Call ended." notice after an active live call.
- Launcher icon: adaptive icon (res/mipmap-anydpi), outlined 24 dp icon set in res/drawable.

## Decisions and limitations
- Walkie waves follow the confirmed transmitting state only. The audio path does not expose a
  safe level value, so the waves are not driven by microphone amplitude.
- Glass is a translucent surface with a light edge. True backdrop blur is not used.
- No unread state: the data model does not track it.
- "Call ended" is a snackbar notice, not a separate screen.
- About moved from the bottom bar into Settings. Saved tab state from older builds still restores.
- Wi-Fi Direct, internet, transport, and database code are unchanged.
