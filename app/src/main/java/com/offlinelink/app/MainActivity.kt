package com.offlinelink.app

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import android.net.Uri
import android.view.WindowManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.OutlinedButton

class MainActivity : ComponentActivity() {
    private lateinit var model: OfflineLinkModel
    private val appearance by lazy { AppearancePrefs(this) }
    private var openCallRequest by mutableStateOf(0)
    private var microphoneAllowed by mutableStateOf(false)
    private var notificationsAllowed by mutableStateOf(false)
    private var bluetoothPermitted by mutableStateOf(false)
    private val nearbyPermissions = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        bluetoothPermitted = canUseBluetooth()
        if (granted) enableCommunication()
        else model.notice("Allow Nearby devices access to use Bluetooth.")
    }
    private val microphonePermissions = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        microphoneAllowed = granted
        if (!granted) model.notice("Allow microphone access in Android Settings to use push-to-talk.")
    }
    private val notificationPermissions = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notificationsAllowed = granted
        if (!granted) model.notice("Lock-screen alerts are off. You can enable them in Android Settings.")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        model = (application as OfflineLinkApp).model
        setContent {
            val state by model.state.collectAsState()
            val prefs by appearance.state.collectAsState()
            LaunchedEffect(state.profile?.id) { resumeCommunication() }
            DisposableEffect(state.liveCall?.phase) {
                if (state.liveCall?.phase == LiveCallPhase.ACTIVE) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
                onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
            }
            OfflineLinkTheme(prefs) {
                val dark = LocalOLColors.current.isDark
                LaunchedEffect(dark) { applySystemBars(dark) }
                LinkScreen(
                    state = state,
                    model = model,
                    appearance = prefs,
                    chooseTheme = { appearance.setTheme(it) },
                    chooseAccent = { appearance.setAccent(it) },
                    microphoneAllowed = microphoneAllowed,
                    notificationsAllowed = notificationsAllowed,
                    bluetoothPermitted = bluetoothPermitted,
                    openCallRequest = openCallRequest,
                    requestOverlay = {
                        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                    },
                    startBluetooth = {
                        if (canUseBluetooth()) enableCommunication()
                        else nearbyPermissions.launch(Manifest.permission.BLUETOOTH_CONNECT)
                    },
                    stopBluetooth = {
                        model.setAutomaticBluetooth(false)
                        stopService(Intent(this, OfflineLinkService::class.java))
                    },
                    requestMic = { microphonePermissions.launch(Manifest.permission.RECORD_AUDIO) },
                    requestAlerts = {
                        if (Build.VERSION.SDK_INT >= 33 &&
                            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                            notificationPermissions.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            OfflineNotifications.createChannels(this)
                            startActivity(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                                .putExtra(Settings.EXTRA_CHANNEL_ID, OfflineNotifications.messages))
                        }
                    },
                    openBluetooth = { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
                )
            }
        }
        openNotification(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openNotification(intent)
    }

    private fun openNotification(intent: Intent) {
        if (intent.getBooleanExtra(OfflineNotifications.openCall, false)) {
            openCallRequest++
            intent.removeExtra(OfflineNotifications.openCall)
        }
        intent.getStringExtra(OfflineNotifications.openPeer)?.let { id ->
            if (model.state.value.contacts.any { it.peer.id == id }) model.viewConversation(id)
            intent.removeExtra(OfflineNotifications.openPeer)
        }
    }

    override fun onResume() {
        super.onResume()
        model.setActivityVisible(true)
        microphoneAllowed = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        notificationsAllowed = getSystemService(NotificationManager::class.java).areNotificationsEnabled()
        bluetoothPermitted = canUseBluetooth()
        model.setRadioOn(bluetoothRadioOn())
        resumeCommunication()
    }

    override fun onPause() {
        model.setActivityVisible(false)
        super.onPause()
    }

    // Status bar icons follow the chosen theme, not the system theme.
    private fun applySystemBars(dark: Boolean) {
        val transparent = AndroidColor.TRANSPARENT
        val style = if (dark) SystemBarStyle.dark(transparent) else SystemBarStyle.light(transparent, transparent)
        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
    }

    private fun enableCommunication() {
        model.setAutomaticBluetooth(true)
        resumeCommunication()
    }

    private fun resumeCommunication() {
        val state = model.state.value
        if (state.profile == null || !state.automaticBluetooth || state.backgroundRunning || !canUseBluetooth()) return
        try {
            ContextCompat.startForegroundService(this, Intent(this, OfflineLinkService::class.java))
        } catch (_: Exception) {
            model.notice("Android could not start offline communication. Reopen the app and try again.")
        }
    }
}

private enum class DetailPage { REQUESTS, CALL_HISTORY, WALKIE_TALKIE, WALKIE_HISTORY, NEW_CHAT, SETTINGS, APPEARANCE, ABOUT }

