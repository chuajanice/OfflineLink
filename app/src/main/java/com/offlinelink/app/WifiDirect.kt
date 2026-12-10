package com.offlinelink.app

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pManager
import android.net.wifi.p2p.nsd.WifiP2pDnsSdServiceInfo
import android.net.wifi.p2p.nsd.WifiP2pDnsSdServiceRequest
import android.os.Looper
import androidx.core.content.ContextCompat
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

internal data class Candidate(val peer: Peer, val address: String, val seenAt: Long)
internal data class DirectGroup(val owner: Boolean, val host: InetAddress, val local: InetAddress)

@SuppressLint("MissingPermission")
internal class WifiDirect(
    private val context: Context,
    private val onCandidate: (Peer, String) -> Unit,
    private val onGroup: (DirectGroup?) -> Unit,
    private val onError: (String) -> Unit
) {
    private val manager = context.getSystemService(WifiP2pManager::class.java)
    private val instance = "OfflineLink"
    private val serviceType = "_offlinelink._tcp"
    private var channel: WifiP2pManager.Channel? = null
    private var registered = false
    private var readyToDiscover = false
    private var groupVersion = 0
    private var channelVersion = 0

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val active = channel ?: return
            when (intent.action) {
                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> readGroup(active)
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    if (intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1) == WifiP2pManager.WIFI_P2P_STATE_DISABLED) {
                        groupVersion++
                        onGroup(null)
                        onError("Turn on Wi-Fi to use Wi-Fi Direct.")
                    }
                }
            }
        }
    }

    fun start(profile: Profile): Boolean {
        val wifi = manager
        if (wifi == null || !context.packageManager.hasSystemFeature("android.hardware.wifi.direct")) {
            onError("This phone does not support Wi-Fi Direct.")
            return false
        }
        val instanceVersion = ++channelVersion
        val active = wifi.initialize(context, Looper.getMainLooper()) {
            if (channelVersion == instanceVersion) {
                stop()
                onGroup(null)
                onError("Wi-Fi Direct stopped. Stop and restart nearby discovery.")
            }
        } ?: run {
            onError("Wi-Fi Direct is unavailable. Check Wi-Fi and nearby permissions.")
            return false
        }
        channel = active
        ContextCompat.registerReceiver(context, receiver, IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
        }, ContextCompat.RECEIVER_EXPORTED)
        registered = true
        wifi.setDnsSdResponseListeners(active, { _, _, _ -> }) { domain, data, device ->
            val id = data["id"]
            val name = data["name"]
            if (channel == active && domain.trimEnd('.').equals("$instance.$serviceType.local", ignoreCase = true) &&
                id != null && id != profile.id && deviceIdPattern.matches(id) && name != null && validUsername(name)) {
                onCandidate(Peer(id, name), device.deviceAddress)
            }
        }
        wifi.addLocalService(active, WifiP2pDnsSdServiceInfo.newInstance(
            instance, serviceType, mapOf("id" to profile.id, "name" to profile.name)
        ), listener(active, "Advertise OfflineLink"))
        wifi.addServiceRequest(active, WifiP2pDnsSdServiceRequest.newInstance(instance, serviceType),
            listener(active, "Set up discovery") {
                readyToDiscover = true
                discover()
            })
        readGroup(active)
        return true
    }

    fun discover() {
        val active = channel ?: return
        if (readyToDiscover) manager?.discoverServices(active, listener(active, "Find Wi-Fi Direct devices"))
    }

    fun host(onFailure: () -> Unit) {
        val active = channel ?: return onFailure()
        manager?.createGroup(active, listener(active, "Host an OfflineLink group", failure = onFailure))
    }

    fun connect(candidate: Candidate, onFailure: () -> Unit) {
        val active = channel ?: return onFailure()
        manager?.connect(active, WifiP2pConfig().apply {
            deviceAddress = candidate.address
        }, listener(active, "Connect to ${candidate.peer.name}", failure = onFailure))
    }

    fun disconnect() {
        val active = channel ?: return
        groupVersion++
        manager?.cancelConnect(active, null)
        manager?.removeGroup(active, null)
    }

    private fun readGroup(active: WifiP2pManager.Channel) {
        val version = ++groupVersion
        manager?.requestConnectionInfo(active) connection@{ info ->
            if (channel != active || groupVersion != version) return@connection
            val host = info.groupOwnerAddress
            if (!info.groupFormed || host == null) {
                onGroup(null)
                return@connection
            }
            manager.requestGroupInfo(active) groupInfo@{ group ->
                if (channel != active || groupVersion != version) return@groupInfo
                val local = if (info.isGroupOwner) host else runCatching {
                    group?.getInterface()?.let(NetworkInterface::getByName)
                        ?.inetAddresses?.toList()?.firstOrNull { it is Inet4Address }
                }.getOrNull()
                if (local != null && local is Inet4Address && host is Inet4Address) {
                    onGroup(DirectGroup(info.isGroupOwner, host, local))
                } else {
                    onError("Wi-Fi Direct formed a group but did not expose its IPv4 interface.")
                }
            }
        }
    }

    fun stop() {
        val active = channel
        channel = null
        channelVersion++
        readyToDiscover = false
        groupVersion++
        if (registered) {
            context.unregisterReceiver(receiver)
            registered = false
        }
        if (active != null) {
            runCatching { manager?.cancelConnect(active, null) }
            runCatching { manager?.removeGroup(active, null) }
            runCatching { active.close() }
        }
    }

    private fun listener(
        active: WifiP2pManager.Channel,
        action: String,
        failure: () -> Unit = {},
        success: () -> Unit = {}
    ) = object : WifiP2pManager.ActionListener {
        override fun onSuccess() {
            if (channel == active) success()
        }

        override fun onFailure(reason: Int) {
            if (channel != active) return
            val detail = when (reason) {
                WifiP2pManager.P2P_UNSUPPORTED -> "unsupported on this phone"
                WifiP2pManager.BUSY -> "Wi-Fi Direct is busy"
                WifiP2pManager.NO_SERVICE_REQUESTS -> "no discovery request is registered"
                else -> "check Wi-Fi, Location mode, and nearby permissions"
            }
            failure()
            onError("$action failed: $detail.")
        }
    }
}
