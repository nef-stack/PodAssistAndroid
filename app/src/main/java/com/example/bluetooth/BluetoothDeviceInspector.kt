package com.example.bluetooth

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

data class PairedAudioDevice(
    val name: String,
    val address: String,
    val isLikelyAirPods: Boolean,
    val isConnected: Boolean,
)

object BluetoothDeviceInspector {

    const val AAP_UUID_STRING = "74ec2172-0bad-4d01-8f77-997b2be0722a"

    fun hasBluetoothConnectPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun hasBluetoothScanPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_SCAN
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun getAdapter(context: Context): BluetoothAdapter? {
        val manager = context.getSystemService(BluetoothManager::class.java)
        return manager?.adapter
    }

    fun isBluetoothEnabled(context: Context): Boolean {
        return getAdapter(context)?.isEnabled == true
    }

    @SuppressLint("MissingPermission")
    fun getPairedAudioDevices(context: Context): List<PairedAudioDevice> {
        if (!hasBluetoothConnectPermission(context)) return emptyList()
        val adapter = getAdapter(context) ?: return emptyList()
        val bonded = try {
            adapter.bondedDevices.orEmpty()
        } catch (_: SecurityException) {
            return emptyList()
        }

        val hfpConnected = try {
            adapter.getProfileConnectionState(BluetoothProfile.HEADSET) == BluetoothProfile.STATE_CONNECTED
        } catch (_: SecurityException) {
            false
        }
        val a2dpConnected = try {
            adapter.getProfileConnectionState(BluetoothProfile.A2DP) == BluetoothProfile.STATE_CONNECTED
        } catch (_: SecurityException) {
            false
        }

        return bonded
            .filter { device ->
                val major = device.bluetoothClass?.majorDeviceClass
                major == BluetoothClass.Device.Major.AUDIO_VIDEO || isLikelyAirPods(device)
            }
            .map { device ->
                val displayName = device.name?.takeIf { it.isNotBlank() } ?: device.address
                val airpods = isLikelyAirPods(device)
                PairedAudioDevice(
                    name = displayName,
                    address = device.address,
                    isLikelyAirPods = airpods,
                    isConnected = isDeviceConnectedReflective(device) || (airpods && (hfpConnected || a2dpConnected)),
                )
            }
            .sortedWith(
                compareByDescending<PairedAudioDevice> { it.isConnected }
                    .thenByDescending { it.isLikelyAirPods }
                    .thenBy { it.name.lowercase() }
            )
    }

    @SuppressLint("MissingPermission")
    fun findBluetoothDevice(context: Context, address: String): BluetoothDevice? {
        if (!hasBluetoothConnectPermission(context)) return null
        val adapter = getAdapter(context) ?: return null
        return try {
            if (address.isNotBlank()) {
                adapter.bondedDevices?.firstOrNull { it.address.equals(address, ignoreCase = true) }
            } else {
                adapter.bondedDevices?.firstOrNull { isLikelyAirPods(it) }
            }
        } catch (_: SecurityException) {
            null
        }
    }

    @SuppressLint("MissingPermission")
    fun isLikelyAirPods(device: BluetoothDevice): Boolean {
        val name = try {
            device.name.orEmpty().lowercase()
        } catch (_: SecurityException) {
            ""
        }
        if (name.contains("airpods") || name.contains("airpod")) return true

        val uuids = try {
            device.uuids?.map { it.uuid.toString().lowercase() }.orEmpty()
        } catch (_: SecurityException) {
            emptyList()
        }
        return uuids.any { it == AAP_UUID_STRING }
    }

    private fun isDeviceConnectedReflective(device: BluetoothDevice): Boolean {
        return try {
            val method = device.javaClass.getMethod("isConnected")
            (method.invoke(device) as? Boolean) == true
        } catch (_: Exception) {
            false
        }
    }

    fun readHfpBatteryLevel(device: BluetoothDevice?): Int? {
        if (device == null) return null
        return try {
            val method = device.javaClass.getMethod("getBatteryLevel")
            val level = method.invoke(device) as? Int ?: return null
            if (level in 0..100) level else null
        } catch (_: Exception) {
            null
        }
    }
}