/** Back goes one level up: history returns to Walkie-Talkie, Appearance and About return to Settings. */
private fun parentOf(page: DetailPage?): DetailPage? = when (page) {
    DetailPage.WALKIE_HISTORY -> DetailPage.WALKIE_TALKIE
    DetailPage.APPEARANCE, DetailPage.ABOUT -> DetailPage.SETTINGS
    else -> null
}

@Composable
private fun LinkScreen(
    state: LinkUi,
    model: OfflineLinkModel,
    appearance: Appearance,
    chooseTheme: (ThemeChoice) -> Unit,
    chooseAccent: (AccentChoice) -> Unit,
    microphoneAllowed: Boolean,
    notificationsAllowed: Boolean,
    bluetoothPermitted: Boolean,
    startBluetooth: () -> Unit,
    stopBluetooth: () -> Unit,
    requestMic: () -> Unit,
    requestAlerts: () -> Unit,
    openCallRequest: Int,
    requestOverlay: () -> Unit,
    openBluetooth: () -> Unit
) {
    val c = olColors()
    var tab by rememberSaveable { mutableStateOf(AppTab.HOME) }
    var detail by rememberSaveable { mutableStateOf<DetailPage?>(null) }
    var walkiePeer by rememberSaveable { mutableStateOf<String?>(null) }
    val liveCall = state.liveCall
    val incoming = liveCall?.takeIf { it.phase == LiveCallPhase.INCOMING }
    val outgoingOrActive = liveCall?.takeUnless { it.phase == LiveCallPhase.INCOMING }
    var showCall by rememberSaveable { mutableStateOf(false) }
    val fullCall = outgoingOrActive?.takeIf { showCall }
    LaunchedEffect(outgoingOrActive?.peer?.id, openCallRequest) { showCall = outgoingOrActive != null }
    val canPair = state.profile != null && tab == AppTab.DEVICES && state.openPeerId == null && detail == null
    DisposableEffect(model, canPair) {
        model.setDevicesVisible(canPair)
        onDispose { model.setDevicesVisible(false) }
    }
    LaunchedEffect(state.openPeerId) {
        if (state.openPeerId != null) {
            if (tab != AppTab.CHATS) tab = AppTab.INBOX
            detail = null
        }
    }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.notice) {
        state.notice?.let {
            snackbar.showSnackbar(it)
            model.notice(null)
        }
    }
    BackHandler(enabled = incoming != null || fullCall != null || state.openPeerId != null || detail != null || tab != AppTab.HOME) {
        when {
            incoming != null -> model.endCall()
            fullCall != null -> showCall = false
            state.openPeerId != null -> model.viewConversation(null)
            detail != null -> detail = parentOf(detail)
            else -> tab = AppTab.HOME
        }
    }

    Box(Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = c.background,
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                if (state.profile != null && state.openPeerId == null && detail == null && incoming == null) {
                    NavigationBar(containerColor = c.surface) {
                        primaryTabs.forEach { destination ->
                            NavigationBarItem(
                                selected = tab == destination,
                                onClick = { tab = destination },
                                icon = { AppIcon(destination.icon) },
                                label = { Text(destination.label) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = c.onAccentSoft,
                                    selectedTextColor = c.accentText,
                                    indicatorColor = c.accentSoft,
                                    unselectedIconColor = c.textSecondary,
                                    unselectedTextColor = c.textSecondary
                                )
                            )
                        }
                    }
                }
            }
        ) { padding ->
            Column(
                Modifier.fillMaxSize().padding(padding).imePadding().padding(horizontal = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Column(Modifier.widthIn(max = 720.dp).fillMaxSize()) {
                    val profile = state.profile
                    val openContact = state.contacts.firstOrNull { it.peer.id == state.openPeerId }
                    if (outgoingOrActive != null && fullCall == null) {
                        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                color = c.accentSoft,
                                contentColor = c.onAccentSoft,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    if (outgoingOrActive.phase == LiveCallPhase.ACTIVE) "Call with ${outgoingOrActive.peer.name}"
                                    else "Calling ${outgoingOrActive.peer.name}…",
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            TextButton(onClick = { showCall = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text("Return to call")
                            }
                            TextButton(onClick = { model.endCall() }, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text(if (outgoingOrActive.phase == LiveCallPhase.ACTIVE) "End call" else "Cancel")
                            }
                        }
                    }
                    when {
                        profile == null -> Registration(model)
                        openContact != null -> Conversation(state, openContact, model, microphoneAllowed, requestMic)
                        detail == DetailPage.REQUESTS -> RequestsScreen(
                            state, model,
                            back = { detail = null },
                            openDevices = {
                                detail = null
                                tab = AppTab.DEVICES
                            }
                        )
                        detail == DetailPage.CALL_HISTORY -> CallHistory(state.calls, VoiceMode.LIVE_CALL) { detail = null }
                        detail == DetailPage.WALKIE_HISTORY -> CallHistory(state.calls, VoiceMode.WALKIE_TALKIE) {
                            detail = DetailPage.WALKIE_TALKIE
                        }
                        detail == DetailPage.WALKIE_TALKIE -> WalkieScreen(
                            state = state,
                            model = model,
                            microphoneAllowed = microphoneAllowed,
                            requestMic = requestMic,
                            initialPeer = walkiePeer,
                            back = { detail = null },
                            history = { detail = DetailPage.WALKIE_HISTORY }
                        )
                        detail == DetailPage.NEW_CHAT -> NewChatScreen(
                            state = state,
                            openChat = { id -> model.viewConversation(id) },
                            back = { detail = null },
                            openFriends = {
                                detail = null
                                tab = AppTab.CHATS
                            }
                        )
                        detail == DetailPage.SETTINGS -> SettingsScreen(
                            profile = profile,
                            appearance = appearance,
                            notificationsAllowed = notificationsAllowed,
                            back = { detail = null },
                            openAppearance = { detail = DetailPage.APPEARANCE },
                            requestAlerts = requestAlerts,
                            openAbout = { detail = DetailPage.ABOUT }
                        )
                        detail == DetailPage.APPEARANCE -> AppearanceScreen(
                            appearance = appearance,
                            chooseTheme = chooseTheme,
                            chooseAccent = chooseAccent,
                            back = { detail = DetailPage.SETTINGS }
                        )
                        detail == DetailPage.ABOUT -> AboutScreen(back = { detail = DetailPage.SETTINGS })
                        else -> when (tab) {
                            AppTab.HOME -> HomeScreen(
                                state = state,
                                profile = profile,
                                enable = startBluetooth,
                                pause = stopBluetooth,
                                openBluetooth = openBluetooth,
                                devices = { tab = AppTab.DEVICES },
                                chats = { tab = AppTab.INBOX },
                                walkie = {
                                    walkiePeer = null
                                    detail = DetailPage.WALKIE_TALKIE
                                },
                                settings = { detail = DetailPage.SETTINGS }
                            )
                            AppTab.INBOX -> InboxScreen(
                                state = state,
                                openChat = { id -> model.viewConversation(id) },
                                friends = { tab = AppTab.CHATS },
                                newChat = { detail = DetailPage.NEW_CHAT },
                                walkie = {
                                    walkiePeer = null
                                    detail = DetailPage.WALKIE_TALKIE
                                }
                            )
                            AppTab.CHATS -> FriendsScreen(
                                state = state,
                                model = model,
                                openRequests = { detail = DetailPage.REQUESTS },
                                showCalls = { detail = DetailPage.CALL_HISTORY },
                                openWalkie = { id ->
                                    walkiePeer = id
                                    detail = DetailPage.WALKIE_TALKIE
                                }
                            )
                            AppTab.DEVICES -> DevicesScreen(
                                state = state,
                                model = model,
                                permitted = bluetoothPermitted,
                                enable = startBluetooth,
                                openBluetooth = openBluetooth,
                                openRequests = { detail = DetailPage.REQUESTS }
                            )
                            AppTab.GUIDE -> AboutScreen(back = { tab = AppTab.HOME })
                        }
                    }
                }
            }
        }
        fullCall?.let {
            OngoingCallScreen(
                it, back = { showCall = false }, end = { model.endCall() }, requestOverlay = requestOverlay
            )
        }
        // Incoming calls take over the whole screen so Answer and Decline cannot be missed.
        incoming?.let { call ->
            IncomingCallScreen(
                call = call,
                microphoneAllowed = microphoneAllowed,
                answer = { model.answerCall() },
                requestMic = requestMic,
                decline = { model.endCall() }
            )
        }
    }
}

