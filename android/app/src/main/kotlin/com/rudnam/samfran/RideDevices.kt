package com.rudnam.samfran

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.rudnam.samfran.core.model.AudioDevice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Which outputs count as earphones for the ride alarm's "Earphones" sound.
 *
 * Wired, USB and hearing aids always do. Bluetooth only when the device says
 * it's headphones or a headset, or you said so in the Sound sheet: a car
 * stereo or a speaker is routed exactly like earbuds, so the output's type
 * alone isn't enough. Reading a device's class takes the Nearby devices
 * permission on Android 12+; without it, Bluetooth counts as a speaker and
 * only wired earphones get the sound. Bluetooth SCO (the phone-call route)
 * never counts. Your choices stay on this phone ("ride_devices" preferences).
 */
object RideDevices {
    private const val PREFS = "ride_devices"

    private val wired = buildSet {
        add(AudioDeviceInfo.TYPE_WIRED_HEADSET)
        add(AudioDeviceInfo.TYPE_WIRED_HEADPHONES)
        add(AudioDeviceInfo.TYPE_USB_HEADSET)
        if (Build.VERSION.SDK_INT >= 28) add(AudioDeviceInfo.TYPE_HEARING_AID)
    }
    private val bluetooth = buildSet {
        add(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
        if (Build.VERSION.SDK_INT >= 31) add(AudioDeviceInfo.TYPE_BLE_HEADSET)
    }

    private val list = MutableStateFlow<List<AudioDevice>?>(null)

    /** The paired Bluetooth audio devices (null: SamFran may not read them). */
    val devices: StateFlow<List<AudioDevice>?> = list.asStateFlow()

    fun canRead(c: Context): Boolean =
        Build.VERSION.SDK_INT < 31 || ContextCompat.checkSelfPermission(c, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    /** Whether the alarm sound may play on [d] as "Earphones". */
    fun ok(c: Context, d: AudioDeviceInfo): Boolean = when (d.type) {
        in wired -> true
        in bluetooth -> identify(c, d)?.let { withChoice(c, it).playsSound } ?: false
        else -> false
    }

    /** Whether earphones the sound may play on are connected now. */
    fun connected(c: Context): Boolean =
        c.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { ok(c, it) }

    @SuppressLint("MissingPermission")
    fun refresh(c: Context) {
        if (!canRead(c)) {
            list.value = null
            return
        }
        val bonded = try {
            adapter(c)?.bondedDevices.orEmpty()
        } catch (e: SecurityException) {
            emptySet()
        }
        list.value = bonded
            .filter { it.bluetoothClass?.majorDeviceClass == BluetoothClass.Device.Major.AUDIO_VIDEO }
            .map { withChoice(c, describe(it, it.address, ble = false)) }
            .sortedBy { it.name.lowercase() }
    }

    fun setEarphones(c: Context, address: String, earphones: Boolean) {
        prefs(c).edit { putBoolean(address, earphones) }
        list.value = list.value?.map { if (it.address == address) it.copy(earphones = earphones) else it }
    }

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun withChoice(c: Context, d: AudioDevice): AudioDevice {
        val p = prefs(c)
        return if (p.contains(d.address)) d.copy(earphones = p.getBoolean(d.address, false)) else d
    }

    private fun adapter(c: Context): BluetoothAdapter? = c.getSystemService(BluetoothManager::class.java)?.adapter

    /** The paired device behind a Bluetooth output; null without permission or when it can't be matched. */
    @SuppressLint("MissingPermission")
    private fun identify(c: Context, d: AudioDeviceInfo): AudioDevice? {
        if (!canRead(c)) return null
        val adapter = adapter(c) ?: return null
        val ble = Build.VERSION.SDK_INT >= 31 && d.type == AudioDeviceInfo.TYPE_BLE_HEADSET
        return try {
            val bonded = adapter.bondedDevices.orEmpty()
            val address = if (Build.VERSION.SDK_INT >= 28) d.address else ""
            val device: BluetoothDevice? = if (BluetoothAdapter.checkBluetoothAddress(address)) {
                bonded.firstOrNull { it.address.equals(address, ignoreCase = true) } ?: adapter.getRemoteDevice(address)
            } else {
                // Android 8 has no output address: match by name, only when exactly one paired device has it.
                bonded.filter { it.name == d.productName.toString() }.singleOrNull()
            }
            device?.let { describe(it, d.productName.toString(), ble) }
        } catch (e: SecurityException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    @SuppressLint("MissingPermission")
    private fun describe(d: BluetoothDevice, fallbackName: String, ble: Boolean): AudioDevice {
        val announced = when (d.bluetoothClass?.deviceClass) {
            BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES, BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET -> true
            BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO,
            BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER,
            BluetoothClass.Device.AUDIO_VIDEO_VIDEO_DISPLAY_AND_LOUDSPEAKER,
            BluetoothClass.Device.AUDIO_VIDEO_HIFI_AUDIO,
            BluetoothClass.Device.AUDIO_VIDEO_SET_TOP_BOX,
            -> false
            // Hands-free (often an old car kit), portable audio, or nothing: unsure.
            // LE Audio devices often send no class, but Android only calls them a headset when they are one.
            else -> if (ble) true else null
        }
        return AudioDevice(d.address, d.name?.takeIf { it.isNotBlank() } ?: fallbackName, announced)
    }
}
