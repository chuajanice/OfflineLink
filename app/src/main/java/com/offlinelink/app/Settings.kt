package com.offlinelink.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.BorderStroke

@Composable
internal fun SettingsScreen(
    profile: Profile,
    appearance: Appearance,
    notificationsAllowed: Boolean,
    back: () -> Unit,
    openAppearance: () -> Unit,
    requestAlerts: () -> Unit,
    openAbout: () -> Unit
) {
    val c = olColors()
    LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp)
    ) {
        item { ScreenBar("Settings", onBack = back) }
        item {
            NavRow(
                icon = R.drawable.ic_appearance,
                title = "Appearance",
                subtitle = "${appearance.theme.label} mode · ${appearance.accent.label}",
                onClick = openAppearance
            )
        }
        item {
            NavRow(
                icon = R.drawable.ic_bell,
                title = "Message alerts",
                subtitle = if (notificationsAllowed) "On. Android controls sound and banners."
                else "Off. Turn on to see new texts when the screen is off.",
                onClick = requestAlerts
            )
        }
        item {
            NavRow(
                icon = R.drawable.ic_guide,
                title = "About OfflineLink",
                subtitle = "Pairing, Walkie-Talkie, live calls, and relay.",
                onClick = openAbout
            )
        }
        item {
            Panel {
                Text("Your identity", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(profile.name, style = MaterialTheme.typography.bodyLarge)
                Text(
                    "Fingerprint ${profile.id.take(16)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.textSecondary
                )
                Text(
                    "Friends compare this fingerprint with yours before accepting a request.",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.textSecondary
                )
            }
        }
    }
}

@Composable
internal fun AppearanceScreen(
    appearance: Appearance,
    chooseTheme: (ThemeChoice) -> Unit,
    chooseAccent: (AccentChoice) -> Unit,
    back: () -> Unit
) {
    val c = olColors()
    LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp)
    ) {
        item { ScreenBar("Appearance", onBack = back) }
        item { SectionLabel("Mode") }
        item {
            Panel(inset = 8.dp) {
                ThemeChoice.entries.forEach { choice ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .selectable(
                                selected = appearance.theme == choice,
                                role = Role.RadioButton,
                                onClick = { chooseTheme(choice) }
                            )
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = appearance.theme == choice, onClick = null)
                        Text(choice.label, Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
        item { SectionLabel("Accent") }
        item {
            Panel(inset = 8.dp) {
                AccentChoice.entries.forEach { accent ->
                    val selected = appearance.accent == accent
                    val swatch = if (c.isDark) accent.spec.dark.fill else accent.spec.light.fill
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .selectable(selected = selected, role = Role.RadioButton, onClick = { chooseAccent(accent) })
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            Modifier.size(28.dp).clip(CircleShape).background(swatch)
                                .border(1.dp, c.outline, CircleShape)
                        )
                        Text(accent.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        if (selected) {
                            AppIcon(R.drawable.ic_check, "Selected", Modifier.size(20.dp), tint = c.accentText)
                        }
                    }
                }
            }
        }
        item { SectionLabel("Preview") }
        item {
            Panel {
                Surface(
                    color = c.surfaceRaised,
                    contentColor = c.textPrimary,
                    shape = RoundedCornerShape(20.dp, 20.dp, 20.dp, 6.dp)
                ) {
                    Text("Are you near the trail head?", Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
                }
                Surface(
                    color = c.accentSoft,
                    contentColor = c.onAccentSoft,
                    shape = RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp),
                    modifier = Modifier.align(androidx.compose.ui.Alignment.End)
                ) {
                    Text("Yes, I'm two minutes away.", Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
                }
                Button(onClick = {}, modifier = Modifier.heightIn(min = 48.dp)) { Text("Primary action") }
                Text(
                    "Changes apply right away and are saved on this phone.",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.textSecondary
                )
            }
        }
    }
}

@Composable
internal fun AboutScreen(back: () -> Unit) {
    val c = olColors()
    LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp)
    ) {
        item { ScreenBar("About", onBack = back) }
        item {
            Panel {
                Text("Bluetooth connections", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    "Pair phones in Android settings. Keep Devices open on both phones for the first connection. " +
                        "OfflineLink reconnects to known friends while Bluetooth is on.",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
        item {
            Panel {
                Text("Friends and texts", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    "Friend requests must be accepted before chatting or calling. Texts stay readable offline.",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
        item {
            Panel {
                Text("Walkie-Talkie", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    "Hold to record for an online friend, then release to send. Recordings are limited to one minute. " +
                        "Use headphones for clearer audio.",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
        item {
            Panel {
                Text("Live calls (experimental)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    "Both participants can speak in a live call. The ongoing notification opens the call screen. " +
                        "Calls depend on the Bluetooth route and Android keeping the call service active.",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
        item {
            Panel {
                Text("Background alerts", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    "Turn on background connection on Home and message alerts in Settings. Android controls the sound, " +
                        "banner, and lock-screen display.",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
        item {
            Panel {
                Text("Automatic relay", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                RelayDiagram(listOf("Phone A", "Relay B", "Phone C"))
                Text(
                    "With links to A and C, B can relay their encrypted messages and voice. A and C still need to be " +
                        "friends. Turn off Automatic relay in Devices to opt out.",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}