@Composable
private fun Registration(model: OfflineLinkModel) {
    val c = olColors()
    var name by rememberSaveable { mutableStateOf("") }
    Column(
        Modifier.fillMaxSize().padding(bottom = 28.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Box(Modifier.size(64.dp).clip(CircleShape).background(c.accentSoft), contentAlignment = Alignment.Center) {
            AppIcon(R.drawable.ic_chat, modifier = Modifier.size(32.dp), tint = c.onAccentSoft)
        }
        Spacer(Modifier.height(20.dp))
        Text("OfflineLink", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
        Text(
            "Message and talk with nearby friends over Bluetooth. No internet needed.",
            style = MaterialTheme.typography.bodyLarge,
            color = c.textSecondary,
            modifier = Modifier.padding(top = 8.dp, bottom = 28.dp)
        )
        OutlinedTextField(
            value = name,
            onValueChange = { if (it.length <= 32) name = it },
            label = { Text("Display name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Button(
            onClick = { model.register(name) },
            enabled = validUsername(name.trim()),
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(top = 16.dp)
        ) { Text("Create offline identity") }
        Text(
            "Your identity and message history stay on this phone.",
            modifier = Modifier.padding(top = 12.dp),
            style = MaterialTheme.typography.bodySmall,
            color = c.textSecondary
        )
    }
}
