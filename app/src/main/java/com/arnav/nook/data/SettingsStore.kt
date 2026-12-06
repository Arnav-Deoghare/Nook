package com.arnav.nook.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Non-secret preferences. Keys and messages never go here; they live in the encrypted database.
 * Every value is a StateFlow so screens and the relay service react to changes immediately.
 */
class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("nook_settings", Context.MODE_PRIVATE)

    private fun bool(key: String, default: Boolean) = MutableStateFlow(prefs.getBoolean(key, default))
    private fun str(key: String, default: String) = MutableStateFlow(prefs.getString(key, default) ?: default)

    private val _dark = bool(DARK, true)
    private val _appLock = bool(APP_LOCK, false)
    private val _blockScreenshots = bool(BLOCK_SCREENSHOTS, true)
    private val _notificationPreview = bool(NOTIFICATION_PREVIEW, false)
    private val _readReceipts = bool(READ_RECEIPTS, true)
    private val _typingIndicator = bool(TYPING_INDICATOR, false)
    private val _relayUrl = str(RELAY_URL, DEFAULT_RELAY)
    private val _relayToken = str(RELAY_TOKEN, "")
    private val _askedBattery = bool(ASKED_BATTERY, false)
    private val _introSeen = bool(INTRO_SEEN, false)

    val dark: StateFlow<Boolean> = _dark
    val appLock: StateFlow<Boolean> = _appLock
    val blockScreenshots: StateFlow<Boolean> = _blockScreenshots
    val notificationPreview: StateFlow<Boolean> = _notificationPreview
    val readReceipts: StateFlow<Boolean> = _readReceipts
    /** Sending "typing…" costs relay quota, so it is off by default. Showing theirs is always on. */
    val typingIndicator: StateFlow<Boolean> = _typingIndicator
    val relayUrl: StateFlow<String> = _relayUrl
    val relayToken: StateFlow<String> = _relayToken
    val askedBattery: StateFlow<Boolean> = _askedBattery
    val introSeen: StateFlow<Boolean> = _introSeen

    fun setDark(v: Boolean) { _dark.value = v; prefs.edit().putBoolean(DARK, v).apply() }
    fun setAppLock(v: Boolean) { _appLock.value = v; prefs.edit().putBoolean(APP_LOCK, v).apply() }
    fun setBlockScreenshots(v: Boolean) { _blockScreenshots.value = v; prefs.edit().putBoolean(BLOCK_SCREENSHOTS, v).apply() }
    fun setNotificationPreview(v: Boolean) { _notificationPreview.value = v; prefs.edit().putBoolean(NOTIFICATION_PREVIEW, v).apply() }
    fun setReadReceipts(v: Boolean) { _readReceipts.value = v; prefs.edit().putBoolean(READ_RECEIPTS, v).apply() }
    fun setTypingIndicator(v: Boolean) { _typingIndicator.value = v; prefs.edit().putBoolean(TYPING_INDICATOR, v).apply() }
    fun setIntroSeen(v: Boolean) { _introSeen.value = v; prefs.edit().putBoolean(INTRO_SEEN, v).apply() }
    fun setAskedBattery(v: Boolean) { _askedBattery.value = v; prefs.edit().putBoolean(ASKED_BATTERY, v).apply() }

    fun setRelay(url: String, token: String) {
        val clean = url.trim().trimEnd('/').ifBlank { DEFAULT_RELAY }
        _relayUrl.value = clean
        _relayToken.value = token.trim()
        prefs.edit().putString(RELAY_URL, clean).putString(RELAY_TOKEN, token.trim()).apply()
    }

    fun clear() {
        prefs.edit().clear().commit()
    }

    companion object {
        const val DEFAULT_RELAY = "https://ntfy.sh"
        private const val DARK = "dark"
        private const val APP_LOCK = "app_lock"
        private const val BLOCK_SCREENSHOTS = "block_screenshots"
        private const val NOTIFICATION_PREVIEW = "notification_preview"
        private const val READ_RECEIPTS = "read_receipts"
        private const val TYPING_INDICATOR = "typing_indicator"
        private const val RELAY_URL = "relay_url"
        private const val RELAY_TOKEN = "relay_token"
        private const val ASKED_BATTERY = "asked_battery"
        private const val INTRO_SEEN = "intro_seen"
    }
}
