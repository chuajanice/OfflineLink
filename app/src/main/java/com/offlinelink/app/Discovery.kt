package com.offlinelink.app

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.ParcelUuid
import java.util.UUID

@SuppressLint("MissingPermission")
internal class Discovery(
    context: Context,
    private val onDeviceSeen: (String) -> Unit,
    private val onError: (String) -> Unit
) {
    private val adapter get() = manager?.adapter
    private val manager = context.getSystemService(BluetoothManager::class.java)
    private val signature = UUID.fromString("9ec35454-ff27-4e71-0000-000000000000")
    private val mask = UUID(-1L, 0L)
    private var active = false
    private var ownPrefix = ""

    private val advertising = object : AdvertiseCallback() {
        override fun onStartFailure(errorCode: Int) {
            if (active) onError("Bluetooth advertising failed ($errorCode). This phone may only be able to scan.")
        }
    }

    private val scanning = object : ScanCallback() {
        override fun onScanFailed(errorCode: Int) {
            if (active) onError("Bluetooth scan failed ($errorCode). Stop discovery and try again.")
        }

        override fun onScanResult(callbackType: Int, result: ScanResult) {
            if (!active) return
            result.scanRecord?.serviceUuids.orEmpty().forEach {
                if (it.uuid.mostSignificantBits == signature.mostSignificantBits) {
                    val prefix = it.uuid.leastSignificantBits.toULong().toString(16).padStart(16, '0')
                    if (prefix != ownPrefix) onDeviceSeen(prefix)
                }
            }
        }
    }

    fun start(id: String): Boolean {
        stop()
        val bluetooth = adapter
        val scanner = bluetooth?.bluetoothLeScanner
        if (bluetooth?.isEnabled != true || scanner == null) {
            onError("Turn on Bluetooth and check that this phone supports Bluetooth LE.")
            return false
        }
        ownPrefix = id.take(16)
        val service = UUID(signature.mostSignificantBits, ownPrefix.toULong(16).toLong())
        active = true
        scanner.startScan(
            listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(signature), ParcelUuid(mask)).build()),
            ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),
            scanning
        )
        val advertiser = bluetooth.bluetoothLeAdvertiser
        if (advertiser == null) {
            onError("This phone can scan but cannot advertise over Bluetooth LE.")
        } else {
            advertiser.startAdvertising(
                AdvertiseSettings.Builder().setConnectable(false).setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED).build(),
                AdvertiseData.Builder().addServiceUuid(ParcelUuid(service)).build(),
                advertising
            )
        }
        return true
    }

    fun stop() {
        if (!active) return
        active = false
        runCatching { adapter?.bluetoothLeScanner?.stopScan(scanning) }
        runCatching { adapter?.bluetoothLeAdvertiser?.stopAdvertising(advertising) }
    }
}
