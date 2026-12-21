package com.rhartworks.headsync

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

class SettingsManager(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("HeadSyncPrefs", Context.MODE_PRIVATE)

    fun saveSettings(ip: String, port: Int, batterySaver: Boolean, usbMode: Boolean) {
        prefs.edit {
            putString("ip", ip)
            putInt("port", port)
            putBoolean("battery_saver", batterySaver)
            putBoolean("usb_mode", usbMode)
        }
    }

    fun getIp(): String = prefs.getString("ip", "192.168.1.100") ?: "192.168.1.100"
    fun getPort(): Int = prefs.getInt("port", 4242)
    fun isBatterySaverEnabled(): Boolean = prefs.getBoolean("battery_saver", false)
    fun isUsbModeEnabled(): Boolean = prefs.getBoolean("usb_mode", false)
    fun isHidePreviewEnabled(): Boolean = prefs.getBoolean("hide_preview", false)
    fun isGpuDelegateEnabled(): Boolean = prefs.getBoolean("gpu_delegate", true)
    fun isFastModeEnabled(): Boolean = prefs.getBoolean("fast_mode", true)

    fun setFastModeEnabled(enabled: Boolean) {
        prefs.edit { putBoolean("fast_mode", enabled) }
    }

    fun setBatterySaverEnabled(enabled: Boolean) {
        prefs.edit { putBoolean("battery_saver", enabled) }
    }

    fun setUsbModeEnabled(enabled: Boolean) {
        prefs.edit { putBoolean("usb_mode", enabled) }
    }

    fun setHidePreviewEnabled(enabled: Boolean) {
        prefs.edit { putBoolean("hide_preview", enabled) }
    }

    fun setGpuDelegateEnabled(enabled: Boolean) {
        prefs.edit { putBoolean("gpu_delegate", enabled) }
    }
}
