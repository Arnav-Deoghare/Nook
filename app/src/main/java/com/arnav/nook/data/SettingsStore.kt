package com.arnav.nook.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * A private ntfy server of your own, such as one on a laptop. [url] is blank when there is none.
 * [at] is when it was set (epoch millis): when the two phones disagree, the later one wins.
 */
class LaptopRelay(val url: String, val token: String, val at: Long) {
    val isSet: Boolean get() = url.isNotBlank()
}

/**
 * Non-secret preferences. Keys and messages never go here; they live in the encrypted database.
 * Every value is a StateFlow so screens and the relay service react to changes immediately.
 */
class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("nook_settings", Context.MODE_PRIVATE)

    private fun bool(key: String, default: Boolean) = MutableStateFlow(prefs.getBoolean(key, default))
    private fun str(key: String, default: String) = MutableStateFlow(prefs.getString(key, default) ?: default)
    private fun int(key: String, default: Int) = MutableStateFlow(prefs.getInt(key, default))
    private fun long(key: String, default: Long) = MutableStateFlow(prefs.getLong(key, default))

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
    private val _accent = int(ACCENT, 0)
    private val _wallpaper = int(WALLPAPER, 0)
    private val _bubbleStyle = int(BUBBLE_STYLE, 0)
    private val _tone = str(TONE, "")
    private val _toneVersion = int(TONE_VERSION, 0)
    private val _muteUntil = long(MUTE_UNTIL, 0L)
    private val _hideUntil = long(HIDE_UNTIL, 0L)
    private val _quietHours = bool(QUIET_HOURS, false)
    private val _quietStart = int(QUIET_START, 22 * 60)
    private val _quietEnd = int(QUIET_END, 7 * 60)
    private val _lastUpdateCheck = long(LAST_UPDATE_CHECK, 0L)
    private val _lastBackup = long(LAST_BACKUP, 0L)
    private val _backupReminded = long(BACKUP_REMINDED, 0L)
    private val _keyChangeUnchecked = bool(KEY_CHANGE_UNCHECKED, false)
    private val _myInstagram = str(MY_INSTAGRAM, "")
    private val _peerInstagram = str(PEER_INSTAGRAM, "")
    private val _profileDirty = bool(PROFILE_DIRTY, false)
    private val _themeDirty = bool(THEME_DIRTY, false)
    private val _themeAt = long(THEME_AT, 0L)
    private val _myPet = int(MY_PET, 0)
    private val _peerPet = int(PEER_PET, PET_UNKNOWN)
    private val _petDirty = bool(PET_DIRTY, true)
    private val _showConnectionType = bool(SHOW_CONNECTION_TYPE, false)
    private val _laptop = MutableStateFlow(
        LaptopRelay(
            prefs.getString(LAPTOP_URL, "").orEmpty(),
            prefs.getString(LAPTOP_TOKEN, "").orEmpty(),
            prefs.getLong(LAPTOP_AT, 0L),
        )
    )
    private val _laptopConfirmed = str(LAPTOP_CONFIRMED, "")

    val dark: StateFlow<Boolean> = _dark
    val appLock: StateFlow<Boolean> = _appLock
    val blockScreenshots: StateFlow<Boolean> = _blockScreenshots
    val notificationPreview: StateFlow<Boolean> = _notificationPreview
    val readReceipts: StateFlow<Boolean> = _readReceipts
    /** Sending "typing…" costs relay quota, so it is off by default. Showing theirs is always on. */
    val typingIndicator: StateFlow<Boolean> = _typingIndicator
    /** Debug: shows "Direct" or "Relay" in the chat header. In the hidden settings. */
    val showConnectionType: StateFlow<Boolean> = _showConnectionType
    val relayUrl: StateFlow<String> = _relayUrl
    val relayToken: StateFlow<String> = _relayToken
    /** Your own relay, tried before [relayUrl]. Shared by both phones; see [LaptopRelay]. */
    val laptop: StateFlow<LaptopRelay> = _laptop
    /** [laptopKey] of the setup the other phone said it listens to; anything else means "not yet". */
    val laptopConfirmed: StateFlow<String> = _laptopConfirmed
    val askedBattery: StateFlow<Boolean> = _askedBattery
    val introSeen: StateFlow<Boolean> = _introSeen

    /** Index into the accent colour presets in the theme; 0 is Nook's amber. */
    val accent: StateFlow<Int> = _accent
    /** Chat background: 0 plain, 1..n a built-in one drawn in code, [WALLPAPER_PHOTO] your own photo. */
    val wallpaper: StateFlow<Int> = _wallpaper
    /** 0 rounded (default), 1 tailed. */
    val bubbleStyle: StateFlow<Int> = _bubbleStyle
    /** Notification sound: "" the phone's default, [TONE_SILENT] none, otherwise a sound's URI. */
    val tone: StateFlow<String> = _tone
    /** Bumped each time the sound changes, because Android fixes a channel's sound once it exists. */
    val toneVersion: StateFlow<Int> = _toneVersion
    /** Notifications are silent until this time (epoch millis). [MUTE_ALWAYS] means until turned off. */
    val muteUntil: StateFlow<Long> = _muteUntil

    /** Message notifications aren't shown at all until this time (the chat header's bell). */
    val hideUntil: StateFlow<Long> = _hideUntil
    val quietHours: StateFlow<Boolean> = _quietHours
    /** Minutes after midnight. */
    val quietStart: StateFlow<Int> = _quietStart
    val quietEnd: StateFlow<Int> = _quietEnd
    val lastUpdateCheck: StateFlow<Long> = _lastUpdateCheck
    /** When a backup was last saved from this phone (epoch millis), or 0. */
    val lastBackup: StateFlow<Long> = _lastBackup
    /** When the reminder to back up was last dismissed. */
    val backupReminded: StateFlow<Long> = _backupReminded
    /** Their key changed when pairing again and nobody has confirmed comparing the new safety code yet. */
    val keyChangeUnchecked: StateFlow<Boolean> = _keyChangeUnchecked
    /** Your Instagram username (without @), sent to the other phone with your profile photo. */
    val myInstagram: StateFlow<String> = _myInstagram
    /** Theirs, as their phone last sent it. */
    val peerInstagram: StateFlow<String> = _peerInstagram
    /** Your profile changed (or you paired) and the other phone hasn't been sent it yet. */
    val profileDirty: StateFlow<Boolean> = _profileDirty
    /** You changed the chat's look (dark, accent, bubbles, wallpaper) and the other phone hasn't been sent it yet. */
    val themeDirty: StateFlow<Boolean> = _themeDirty
    /** When the chat's look last changed, on either phone (epoch millis). The newer change wins. */
    val themeAt: StateFlow<Long> = _themeAt
    /** The pets in the chat, as positions in [com.arnav.nook.chat.PetNames]: yours, and theirs as their phone sent it. */
    val myPet: StateFlow<Int> = _myPet
    /** [PET_UNKNOWN] until their phone first says, which one with an older Nook never does. */
    val peerPet: StateFlow<Int> = _peerPet
    /** The other phone hasn't been sent your pet yet. Starts true, so an updated Nook says so once by itself. */
    val petDirty: StateFlow<Boolean> = _petDirty

    fun setDark(v: Boolean) { _dark.value = v; prefs.edit().putBoolean(DARK, v).apply() }
    fun setAppLock(v: Boolean) { _appLock.value = v; prefs.edit().putBoolean(APP_LOCK, v).apply() }
    fun setBlockScreenshots(v: Boolean) { _blockScreenshots.value = v; prefs.edit().putBoolean(BLOCK_SCREENSHOTS, v).apply() }
    fun setNotificationPreview(v: Boolean) { _notificationPreview.value = v; prefs.edit().putBoolean(NOTIFICATION_PREVIEW, v).apply() }
    fun setReadReceipts(v: Boolean) { _readReceipts.value = v; prefs.edit().putBoolean(READ_RECEIPTS, v).apply() }
    fun setTypingIndicator(v: Boolean) { _typingIndicator.value = v; prefs.edit().putBoolean(TYPING_INDICATOR, v).apply() }
    fun setShowConnectionType(v: Boolean) { _showConnectionType.value = v; prefs.edit().putBoolean(SHOW_CONNECTION_TYPE, v).apply() }
    fun setIntroSeen(v: Boolean) { _introSeen.value = v; prefs.edit().putBoolean(INTRO_SEEN, v).apply() }
    fun setAskedBattery(v: Boolean) { _askedBattery.value = v; prefs.edit().putBoolean(ASKED_BATTERY, v).apply() }

    fun setAccent(v: Int) { _accent.value = v; prefs.edit().putInt(ACCENT, v).apply() }
    fun setWallpaper(v: Int) { _wallpaper.value = v; prefs.edit().putInt(WALLPAPER, v).apply() }
    fun setBubbleStyle(v: Int) { _bubbleStyle.value = v; prefs.edit().putInt(BUBBLE_STYLE, v).apply() }
    fun setMuteUntil(v: Long) { _muteUntil.value = v; prefs.edit().putLong(MUTE_UNTIL, v).apply() }
    fun setHideUntil(v: Long) { _hideUntil.value = v; prefs.edit().putLong(HIDE_UNTIL, v).apply() }
    fun setQuietHours(v: Boolean) { _quietHours.value = v; prefs.edit().putBoolean(QUIET_HOURS, v).apply() }
    fun setQuietStart(v: Int) { _quietStart.value = v; prefs.edit().putInt(QUIET_START, v).apply() }
    fun setQuietEnd(v: Int) { _quietEnd.value = v; prefs.edit().putInt(QUIET_END, v).apply() }
    fun setKeyChangeUnchecked(v: Boolean) { _keyChangeUnchecked.value = v; prefs.edit().putBoolean(KEY_CHANGE_UNCHECKED, v).apply() }
    fun setMyInstagram(v: String) { _myInstagram.value = v; prefs.edit().putString(MY_INSTAGRAM, v).apply() }
    fun setPeerInstagram(v: String) { _peerInstagram.value = v; prefs.edit().putString(PEER_INSTAGRAM, v).apply() }
    fun setProfileDirty(v: Boolean) { _profileDirty.value = v; prefs.edit().putBoolean(PROFILE_DIRTY, v).apply() }
    fun setThemeDirty(v: Boolean) { _themeDirty.value = v; prefs.edit().putBoolean(THEME_DIRTY, v).apply() }
    fun setThemeAt(v: Long) { _themeAt.value = v; prefs.edit().putLong(THEME_AT, v).apply() }
    fun setMyPet(v: Int) { _myPet.value = v; prefs.edit().putInt(MY_PET, v).apply() }
    fun setPeerPet(v: Int) { _peerPet.value = v; prefs.edit().putInt(PEER_PET, v).apply() }
    fun setPetDirty(v: Boolean) { _petDirty.value = v; prefs.edit().putBoolean(PET_DIRTY, v).apply() }
    /** The update you chose to install, until it's in, as [com.arnav.nook.transport.Updater] wrote it. */
    fun pendingUpdate(): String? = prefs.getString(PENDING_UPDATE, null)
    fun setPendingUpdate(v: String?) = prefs.edit().putString(PENDING_UPDATE, v).apply()
    fun setLastUpdateCheck(v: Long) { _lastUpdateCheck.value = v; prefs.edit().putLong(LAST_UPDATE_CHECK, v).apply() }

    fun setLastBackup(v: Long) { _lastBackup.value = v; prefs.edit().putLong(LAST_BACKUP, v).apply() }
    fun setBackupReminded(v: Long) { _backupReminded.value = v; prefs.edit().putLong(BACKUP_REMINDED, v).apply() }

    fun setTone(v: String) {
        val next = _toneVersion.value + 1
        _tone.value = v
        _toneVersion.value = next
        prefs.edit().putString(TONE, v).putInt(TONE_VERSION, next).apply()
    }

    /** True while message notifications should make no sound: muted, or inside quiet hours. */
    fun isQuietNow(now: Long = System.currentTimeMillis()): Boolean {
        if (_muteUntil.value > now) return true
        if (!_quietHours.value) return false
        val c = java.util.Calendar.getInstance().apply { timeInMillis = now }
        val minute = c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE)
        val start = _quietStart.value
        val end = _quietEnd.value
        return when {
            start == end -> false
            start < end -> minute in start until end
            else -> minute >= start || minute < end // crosses midnight, e.g. 22:00 to 07:00
        }
    }

    fun setRelay(url: String, token: String) {
        val clean = url.trim().trimEnd('/').ifBlank { DEFAULT_RELAY }
        _relayUrl.value = clean
        _relayToken.value = token.trim()
        prefs.edit().putString(RELAY_URL, clean).putString(RELAY_TOKEN, token.trim()).apply()
    }

    fun setLaptop(relay: LaptopRelay) {
        _laptop.value = relay
        prefs.edit()
            .putString(LAPTOP_URL, relay.url).putString(LAPTOP_TOKEN, relay.token).putLong(LAPTOP_AT, relay.at)
            .apply()
    }

    /** Names one laptop setup within one pairing, so changing either starts the handshake afresh. */
    fun laptopKey(pairedAt: Long): String = "$pairedAt:${_laptop.value.at}"

    fun setLaptopConfirmed(key: String) {
        _laptopConfirmed.value = key
        prefs.edit().putString(LAPTOP_CONFIRMED, key).apply()
    }

    /** The pairing (its pairedAt) in which their Nook confirms messages from the main relay, or 0. */
    var relayConfirmedFor: Long
        get() = prefs.getLong(RELAY_CONFIRMED_FOR, 0L)
        set(v) = prefs.edit().putLong(RELAY_CONFIRMED_FOR, v).apply()

    /** [laptopKey] of the setup this phone last told the other phone about. */
    var laptopTold: String
        get() = prefs.getString(LAPTOP_TOLD, "").orEmpty()
        set(v) = prefs.edit().putString(LAPTOP_TOLD, v).apply()

    /** Id of the last laptop event handled for [key], or null to ask for everything it still holds. */
    fun laptopCursor(key: String): String? =
        prefs.getString(LAPTOP_CURSOR, null)?.takeIf { it.startsWith("$key|") }?.substringAfter('|')

    fun setLaptopCursor(key: String, eventId: String) = prefs.edit().putString(LAPTOP_CURSOR, "$key|$eventId").apply()

    fun clear() {
        prefs.edit().clear().commit()
    }

    /** Settings for a backup, with their types. Things that belong to this phone only are left out. */
    fun backupJson(): String {
        val out = org.json.JSONObject()
        for ((k, v) in prefs.all) {
            if (k in PHONE_ONLY) continue
            val type = when (v) {
                is Boolean -> "b"
                is Int -> "i"
                is Long -> "l"
                is String -> "s"
                else -> continue
            }
            out.put(k, org.json.JSONObject().put("t", type).put("v", v))
        }
        return out.toString()
    }

    /** Replaces every setting with the backup's. Takes effect when Nook restarts. */
    fun restoreJson(json: String) {
        val src = org.json.JSONObject(json)
        val e = prefs.edit().clear()
        for (k in src.keys()) {
            if (k in PHONE_ONLY) continue
            val item = src.optJSONObject(k) ?: continue
            when (item.optString("t")) {
                "b" -> e.putBoolean(k, item.getBoolean("v"))
                "i" -> e.putInt(k, item.getInt("v"))
                "l" -> e.putLong(k, item.getLong("v"))
                "s" -> e.putString(k, item.getString("v"))
            }
        }
        e.putBoolean(RESTORE_PENDING, true)
        e.commit()
    }

    /** True once, on the first start after a restore. */
    fun takeRestorePending(): Boolean {
        if (!prefs.getBoolean(RESTORE_PENDING, false)) return false
        prefs.edit().remove(RESTORE_PENDING).commit()
        return true
    }

    companion object {
        const val DEFAULT_RELAY = "https://ntfy.sh"
        const val WALLPAPER_PHOTO = 99
        const val PET_UNKNOWN = -1
        const val TONE_SILENT = "silent"
        const val MUTE_ALWAYS = Long.MAX_VALUE
        private const val DARK = "dark"
        private const val APP_LOCK = "app_lock"
        private const val BLOCK_SCREENSHOTS = "block_screenshots"
        private const val NOTIFICATION_PREVIEW = "notification_preview"
        private const val READ_RECEIPTS = "read_receipts"
        private const val TYPING_INDICATOR = "typing_indicator"
        private const val SHOW_CONNECTION_TYPE = "show_connection_type"
        private const val RELAY_URL = "relay_url"
        private const val RELAY_TOKEN = "relay_token"
        private const val LAPTOP_URL = "laptop_url"
        private const val LAPTOP_TOKEN = "laptop_token"
        private const val LAPTOP_AT = "laptop_at"
        private const val LAPTOP_CONFIRMED = "laptop_confirmed"
        private const val LAPTOP_TOLD = "laptop_told"
        private const val LAPTOP_CURSOR = "laptop_cursor"
        private const val RELAY_CONFIRMED_FOR = "relay_confirmed_for"
        private const val LAST_BACKUP = "last_backup"
        private const val BACKUP_REMINDED = "backup_reminded"
        private const val ASKED_BATTERY = "asked_battery"
        private const val INTRO_SEEN = "intro_seen"
        private const val ACCENT = "accent"
        private const val WALLPAPER = "wallpaper"
        private const val BUBBLE_STYLE = "bubble_style"
        private const val TONE = "tone"
        private const val TONE_VERSION = "tone_version"
        private const val MUTE_UNTIL = "mute_until"
        private const val HIDE_UNTIL = "hide_until"
        private const val QUIET_HOURS = "quiet_hours"
        private const val QUIET_START = "quiet_start"
        private const val QUIET_END = "quiet_end"
        private const val LAST_UPDATE_CHECK = "last_update_check"
        private const val PENDING_UPDATE = "pending_update"
        private const val RESTORE_PENDING = "restore_pending"
        private const val KEY_CHANGE_UNCHECKED = "key_change_unchecked"
        private const val MY_INSTAGRAM = "my_instagram"
        private const val PEER_INSTAGRAM = "peer_instagram"
        private const val PROFILE_DIRTY = "profile_dirty"
        private const val THEME_DIRTY = "theme_dirty"
        private const val THEME_AT = "theme_at"
        private const val MY_PET = "my_pet"
        private const val PEER_PET = "peer_pet"
        private const val PET_DIRTY = "pet_dirty"

        /**
         * An Instagram username from whatever was typed or pasted: "@sam.k", "sam.k" or a profile
         * link. Empty if it isn't a valid one (letters, digits, dots and underscores, up to 30).
         */
        fun cleanInstagram(input: String): String {
            var s = input.trim()
            Regex("""instagram\.com/([A-Za-z0-9._]+)""", RegexOption.IGNORE_CASE).find(s)?.let { s = it.groupValues[1] }
            s = s.removePrefix("@").trim().trimEnd('/')
            return if (Regex("[A-Za-z0-9._]{1,30}").matches(s)) s.lowercase() else ""
        }
        private val PHONE_ONLY = setOf(ASKED_BATTERY, LAST_UPDATE_CHECK, PENDING_UPDATE, RESTORE_PENDING, THEME_DIRTY, PET_DIRTY, LAPTOP_TOLD, LAPTOP_CURSOR, LAST_BACKUP, BACKUP_REMINDED)
    }
}
